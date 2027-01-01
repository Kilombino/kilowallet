package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.coinjoin.PoolSession
import com.kilombino.pyblockwatch.coinjoin.RoundView
import com.kilombino.pyblockwatch.data.TxConf
import com.kilombino.pyblockwatch.ui.MovementTags.ARK
import com.kilombino.pyblockwatch.ui.MovementTags.CJ
import com.kilombino.pyblockwatch.ui.MovementTags.EXTERNAL
import com.kilombino.pyblockwatch.ui.MovementTags.HOT
import com.kilombino.pyblockwatch.ui.MovementTags.JAM
import com.kilombino.pyblockwatch.ui.MovementTags.JB
import com.kilombino.pyblockwatch.ui.MovementTags.LIGHTNING
import com.kilombino.pyblockwatch.ui.MovementTags.MINING
import com.kilombino.pyblockwatch.ui.MovementTags.POOL
import com.kilombino.pyblockwatch.ui.MovementTags.SELF
import com.kilombino.pyblockwatch.ui.MovementTags.WATCH
import com.kilombino.pyblockwatch.ui.i18n.I18n
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 1.8.9: the chips on each movement, from what the phone knows (MovementTags), and the pools shown done from 1 conf. */
class MovementTagsTest {
    private val id = { c: Char -> c.toString().repeat(64) }
    private val src = MovementTags.Sources(
        ownScripts = mapOf(WATCH to setOf("w1", "w2"), JAM to setOf("j1"), HOT to setOf("h1")),
        ownTxs = mapOf(WATCH to mapOf(id('7') to 5_000L), JAM to mapOf(id('8') to -9_000L)),
        lightning = setOf(id('a')), ark = setOf(id('b')), pools = setOf(id('c')), joinblaket = setOf(id('d')),
    )
    private fun send(txid: String, foreign: List<String>?, fee: Long? = 200) = TxConf(txid, 3, false, -10_000, fee = fee, foreignOuts = foreign)
    private fun recv(txid: String, coinbase: Boolean = false) = TxConf(txid, 3, false, 10_000, coinbase = coinbase, foreignOuts = listOf("x"))

    @Test fun sendsSayWhereTheyWent() {
        assertEquals(listOf(EXTERNAL), MovementTags.classify(send(id('1'), listOf("x9")), HOT, src))
        assertEquals(listOf(SELF), MovementTags.classify(send(id('2'), emptyList()), HOT, src))
        assertEquals(listOf(WATCH), MovementTags.classify(send(id('3'), listOf("w2")), HOT, src))
        assertEquals(listOf(EXTERNAL), MovementTags.classify(send(id('3'), listOf("j1")), HOT, src))
        // a payment with change to a watch-only address of the phone and one to an outsider
        assertEquals(listOf(WATCH, EXTERNAL), MovementTags.classify(send(id('3'), listOf("w1", "x")), HOT, src))
        assertEquals(listOf(LIGHTNING), MovementTags.classify(send(id('a'), listOf("ln-node")), HOT, src))
        assertEquals(listOf(ARK), MovementTags.classify(send(id('b'), listOf("ark-board")), HOT, src))
    }

    @Test fun poolsAndCoinJoinsSayTheWayNotTheOtherPeople() {
        assertEquals(listOf(CJ, EXTERNAL), MovementTags.classify(send(id('c'), listOf("p1", "p2")), HOT, src))
        assertEquals(listOf(JB, EXTERNAL), MovementTags.classify(send(id('d'), listOf("m1", "m2")), HOT, src))
        assertEquals(listOf(CJ, WATCH), MovementTags.classify(send(id('c'), listOf("p1", "w1")), HOT, src))
    }

