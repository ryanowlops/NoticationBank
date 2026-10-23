package com.bankforwarder.app.net

import org.junit.Assert.assertEquals
import org.junit.Test

class WebhookPayloadV2Test {

    @Test
    fun `includes amount balance and rule when present`() {
        val payload = WebhookPayload(
            packageName = "com.mbmobile",
            title = "MBBank",
            text = "NAP 500000 VND",
            timestamp = 7L,
            amount = 500_000L,
            balance = 1_500_000L,
            rule = "NAP",
        )
        assertEquals(
            """{"package":"com.mbmobile","title":"MBBank","text":"NAP 500000 VND","timestamp":7,"amount":500000,"balance":1500000,"rule":"NAP"}""",
            payload.toJson(),
        )
    }

    @Test
    fun `omits enrichment fields when absent`() {
        val payload = WebhookPayload("com.VCB", "VCB", "hello", 1L)
        assertEquals(
            """{"package":"com.VCB","title":"VCB","text":"hello","timestamp":1}""",
            payload.toJson(),
        )
    }
}
