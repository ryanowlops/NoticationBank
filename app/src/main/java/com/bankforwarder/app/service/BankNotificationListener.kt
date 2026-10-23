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
 * Listens for bank notifications and forwards deposit alerts to the webhook.
 *
 * Flow for every posted notification:
 *  1. Package filter — selected banks (or every app when "listen to all" is on).
 *  2. Extract title / text / postTime from the notification extras.
 *  3. Deposit check — [DepositDetector] (`NAP\s*(\d+)`, case-insensitive).
 *  4. Async POST via [com.bankforwarder.app.net.WebhookClient] (max 3 attempts),
 *     then the outcome is written to the in-app activity log.
 */
class BankNotificationListener : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

        // Deposit pattern is checked against the body text; if the bank puts
        // everything in the title, fall back to checking title + text.
        val deposit = DepositDetector.find(text) ?: DepositDetector.find("$title $text")
        if (deposit == null) {
            Log.d(TAG, "Ignored non-deposit notification from $packageName")
            return
        }
        Log.i(TAG, "Deposit detected from $packageName: NAP ${deposit.rawAmount}")

        val payload = WebhookPayload(
            packageName = packageName,
            title = title,
            text = text,
            timestamp = timestamp,
        )

        serviceScope.launch {
            val store = AppGraph.settingsStore
            val url = settings.webhookUrl
            if (url.isBlank()) {
                Log.w(TAG, "Deposit matched but no webhook URL is configured")
                store.appendLog(
                    LogEntry(
                        packageName = packageName,
                        title = title,
                        text = text,
                        timestamp = timestamp,
                        httpStatus = null,
                        attempts = 0,
                        success = false,
                    )
                )
                return@launch
            }

            val result = AppGraph.webhookClient.postWithRetry(url, payload)
            Log.i(
                TAG,
                "Webhook POST -> status=${result.httpStatus} attempts=${result.attempts} " +
                    "success=${result.success} error=${result.error}"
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
    }
}
