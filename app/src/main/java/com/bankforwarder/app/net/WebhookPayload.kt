package com.bankforwarder.app.net

/**
 * The JSON body POSTed to the webhook:
 *
 * ```json
 * {"package":"com.mbmobile","title":"...","text":"...","timestamp":1729670400000,
 *  "amount":500000,"balance":1500000,"rule":"NAP"}
 * ```
 *
 * The first four fields are the original contract. `amount`, `balance` and
 * `rule` are added when the detector could extract them (v1.1+); receivers
 * that don't know them can simply ignore them.
 *
 * Serialised by hand so the app needs no JSON library dependency.
 * Pure Kotlin — unit-testable on the JVM.
 */
data class WebhookPayload(
    val packageName: String,
    val title: String,
    val text: String,
    /** Notification post time, epoch milliseconds (StatusBarNotification.postTime). */
    val timestamp: Long,
    /** Deposit amount in VND, when detected. */
    val amount: Long? = null,
    /** Balance after the transaction, when the notification states one. */
    val balance: Long? = null,
    /** Detector rule that matched (NAP, SO_DU_TANG, PLUS_VND, TIEN_VAO, ALL). */
    val rule: String? = null,
) {
    fun toJson(): String = buildString {
        append("{\"package\":\"")
        append(JsonEscaper.escape(packageName))
        append("\",\"title\":\"")
        append(JsonEscaper.escape(title))
        append("\",\"text\":\"")
        append(JsonEscaper.escape(text))
        append("\",\"timestamp\":")
        append(timestamp)
        if (amount != null) {
            append(",\"amount\":")
            append(amount)
        }
        if (balance != null) {
            append(",\"balance\":")
            append(balance)
        }
        if (rule != null) {
            append(",\"rule\":\"")
            append(JsonEscaper.escape(rule))
            append('"')
        }
        append('}')
    }
}

object JsonEscaper {
    fun escape(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '' -> append("\\f")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}
