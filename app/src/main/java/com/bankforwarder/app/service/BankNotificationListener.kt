package com.bankforwarder.app.service

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.bankforwarder.app.AppGraph
import com.bankforwarder.app.core.DepositDetector
import com.bankforwarder.app.data.LogEntry
import com.bankforwarder.app.net.WebhookPayload
import com.bankforwarder.app.net.deliverWithFallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Listens for bank notifications and forwards them to the webhook.
 *
 * Flow for every posted notification:
 *  1. Package filter — selected banks (or every app when "listen to all" is on).
 *  2. Extract title / text / postTime from the notification extras.
 *  3. Deposit check — [DepositDetector] (NAP, SO DU TANG, +amount VND,
 *     TIEN VAO). Skipped when "forward all from selected apps" is on.
 *  4. De-duplication — Android re-posts updated notifications; the same
 *     (key + text) inside a 5-minute window is forwarded only once.
 *  5. Async POST via [com.bankforwarder.app.net.WebhookClient] (max 3
 *     attempts, optional HMAC signing), then the fallback URL if configured
 *     and the primary failed. The outcome lands in the activity log.
 *  6. Reliability (v1.3): a FAILED delivery is not dropped — it goes to
 *     the persistent outbox and [OutboxDrainer] retries it until the
 *     server confirms (see data/Outbox.kt for why retries are safe).
 *     The listener also stamps a heartbeat on connect and on every
 *     matched notification for the health watchdog.
 *  7. Shade sweep (v1.3.1): on connect and every 15 minutes the
 *     listener re-processes notifications still sitting in the shade
 *     ([getActiveNotifications]) — a deposit that posted while the
 *     listener was disconnected would otherwise never be seen again.
 *     Duplicates are impossible: process-level dedupe, the outbox and
 *     the server's event dedupe each guard one layer.
 */
class BankNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** key+text-hash -> forward time (ms). In-memory only; cleared on rebind. */
    private val recentForwards = LinkedHashMap<String, Long>()

    /** Periodic shade-sweep loop, alive only while the listener is connected. */
    private var sweepJob: Job? = null

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")
        // A (re)connect is proof of life for the watchdog, and a good
        // moment to flush anything queued while we were away.
        serviceScope.launch {
            AppGraph.settingsStore.markListenerHeartbeat(System.currentTimeMillis())
            OutboxDrainer.drain()
        }
        sweepActiveNotifications()
        startSweepLoop()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "Notification listener disconnected — requesting rebind")
        sweepJob?.cancel()
        // Android can silently drop listener bindings; ask the system to rebind.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            requestRebind(ComponentName(this, BankNotificationListener::class.java))
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        processNotification(sbn)
    }

    /**
     * The full forward pipeline for one notification — shared by the
     * live callback and the shade sweep so both paths behave (and
     * dedupe) identically.
     */
    private fun processNotification(sbn: StatusBarNotification) {
        val packageName = sbn.packageName ?: return
        if (packageName == applicationContext.packageName) return

        // Settings are kept in a volatile cache by SettingsStore, so this read
        // is synchronous and cheap even though DataStore itself is async.
        val settings = AppGraph.settingsStore.cached
        if (!settings.accepts(packageName)) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extractText(extras)
        if (title.isBlank() && text.isBlank()) return
        val timestamp = sbn.postTime

        val deposit = DepositDetector.find(text) ?: DepositDetector.find("$title $text")
        if (deposit == null && !settings.forwardAllFromSelected) {
            Log.d(TAG, "Ignored non-deposit notification from $packageName")
            return
        }
        if (deposit != null) {
            Log.i(TAG, "Deposit detected from $packageName: ${deposit.rule} ${deposit.rawAmount}")
        }

        if (isDuplicate(sbn.key, text)) {
            Log.d(TAG, "Duplicate notification skipped: ${sbn.key}")
            return
        }

        val payload = WebhookPayload(
            packageName = packageName,
            title = title,
            text = text,
            timestamp = timestamp,
            amount = deposit?.amount,
            balance = deposit?.balance ?: DepositDetector.extractBalance(text),
            rule = deposit?.rule ?: "ALL",
        )

        serviceScope.launch {
            val store = AppGraph.settingsStore
            if (settings.webhookUrl.isBlank()) {
                Log.w(TAG, "Notification matched but no webhook URL is configured")
                store.appendLog(
                    LogEntry(
                        packageName = packageName, title = title, text = text,
                        timestamp = timestamp, httpStatus = null, attempts = 0,
                        success = false, note = payload.rule ?: "",
                    )
                )
                return@launch
            }

            val outcome = deliverWithFallback(AppGraph.webhookClient, settings, payload)
            val result = outcome.result

            Log.i(
                TAG,
                "Webhook POST -> status=${result.httpStatus} attempts=${result.attempts} " +
                    "success=${result.success} fallback=${outcome.usedFallback} error=${result.error}"
            )
            val now = System.currentTimeMillis()
            store.markListenerHeartbeat(now)
            var queued = false
            if (result.success) {
                store.markForwardOk(now)
            } else {
                // The v1.3 change that matters most: a failed delivery
                // is QUEUED, not dropped. The drainer (retry worker,
                // periodic health check, next listener connect) keeps
                // trying until the server confirms; the receiver
                // de-duplicates, so retries can never double-credit.
                store.enqueueOutbox(payload, result.attempts)
                WorkScheduler.scheduleOutboxRetry(applicationContext)
                queued = true
                Log.w(TAG, "Delivery failed — queued in outbox for retry")
            }
            store.appendLog(
                LogEntry(
                    packageName = packageName,
                    title = title,
                    text = text,
                    timestamp = timestamp,
                    httpStatus = result.httpStatus,
                    attempts = result.attempts,
                    success = result.success,
                    note = listOfNotNull(
                        payload.rule,
                        if (outcome.usedFallback) "fallback" else null,
                        if (queued) "queued" else null,
                    ).joinToString(" · "),
                )
            )
        }
    }

    /**
     * Re-processes notifications still sitting in the shade. Catches
     * deposits that posted while this listener was disconnected or
     * killed — Android keeps them displayed, but the live callback
     * never fires for them again. Only fresh items (see [SweepPolicy])
     * are considered, and the regular pipeline filters by package,
     * deposit content and dedupe, so a sweep is cheap and safe.
     */
    private fun sweepActiveNotifications() {
        val actives = runCatching { activeNotifications }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        var swept = 0
        for (sbn in actives) {
            if (!SweepPolicy.isFresh(sbn.postTime, now)) continue
            swept++
            processNotification(sbn)
        }
        if (swept > 0) Log.i(TAG, "Shade sweep processed $swept notification(s)")
    }

    private fun startSweepLoop() {
        sweepJob?.cancel()
        sweepJob = serviceScope.launch {
            while (isActive) {
                delay(SWEEP_INTERVAL_MS)
                sweepActiveNotifications()
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        Log.d(TAG, "Notification removed: ${sbn.packageName}")
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    /** True when this exact notification content was already forwarded recently. */
    private fun isDuplicate(key: String, text: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(recentForwards) {
            val iterator = recentForwards.entries.iterator()
            while (iterator.hasNext()) {
                if (now - iterator.next().value > DEDUPE_WINDOW_MS) iterator.remove()
            }
            val fingerprint = "$key|${text.hashCode()}"
            if (fingerprint in recentForwards) return true
            recentForwards[fingerprint] = now
            return false
        }
    }

    private fun extractText(extras: android.os.Bundle): String {
        // Prefer the expanded/big text, then the normal text, then the ticker.
        val candidates = listOf(
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_TEXT,
            Notification.EXTRA_SUB_TEXT,
        )
        for (key in candidates) {
            val value = extras.getCharSequence(key)?.toString()
            if (!value.isNullOrBlank()) return value
        }
        return ""
    }

    companion object {
        private const val TAG = "BankNotifListener"
        private const val DEDUPE_WINDOW_MS = 5 * 60 * 1000L
        private const val SWEEP_INTERVAL_MS = 15 * 60 * 1000L
    }
}

/** Which shade notifications the sweep may forward — pure, JVM-testable. */
object SweepPolicy {

    /** Ignore shade items older than 48h — almost certainly stale. */
    const val MAX_AGE_MS = 48 * 60 * 60 * 1000L

    fun isFresh(postTime: Long, now: Long): Boolean =
        postTime > 0 && now - postTime <= MAX_AGE_MS
}
