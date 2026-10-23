package com.bankforwarder.app.net

import org.junit.Assert.assertEquals
import org.junit.Test

class WebhookPayloadTest {

    @Test
    fun `serialises to the exact spec shape`() {
        val payload = WebhookPayload(
            packageName = "com.mbmobile",
            title = "MBBank",
            text = "NAP 500000 VND",
            timestamp = 1_729_670_400_000L,
        )
        assertEquals(
            """{"package":"com.mbmobile","title":"MBBank","text":"NAP 500000 VND","timestamp":1729670400000}""",
            payload.toJson(),
        )
    }

    @Test
    fun `escapes quotes backslashes and newlines`() {
        val payload = WebhookPayload(
            packageName = "com.VCB",
            title = "VCB \"Digibank\"",
            text = "NAP 1000\nDong \\ hai",
            timestamp = 0L,
        )
        assertEquals(
            """{"package":"com.VCB","title":"VCB \"Digibank\"","text":"NAP 1000\nDong \\ hai","timestamp":0}""",
            payload.toJson(),
        )
    }

    @Test
    fun `keeps Vietnamese text unescaped`() {
        val payload = WebhookPayload("com.mbmobile", "MBBank", "NAP 500.000 đồng", 1L)
        assertEquals(
            """{"package":"com.mbmobile","title":"MBBank","text":"NAP 500.000 đồng","timestamp":1}""",
            payload.toJson(),
        )
    }
}
