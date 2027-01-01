package com.kilombino.pyblockwatch.ln

/** A child spending one Taproot or SegWit v0 coin to one output: about 111 vB. */
const val CPFP_CHILD_VSIZE = 111L

/**
 * The child's fee rate so that parent and child together pay [target] sat/vB: the pair's
 * size at that rate, less what the parent already pays, over the child's size; never below
 * [target] itself.
 */
fun cpfpChildRate(target: Long, parentVsize: Long, parentFee: Long, childVsize: Long): Long {
    val need = target * (parentVsize + childVsize) - parentFee
    return maxOf(target, (need + childVsize - 1) / childVsize)
}

/** A raw transaction's virtual size and the sum of its outputs, read from its hex. */
data class TxSize(val vsize: Long, val outputs: Long) {
    companion object {
        fun of(hex: String): TxSize {
            val b = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            var i = 0
            fun u8() = b[i++].toInt() and 0xff
            fun le(n: Int): Long { var v = 0L; for (k in 0 until n) v = v or ((b[i + k].toLong() and 0xff) shl (8 * k)); i += n; return v }
            fun vi(): Long = when (val x = u8()) { 0xfd -> le(2); 0xfe -> le(4); 0xff -> le(8); else -> x.toLong() }
            i = 4
            val segwit = b[4].toInt() == 0 && b[5].toInt() == 1
            if (segwit) i += 2
            val nin = vi()
            repeat(nin.toInt()) { i += 36; val n = vi().toInt(); i += n + 4 }
            val nout = vi()
            var sum = 0L
            repeat(nout.toInt()) { sum += le(8); val n = vi().toInt(); i += n }
            val baseEnd = i
            if (segwit) repeat(nin.toInt()) { repeat(vi().toInt()) { val n = vi().toInt(); i += n } }
            i += 4
            require(i == b.size) { "not a whole transaction" }
            // Stripped size: without marker, flag and witnesses.
            val stripped = if (segwit) (baseEnd - 2) + 4 else b.size
            val weight = stripped * 3L + b.size
            return TxSize((weight + 3) / 4, sum)
        }
    }
}

/**
 * 1.8.10: what opening a channel will do, for the confirmation before it goes (Kilombino TG 20273),
 * worked out on the phone from the node's coins: the coins spent, the channel's size, the change that
 * comes back to the node as one coin, the mining fee (an estimate: the node signs the real one) and
 * the total that leaves the node's on-chain wallet (channel + fee; the change stays).
 */
data class OpenPlan(val inputs: List<Long>, val channel: Long, val change: Long, val vsize: Long, val fee: Long,
                    val nodeChooses: Boolean) {
    val leaving: Long get() = channel + fee

    companion object {
        /** Below this the change is not worth an output: it goes to the fee. */
        const val DUST = 330L
        private const val OVERHEAD_X2 = 21L      // 10.5 vB: version, counts, locktime, segwit marker
        private const val FUNDING_OUT = 43L      // the channel's P2WSH / P2TR output
        private const val CHANGE_OUT = 43L

        /** Input size ×2 (in half vB) by address: Taproot key path 57.5 vB, SegWit v0 68 vB. */
        fun inputX2(address: String): Long = if (address.substringAfterLast('1', "").startsWith("p")) 115L else 136L

        private fun vsize(inputsX2: Long, change: Boolean) = (OVERHEAD_X2 + inputsX2 + 2 * (FUNDING_OUT + if (change) CHANGE_OUT else 0L) + 1) / 2

        /**
         * [amount] 0 = all the ticked coins. [chosen] the ticked coins (sats to address); none ticked: the
         * node chooses from [all], estimated here as the largest first, like LND.
         */
        fun of(amount: Long, chosen: List<Pair<Long, String>>, all: List<Pair<Long, String>>, rate: Long): OpenPlan {
            val r = rate.coerceAtLeast(1)
            val nodeChooses = chosen.isEmpty()
            val ins: List<Pair<Long, String>> = if (!nodeChooses) chosen else {
                val picked = ArrayList<Pair<Long, String>>()
                for (c in all.sortedByDescending { it.first }) {
                    picked += c
                    val v = vsize(picked.sumOf { inputX2(it.second) }, true)
                    if (picked.sumOf { it.first } >= amount + v * r) break
                }
                picked
            }
            val total = ins.sumOf { it.first }
            val x2 = ins.sumOf { inputX2(it.second) }
            if (amount <= 0) {
                val v = vsize(x2, false); val fee = v * r
                return OpenPlan(ins.map { it.first }, maxOf(0, total - fee), 0, v, fee, nodeChooses)
            }
            val withChange = vsize(x2, true)
            val change = total - amount - withChange * r
            return if (change > DUST) OpenPlan(ins.map { it.first }, amount, change, withChange, withChange * r, nodeChooses)
            else { val v = vsize(x2, false); OpenPlan(ins.map { it.first }, amount, 0, v, maxOf(v * r, total - amount), nodeChooses) }
        }
    }
}