    /** 1.8.10: a send through a CoinJoin or a pool says where it went (the destination) and the way, together. */
    @Test fun mixedSendsSayTheDestinationAndTheWay() {
        val d = src.copy(
            lightningScripts = setOf("ln1"),
            dests = mapOf(id('d') to setOf("ln1"), id('c') to setOf("h1"), id('e') to setOf("j1"), id('f') to setOf("w2"), id('g') to setOf("x7")),
            joinblaket = setOf(id('d'), id('e'), id('f'), id('g')), pools = setOf(id('c'), id('e')),
        )
        // HOT -> LIGHTNING through JoinBlaket (Kilombino's case): LIGHTNING and JB, not JB alone
        assertEquals(listOf(JB, LIGHTNING), MovementTags.classify(send(id('d'), listOf("m1", "ln1", "m2")), HOT, d))
        // a pool back into the same wallet
        assertEquals(listOf(CJ, SELF), MovementTags.classify(send(id('c'), listOf("p1", "p2")), HOT, d))
        assertEquals(listOf(JB, EXTERNAL), MovementTags.classify(send(id('e'), listOf("m1")), HOT, d.copy(pools = emptySet())))
        assertEquals(listOf(JB, WATCH), MovementTags.classify(send(id('f'), listOf("m1", "w2")), HOT, d))
        // to an outsider through JoinBlaket: EXTERNAL and JB
        assertEquals(listOf(JB, EXTERNAL), MovementTags.classify(send(id('g'), listOf("m1", "x7")), HOT, d))
        // ARK seen by the Ark wallet, through a CoinJoin
        val ark = d.copy(ark = setOf(id('g')))
        assertEquals(listOf(JB, ARK), MovementTags.classify(send(id('g'), listOf("m1", "x7")), HOT, ark))
        // with no destination kept (made before 1.8.10), the Lightning FUND address among the outputs is enough
        val old = src.copy(lightningScripts = setOf("ln1"))
        assertEquals(listOf(JB, LIGHTNING), MovementTags.classify(send(id('d'), listOf("m1", "ln1")), HOT, old))
        // and a plain send to the node's FUND address, before the Lightning tab looked
        assertEquals(listOf(LIGHTNING), MovementTags.classify(send(id('1'), listOf("ln1")), HOT, old))
    }

    @Test fun mixedMoneyInSaysWhereItCameFromAndTheWay() {
        val d = src.copy(joinblaket = setOf(id('d'), id('8')))
        // into JAM from HOT through JoinBlaket: HOT and JB
        val hotSent = d.copy(ownTxs = mapOf(HOT to mapOf(id('8') to -9_000L)))
        assertEquals(listOf(JB, HOT), MovementTags.classify(recv(id('8')), JAM, hotSent))
        // from outside the phone through a CoinJoin
        assertEquals(listOf(JB, EXTERNAL), MovementTags.classify(recv(id('d')), JAM, d))
        assertEquals(listOf(CJ), MovementTags.classify(recv(id('c')), HOT, d))
    }

    /** 1.8.10: the Lightning tab's FUND list (the node's on-chain wallet) and PAY/INVOICE lists get chips too. */
    @Test fun lightningListsSayWhereMoneyCameFromAndWent() {
        val d = src.copy(ownTxs = mapOf(HOT to mapOf(id('1') to -50_000L, id('2') to 30_000L), JAM to mapOf(id('3') to -20_000L)),
            joinblaket = setOf(id('3')), pools = setOf(id('4')), ark = setOf(id('5')))
        assertEquals(listOf(HOT), MovementTags.lightningChain(id('1'), 49_800, "", d))
        assertEquals(listOf(HOT), MovementTags.lightningChain(id('2'), -30_200, "", d))
        assertEquals(listOf(JB, EXTERNAL), MovementTags.lightningChain(id('3'), 19_000, "", d))
        assertEquals(listOf(CJ), MovementTags.lightningChain(id('4'), 10_000, "", d))
        assertEquals(listOf(ARK), MovementTags.lightningChain(id('5'), -8_000, "", d))
        assertEquals(listOf(EXTERNAL), MovementTags.lightningChain(id('6'), 7_000, "", d))
        assertEquals(listOf(SELF), MovementTags.lightningChain(id('7'), -100_000, "0:openchannel:shortchanid-0", d))
        assertEquals(listOf(SELF), MovementTags.lightningChain(id('8'), 99_000, "0:closechannel:shortchanid-1", d))
        assertEquals(listOf(EXTERNAL), MovementTags.lightningChain(id('9'), 0, "external-close", d))
        // payments: a Kiloswap swap to the hot wallet's address says HOT; anything else is outside
        assertEquals(listOf(LIGHTNING, HOT), MovementTags.lightningPayment("ab", src, mapOf("ab" to "h1")))
        assertEquals(listOf(LIGHTNING, EXTERNAL), MovementTags.lightningPayment("cd", src, mapOf("ab" to "h1")))
        assertEquals(listOf(LIGHTNING, EXTERNAL), MovementTags.lightningPayment(null, src))
    }

