package com.bankforwarder.app.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {

    @Test
    fun `retries IO failure 5xx and 429`() {
        assertTrue(RetryPolicy.shouldRetry(null, completedAttempt = 1))
        assertTrue(RetryPolicy.shouldRetry(500, completedAttempt = 1))
        assertTrue(RetryPolicy.shouldRetry(503, completedAttempt = 2))
        assertTrue(RetryPolicy.shouldRetry(429, completedAttempt = 1))
    }

    @Test
    fun `does not retry other 4xx`() {
        assertFalse(RetryPolicy.shouldRetry(400, completedAttempt = 1))
        assertFalse(RetryPolicy.shouldRetry(401, completedAttempt = 1))
        assertFalse(RetryPolicy.shouldRetry(404, completedAttempt = 2))
    }

    @Test
    fun `never retries past max attempts`() {
        assertFalse(RetryPolicy.shouldRetry(null, completedAttempt = RetryPolicy.MAX_ATTEMPTS))
        assertFalse(RetryPolicy.shouldRetry(500, completedAttempt = RetryPolicy.MAX_ATTEMPTS))
    }

    @Test
    fun `backoff grows 1s then 2s`() {
        assertEquals(1_000L, RetryPolicy.backoffMs(2))
        assertEquals(2_000L, RetryPolicy.backoffMs(3))
    }
}
