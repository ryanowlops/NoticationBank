package com.bankforwarder.app.net

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HMAC-SHA256 signing for webhook deliveries. When the user configures a
 * secret, every POST carries the header:
 *
 *   X-Bank-Forwarder-Signature: sha256=<hex hmac of the raw JSON body>
 *
 * so the receiver can verify the request really came from this app.
 * Pure Kotlin (javax.crypto only) — unit-testable on the JVM.
 */
object HmacSigner {
    fun sha256Hex(secret: String, body: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(body.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun headerValue(secret: String, body: String): String = "sha256=" + sha256Hex(secret, body)
}
