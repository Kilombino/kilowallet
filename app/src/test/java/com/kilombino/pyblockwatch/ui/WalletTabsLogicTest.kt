package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.data.AddressRow
import com.kilombino.pyblockwatch.data.Scanner
import com.kilombino.pyblockwatch.ui.WalletTabsLogic.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lists under RECEIVE and SEND (ACTIVITY · COINS · MINED · ADDRESSES), as WalletTabs draws them. */
class WalletTabsLogicTest {
    private fun row(ci: Int, i: Int, confirmed: Long = 0, txs: Int = 1, type: ScriptType? = null, jar: Int? = null) =
        AddressRow(chainIndex = ci, index = i, address = "a$ci/$i/${type ?: ""}", path = "m/84'/0'/0'/$ci/$i", scriptHash = "sh$ci/$i/${type ?: ""}",
            confirmed = confirmed, txCount = txs, type = type, jar = jar)

    @Test fun tabsInOrderActivityFirst() {
        assertEquals(listOf("ACTIVITY", "COINS", "MINED", "ADDRESSES"), WalletTabsLogic.Tab.entries.map { it.label })
        assertEquals(WalletTabsLogic.Tab.ACTIVITY, WalletTabsLogic.Tab.entries.first())
    }

    /** Derivation order, receive before change, gaps listed as skipped, used with and without balance; the tail after everything. */
    @Test fun addressesInDerivationOrderWithTheUnusedTailAtTheEnd() {
        // Shuffled on purpose: the scan's order must not matter.
        val rows = listOf(row(1, 0, confirmed = 0), row(0, 2, confirmed = 5_000), row(0, 0, confirmed = 0), row(1, 1, confirmed = 700))
        val slots = WalletTabsLogic.addressSlots(rows, listOf(null), null, nextReceive = 3, gapLimit = 20)
        val head = slots.filter { it.kind != Kind.FRESH }.map { Triple(it.chainIndex, it.index, it.kind) }
        assertEquals(listOf(
            Triple(0, 0, Kind.USED), Triple(0, 1, Kind.SKIPPED), Triple(0, 2, Kind.FUNDED),
            Triple(1, 0, Kind.USED), Triple(1, 1, Kind.FUNDED),
        ), head)
        assertEquals(5_000L, slots[2].balance)
        // 5 listed (not a long list): 20 unused receive addresses at the end, from the next one to hand out, in order.
        val tail = slots.drop(head.size)
        assertEquals(20, tail.size)
        assertTrue(tail.all { it.kind == Kind.FRESH && it.chainIndex == 0 && it.row == null })
        assertEquals((3 until 23).toList(), tail.map { it.index })
        assertEquals(Triple(4, 2, 20), WalletTabsLogic.addressSummary(slots))
    }

    /** The next index to hand out is past what this chain saw (used on the other chain, or a coinjoin seat): nothing hidden, nothing reused. */
    @Test fun indexesHeldBeforeTheNextOneAreListedAndTheTailStartsAfterThem() {
        val slots = WalletTabsLogic.addressSlots(listOf(row(0, 0, confirmed = 1)), listOf(null), null, nextReceive = 4, gapLimit = 20)
        val receive = slots.filter { it.kind != Kind.FRESH }
        assertEquals(listOf(Kind.FUNDED, Kind.SKIPPED, Kind.SKIPPED, Kind.SKIPPED), receive.map { it.kind })
        assertEquals(4, slots.first { it.kind == Kind.FRESH }.index)
        // The next index known below this chain's own last used one: the tail still starts after the used ones.
        val behind = WalletTabsLogic.addressSlots(listOf(row(0, 6, confirmed = 1)), listOf(null), null, nextReceive = 2, gapLimit = 20)
        assertEquals(7, behind.first { it.kind == Kind.FRESH }.index)
    }

