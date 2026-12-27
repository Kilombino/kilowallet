package com.kilombino.pyblockwatch.ln

import org.junit.Assert.assertEquals
import org.junit.Test

class LiquidityTest {
    private fun ch(local: Long, remote: Long, lr: Long = 0, rr: Long = 0, initiator: Boolean = false, feePerKw: Long = 0,
                   sendCap: Long = 0, recvCap: Long = 0, out: Long = 0, inc: Long = 0, active: Boolean = true) =
        Lnd.Channel(active, "peer", "tx:0", local + remote + 1000, local, remote, "alias",
            localReserve = lr, remoteReserve = rr, initiator = initiator, feePerKw = feePerKw,
            sendCapMsat = sendCap, receiveCapMsat = recvCap, outgoingInFlight = out, incomingInFlight = inc)

    /** The case reported: an LSP channel of 749 424 sats with a 7 494 reserve showed 446 869 "can receive". */
    @Test fun canReceiveLeavesTheirReserve() {
        val c = ch(local = 295_000, remote = 446_869, lr = 7_494, rr = 7_494)
        assertEquals(439_375, c.receivable)
        assertEquals(295_000 - 7_494L, c.sendable)
    }

    @Test fun theOpenerPaysTheExtraHtlc() {
        // They opened: their side pays one more HTLC output, 172 weight at 2 500 sat/kw = 430 sats.
        val c = ch(local = 100_000, remote = 500_000, lr = 5_000, rr = 5_000, initiator = false, feePerKw = 2_500)
        assertEquals(500_000 - 5_000 - 430L, c.receivable)
        assertEquals(100_000 - 5_000L, c.sendable)
        val mine = ch(local = 100_000, remote = 500_000, lr = 5_000, rr = 5_000, initiator = true, feePerKw = 2_500)
        assertEquals(100_000 - 5_000 - 430L, mine.sendable)
        assertEquals(500_000 - 5_000L, mine.receivable)
    }

    @Test fun inFlightCapsLimitOnePayment() {
        val c = ch(local = 900_000, remote = 900_000, lr = 10_000, rr = 10_000, sendCap = 300_000_000, recvCap = 200_000_000, out = 50_000, inc = 20_000)
        assertEquals(250_000, c.sendable)
        assertEquals(180_000, c.receivable)
    }

    @Test fun offlineAndBelowReserveAreZero() {
        assertEquals(0, ch(local = 10_000, remote = 10_000, active = false).receivable)
        assertEquals(0, ch(local = 3_000, remote = 3_000, lr = 5_000, rr = 5_000).sendable)
        assertEquals(0, ch(local = 3_000, remote = 3_000, lr = 5_000, rr = 5_000).receivable)
    }

    @Test fun totalsAddUpAndTakeTheLargestChannelPerPayment() {
        val t = Liquidity.totals(listOf(ch(1_000, 50_000, rr = 1_000), ch(2_000, 80_000, rr = 1_000), ch(0, 999_999, active = false)))
        assertEquals(49_000 + 79_000L, t.canReceive)
        assertEquals(79_000, t.maxReceivePerPayment)
        assertEquals(3_000, t.canSend)
        assertEquals(2_000, t.maxSendPerPayment)
    }
}
