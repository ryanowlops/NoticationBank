package com.bankforwarder.app.data

import com.bankforwarder.app.net.WebhookPayload

/**
 * One webhook delivery that FAILED and is waiting to be retried.
 *
 * Why this exists (v1.3): before the outbox, a deposit notification was
 * attempted 3 times over ~3 seconds and then dropped forever. A sleeping
 * webhook server (cold start), a dead network window, or a reboot lost
 * the payment event silently — it only survived as a failed row in the
 * activity log that nobody looked at. Now every failed delivery lands
 * here, persisted in DataStore, and the OutboxDrainer retries it
 * until the server confirms. Retrying is
 * safe: the receiver de-duplicates on (package, timestamp, amount,
 * text), so a re-sent event is never credited twice.
 */
data class OutboxItem(
    val payload: WebhookPayload,
    /** When the item was first queued, epoch milliseconds. */
    val enqueuedAt: Long,
    /** Total delivery attempts so far (immediate tries + retries). */
    val attempts: Int = 0,
) {
    /**
     * Stable identity of the underlying notification event. Two items
     * with the same identity are the same event, never two deliveries.
     */
    val identity: String
        get() = "${payload.packageName}|${payload.timestamp}|${payload.text.hashCode()}"

    companion object {
        /** Safety cap so a permanently dead server cannot grow the queue forever. */
        const val MAX_ITEMS = 100
    }
}

/** Pure list operations on the outbox queue — unit-testable on the JVM. */
object OutboxQueue {

    /**
     * Adds [item], replacing any existing entry for the same event
     * (the newer copy carries the fresher attempt count). Result is
     * ordered oldest-first and capped at [OutboxItem.MAX_ITEMS],
     * dropping the oldest beyond the cap.
     */
    fun upsert(items: List<OutboxItem>, item: OutboxItem): List<OutboxItem> {
        val without = items.filterNot { it.identity == item.identity }
        return (without + item)
            .sortedBy { it.enqueuedAt }
            .takeLast(OutboxItem.MAX_ITEMS)
    }

    /** Removes the entry for [item]'s event, if present. */
    fun remove(items: List<OutboxItem>, item: OutboxItem): List<OutboxItem> =
        items.filterNot { it.identity == item.identity }

    /** Adds [extra] to the attempt counter of [item]'s entry. */
    fun bumpAttempts(items: List<OutboxItem>, item: OutboxItem, extra: Int): List<OutboxItem> =
        items.map {
            if (it.identity == item.identity) it.copy(attempts = it.attempts + extra) else it
        }
}

/**
 * Persistence format for the outbox: the same RS/US + `%`-escaping
 * scheme as [LogCodec], so notification text round-trips safely
 * through a single DataStore string without a JSON library.
 *
 * Field order: package, title, text, timestamp, amount, balance, rule,
 * enqueuedAt, attempts. Empty string encodes a null Long/String.
 *
 * Pure Kotlin — unit-testable on the JVM.
 */
object OutboxCodec {

    private const val ENTRY_SEP = '\u001E'
    private const val FIELD_SEP = '\u001F'

    fun encode(items: List<OutboxItem>): String =
        items.joinToString(ENTRY_SEP.toString()) { item ->
            val p = item.payload
            listOf(
                escape(p.packageName),
                escape(p.title),
                escape(p.text),
                p.timestamp.toString(),
                p.amount?.toString() ?: "",
                p.balance?.toString() ?: "",
                escape(p.rule ?: ""),
                item.enqueuedAt.toString(),
                item.attempts.toString(),
            ).joinToString(FIELD_SEP.toString())
        }

    fun decode(raw: String?): List<OutboxItem> {
        if (raw.isNullOrEmpty()) return emptyList()
        return raw.split(ENTRY_SEP).mapNotNull { chunk ->
            val f = chunk.split(FIELD_SEP)
            if (f.size < 9) return@mapNotNull null
            OutboxItem(
                payload = WebhookPayload(
                    packageName = unescape(f[0]),
                    title = unescape(f[1]),
                    text = unescape(f[2]),
                    timestamp = f[3].toLongOrNull() ?: return@mapNotNull null,
                    amount = f[4].toLongOrNull(),
                    balance = f[5].toLongOrNull(),
                    rule = unescape(f[6]).ifBlank { null },
                ),
                enqueuedAt = f[7].toLongOrNull() ?: return@mapNotNull null,
                attempts = f[8].toIntOrNull() ?: 0,
            )
        }
    }

    // Same %-escaping table as LogCodec (kept in sync by convention —
    // the two codecs persist different shapes, the escaping is shared
    // knowledge, not shared code, at this app size).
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
            if (ch == '%' && i + 2 <= value.lastIndex) {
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