    /** More than 20 addresses above: only 5 unused at the end; never more than the gap limit (the next look would not see them). */
    @Test fun tailRule() {
        assertEquals(20, WalletTabsLogic.unusedTail(0, 20))
        assertEquals(20, WalletTabsLogic.unusedTail(20, 20))
        assertEquals(5, WalletTabsLogic.unusedTail(21, 20))
        assertEquals(10, WalletTabsLogic.unusedTail(3, 10))
        assertEquals(5, WalletTabsLogic.unusedTail(300, 100))
        val many = (0 until 30).map { row(0, it, confirmed = 1) }
        val slots = WalletTabsLogic.addressSlots(many, listOf(null), null, nextReceive = 30, gapLimit = 20)
        assertEquals(5, slots.count { it.kind == Kind.FRESH })
        assertEquals((30 until 35).toList(), slots.filter { it.kind == Kind.FRESH }.map { it.index })
    }

    /** The hot wallet's Taproot account after its own; new addresses from Taproot: the tail is Taproot's. JoinMarket rows left out. */
    @Test fun accountsInOrderAndTheTailFromTheNewAddressesAccount() {
        val rows = listOf(row(0, 0, confirmed = 9, type = ScriptType.P2TR), row(0, 0, confirmed = 1), row(0, 5, jar = 2))
        val slots = WalletTabsLogic.addressSlots(rows, listOf(null, ScriptType.P2TR), ScriptType.P2TR, nextReceive = 1, gapLimit = 5)
        assertEquals(listOf<ScriptType?>(null, ScriptType.P2TR), slots.filter { it.kind != Kind.FRESH }.map { it.tag })
        assertTrue(slots.none { it.row?.jar != null })
        val tail = slots.filter { it.kind == Kind.FRESH }
        assertEquals(5, tail.size)
        assertTrue(tail.all { it.tag == ScriptType.P2TR })
        assertEquals(1, tail.first().index)
    }

    @Test fun emptyWalletListsOnlyTheTail() {
        val slots = WalletTabsLogic.addressSlots(emptyList(), listOf(null), null, nextReceive = 0, gapLimit = 20)
        assertEquals(20, slots.size)
        assertEquals((0 until 20).toList(), slots.map { it.index })
    }

    /** n of M confirmations with the maturity the app already uses (Scanner.maturityFor), and when it can be spent. */
    @Test fun minedMaturityMath() {
        // A reward from the long-maturity period: 25 920 confirmations.
        val h = Scanner.LONG_START + 100
        val m = WalletTabsLogic.maturity(h, h + 999)
        assertEquals(1000, m.confirmations)
        assertEquals(Scanner.LONG_MATURITY, m.needed)
        assertEquals(Scanner.maturesAt(h), m.maturesAt)
        assertEquals(h + Scanner.LONG_MATURITY - 1, m.maturesAt)
        assertEquals(Scanner.LONG_MATURITY - 1000, m.blocksLeft)
        assertFalse(m.mature)
        assertEquals(1000f / Scanner.LONG_MATURITY, m.fraction, 1e-6f)
        // Spendable exactly when SEND (Scanner.immature) says so.
        val at = WalletTabsLogic.maturity(h, m.maturesAt)
        assertTrue(at.mature); assertEquals(0, at.blocksLeft); assertEquals(at.needed, at.confirmations)
        assertFalse(Scanner.immature(true, h, m.maturesAt))
        assertTrue(Scanner.immature(true, h, m.maturesAt - 1))
        assertEquals(1, WalletTabsLogic.maturity(h, m.maturesAt - 1).blocksLeft)
        // The historical period (6 480) and an old reward (100).
        assertEquals(Scanner.HISTORICAL_MATURITY, WalletTabsLogic.maturity(975_000, 975_010).needed)
        assertEquals(100, WalletTabsLogic.maturity(900_000, 900_050).needed)
        assertEquals(50, WalletTabsLogic.maturity(900_000, 900_049).confirmations)
        // Past maturity it reads M of M, and an unknown tip leaves every block to go.
        assertEquals(100, WalletTabsLogic.maturity(900_000, 905_000).confirmations)
        assertEquals(100, WalletTabsLogic.maturity(900_000, 0).blocksLeft)
    }

