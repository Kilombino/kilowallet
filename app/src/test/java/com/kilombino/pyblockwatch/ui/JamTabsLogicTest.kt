package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.TxParse
import com.kilombino.pyblockwatch.data.AddressRow
import com.kilombino.pyblockwatch.data.JamLedger
import com.kilombino.pyblockwatch.data.JoinMarket
import com.kilombino.pyblockwatch.data.Scanner
import com.kilombino.pyblockwatch.data.TxConf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The JoinMarket tab's ACTIVITY · COINS · MINED · ADDRESSES per jar (1.8.0), on a small made-up wallet. */
class JamTabsLogicTest {
    private fun spk(name: String) = name.toByteArray()
    private fun row(name: String, jar: Int, chainIndex: Int = 0, index: Int = 0, confirmed: Long = 0, txCount: Int = 0) =
        AddressRow(chainIndex, index, "bc1q$name", "m/84'/0'/$jar'/$chainIndex/$index", Address.electrumScriptHash(spk(name)),
            confirmed = confirmed, txCount = txCount, jar = jar)
    private fun input(txid: String, vout: Int) = TxParse.In(txid, vout, ByteArray(0), 0xffffffffL, emptyList())
    private fun out(value: Long, name: String) = TxParse.Out(value, spk(name))
    private fun tx(ins: List<TxParse.In>, outs: List<TxParse.Out>) = TxParse.Tx(2, ins, outs, 0)

    private val tip = 990_000
    private val rows = listOf(
        row("a0", 0, confirmed = 100_000, txCount = 2), row("a0b", 0, index = 1), row("c0", 0, 1, confirmed = 0, txCount = 1),
        row("a1", 1, confirmed = 3_125_000_000, txCount = 1), row("a1b", 1, index = 1, confirmed = 40_000, txCount = 1),
        row("a2", 2), row("bond", 0, JoinMarket.BOND_BRANCH, 82, confirmed = 1_000_000, txCount = 1))
    // Two deposits on one address of Apricot, a block mined to Blueberry 10 blocks ago, a coin of Blueberry's
    // second address, and a fidelity bond.
    private val dep1 = tx(listOf(input("ff".repeat(32), 0)), listOf(out(60_000, "a0")))
    private val dep2 = tx(listOf(input("ee".repeat(32), 0)), listOf(out(40_000, "a0")))
    private val mined = TxParse.Tx(2, listOf(TxParse.In("0".repeat(64), -1, ByteArray(0), 0xffffffffL, emptyList())),
        listOf(out(3_125_000_000, "a1")), 0)
    private val dep3 = tx(listOf(input("dd".repeat(32), 0)), listOf(out(40_000, "a1b")))
    private val bond = tx(listOf(input("cc".repeat(32), 0)), listOf(out(1_000_000, "bond")))
    private val all = mapOf("d1" to dep1, "d2" to dep2, "m" to mined, "d3" to dep3, "b" to bond)
    private val txs = listOf(TxConf("d2", 1, false, 40_000), TxConf("m", 10, false, 3_125_000_000),
        TxConf("d3", 0, true, 40_000), TxConf("d1", 300, false, 60_000), TxConf("b", 500, false, 1_000_000))
    private val js = JamUi(rows = rows, txs = txs, height = tip,
        jarNets = mapOf("d1" to mapOf(0 to 60_000L), "d2" to mapOf(0 to 40_000L), "m" to mapOf(1 to 3_125_000_000L),
            "d3" to mapOf(1 to 40_000L), "b" to mapOf(0 to 1_000_000L)),
        coins = JamLedger.coins(rows, txs, all::get))

    @Test fun activityIsTheWalletsOrTheJars() {
        assertEquals(5, JamTabsLogic.moves(js, null).size)
        assertEquals(listOf("m", "d3"), JamTabsLogic.moves(js, 1).map { it.txid })
        assertEquals(emptyList<TxConf>(), JamTabsLogic.moves(js, 4))
        assertEquals(js.total, JamTabsLogic.balance(js, null))
        assertEquals(js.jarTotal(1), JamTabsLogic.balance(js, 1))
    }

    @Test fun coinsOfAllJarsKeepTheBondAndOneJarLeavesItOut() {
        assertEquals(5, JamTabsLogic.coins(js, null).size)
        assertTrue(JamTabsLogic.coins(js, null).any { it.bond })
        assertEquals(2, JamTabsLogic.coins(js, 0).size)
        assertFalse(JamTabsLogic.coins(js, 0).any { it.bond })
    }

    @Test fun coinsOnOneAddressGoTogetherNewestGroupFirst() {
        val g = JamTabsLogic.coinGroups(JamTabsLogic.coins(js, null))
        // The mempool coin's group first, then 1, 10 and 300+ confirmations; Apricot's two coins in one group.
        assertEquals(listOf("bc1qa1b", "bc1qa0", "bc1qa1", "bc1qbond"), g.map { it.first })
        assertEquals(listOf(60_000L, 40_000L), g[1].second.map { it.value })
    }

    @Test fun minedShowsTheCoinbaseStillLockedOnly() {
        val im = JamTabsLogic.mined(js, null, tip)
        val c = im.coins.single()
        assertEquals("m", c.coin.txid); assertEquals(tip - 9, c.coin.height)
        assertEquals(Scanner.maturesAt(tip - 9), c.maturesAt)
        assertEquals(1, JamTabsLogic.mined(js, 1, tip).coins.size)
        assertEquals(0, JamTabsLogic.mined(js, 0, tip).coins.size)
        assertTrue(JamTabsLogic.coins(js, 1).single { it.txid == "m" }.coinbase)
        // Mature: not in MINED any more.
        val old = js.copy(txs = js.txs.map { if (it.txid == "m") it.copy(confirmations = 30_000) else it })
        assertEquals(0, JamTabsLogic.mined(old.copy(coins = JamLedger.coins(rows, old.txs, all::get)), null, tip).coins.size)
    }

    @Test fun addressesInDerivationOrderWithHeadings() {
        val one = JamTabsLogic.addresses(js, 0)
        assertEquals(listOf("bc1qa0", "bc1qa0b", "bc1qc0"), one.map { it.row.address })
        assertEquals(listOf("receive", "receive", "change"), one.map { it.heading })
        val every = JamTabsLogic.addresses(js, null)
        assertEquals("bc1qbond", every.last().row.address)
        assertEquals("fidelity bonds", every.last().heading)
        assertEquals(JoinMarket.jarName(1) + " · receive", every.first { it.row.address == "bc1qa1" }.heading)
        // used · with balance · unused
        assertEquals(Triple(2, 1, 1), JamTabsLogic.addressSummary(one))
    }

    @Test fun bottomTabsInOrder() {
        assertEquals(listOf("5 JARS", "EARNINGS", "BONDS"), JamTabsLogic.Bottom.entries.map { it.label })
    }
}
