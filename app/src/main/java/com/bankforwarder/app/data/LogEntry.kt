package com.bankforwarder.app.data

/** One forwarded (or attempted) notification, shown in the in-app activity log. */
data class LogEntry(
    val packageName: String,
    val title: String,
    val text: String,
    /** Notification post time, epoch milliseconds. */
    val timestamp: Long,
    /** Final HTTP status, or null when the request never got a response. */
    val httpStatus: Int?,
    /** How many attempts were made (1..RetryPolicy.MAX_ATTEMPTS). */
    val attempts: Int,
    val success: Boolean,
    /** True when this entry came from the "Test webhook" button. */
    val isTest: Boolean = false,
    /** Short annotation, e.g. the detector rule ("NAP") or "fallback" / "resend". */
    val note: String = "",
) {
    companion object {
        /** The activity log keeps only the most recent entries. */
        const val MAX_ENTRIES = 50
    }
}

/**
 * Compact, dependency-free persistence format for the log: entries joined by
 * RS (U+001E), fields by US (U+001F), with `%`-escaping inside fields so any
 * notification text round-trips safely through a single DataStore string.
 *
 * Field order: package, title, text, timestamp, httpStatus, attempts, success,
 * isTest, note. Entries written by v1.0 (8 fields) still decode — note = "".
 *
 * Pure Kotlin — unit-testable on the JVM.
 */
object LogCodec {

    private const val ENTRY_SEP = '\u001E'
    private const val FIELD_SEP = '\u001F'

    fun encode(entries: List<LogEntry>): String =
        entries.joinToString(ENTRY_SEP.toString()) { entry ->
            listOf(
                escape(entry.packageName),
                escape(entry.title),
                escape(entry.text),
                entry.timestamp.toString(),
                entry.httpStatus?.toString() ?: "",
                entry.attempts.toString(),
                if (entry.success) "1" else "0",
                if (entry.isTest) "1" else "0",
                escape(entry.note),
            ).joinToString(FIELD_SEP.toString())
        }

    fun decode(raw: String?): List<LogEntry> {
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.split(ENTRY_SEP).mapNotNull { chunk ->
            val f = chunk.split(FIELD_SEP)
            if (f.size < 8) return@mapNotNull null
            LogEntry(
                packageName = unescape(f[0]),
                title = unescape(f[1]),
                text = unescape(f[2]),
                timestamp = f[3].toLongOrNull() ?: return@mapNotNull null,
                httpStatus = f[4].toIntOrNull(),
                attempts = f[5].toIntOrNull() ?: 1,
                success = f[6] == "1",
                isTest = f[7] == "1",
                note = if (f.size >= 9) unescape(f[8]) else "",
            )
        }
    }

    private fun escape(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '%' -> append("%25")
                ENTRY_SEP -> append("%1E")
                FIELD_SEP -> append("%1F")
                '\n' -> append("%0A")
                '\r' -> append("%0D")
                else -> append(ch)
            }
        }
    }

    private fun unescape(value: String): String {
        if ('%' !in value) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%' && i + 2 < value.length + 1 && i + 2 <= value.lastIndex) {
                when (value.substring(i + 1, i + 3)) {
                    "25" -> { out.append('%'); i += 3; continue }
                    "1E" -> { out.append(ENTRY_SEP); i += 3; continue }
                    "1F" -> { out.append(FIELD_SEP); i += 3; continue }
                    "0A" -> { out.append('\n'); i += 3; continue }
                    "0D" -> { out.append('\r'); i += 3; continue }
                }
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }
}
