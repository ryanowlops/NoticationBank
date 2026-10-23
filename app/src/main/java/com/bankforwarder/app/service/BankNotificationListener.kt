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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 */
class BankNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** key+text-hash -> forward time (ms). In-memory only; cleared on rebind. */
    private val recentForwards = LinkedHashMap<String, Long>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "Notification listener disconnected — requesting rebind")
        // Android can silently drop listener bindings; ask the system to rebind.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            requestRebind(ComponentName(this, BankNotificationListener::class.java))
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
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

            var result = AppGraph.webhookClient.postWithRetry(
                settings.webhookUrl, payload, settings.webhookSecret,
            )
            var usedFallback = false
            if (!result.success && settings.fallbackWebhookUrl.isNotBlank()) {
                Log.w(TAG, "Primary webhook failed — trying fallback URL")
                val fallbackResult = AppGraph.webhookClient.postWithRetry(
                    settings.fallbackWebhookUrl, payload, settings.webhookSecret,
                )
                result = fallbackResult.copy(attempts = result.attempts + fallbackResult.attempts)
                usedFallback = true
            }

            Log.i(
                TAG,
                "Webhook POST -> status=${result.httpStatus} attempts=${result.attempts} " +
                    "success=${result.success} fallback=$usedFallback error=${result.error}"
            )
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
                        if (usedFallback) "fallback" else null,
                    ).joinToString(" · "),
                )
            )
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
    }
}
