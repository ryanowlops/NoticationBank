package com.bankforwarder.app.net

import com.bankforwarder.app.data.SettingsSnapshot

/** Outcome of one full delivery attempt (primary, then fallback). */
data class DeliveryOutcome(
    val result: WebhookClient.Result,
    /** True when the fallback URL produced the final result. */
    val usedFallback: Boolean,
)

/**
 * Delivers [payload] to the primary webhook URL, falling back to the
 * fallback URL when the primary fails — the delivery semantics the
 * listener, the outbox drainer and the log "resend" action all share
 * (extracted in v1.3 so the three paths cannot drift apart).
 */
suspend fun deliverWithFallback(
    client: WebhookClient,
    settings: SettingsSnapshot,
    payload: WebhookPayload,
): DeliveryOutcome {
    var result = client.postWithRetry(settings.webhookUrl, payload, settings.webhookSecret)
    var usedFallback = false
    if (!result.success && settings.fallbackWebhookUrl.isNotBlank()) {
        val fallbackResult = client.postWithRetry(
            settings.fallbackWebhookUrl, payload, settings.webhookSecret,
        )
        result = fallbackResult.copy(attempts = result.attempts + fallbackResult.attempts)
        usedFallback = true
    }
    return DeliveryOutcome(result, usedFallback)
}
