package com.bankforwarder.app.net

/**
 * Retry rules for webhook delivery: at most [MAX_ATTEMPTS] attempts,
 * retrying only when another attempt can plausibly succeed —
 * a network/IO failure (no HTTP status), HTTP 429, or any 5xx.
 * Other 4xx responses are final (the request itself is wrong).
 *
 * Pure Kotlin — unit-testable on the JVM.
 */
object RetryPolicy {
    const val MAX_ATTEMPTS = 3

    /**
     * @param httpStatus status of the attempt that just finished, null on IO failure.
     * @param completedAttempt 1-based number of the attempt that just finished.
     */
    fun shouldRetry(httpStatus: Int?, completedAttempt: Int): Boolean {
        if (completedAttempt >= MAX_ATTEMPTS) return false
        return httpStatus == null || httpStatus == 429 || httpStatus >= 500
    }

    /** Delay to wait before attempt number [nextAttempt] (2 -> 1s, 3 -> 2s). */
    fun backoffMs(nextAttempt: Int): Long = when (nextAttempt) {
        2 -> 1_000L
        3 -> 2_000L
        else -> 0L
    }
}