    @Test fun coinsUnconfirmedFirstThenNewest() {
        fun u(id: String, h: Int, i: Int = 0) = Scanner.SpendableUtxo(id, 0, 1_000, 0, i, h)
        val order = WalletTabsLogic.coinOrder(listOf(u("old", 100), u("new", 300), u("mempool", 0), u("mid", 200, 1), u("mid", 200, 0)))
        assertEquals(listOf("mempool", "new", "mid", "mid", "old"), order.map { it.txid })
        assertEquals(listOf(0, 1), order.filter { it.txid == "mid" }.map { it.index })
        assertEquals(0, WalletTabsLogic.confirmations(0, 500))
        assertEquals(1, WalletTabsLogic.confirmations(501, 500))   // a block newer than the tip known here
        assertEquals(6, WalletTabsLogic.confirmations(495, 500))
    }

    private fun mined(h: Int, i: Int = 0) =
        Scanner.ImmatureCoin(Scanner.SpendableUtxo("%064x".format(i), 0, 1_906_000, 0, 3, h), Scanner.maturesAt(h))

    /**
     * beta2: MINED's bars on a miner's watch-only wallet (380 rewards, one per block). The first page, nearest first,
     * is the 50 rewards closest to spendable, all past 99 %, so every bar there looked full; farther ones were behind
     * "show more". Their depths differ, the bar never draws a reward not yet spendable as full, and farthest-first
     * shows the young ones at once.
     */
    @Test fun minedBarsAtVeryDifferentDepths() {
        val tip = 985_200
        // One reward per block: the oldest 7 short of its 6 480, the newest mined in the last block (25 920).
        val coins = (0 until 380).map { mined(978_728 + it * 17, it) }.filter { it.coin.height <= tip }.shuffled(java.util.Random(7))
        val near = WalletTabsLogic.minedRows(coins, lookupTip = tip, screenTip = 0)
        assertEquals(coins.size, near.size)
        assertEquals((near.map { it.maturity.maturesAt }).sorted(), near.map { it.maturity.maturesAt })
        val top = near.first().maturity
        assertEquals(6473, top.confirmations); assertEquals(6480, top.needed)
        assertEquals("99.8 %", WalletTabsLogic.percent(top))
        assertTrue(WalletTabsLogic.barFill(top) <= 0.97f)
        val far = WalletTabsLogic.minedRows(coins, lookupTip = tip, screenTip = 0, farthestFirst = true).first().maturity
        assertEquals(Scanner.LONG_MATURITY, far.needed)
        assertTrue("${far.confirmations}", far.fraction < 0.25f)
        // Bars follow each reward's own M: 6 480 for the historical ones, 25 920 from block 979 919.
        val fills = near.map { WalletTabsLogic.barFill(it.maturity) }
        assertTrue(fills.max() <= 0.97f)
        assertTrue(fills.min() < 0.2f)
        assertTrue(fills.distinct().size > 50)
        // A reward mined in the tip block: 1 of 25 920, a sliver, not empty and not full.
        val newest = WalletTabsLogic.maturity(tip, tip)
        assertEquals(0.02f, WalletTabsLogic.barFill(newest), 1e-6f)
        assertEquals("0.0 %", WalletTabsLogic.percent(newest))
        assertEquals(1f, WalletTabsLogic.barFill(WalletTabsLogic.maturity(978_728, 978_728 + 6479)))
        assertEquals("100.0 %", WalletTabsLogic.percent(WalletTabsLogic.maturity(978_728, 978_728 + 6479)))
    }

