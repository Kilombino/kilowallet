package com.kilombino.pyblockwatch.ln

/**
 * What a channel can really receive or send in one payment. The balance on each side is not all
 * of it: each side must keep its channel reserve (about 1 % of the channel) and can never pay it
 * out, the side that opened the channel pays the fee of one more HTLC output on the commitment,
 * and each side caps what may be in flight towards the other at once. "Can receive" used to show
 * the other side's whole balance: on a 749 424 sats channel with a 7 494 reserve it said 446 869
 * where at most ≈439 375 could come in.
 */
object Liquidity {
    /** Weight one more HTLC output adds to a commitment transaction (BOLT 3). */
    const val HTLC_WEIGHT = 172L

    /** The fee of one more HTLC on [c]'s commitment, paid by whoever opened the channel. */
    fun htlcFee(c: Lnd.Channel): Long = (c.feePerKw * HTLC_WEIGHT + 999) / 1000

    /** The most [c] can take in one payment now (0 when offline). */
    fun receivable(c: Lnd.Channel): Long {
        if (!c.active) return 0
        var r = c.remote - c.remoteReserve - (if (!c.initiator) htlcFee(c) else 0)
        if (c.receiveCapMsat > 0) r = minOf(r, c.receiveCapMsat / 1000 - c.incomingInFlight)
        return r.coerceAtLeast(0)
    }

    /** The most [c] can pay out in one payment now (0 when offline). */
    fun sendable(c: Lnd.Channel): Long {
        if (!c.active) return 0
        var s = c.local - c.localReserve - (if (c.initiator) htlcFee(c) else 0)
        if (c.sendCapMsat > 0) s = minOf(s, c.sendCapMsat / 1000 - c.outgoingInFlight)
        return s.coerceAtLeast(0)
    }

    /** Over all the channels: the total that can come in (split over several channels) and the most in one payment. */
    data class Totals(val canReceive: Long, val maxReceivePerPayment: Long, val canSend: Long, val maxSendPerPayment: Long)

    fun totals(channels: List<Lnd.Channel>): Totals = Totals(
        channels.sumOf { receivable(it) }, channels.maxOfOrNull { receivable(it) } ?: 0,
        channels.sumOf { sendable(it) }, channels.maxOfOrNull { sendable(it) } ?: 0)

    /** The share of [c]'s capacity on this side (0..1), for the liquidity bar: the reserves count on their own side. */
    fun localShare(c: Lnd.Channel): Float =
        if (c.local + c.remote <= 0) 0f else (c.local.toFloat() / (c.local + c.remote)).coerceIn(0f, 1f)
}
