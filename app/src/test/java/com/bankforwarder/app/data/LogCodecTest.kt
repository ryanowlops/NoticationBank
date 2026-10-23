package com.bankforwarder.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogCodecTest {

    @Test
    fun `round trips entries with hostile text`() {
        val entries = listOf(
            LogEntry(
                packageName = "com.mbmobile",
                title = "MBBank 100% \"chac chan\"",
                text = "NAP 500.000 VND\nDong hai %1E %25 \u001E \u001F ký tự Việt",
                timestamp = 1_729_670_400_000L,
                httpStatus = 200,
                attempts = 2,
                success = true,
                isTest = false,
            ),
            LogEntry(
                packageName = "com.VCB",
                title = "",
                text = "NAP 1000",
                timestamp = 5L,
                httpStatus = null,
                attempts = 3,
                success = false,
                isTest = true,
            ),
        )
        val decoded = LogCodec.decode(LogCodec.encode(entries))
        assertEquals(entries, decoded)
    }

    @Test
    fun `empty and garbage input decode to empty or skip`() {
        assertTrue(LogCodec.decode(null).isEmpty())
        assertTrue(LogCodec.decode("").isEmpty())
        assertTrue(LogCodec.decode("not-a-valid-entry").isEmpty())
    }
}
