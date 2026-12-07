package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.data.BalanceWatch.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.7.6: what the notifications say about a send and its change, keyed by txid. A transaction that spends our
 * coins is told once, as a send (or a move between our own addresses); its change is never "received", even
 * when a later look finds the change address. A payment from someone else is received, wherever it lands.
 */
class BalanceWatchTest {
    private fun tx(id: String, amount: Long?, pending: Boolean = true, conf: Int = if (pending) 0 else 1, fee: Long? = null) =
        TxConf(id, conf, pending, amount = amount, fee = fee)
    private val start = BalanceWatch.State(100_000, 0, emptyMap(), emptySet(), emptySet())

    @Test fun externalSendWithChangeIsOneSend() {
        // 100 000 in; send 30 000 to someone, fee 500, change 69 500 back: net −30 500.
        val send = tx("s", -30_500, fee = 500)
        val (ev, st) = BalanceWatch.decide(start, 0, 69_500, listOf(send))
        assertEquals(listOf<Event>(Event.MempoolOut(30_500, "s")), ev)
        // Confirmed: told as a send again in the same notification, never a receive.
        val (ev2, _) = BalanceWatch.decide(st, 69_500, 0, listOf(send.copy(pending = false, confirmations = 1)))
        assertEquals(listOf<Event>(Event.FirstConfOut(30_500, "s")), ev2)
    }

    /** The quick look saw the spend before the change address: the change, found by the next look, is not "received". */
    @Test fun changeFoundOneLookLater() {
        val early = tx("s", -100_000)                          // change address not known yet: the whole input looks gone
        val (ev1, st1) = BalanceWatch.decide(start, 0, 0, listOf(early))
        assertEquals(listOf<Event>(Event.MempoolOut(100_000, "s")), ev1)
        val later = tx("s", -30_500, fee = 500)                // the change found: +69 500 on the balance
        val (ev2, st2) = BalanceWatch.decide(st1, 0, 69_500, listOf(later))
        assertTrue("$ev2", ev2.isEmpty())
        // Its confirmation tells the right net.
        val (ev3, _) = BalanceWatch.decide(st2, 69_500, 0, listOf(later.copy(pending = false, confirmations = 1)))
        assertEquals(listOf<Event>(Event.FirstConfOut(30_500, "s")), ev3)
    }

    /** The same, with the send already confirmed when first seen (between two background looks). */
    @Test fun changeFoundLaterAfterAConfirmedSend() {
        val (ev1, st1) = BalanceWatch.decide(start, 0, 0, listOf(tx("s", -100_000, pending = false)))
        assertEquals(listOf<Event>(Event.SentConfirmed(100_000)), ev1)
        val (ev2, _) = BalanceWatch.decide(st1, 69_500, 0, listOf(tx("s", -30_500, pending = false, fee = 500)))
        assertTrue("$ev2", ev2.isEmpty())
    }

    /** Every output ours: told as one move between our addresses (the fee), never as a receive. */
    @Test fun selfTransfer() {
        val move = tx("m", -400, fee = 400)
        val (ev, st) = BalanceWatch.decide(start, 0, 99_600, listOf(move))
        assertEquals(listOf<Event>(Event.MovedOwn(400, "m", false)), ev)
        val (ev2, _) = BalanceWatch.decide(st, 99_600, 0, listOf(move.copy(pending = false, confirmations = 1)))
        assertEquals(listOf<Event>(Event.MovedOwn(400, "m", true)), ev2)
        // Found only later (its outputs looked like a receive before the input was known): still not a receive.
        val (ev3, _) = BalanceWatch.decide(start, 99_600, 0, listOf(tx("m", -400, pending = false, fee = 400)))
        assertEquals(listOf<Event>(Event.MovedOwn(400, "m", true)), ev3)
    }

    /** Someone else's transaction paying one of our change addresses: a payment, told as received. */
    @Test fun incomingPaymentToAChangeAddress() {
        val pay = tx("p", 12_000)
        val (ev, st) = BalanceWatch.decide(start, 0, 12_000, listOf(pay))
        assertEquals(listOf<Event>(Event.MempoolIn(12_000, "p")), ev)
        val (ev2, _) = BalanceWatch.decide(st, 112_000, 0, listOf(pay.copy(pending = false, confirmations = 1)))
        assertEquals(listOf<Event>(Event.FirstConfIn(12_000, "p")), ev2)
        // Already confirmed when first seen: received, confirmed.
        val (ev3, _) = BalanceWatch.decide(start, 112_000, 0, listOf(tx("p", 12_000, pending = false)))
        assertEquals(listOf<Event>(Event.ReceivedConfirmed(12_000)), ev3)
    }

    /** A coinjoin round of ours: its own notices tell it; nothing here, now or when its output shows later. */
    @Test fun coinjoinsStayQuiet() {
        val cj = setOf("c")
        val (ev1, st1) = BalanceWatch.decide(start, 0, 99_000, listOf(tx("c", -1_000, fee = null)), cj)
        assertTrue("$ev1", ev1.isEmpty())
        val (ev2, st2) = BalanceWatch.decide(st1, 0, 99_300, listOf(tx("c", -700)), cj)
        assertTrue("$ev2", ev2.isEmpty())
        val (ev3, _) = BalanceWatch.decide(st2, 99_300, 0, listOf(tx("c", -700, pending = false)), cj)
        assertTrue("$ev3", ev3.isEmpty())
    }

    @Test fun firstLookOnlyFindsTheFunds() {
        val (ev, st) = BalanceWatch.decide(null, 5_000, 0, listOf(tx("a", 5_000, pending = false)))
        assertEquals(listOf<Event>(Event.Found(5_000, 0)), ev)
        assertEquals(setOf("a"), st.known)
    }

    /** Updated from 1.7.5 (no txids kept yet): a payment between two looks is still told, as before. */
    @Test fun afterTheUpdateWithoutKnownTxids() {
        val old = start.copy(known = null)
        val (ev, st) = BalanceWatch.decide(old, 112_000, 0, listOf(tx("p", 12_000, pending = false)))
        assertEquals(listOf<Event>(Event.ReceivedConfirmed(12_000)), ev)
        assertEquals(setOf("p"), st.known)
    }
}
