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
        assertEquals(listOf(JAM), MovementTags.classify(send(id('3'), listOf("j1")), HOT, src))
        // a payment with change to a watch-only address of the phone and one to an outsider
        assertEquals(listOf(WATCH, EXTERNAL), MovementTags.classify(send(id('3'), listOf("w1", "x")), HOT, src))
        assertEquals(listOf(LIGHTNING), MovementTags.classify(send(id('a'), listOf("ln-node")), HOT, src))
        assertEquals(listOf(ARK), MovementTags.classify(send(id('b'), listOf("ark-board")), HOT, src))
    }

    @Test fun poolsAndCoinJoinsSayTheWayNotTheOtherPeople() {
        assertEquals(listOf(CJ), MovementTags.classify(send(id('c'), listOf("p1", "p2")), HOT, src))
        assertEquals(listOf(JB), MovementTags.classify(send(id('d'), listOf("m1", "m2")), HOT, src))
        assertEquals(listOf(WATCH, CJ), MovementTags.classify(send(id('c'), listOf("p1", "w1")), HOT, src))
    }

    @Test fun moneyInSaysWhereItCameFrom() {
        assertEquals(listOf(MINING), MovementTags.classify(recv(id('9'), coinbase = true), HOT, src))
        assertEquals(listOf(POOL, CJ), MovementTags.classify(recv(id('c')), HOT, src))
        assertEquals(listOf(LIGHTNING), MovementTags.classify(recv(id('a')), HOT, src))
        assertEquals(listOf(ARK), MovementTags.classify(recv(id('b')), HOT, src))
        assertEquals(listOf(JAM), MovementTags.classify(recv(id('8')), HOT, src))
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
