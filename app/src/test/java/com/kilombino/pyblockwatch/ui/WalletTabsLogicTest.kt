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
}
