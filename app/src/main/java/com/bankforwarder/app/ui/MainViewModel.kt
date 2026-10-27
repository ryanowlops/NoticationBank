package com.bankforwarder.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bankforwarder.app.AppGraph
import com.bankforwarder.app.core.BankApps
import com.bankforwarder.app.core.UpdateChecker
import com.bankforwarder.app.data.LogEntry
import com.bankforwarder.app.data.SettingsSnapshot
import com.bankforwarder.app.net.WebhookPayload
import com.bankforwarder.app.net.deliverWithFallback
import com.bankforwarder.app.service.OutboxDrainer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val settings: SettingsSnapshot = SettingsSnapshot(),
    val log: List<LogEntry> = emptyList(),
    /** Failed deliveries still waiting in the outbox (v1.3). */
    val outboxCount: Int = 0,
    /** When the last delivery succeeded, null if never (v1.3). */
    val lastForwardOkAt: Long? = null,
    val testInFlight: Boolean = false,
    val message: String? = null,
    val update: UpdateChecker.UpdateInfo? = null,
    val updateChecking: Boolean = false,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val store = AppGraph.settingsStore

    private data class Transient(
        val testInFlight: Boolean = false,
        val message: String? = null,
        val update: UpdateChecker.UpdateInfo? = null,
        val updateChecking: Boolean = false,
    )

    private val transient = MutableStateFlow(Transient())

    val uiState: StateFlow<MainUiState> =
        combine(
            store.settings, store.logEntries, store.outboxItems,
            store.lastForwardOkAt, transient,
        ) { settings, log, outbox, lastOk, t ->
            MainUiState(
                settings = settings,
                log = log,
                outboxCount = outbox.size,
                lastForwardOkAt = lastOk,
                testInFlight = t.testInFlight,
                message = t.message,
                update = t.update,
                updateChecking = t.updateChecking,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MainUiState())

    init {
        // Silent check on launch; the UpdateCard banner appears when the
        // feed reports a strictly newer version than the installed one.
        checkForUpdate(manual = false)
    }

    /** Checks the release feed; [manual] also reports the outcome as a message. */
    fun checkForUpdate(manual: Boolean = true) {
        if (transient.value.updateChecking) return
        viewModelScope.launch {
            transient.value = transient.value.copy(updateChecking = true)
            val info = AppGraph.updateClient.fetchLatest()
            val current = currentVersionName()
            val newer = info != null && current != null &&
                UpdateChecker.isNewer(info.version, current)
            transient.value = transient.value.copy(
                updateChecking = false,
                update = if (newer) info else null,
            )
            if (manual) {
                showMessage(
                    when {
                        info == null -> "Update check failed — no response from the feed"
                        newer -> "Update available: v${info!!.version}"
                        else -> "You're on the latest version (v${current ?: "?"})"
                    }
                )
            }
        }
    }

    /** Installed versionName (e.g. "1.2.0"), null when unreadable. */
    fun currentVersionName(): String? = try {
        val context = getApplication<Application>()
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    } catch (e: Exception) {
        null
    }

    fun saveWebhookUrl(url: String) {
        viewModelScope.launch {
            store.setWebhookUrl(url)
            showMessage("Webhook URL saved")
        }
    }

    fun saveFallbackWebhookUrl(url: String) {
        viewModelScope.launch {
            store.setFallbackWebhookUrl(url)
            showMessage("Fallback URL saved")
        }
    }

    fun saveWebhookSecret(secret: String) {
        viewModelScope.launch {
            store.setWebhookSecret(secret)
            showMessage(if (secret.isBlank()) "Signing secret cleared" else "Signing secret saved")
        }
    }

    fun setForwardAllFromSelected(enabled: Boolean) {
        viewModelScope.launch { store.setForwardAllFromSelected(enabled) }
    }

    fun setListenToAllApps(enabled: Boolean) {
        viewModelScope.launch { store.setListenToAllApps(enabled) }
    }

    fun setBankSelected(packageName: String, selected: Boolean) {
        viewModelScope.launch { store.setBankSelected(packageName, selected) }
    }

    fun addCustomPackage(packageName: String) {
        viewModelScope.launch {
            store.addCustomPackage(packageName)
            showMessage("Added $packageName")
        }
    }

    fun removeCustomPackage(packageName: String) {
        viewModelScope.launch { store.removeCustomPackage(packageName) }
    }

    fun clearLog() {
        viewModelScope.launch { store.clearLog() }
    }

    /** Sends a mock MBBank deposit notification through the real webhook path. */
    fun sendTestWebhook() {
        if (transient.value.testInFlight) return
        viewModelScope.launch {
            transient.value = transient.value.copy(testInFlight = true)
            val settings = store.current()
            val url = settings.webhookUrl
            if (url.isBlank()) {
                transient.value = transient.value.copy(testInFlight = false)
                showMessage("Save a webhook URL first")
                return@launch
            }
            val now = System.currentTimeMillis()
            val payload = WebhookPayload(
                packageName = BankApps.KNOWN.first().packageName,
                title = "MBBank",
                text = "NAP 500000 VND vao tai khoan ***1234. So du: 1.500.000 VND",
                timestamp = now,
                amount = 500_000L,
                balance = 1_500_000L,
                rule = "NAP",
            )
            val result = AppGraph.webhookClient.postWithRetry(url, payload, settings.webhookSecret)
            store.appendLog(
                LogEntry(
                    packageName = payload.packageName,
                    title = payload.title,
                    text = payload.text,
                    timestamp = now,
                    httpStatus = result.httpStatus,
                    attempts = result.attempts,
                    success = result.success,
                    isTest = true,
                    note = "NAP",
                )
            )
            transient.value = transient.value.copy(testInFlight = false)
            showMessage(
                if (result.success) {
                    "Test sent — HTTP ${result.httpStatus} (attempt ${result.attempts})"
                } else {
                    "Test failed — ${result.error ?: "no response"} after ${result.attempts} attempt(s)"
                }
            )
        }
    }

    /** Re-sends a logged notification (e.g. after fixing the webhook server). */
    fun resend(entry: LogEntry) {
        viewModelScope.launch {
            val settings = store.current()
            if (settings.webhookUrl.isBlank()) {
                showMessage("Save a webhook URL first")
                return@launch
            }
            val payload = WebhookPayload(
                packageName = entry.packageName,
                title = entry.title,
                text = entry.text,
                timestamp = entry.timestamp,
                rule = entry.note.substringBefore(" · ").ifBlank { null },
            )
            val outcome = deliverWithFallback(AppGraph.webhookClient, settings, payload)
            val result = outcome.result
            if (result.success) {
                store.markForwardOk(System.currentTimeMillis())
            }
            store.appendLog(
                entry.copy(
                    timestamp = entry.timestamp,
                    httpStatus = result.httpStatus,
                    attempts = result.attempts,
                    success = result.success,
                    note = listOfNotNull(
                        entry.note.substringBefore(" · ").ifBlank { null },
                        "resend",
                        if (outcome.usedFallback) "fallback" else null,
                    ).joinToString(" · "),
                )
            )
            showMessage(
                if (result.success) "Resent — HTTP ${result.httpStatus}"
                else "Resend failed — ${result.error ?: "no response"}"
            )
        }
    }

    /** "Retry now" on the status card: drains the outbox immediately. */
    fun retryOutboxNow() {
        viewModelScope.launch {
            OutboxDrainer.drain()
            val remaining = store.currentOutbox().size
            showMessage(
                if (remaining == 0) "Delivery queue cleared — everything delivered"
                else "Still $remaining delivery(ies) waiting — will keep retrying automatically"
            )
        }
    }

    private fun showMessage(text: String) {
        transient.value = transient.value.copy(message = text)
        viewModelScope.launch {
            delay(4_000)
            if (transient.value.message == text) {
                transient.value = transient.value.copy(message = null)
            }
        }
    }
}