    /** 1.8.12 (Kilombino TG 20335): POOL and JOINBLAKET in their colours, and every mixed send has a destination. */
    @Test fun poolAndJoinBlaketChipsAndAlwaysADestination() {
        assertEquals("POOL", MovementTags.label(CJ))
        assertEquals("JOINBLAKET", MovementTags.label(JB))
        assertEquals("EXTERNAL", MovementTags.label(EXTERNAL))
        assertEquals(0xFF278BF5, MovementTags.colorOf(CJ))   // Kilojoin's blue
        assertEquals(0xFF34D399, MovementTags.colorOf(JB))   // JoinBlaket's green
        assertEquals(0xFF2EC4B6, MovementTags.colorOf(JAM))
        assertEquals(0xFFF5B83D, MovementTags.colorOf(LIGHTNING))
        // every chip its own colour
        val all = listOf(CJ, JB, HOT, WATCH, EXTERNAL, SELF, LIGHTNING, ARK, MINING)
        assertEquals(all.size, all.map(MovementTags::colorOf).toSet().size)
        // a pool that only cost the fee (its mixed outputs came back): SELF + POOL, even with no destination kept
        val feeOnly = TxConf(id('c'), 3, false, -1_200, fee = 1_200, foreignOuts = listOf("p1", "p2"))
        assertEquals(listOf(CJ, SELF), MovementTags.classify(feeOnly, HOT, src))
        // what Kilombino saw: a round from HOT into the JM wallet
        val toJam = src.copy(dests = mapOf(id('c') to setOf("j1")))
        assertEquals(listOf(CJ, EXTERNAL), MovementTags.classify(send(id('c'), listOf("p1")), HOT, toJam))
        assertEquals(listOf("POOL", "EXTERNAL"), MovementTags.classify(send(id('c'), listOf("p1")), HOT, toJam).map(MovementTags::label))
        // a pool's output paid for by the JoinMarket wallet: outside the phone's wallets now, so just POOL
        val fromJam = src.copy(ownTxs = mapOf(JAM to mapOf(id('c') to -50_000L)))
        assertEquals(listOf(CJ), MovementTags.classify(recv(id('c')), HOT, fromJam))
        // no send of the HOT wallet is left without a destination chip
        for (t in listOf(send(id('c'), listOf("p1")), send(id('d'), listOf("m1")), send(id('d'), null), feeOnly)) {
            val tags = MovementTags.classify(t, HOT, src)
            assertTrue(tags.toString(), tags.any { it !in setOf(CJ, JB) })
        }
    }

    /**
     * 1.8.12b (Kilombino TG 20349), his HOT tab top to bottom: never JAM (the JoinMarket wallet is the
     * one JoinBlaket runs on, its addresses are outside for the HOT wallet), the way first, then where.
     */
    @Test fun kilombinosHotTab() {
        val k = MovementTags.Sources(
            ownScripts = mapOf(HOT to setOf("h1"), WATCH to setOf("w1"), JAM to setOf("j1", "j2")),
            ownTxs = mapOf(JAM to mapOf(id('1') to 312_688_000L, id('3') to 99_999_000L), WATCH to mapOf(id('8') to -151_423_900L)),
            pools = setOf(id('1'), id('3'), id('4')), joinblaket = setOf(id('2')), lightning = setOf(id('6')), lightningScripts = setOf("ln1"),
            dests = mapOf(id('4') to setOf("j2")),
        )
        // 1, 3: a pool, its outputs unknown, the JoinMarket wallet saw money in: POOL EXTERNAL (was JAM POOL)
        assertEquals(listOf(CJ, EXTERNAL), MovementTags.classify(TxConf(id('1'), 98, false, -312_688_340), HOT, k))
        assertEquals(listOf(CJ, EXTERNAL), MovementTags.classify(TxConf(id('3'), 220, false, -99_999_226), HOT, k))
        // 4: a pool whose kept destination is an address the JoinMarket wallet also tracks: POOL EXTERNAL
        assertEquals(listOf(CJ, EXTERNAL), MovementTags.classify(TxConf(id('4'), 246, false, -55_025_024), HOT, k))
        // 2: JoinBlaket to Lightning, the phone's JoinMarket wallet one of the makers: JOINBLAKET LIGHTNING (was JAM LIGHTNING JOINBLAKET)
        assertEquals(listOf(JB, LIGHTNING),
            MovementTags.classify(TxConf(id('2'), 105, false, -111_048_380, fee = 1_380, foreignOuts = listOf("m1", "j1", "ln1")), HOT, k))
        // 5, 7: fee only: SELF
        assertEquals(listOf(SELF), MovementTags.classify(TxConf(id('5'), 322, false, -209, fee = 209, foreignOuts = emptyList()), HOT, k))
        // 6: LIGHTNING; 8: from the watch-only wallet
        assertEquals(listOf(LIGHTNING), MovementTags.classify(TxConf(id('6'), 574, false, -30_000_493, fee = 493, foreignOuts = listOf("x")), HOT, k))
        assertEquals(listOf(WATCH), MovementTags.classify(TxConf(id('8'), 770, false, 151_423_772, foreignOuts = listOf("x")), HOT, k))
        // never a JAM chip, anywhere
        for (id0 in listOf('1', '2', '3', '4', '5', '6', '8')) for (w in listOf(HOT, WATCH))
            assertFalse(MovementTags.classify(TxConf(id(id0), 3, false, -10_000, fee = 200, foreignOuts = listOf("j1")), w, k).contains(JAM))
    }

