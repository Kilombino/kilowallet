package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.data.AddressRow
import com.kilombino.pyblockwatch.data.Scanner

/**
 * What the four lists under RECEIVE and SEND show (ACTIVITY · COINS · MINED · ADDRESSES), worked out
 * away from the screen: plain functions of the wallet's rows, coins and tip, so they can be tested and
 * run off the main thread. The drawing is in WalletTabs.kt.
 */
object WalletTabsLogic {

    /** The tabs, in the order they are drawn; ACTIVITY is the one a wallet opens on. */
    enum class Tab(val label: String) { ACTIVITY("ACTIVITY"), COINS("COINS"), MINED("MINED"), ADDRESSES("ADDRESSES") }

    /** Rows drawn at first in a long list, and how many more each "show more" adds. */
    const val PAGE = 50

    // ------------------------------------------------------------------------------ coins

    /** Confirmations of a coin at [height] with the tip at [tip]: 0 in the mempool, at least 1 once in a block. */
    fun confirmations(height: Int, tip: Int): Int = if (height <= 0 || tip <= 0) 0 else maxOf(1, tip - height + 1)

    /** COINS: every coin, the unconfirmed ones first, then the newest (the highest block) first; ties in derivation order. */
    fun coinOrder(coins: List<Scanner.SpendableUtxo>): List<Scanner.SpendableUtxo> =
        coins.sortedWith(compareBy<Scanner.SpendableUtxo>({ if (it.height <= 0) 0 else 1 }, { -it.height },
            { it.type?.ordinal ?: -1 }, { it.chainIndex }, { it.index }, { it.txid }, { it.vout }))

    // ------------------------------------------------------------------------------ mined

    /**
     * A mined reward's way to being spendable: [confirmations] of [needed] (the chain's coinbase maturity
     * for a reward from that block, [Scanner.maturityFor]); spendable once the tip reaches [maturesAt]
     * ([Scanner.maturesAt], what SEND and the node count), [blocksLeft] blocks from now.
     */
    data class Maturity(val confirmations: Int, val needed: Int, val maturesAt: Int, val blocksLeft: Int) {
        val mature: Boolean get() = blocksLeft == 0
        /** 0..1, for the bar. */
        val fraction: Float get() = if (needed <= 0) 1f else (confirmations.toFloat() / needed).coerceIn(0f, 1f)
    }

    fun maturity(height: Int, tip: Int): Maturity {
        val needed = Scanner.maturityFor(height)
        val at = Scanner.maturesAt(height)
        val conf = confirmations(height, tip).coerceAtMost(needed)
        return Maturity(conf, needed, at, if (tip <= 0) needed else (at - tip).coerceAtLeast(0))
    }

    // ------------------------------------------------------------------------------ addresses

    /** What an address of the ADDRESSES list is. */
    enum class Kind {
        /** Used, and holds something now. */
        FUNDED,
        /** Used before, empty now. */
        USED,
        /** Never used, below the next one to hand out: skipped, or held by a coinjoin round. */
        SKIPPED,
        /** Never used, from the next one to hand out on: the tail to receive on. */
        FRESH,
    }

    /**
     * One address of the list: of the account [tag] (null: the wallet's own type; [ScriptType.P2TR]: the hot
     * wallet's Taproot account), branch [chainIndex] (0 receive, 1 change), [index]; [row] when a look found
     * it used on this chain.
     */
    data class Slot(val tag: ScriptType?, val chainIndex: Int, val index: Int, val row: AddressRow?, val kind: Kind) {
        val balance: Long get() = row?.total ?: 0
    }

    /** At the end of the list: 20 unused receive addresses, or 5 when the list is already long (more than [LONG] above). */
    const val LONG = 20

    /**
     * How many unused receive addresses end the list: 20 while the addresses above are few, 5 when more than
     * [LONG] are already listed (a long list does not need 20 more at its end); never more than [gapLimit],
     * so a payment to any of them is found by the next look.
     */
    fun unusedTail(listed: Int, gapLimit: Int): Int = minOf(gapLimit.coerceAtLeast(1), if (listed > LONG) 5 else 20)

    /**
     * ADDRESSES: every address of the wallet in derivation order — account by account (the wallet's own
     * first, then Taproot), receive before change, index by index from 0 to the last used one — then, at
     * the end, the unused receive addresses to hand out: from [nextReceive] (one past every index used on
     * either chain or held by a coinjoin, as RECEIVE counts it) for the account new addresses come from
     * ([newTag]). On that branch the indexes up to [nextReceive] are all listed, so none is hidden.
     * A JoinMarket jar's rows are not this wallet's and are left out. [gapLimit] caps the tail (see [unusedTail]).
     */
    fun addressSlots(
        rows: List<AddressRow>, accounts: List<ScriptType?>, newTag: ScriptType?, nextReceive: Int, gapLimit: Int,
    ): List<Slot> {
        val own = rows.filter { it.jar == null }
        val byKey = own.associateBy { Triple(it.type, it.chainIndex, it.index) }
        val order = (accounts + own.map { it.type }).distinct().sortedBy { it?.ordinal ?: -1 }
        val out = ArrayList<Slot>()
        for (tag in order) for (ci in 0..1) {
            val top = own.filter { it.type == tag && it.chainIndex == ci }.maxOfOrNull { it.index }?.plus(1) ?: 0
            val end = if (tag == newTag && ci == 0) maxOf(top, nextReceive) else top
            for (i in 0 until end) {
                val r = byKey[Triple(tag, ci, i)]
                out += Slot(tag, ci, i, r, when {
                    r == null || !r.isUsed -> Kind.SKIPPED
                    r.total > 0 -> Kind.FUNDED
                    else -> Kind.USED
                })
            }
        }
        val from = maxOf(nextReceive, own.filter { it.type == newTag && it.chainIndex == 0 }.maxOfOrNull { it.index }?.plus(1) ?: 0)
        val tail = unusedTail(out.size, gapLimit)
        for (i in from until from + tail) out += Slot(newTag, 0, i, null, Kind.FRESH)
        return out
    }

    /** "12 used · 3 with balance · 5 unused at the end": the line over the list. */
    fun addressSummary(slots: List<Slot>): Triple<Int, Int, Int> =
        Triple(slots.count { it.kind == Kind.FUNDED || it.kind == Kind.USED }, slots.count { it.kind == Kind.FUNDED },
            slots.count { it.kind == Kind.FRESH })
}
