package com.bankforwarder.app.net

/**
 * The exact JSON body POSTed to the webhook:
 *
 * ```json
 * {"package": "com.mbmobile", "title": "...", "text": "...", "timestamp": 1729670400000}
 * ```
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
