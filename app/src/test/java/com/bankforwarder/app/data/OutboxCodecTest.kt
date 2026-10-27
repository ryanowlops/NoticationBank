package com.bankforwarder.app.data

import com.bankforwarder.app.net.WebhookPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The outbox is the v1.3 safety net: a failed delivery must survive
 * process death EXACTLY — a corrupted queue entry would mean a lost
 * (or worse, mangled) payment event. These tests pin the codec's
 * round-trip and the queue's ordering/dedupe semantics.
 */
class OutboxCodecTest {

    private fun payload(
        text: String = "NAP 5337611583 NB3Y4V +9,000 VND",
        amount: Long? = 9_000L,
        balance: Long? = null,
        rule: String? = "NAP",
        timestamp: Long = 1_729_670_400_000L,
    ) = WebhookPayload(
        packageName = "com.VCB",
        title = "Vietcombank",
        text = text,
        timestamp = timestamp,
        amount = amount,
        balance = balance,
        rule = rule,
    )

    @Test
    fun roundTripPreservesEverything() {
        val items = listOf(
            OutboxItem(payload(), enqueuedAt = 111L, attempts = 3),
            OutboxItem(
                payload(text = "plain", amount = null, balance = 1_500_000L, rule = null),
                enqueuedAt = 222L, attempts = 0,
            ),
        )
        val decoded = OutboxCodec.decode(OutboxCodec.encode(items))
        assertEquals(items, decoded)
    }

    @Test
    fun roundTripSurvivesSeparatorAndPercentText() {
        // Notification text can contain the codec's own separators and
        // escape introducer — they must come back byte-identical.
        val nasty = "100% \u001Edone\u001F\nnext%25line"
        val items = listOf(OutboxItem(payload(text = nasty), enqueuedAt = 1L))
        val decoded = OutboxCodec.decode(OutboxCodec.encode(items))
        assertEquals(nasty, decoded.single().payload.text)
    }

    @Test
    fun decodeSkipsGarbage() {
        assertTrue(OutboxCodec.decode(null).isEmpty())
        assertTrue(OutboxCodec.decode("").isEmpty())
        assertTrue(OutboxCodec.decode("not-a-real-entry").isEmpty())
    }

    @Test
    fun upsertReplacesSameEventAndOrdersOldestFirst() {
        val older = OutboxItem(payload(), enqueuedAt = 100L, attempts = 3)
        val other = OutboxItem(
            payload(text = "different event", timestamp = 999L), enqueuedAt = 50L,
        )
        var queue = OutboxQueue.upsert(emptyList(), older)
        queue = OutboxQueue.upsert(queue, other)
        assertEquals(listOf(other, older), queue) // oldest first

        // Same event re-queued (e.g. it failed again after a partial
        // drain): one entry, fresher attempt count, original position.
        val refreshed = older.copy(attempts = 6)
        queue = OutboxQueue.upsert(queue, refreshed)
        assertEquals(2, queue.size)
        assertEquals(6, queue.first { it.identity == older.identity }.attempts)
    }

    @Test
    fun upsertCapsQueueDroppingOldest() {
        var queue = emptyList<OutboxItem>()
        for (i in 0..<(OutboxItem.MAX_ITEMS + 5)) {
            queue = OutboxQueue.upsert(
                queue,
                OutboxItem(payload(timestamp = i.toLong()), enqueuedAt = i.toLong()),
            )
        }
        assertEquals(OutboxItem.MAX_ITEMS, queue.size)
        // The 5 oldest were dropped; the newest survived.
        assertEquals((OutboxItem.MAX_ITEMS + 4).toLong(), queue.last().payload.timestamp)
    }

    @Test
    fun removeAndBumpAttempts() {
        val a = OutboxItem(payload(), enqueuedAt = 1L, attempts = 1)
        val b = OutboxItem(payload(text = "b", timestamp = 2L), enqueuedAt = 2L)
        var queue = listOf(a, b)
        queue = OutboxQueue.bumpAttempts(queue, a, 3)
        assertEquals(4, queue.first { it.identity == a.identity }.attempts)
        queue = OutboxQueue.remove(queue, a)
        assertEquals(listOf(b), queue)
        assertNull(queue.firstOrNull { it.identity == a.identity })
    }
}
