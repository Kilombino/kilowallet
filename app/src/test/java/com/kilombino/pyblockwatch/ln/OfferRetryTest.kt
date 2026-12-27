package com.kilombino.pyblockwatch.ln

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * The delayed retry of a BOLT 12 payment (OfferRetry): sent once, with the original request's
 * fee limit, and only while the approval holds right before it is sent. A fake node: no LND.
 */
class OfferRetryTest {
    private val named = "payment failed: no_route; payment hash ab; retry with this invoice, not the offer: lni1qqsyqcyq5rqwzqfs"

    /** A fake node: fails the first request with [firstError], answers the next with a preimage. */
    private class Node(private val firstError: String) {
        val seen = mutableListOf<ByteArray>()
        suspend fun submit(req: ByteArray): String {
            seen += req
            if (seen.size == 1) throw LndError(firstError)
            return "11".repeat(32)
        }
    }

    private fun first() = "offer:fee=25".encodeToByteArray()
    private fun retry(inv: String) = "invoice:$inv:fee=25".encodeToByteArray()

    @Test fun unchangedRetriesOnceWithTheOriginalFeeLimit() = runBlocking {
        val n = Node(named)
        val checked = mutableListOf<String>()
        val pre = OfferRetry.run(first(), ::retry, approved = { true }, submit = n::submit,
            checkInvoice = { checked += it }, delayMs = 50)
        assertEquals("11".repeat(32), pre)
        assertEquals(2, n.seen.size)
        assertEquals("invoice:lni1qqsyqcyq5rqwzqfs:fee=25", n.seen[1].decodeToString())
        assertEquals(listOf("lni1qqsyqcyq5rqwzqfs"), checked)
    }

    @Test fun aSessionChangeDuringTheDelaySendsNothingMore() = runBlocking {
        val n = Node(named)
        var session = Any()
        val approvedOn = session
        val pay = async { runCatching { OfferRetry.run(first(), ::retry, approved = { session === approvedOn }, submit = n::submit, delayMs = 300) } }
        delay(100)
        // Even the same wallet again is a new session.
        session = Any()
        val r = pay.await()
        assertEquals(1, n.seen.size)
        assertEquals(OfferRetry.STALE, r.exceptionOrNull()?.message)
    }

    @Test fun aReplacedNodeReceivesNothing() = runBlocking {
        val first = Node(named)
        val second = Node(named)
        var current = first
        val approvedOn = first
        // As Lnd.payOffer: the node the payment was approved on, still the one running.
        val pay = async {
            runCatching {
                OfferRetry.run(first(), ::retry, approved = { current === approvedOn },
                    submit = { req -> approvedOn.submit(req) }, delayMs = 300)
            }
        }
        delay(100)
        current = second
        val r = pay.await()
        assertEquals(0, second.seen.size)
        assertEquals(1, first.seen.size)
        assertEquals(OfferRetry.STALE, r.exceptionOrNull()?.message)
    }

    @Test fun cancelledDuringTheDelaySendsNothingMore() = runBlocking {
        val n = Node(named)
        val pay = async { OfferRetry.run(first(), ::retry, approved = { true }, submit = n::submit, delayMs = 300) }
        delay(100)
        pay.cancel()
        delay(400)
        assertEquals(1, n.seen.size)
        assertTrue(pay.isCancelled)
    }

    @Test fun noNamedInvoiceNoRetry() = runBlocking {
        val n = Node("payment failed: no_route")
        val r = runCatching { OfferRetry.run(first(), ::retry, approved = { true }, submit = n::submit, delayMs = 10) }
        assertEquals("payment failed: no_route", r.exceptionOrNull()?.message)
        assertEquals(1, n.seen.size)
        // Another failure that names an invoice but is not no_route: no retry either.
        val m = Node("payment failed: insufficient_balance; retry with this invoice, not the offer: lni1qqqq")
        assertTrue(runCatching { OfferRetry.run(first(), ::retry, approved = { true }, submit = m::submit, delayMs = 10) }.isFailure)
        assertEquals(1, m.seen.size)
    }

    @Test fun notApprovedSendsNothingAtAll() = runBlocking {
        val n = Node(named)
        val r = runCatching { OfferRetry.run(first(), ::retry, approved = { false }, submit = n::submit, delayMs = 10) }
        assertEquals(OfferRetry.STALE, r.exceptionOrNull()?.message)
        assertEquals(0, n.seen.size)
    }

    @Test fun anInvoiceAskingForMoreIsNotRetried() = runBlocking {
        val n = Node(named)
        val r = runCatching {
            OfferRetry.run(first(), ::retry, approved = { true }, submit = n::submit,
                checkInvoice = { PayReview.retryMismatch(1_000_000, 2_000_000)?.let { throw LndError(it) } }, delayMs = 10)
        }
        assertEquals(PayReview.RETRY_MORE, r.exceptionOrNull()?.message)
        assertEquals(1, n.seen.size)
    }
}
