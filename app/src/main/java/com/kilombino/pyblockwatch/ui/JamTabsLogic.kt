package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.data.AddressRow
import com.kilombino.pyblockwatch.data.JamLedger
import com.kilombino.pyblockwatch.data.JoinMarket
import com.kilombino.pyblockwatch.data.Scanner
import com.kilombino.pyblockwatch.data.TxConf

/**
 * What the JoinMarket tab's ACTIVITY · COINS · MINED · ADDRESSES show for the jar picked above them (null: every
 * jar, the fidelity bonds included, as the total counts them), and its bottom tabs. Pure: the tests feed it a
 * made-up [JamUi], and the debug preview draws it with no wallet and no network.
 */
object JamTabsLogic {
    /** The bottom of the JoinMarket tab: the five jars' balances, what was earned as a maker, the fidelity bonds. */
    enum class Bottom(val label: String) { JARS("5 JARS"), EARNINGS("EARNINGS"), BONDS("BONDS") }

    /** The movements: the whole wallet's (each with what it did to the wallet), or one jar's (what it did to that jar). */
    fun moves(js: JamUi, jar: Int?): List<TxConf> = if (jar == null) js.txs else js.jarMoves(jar)

    /** The balance the movements end at: the wallet's, or the jar's. */
    fun balance(js: JamUi, jar: Int?): Long = if (jar == null) js.total else js.jarTotal(jar)

    /** The coins: every one of the wallet (bonds too), or one jar's (its bonds' coins have their own tab). */
    fun coins(js: JamUi, jar: Int?): List<JamLedger.Coin> = if (jar == null) js.coins.coins else js.jarCoins(jar)

    /**
     * Coins on one address together, as the hot wallet's COINS lists them: each group largest coin first,
     * groups in the order of their newest coin (the fewest confirmations, the mempool first), then by value.
     */
    fun coinGroups(coins: List<JamLedger.Coin>): List<Pair<String, List<JamLedger.Coin>>> {
        fun depth(c: JamLedger.Coin) = if (c.pending) 0 else c.confirmations
        return coins.groupBy { it.address }.map { (a, l) -> a to l.sortedByDescending { it.value } }
            .sortedWith(compareBy<Pair<String, List<JamLedger.Coin>>> { (_, l) -> l.minOf { depth(it) } }
                .thenByDescending { (_, l) -> l.sumOf { it.value } })
    }

    /**
     * The mined rewards still locked, as the other wallets' MINED: coinbase coins younger than their maturity at
     * [tip] ([Scanner.immature]), dated with [secondsPerBlock]. Each keeps its address's branch and index.
     */
    fun mined(js: JamUi, jar: Int?, tip: Int, secondsPerBlock: Double = Scanner.DEFAULT_BLOCK_SECONDS): Scanner.Immature {
        val rowOf = js.rows.associateBy { it.address }
        val coins = coins(js, jar).filter { it.coinbase && !it.pending && it.confirmations > 0 }.mapNotNull { c ->
            val height = tip - c.confirmations + 1
            if (!Scanner.immature(true, height, tip)) return@mapNotNull null
            val row = rowOf[c.address]
            Scanner.ImmatureCoin(Scanner.SpendableUtxo(c.txid, c.vout, c.value, c.chainIndex, row?.index ?: 0, height),
                Scanner.maturesAt(height))
        }
        return Scanner.Immature(tip, coins.sortedBy { it.maturesAt }, secondsPerBlock)
    }

    /** One address of ADDRESSES: its row, and the heading it falls under. */
    data class Entry(val row: AddressRow, val heading: String)

    /**
     * Every address the look knows, in derivation order: jar by jar (one, or all five), receive then change, and
     * the fidelity bonds' addresses last when every jar is shown. Each with its heading ("Apricot · receive").
     */
    fun addresses(js: JamUi, jar: Int?): List<Entry> {
        val rows = js.rows.filter { r ->
            if (r.chainIndex == JoinMarket.BOND_BRANCH) jar == null else jar == null || r.jar == jar
        }.sortedWith(compareBy<AddressRow> { if (it.chainIndex == JoinMarket.BOND_BRANCH) 1 else 0 }
            .thenBy { it.jar ?: 0 }.thenBy { it.chainIndex }.thenBy { it.index })
        return rows.map { r ->
            val head = when {
                r.chainIndex == JoinMarket.BOND_BRANCH -> "fidelity bonds"
                else -> (if (jar == null) (JoinMarket.JARS.getOrNull(r.jar ?: 0) ?: "") + " · " else "") +
                    if (r.chainIndex == 0) "receive" else "change"
            }
            Entry(r, head)
        }
    }

    /** "n used · m with balance · k unused" over [entries]. */
    fun addressSummary(entries: List<Entry>): Triple<Int, Int, Int> =
        Triple(entries.count { it.row.isUsed }, entries.count { it.row.total > 0 }, entries.count { !it.row.isUsed })

    /** What the wallet earned as a maker in [jar] (null: all), and in each jar. */
    fun earnings(js: JamUi, jar: Int?): JamLedger.Earnings = if (jar == null) js.earnings else js.earnings.forJar(jar)
}
