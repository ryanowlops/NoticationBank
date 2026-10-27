package com.bankforwarder.app.service

import android.util.Log
import com.bankforwarder.app.AppGraph
import com.bankforwarder.app.data.LogEntry
import com.bankforwarder.app.net.deliverWithFallback
import kotlinx.coroutines.sync.Mutex

/**
 * Retries every queued outbox delivery, oldest first, until the server
 * confirms. Called from the listener (on connect), the retry worker,
 * the periodic health worker and the in-app "Retry now" button.
 *
 * A drain is single-flight (a concurrent call returns immediately)
 * and processes at most [MAX_ITEMS_PER_DRAIN] items, oldest first. An
 * item that fails with "no response at all" (network/server down)
 * stops the drain — the rest would fail the same way. An item the
 * server actively rejects (4xx/5xx) is bumped and skipped so one
 * poison event cannot starve the queue behind it; it stays queued
 * (e.g. a wrong signing secret is fixable in settings, after which
 * the next drain delivers it).
 */
object OutboxDrainer {

    private const val TAG = "OutboxDrainer"
    private val mutex = Mutex()

    suspend fun drain() {
        if (!mutex.tryLock()) return
        try {
            val store = AppGraph.settingsStore
            val settings = store.current()
            if (settings.webhookUrl.isBlank()) return
            val items = store.currentOutbox()
            if (items.isEmpty()) return
            Log.i(TAG, "Draining outbox: ${items.size} item(s)")
            for (item in items.take(MAX_ITEMS_PER_DRAIN)) {
                val outcome = deliverWithFallback(AppGraph.webhookClient, settings, item.payload)
                val result = outcome.result
                if (result.success) {
                    store.removeOutbox(item)
                    store.markForwardOk(System.currentTimeMillis())
                    store.appendLog(
                        LogEntry(
                            packageName = item.payload.packageName,
                            title = item.payload.title,
                            text = item.payload.text,
                            timestamp = item.payload.timestamp,
                            httpStatus = result.httpStatus,
                            attempts = result.attempts,
                            success = true,
                            note = listOfNotNull(
                                item.payload.rule,
                                "outbox-retry",
                                if (outcome.usedFallback) "fallback" else null,
                            ).joinToString(" · "),
                        )
                    )
                    Log.i(TAG, "Outbox item delivered: ${item.identity}")
                } else {
                    store.bumpOutboxAttempts(item, result.attempts)
                    Log.w(
                        TAG,
                        "Outbox item still failing: ${item.identity} " +
                            "status=${result.httpStatus} error=${result.error}",
                    )
                    // No response at all = connectivity is gone; the
                    // remaining items would only burn their timeouts.
                    if (result.httpStatus == null) break
                }
            }
        } finally {
            mutex.unlock()
        }
    }

    private const val MAX_ITEMS_PER_DRAIN = 10
}