    /**
     * The watch-only case: the wallet read from the user's own node by RPC gives each reward's height as the node's
     * tip less its confirmations, so its depth is counted against the lookup's own tip; a screen tip from another
     * look (newer, stale, or 0 before the first check) must not change it.
     */
    @Test fun watchOnlyDepthsUseTheLookupsTip() {
        val lookupTip = 985_200
        val coins = listOf(mined(lookupTip - 6472, 1), mined(lookupTip - 99, 2), mined(lookupTip, 3))
        val ref = WalletTabsLogic.minedRows(coins, lookupTip, 0).map { it.maturity }
        for (screen in listOf(0, 984_426, 985_200, 990_000, 1_100_000))
            assertEquals("screen tip $screen", ref, WalletTabsLogic.minedRows(coins, lookupTip, screen).map { it.maturity })
        assertEquals(listOf(6473, 100, 1), ref.map { it.confirmations })
        // No lookup tip at all: the screen's, as before.
        assertEquals(101, WalletTabsLogic.minedRows(listOf(mined(lookupTip - 99)), 0, lookupTip + 1).single().maturity.confirmations)
    }

    @Test fun compactCountsForTheBadges() {
        assertEquals("0", WalletTabsLogic.compactCount(0)); assertEquals("380", WalletTabsLogic.compactCount(380))
        assertEquals("999", WalletTabsLogic.compactCount(999)); assertEquals("1k", WalletTabsLogic.compactCount(1000))
        assertEquals("1.2k", WalletTabsLogic.compactCount(1234)); assertEquals("1,2k", WalletTabsLogic.compactCount(1234, "es"))
        assertEquals("1,2k", WalletTabsLogic.compactCount(1299, "de"))   // floored: never more than there is
        assertEquals("9.9k", WalletTabsLogic.compactCount(9_999)); assertEquals("12k", WalletTabsLogic.compactCount(12_345))
        assertEquals("999k", WalletTabsLogic.compactCount(999_999)); assertEquals("1.2M", WalletTabsLogic.compactCount(1_234_567))
        assertEquals("1.2k", WalletTabsLogic.compactCount(1234, "zh"))
        assertTrue((0..2_000_000 step 997).all { WalletTabsLogic.compactCount(it, "fr").length <= 4 })
    }

    /** 1.7.6: COINS groups the coins of one address (a pool's payout address gets one per block), groups by their newest coin. */
    @Test fun coinsOnOneAddressGoTogether() {
        fun u(id: String, h: Int, vout: Int = 0) = Scanner.SpendableUtxo(id, vout, 1_000L * (h % 7 + 1), 0, 3, h)
        val pool = listOf(u("p1", 100), u("p2", 300), u("p3", 0), u("p4", 200))          // one mempool coin among them
        val single = listOf(u("s1", 250))
        val old = listOf(u("o1", 50), u("o2", 60))
        val coins = (pool.map { "pool" to it } + single.map { "single" to it } + old.map { "old" to it }).shuffled(java.util.Random(3))
        val g = WalletTabsLogic.coinGroups(coins)
        assertEquals(listOf("pool", "single", "old"), g.map { it.first })                // newest coin first: mempool, 250, 60
        assertEquals(listOf("p3", "p2", "p4", "p1"), g[0].second.map { it.txid })
        assertEquals(listOf("s1"), g[1].second.map { it.txid })                        // one coin: a group of one (a plain row)
        assertEquals(listOf("o2", "o1"), g[2].second.map { it.txid })
        assertEquals(7, g.sumOf { it.second.size })                                     // the badge still counts every coin
        assertEquals(0 to 201, WalletTabsLogic.confRange(g[0].second, 300))
        assertEquals(241 to 251, WalletTabsLogic.confRange(g[2].second, 300))
        // The same coin twice (two looks) never splits a group.
        assertEquals(1, WalletTabsLogic.coinGroups(listOf("a" to u("x", 5, 0), "a" to u("x", 5, 1))).size)
    }
}
