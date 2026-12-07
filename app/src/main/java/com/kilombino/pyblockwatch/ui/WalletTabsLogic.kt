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

    /**
     * A tab's count badge that never widens the row much: up to 999 as it is, then "1.2k" (floored, never
     * more than there is), "12k", "123k", "1.2M"… with the decimal separator of the app's language [lang]
     * ("1,2k" in Spanish).
     */
    fun compactCount(n: Int, lang: String = "en"): String {
        if (n < 1000) return n.coerceAtLeast(0).toString()
        val sep = java.text.DecimalFormatSymbols.getInstance(java.util.Locale.forLanguageTag(lang)).decimalSeparator
        fun short(v: Int, unit: Int, suffix: String): String {
            val tenths = (v.toLong() * 10 / unit).toInt()           // floored
            return if (tenths < 100 && tenths % 10 != 0) "${tenths / 10}$sep${tenths % 10}$suffix" else "${tenths / 10}$suffix"
        }
        return if (n < 1_000_000) short(n, 1000, "k") else short(n, 1_000_000, "M")
    }

    // ------------------------------------------------------------------------------ coins

    /** Confirmations of a coin at [height] with the tip at [tip]: 0 in the mempool, at least 1 once in a block. */
    fun confirmations(height: Int, tip: Int): Int = if (height <= 0 || tip <= 0) 0 else maxOf(1, tip - height + 1)

    /** COINS: every coin, the unconfirmed ones first, then the newest (the highest block) first; ties in derivation order. */
    fun coinOrder(coins: List<Scanner.SpendableUtxo>): List<Scanner.SpendableUtxo> =
        coins.sortedWith(compareBy<Scanner.SpendableUtxo>({ if (it.height <= 0) 0 else 1 }, { -it.height },
            { it.type?.ordinal ?: -1 }, { it.chainIndex }, { it.index }, { it.txid }, { it.vout }))

    /**
     * COINS (1.7.6): coins on the same address go together, as the addresses with balance showed them (a pool's payout
     * address gets one per block). [coins]: each coin with its address's key. Groups ordered by their newest coin (the
     * [coinOrder] of their first coin), each group's coins in that order too; an address with one coin is a group of one.
     */
    fun <K> coinGroups(coins: List<Pair<K, Scanner.SpendableUtxo>>): List<Pair<K, List<Scanner.SpendableUtxo>>> {
        val keyOf = HashMap<String, K>(); coins.forEach { (k, u) -> keyOf["${u.txid}:${u.vout}"] = k }
        val groups = LinkedHashMap<K, MutableList<Scanner.SpendableUtxo>>()
        for (u in coinOrder(coins.map { it.second })) groups.getOrPut(keyOf.getValue("${u.txid}:${u.vout}")) { mutableListOf() } += u
        return groups.map { (k, l) -> k to l }
    }

    /** "1–6 conf" for a group's coins (just "6 conf" when they all have the same), the least first: it decides what can be spent. */
    fun confRange(coins: List<Scanner.SpendableUtxo>, tip: Int): Pair<Int, Int> {
        val c = coins.map { confirmations(it.height, tip) }
        return (c.minOrNull() ?: 0) to (c.maxOrNull() ?: 0)
    }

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

    /** One row of MINED: the reward and how far it is. */
    data class MinedRow(val coin: Scanner.ImmatureCoin, val maturity: Maturity)

    /**
     * MINED's rows, nearest to spendable first (or [farthestFirst]). The depth is counted against the tip of the
     * lookup that found the coins ([lookupTip], [Scanner.Immature.tip]): read from the user's own node by RPC (a
     * watch-only wallet on its node), a coin's height is that tip less its confirmations, so mixing in another tip
     * (the screen's, from another look) would make every coin look deeper than it is. [screenTip] only when the
     * lookup has none.
     */
    fun minedRows(coins: List<Scanner.ImmatureCoin>, lookupTip: Int, screenTip: Int, farthestFirst: Boolean = false): List<MinedRow> {
        val tip = if (lookupTip > 0) lookupTip else screenTip
        val rows = coins.map { MinedRow(it, maturity(it.coin.height, tip)) }
        return if (farthestFirst) rows.sortedWith(compareByDescending<MinedRow> { it.maturity.maturesAt }.thenBy { it.coin.coin.txid })
        else rows.sortedWith(compareBy<MinedRow> { it.maturity.maturesAt }.thenBy { it.coin.coin.txid })
    }

    /**
     * How much of MINED's bar is filled: the real share, except that a reward not spendable yet never draws
     * full (at most 97 %, so the part still to go always shows) and one with any confirmation never draws
     * empty (at least 2 %). The exact share is written next to it ([percent]).
     */
    fun barFill(m: Maturity): Float = when {
        m.mature -> 1f
        m.confirmations <= 0 -> 0f
        else -> m.fraction.coerceIn(0.02f, 0.97f)
    }

    /** "99.9 %", "5.0 %": the share of the confirmations already there, one decimal, never 100 % before it is spendable. */
    fun percent(m: Maturity): String {
        val p = if (m.mature) 100.0 else minOf(99.9, Math.floor(m.confirmations * 1000.0 / m.needed) / 10.0)
        return String.format(java.util.Locale.ROOT, "%.1f %%", p)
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
