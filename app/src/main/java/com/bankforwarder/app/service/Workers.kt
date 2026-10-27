package com.bankforwarder.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.bankforwarder.app.AppGraph
import com.bankforwarder.app.MainActivity
import com.bankforwarder.app.data.HealthAlertKind
import com.bankforwarder.app.ui.isNotificationListenerEnabled
import java.util.concurrent.TimeUnit

/**
 * Background scheduling for v1.3's reliability layer.
 *
 * Two jobs, both WorkManager-managed so they survive reboots and
 * process death without a boot receiver:
 *  - a PERIODIC health check (every 15 min, the platform minimum)
 *    that drains the outbox and verifies the app can still see bank
 *    notifications at all;
 *  - a ONE-TIME outbox retry, scheduled the moment a delivery fails,
 *    which re-chains itself while the queue stays non-empty.
 */
object WorkScheduler {

    private const val HEALTH_WORK = "health-check"
    private const val RETRY_WORK = "outbox-retry"

    private val networkConstraint: Constraints
        get() = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

    /** Enqueues the periodic health check (idempotent — KEEP policy). */
    fun scheduleAll(context: Context) {
        val request = PeriodicWorkRequestBuilder<HealthCheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(networkConstraint)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(HEALTH_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * Schedules a one-time outbox retry. The first retry comes quickly
     * (1 min — covers a sleeping server's cold start and short network
     * blips); chained retries space out to 15 min.
     */
    fun scheduleOutboxRetry(context: Context, chain: Int = 0) {
        val request = OneTimeWorkRequestBuilder<OutboxRetryWorker>()
            .setInitialDelay(if (chain == 0) 1 else 15, TimeUnit.MINUTES)
            .setConstraints(networkConstraint)
            .setInputData(workDataOf(OutboxRetryWorker.KEY_CHAIN to chain))
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(RETRY_WORK, ExistingWorkPolicy.REPLACE, request)
    }
}

/** Drains the outbox once; re-chains itself while items remain. */
class OutboxRetryWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        OutboxDrainer.drain()
        val remaining = AppGraph.settingsStore.currentOutbox().size
        val chain = inputData.getInt(KEY_CHAIN, 0)
        if (remaining > 0 && chain < MAX_CHAIN) {
            WorkScheduler.scheduleOutboxRetry(applicationContext, chain + 1)
        }
        return Result.success()
    }

    companion object {
        const val KEY_CHAIN = "chain"

        /** 96 chained retries × ~15 min ≈ a full day of trying. */
        const val MAX_CHAIN = 96
    }
}

/**
 * The watchdog. Drains the outbox, then checks the two ways this app
 * used to fail SILENTLY and warns the user with a local notification:
 *  - notification access got revoked (by an OS update, an OEM
 *    "cleaner", or an accidental toggle) — no deposit can be seen;
 *  - deliveries have been stuck in the outbox for over 2 hours.
 * Alerts are throttled to one per kind per 6 hours.
 */
class HealthCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        OutboxDrainer.drain()
        val context = applicationContext
        val store = AppGraph.settingsStore
        val now = System.currentTimeMillis()

        if (!isNotificationListenerEnabled(context)) {
            maybeAlert(
                context, HealthAlertKind.ACCESS,
                "⚠️ Bank Forwarder lost notification access",
                "Deposits can't be detected until access is re-granted. Tap to open the app.",
            )
        }

        val outbox = store.currentOutbox()
        val oldest = outbox.minByOrNull { it.enqueuedAt }
        if (oldest != null && now - oldest.enqueuedAt > STUCK_THRESHOLD_MS) {
            maybeAlert(
                context, HealthAlertKind.STUCK,
                "⚠️ Deposit deliveries are stuck",
                "${outbox.size} deposit(s) undelivered for over 2 hours — " +
                    "check the webhook server and network. Tap to open the app.",
            )
        }
        return Result.success()
    }

    private suspend fun maybeAlert(context: Context, kind: String, title: String, text: String) {
        val store = AppGraph.settingsStore
        val now = System.currentTimeMillis()
        val last = store.healthAlertAt(kind)
        if (last != null && now - last < ALERT_THROTTLE_MS) return
        if (AlertNotifier.notify(context, kind, title, text)) {
            store.markHealthAlert(kind, now)
        }
    }

    companion object {
        private const val STUCK_THRESHOLD_MS = 2 * 60 * 60 * 1000L
        private const val ALERT_THROTTLE_MS = 6 * 60 * 60 * 1000L
    }
}

/** Posts the watchdog's local warnings (channel created lazily). */
object AlertNotifier {

    private const val CHANNEL_ID = "health_alerts"

    /**
     * @return true when the notification was posted; false when the
     * user has not granted notification permission (Android 13+), in
     * which case the caller must not throttle-stamp the alert — it
     * should fire as soon as permission exists.
     */
    fun notify(context: Context, kind: String, title: String, text: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Health alerts",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = "Warnings when deposit forwarding is broken" }
        )
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context, kind.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        return try {
            manager.notify(kind.hashCode(), notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }
}
