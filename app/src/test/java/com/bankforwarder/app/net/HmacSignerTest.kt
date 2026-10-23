package com.bankforwarder.app.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HmacSignerTest {

    @Test
    fun `matches RFC 4231 test case 2`() {
        // Key "Jefe", data "what do ya want for nothing?"
        val hex = HmacSigner.sha256Hex("Jefe", "what do ya want for nothing?")
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            hex,
        )
    }

    @Test
    fun `header value carries sha256 prefix`() {
        assertTrue(HmacSigner.headerValue("s", "body").startsWith("sha256="))
    }
}
