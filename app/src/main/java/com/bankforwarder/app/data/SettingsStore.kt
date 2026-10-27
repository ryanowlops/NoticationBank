package com.bankforwarder.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bankforwarder.app.core.BankApps
import com.bankforwarder.app.net.WebhookPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Immutable snapshot of everything the listener service needs to decide + forward. */
data class SettingsSnapshot(
    val webhookUrl: String = "",
    /** Tried when the primary URL fails after all retries. */
    val fallbackWebhookUrl: String = "",
    /** When set, deliveries are HMAC-SHA256 signed with this secret. */
    val webhookSecret: String = "",
    val listenToAllApps: Boolean = false,
    /** Forward EVERY notification from a listened app, not only deposits. */
    val forwardAllFromSelected: Boolean = false,
    val selectedPackages: Set<String> = BankApps.KNOWN_PACKAGES,
    val customPackages: Set<String> = emptySet(),
) {
    /** Packages the listener reacts to (ignored when [listenToAllApps] is on). */
    val listenedPackages: Set<String> get() = selectedPackages + customPackages

    fun accepts(packageName: String): Boolean =
        listenToAllApps || packageName in listenedPackages
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * Single source of truth for settings + the activity log, backed by DataStore.
 *
 * The listener service cannot suspend on every notification, so a background
 * collector keeps [cached] up to date and the service reads it synchronously.
 */
class SettingsStore(context: Context) {

    private val store = context.applicationContext.dataStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var cached: SettingsSnapshot = SettingsSnapshot()
        private set

    init {
        scope.launch {
            settings.collect { cached = it }
        }
    }

    val settings: Flow<SettingsSnapshot> = store.data.map { prefs -> prefs.toSnapshot() }

    val logEntries: Flow<List<LogEntry>> = store.data.map { prefs ->
        LogCodec.decode(prefs[KEY_LOG])
    }

    /** Deliveries that failed and are waiting for a retry (oldest first). */
    val outboxItems: Flow<List<OutboxItem>> = store.data.map { prefs ->
        OutboxCodec.decode(prefs[KEY_OUTBOX])
    }

    /** When the last webhook delivery succeeded (any path), null if never. */
    val lastForwardOkAt: Flow<Long?> = store.data.map { prefs -> prefs[KEY_LAST_FORWARD_OK] }

    suspend fun current(): SettingsSnapshot = settings.first()

    suspend fun setWebhookUrl(url: String) {
        store.edit { it[KEY_WEBHOOK_URL] = url.trim() }
    }

    suspend fun setFallbackWebhookUrl(url: String) {
        store.edit { it[KEY_FALLBACK_URL] = url.trim() }
    }

    suspend fun setWebhookSecret(secret: String) {
        // Trim like the URL setters: a pasted trailing space/newline
        // would silently break every HMAC signature (server says 401).
        store.edit { it[KEY_WEBHOOK_SECRET] = secret.trim() }
    }

    suspend fun setForwardAllFromSelected(enabled: Boolean) {
        store.edit { it[KEY_FORWARD_ALL] = enabled }
    }

    suspend fun setListenToAllApps(enabled: Boolean) {
        store.edit { it[KEY_LISTEN_ALL] = enabled }
    }

    suspend fun setBankSelected(packageName: String, selected: Boolean) {
        store.edit { prefs ->
            val current = prefs[KEY_SELECTED_PACKAGES] ?: BankApps.KNOWN_PACKAGES
            prefs[KEY_SELECTED_PACKAGES] =
                if (selected) current + packageName else current - packageName
        }
    }

    suspend fun addCustomPackage(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        store.edit { prefs ->
            val current = prefs[KEY_CUSTOM_PACKAGES] ?: emptySet()
            prefs[KEY_CUSTOM_PACKAGES] = current + pkg
        }
    }

    suspend fun removeCustomPackage(packageName: String) {
        store.edit { prefs ->
            val current = prefs[KEY_CUSTOM_PACKAGES] ?: emptySet()
            prefs[KEY_CUSTOM_PACKAGES] = current - packageName
        }
    }

    /** Prepends [entry] to the log, keeping only the newest [LogEntry.MAX_ENTRIES]. */
    suspend fun appendLog(entry: LogEntry) {
        store.edit { prefs ->
            val existing = LogCodec.decode(prefs[KEY_LOG])
            prefs[KEY_LOG] = LogCodec.encode((listOf(entry) + existing).take(LogEntry.MAX_ENTRIES))
        }
    }

    suspend fun clearLog() {
        store.edit { it.remove(KEY_LOG) }
    }

    // --- Outbox + health state (v1.3) ---

    suspend fun currentOutbox(): List<OutboxItem> = outboxItems.first()

    /** Queues a failed delivery for retry (replaces any copy of the same event). */
    suspend fun enqueueOutbox(payload: WebhookPayload, attempts: Int) {
        store.edit { prefs ->
            val items = OutboxCodec.decode(prefs[KEY_OUTBOX])
            val item = OutboxItem(
                payload = payload,
                enqueuedAt = System.currentTimeMillis(),
                attempts = attempts,
            )
            prefs[KEY_OUTBOX] = OutboxCodec.encode(OutboxQueue.upsert(items, item))
        }
    }

    suspend fun removeOutbox(item: OutboxItem) {
        store.edit { prefs ->
            val items = OutboxCodec.decode(prefs[KEY_OUTBOX])
            prefs[KEY_OUTBOX] = OutboxCodec.encode(OutboxQueue.remove(items, item))
        }
    }

    suspend fun bumpOutboxAttempts(item: OutboxItem, extra: Int) {
        store.edit { prefs ->
            val items = OutboxCodec.decode(prefs[KEY_OUTBOX])
            prefs[KEY_OUTBOX] = OutboxCodec.encode(OutboxQueue.bumpAttempts(items, item, extra))
        }
    }

    /** Records a successful delivery (immediate or drained) for the status screen. */
    suspend fun markForwardOk(atMs: Long) {
        store.edit { it[KEY_LAST_FORWARD_OK] = atMs }
    }

    /** Records that the notification listener was alive at [atMs]. */
    suspend fun markListenerHeartbeat(atMs: Long) {
        store.edit { it[KEY_LISTENER_HEARTBEAT] = atMs }
    }

    suspend fun listenerHeartbeatAt(): Long? =
        store.data.map { it[KEY_LISTENER_HEARTBEAT] }.first()

    /** Last time the watchdog raised a local alert of [kind] (throttling). */
    suspend fun healthAlertAt(kind: String): Long? =
        store.data.map { it[alertKey(kind)] }.first()

    suspend fun markHealthAlert(kind: String, atMs: Long) {
        store.edit { it[alertKey(kind)] = atMs }
    }

    private fun alertKey(kind: String) = when (kind) {
        HealthAlertKind.ACCESS -> KEY_ALERT_ACCESS
        HealthAlertKind.STUCK -> KEY_ALERT_STUCK
        else -> KEY_ALERT_ACCESS
    }

    private fun Preferences.toSnapshot(): SettingsSnapshot = SettingsSnapshot(
        webhookUrl = this[KEY_WEBHOOK_URL] ?: "",
        fallbackWebhookUrl = this[KEY_FALLBACK_URL] ?: "",
        webhookSecret = this[KEY_WEBHOOK_SECRET] ?: "",
        listenToAllApps = this[KEY_LISTEN_ALL] ?: false,
        forwardAllFromSelected = this[KEY_FORWARD_ALL] ?: false,
        selectedPackages = this[KEY_SELECTED_PACKAGES] ?: BankApps.KNOWN_PACKAGES,
        customPackages = this[KEY_CUSTOM_PACKAGES] ?: emptySet(),
    )

    private companion object {
        val KEY_WEBHOOK_URL = stringPreferencesKey("webhook_url")
        val KEY_FALLBACK_URL = stringPreferencesKey("fallback_webhook_url")
        val KEY_WEBHOOK_SECRET = stringPreferencesKey("webhook_secret")
        val KEY_FORWARD_ALL = booleanPreferencesKey("forward_all_from_selected")
        val KEY_LISTEN_ALL = booleanPreferencesKey("listen_to_all_apps")
        val KEY_SELECTED_PACKAGES = stringSetPreferencesKey("selected_packages")
        val KEY_CUSTOM_PACKAGES = stringSetPreferencesKey("custom_packages")
        val KEY_LOG = stringPreferencesKey("activity_log")
        val KEY_OUTBOX = stringPreferencesKey("outbox_queue")
        val KEY_LAST_FORWARD_OK = longPreferencesKey("last_forward_ok_at")
        val KEY_LISTENER_HEARTBEAT = longPreferencesKey("listener_heartbeat_at")
        val KEY_ALERT_ACCESS = longPreferencesKey("health_alert_access_at")
        val KEY_ALERT_STUCK = longPreferencesKey("health_alert_stuck_at")

    }
}

/** Kinds of watchdog alerts, throttled independently in [SettingsStore]. */
object HealthAlertKind {
    const val ACCESS = "access"
    const val STUCK = "stuck"
}