    @Test fun moneyInSaysWhereItCameFrom() {
        assertEquals(listOf(MINING), MovementTags.classify(recv(id('9'), coinbase = true), HOT, src))
        assertEquals(listOf(CJ), MovementTags.classify(recv(id('c')), HOT, src))
        assertEquals(listOf(LIGHTNING), MovementTags.classify(recv(id('a')), HOT, src))
        assertEquals(listOf(ARK), MovementTags.classify(recv(id('b')), HOT, src))
        assertEquals(listOf(EXTERNAL), MovementTags.classify(recv(id('8')), HOT, src))
        assertEquals(listOf(EXTERNAL), MovementTags.classify(recv(id('5')), HOT, src))
    }

    @Test fun theWatchWalletSeesTheHotWalletAndItselfIsNeverATag() {
        assertEquals(listOf(HOT), MovementTags.classify(send(id('3'), listOf("h1")), WATCH, src))
        // its own addresses are not "another wallet"
        assertEquals(listOf(EXTERNAL), MovementTags.classify(send(id('3'), listOf("w1")), WATCH, src))
        // outputs unknown: the same transaction seen as money in by another wallet of the phone
        assertEquals(listOf(WATCH), MovementTags.classify(send(id('7'), null), HOT, src))
        assertTrue(MovementTags.classify(TxConf(id('1'), 0, true, null), HOT, src).isEmpty())
    }

    @Test fun roundsAreDoneFromTheFirstConfirmation() {
        val b = PoolSession.Phase.BROADCAST
        assertFalse(RoundView.done(b, 0, ""))
        assertTrue(RoundView.done(b, 1, ""))
        assertEquals(PoolSession.Phase.CONFIRMED, RoundView.shown(b, 2, ""))
        assertEquals(b, RoundView.shown(b, 3, PoolSession.NOT_SENT + " (x)"))
        assertTrue(RoundView.done(PoolSession.Phase.CONFIRMED, 6, ""))
        assertEquals(PoolSession.Phase.OPEN, RoundView.shown(PoolSession.Phase.OPEN, 0, ""))
        assertEquals("Done · Confirmed · 1 conf", RoundView.confirmedLabel(1))
        assertEquals("Done · Confirmed", RoundView.confirmedLabel(PoolSession.DEPTH))
        // the session itself still waits for 6 (coins reused only then)
        assertEquals(6, PoolSession.DEPTH)
    }

    @Test fun theMinimumIsNeverCutOff() {
        assertEquals("2/5 · min 3 people", RoundView.peopleLine(2, 5, 3))
        assertEquals("2/5 · min 3", RoundView.peopleShort(2, 5, 3))
        val dir = listOf(File("src/main/assets/i18n"), File("app/src/main/assets/i18n"), File("../app/src/main/assets/i18n")).first { it.isDirectory }
        I18n.loader = { l -> File(dir, "$l.json").takeIf { it.exists() }?.readText() }
        I18n.lang.value = I18n.ES
        assertEquals("2/5 · mín. 3 personas", I18n.tr(RoundView.peopleLine(2, 5, 3)))
        assertEquals("Enviado · esperando confirmación", I18n.tr(RoundView.AWAITING))
        assertEquals("Hecho · Confirmado · 1 conf.", I18n.tr(RoundView.confirmedLabel(1)))
        assertEquals("MINERÍA", I18n.tr("MINING"))
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = org.json.JSONObject(File(dir, "$l.json").readText())
            listOf("awaiting confirmation", "Done", "{0} conf", "min {0} people", "min {0}", "MINING", "SELF", "EXTERNAL", "POOL")
                .forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k)) }
        }
        I18n.lang.value = I18n.EN
    }
}
