package com.bankforwarder.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shade sweep (v1.3.1) must pick up late/missed deposits without
 * resurrecting ancient notifications still sitting in the shade.
 */
class SweepPolicyTest {

    private val now = 1_729_670_400_000L

    @Test
    fun freshWithinWindow() {
        assertTrue(SweepPolicy.isFresh(now - 60_000L, now)) // 1 minute old
        assertTrue(SweepPolicy.isFresh(now - SweepPolicy.MAX_AGE_MS, now)) // exactly at the edge
    }

    @Test
    fun staleBeyondWindow() {
        assertFalse(SweepPolicy.isFresh(now - SweepPolicy.MAX_AGE_MS - 1L, now))
        assertFalse(SweepPolicy.isFresh(now - 30L * 24 * 3600 * 1000, now)) // a month old
    }

    @Test
    fun invalidPostTimeRejected() {
        assertFalse(SweepPolicy.isFresh(0L, now))
        assertFalse(SweepPolicy.isFresh(-5L, now))
    }
}
