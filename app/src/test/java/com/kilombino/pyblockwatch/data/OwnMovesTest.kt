package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.ui.MovementTags
import com.kilombino.pyblockwatch.ui.MovementTags.CJ
import com.kilombino.pyblockwatch.ui.MovementTags.EXTERNAL
import com.kilombino.pyblockwatch.ui.MovementTags.HOT
import com.kilombino.pyblockwatch.ui.MovementTags.JAM
import com.kilombino.pyblockwatch.ui.MovementTags.JB
import com.kilombino.pyblockwatch.ui.MovementTags.LIGHTNING
import com.kilombino.pyblockwatch.ui.MovementTags.SELF
import com.kilombino.pyblockwatch.ui.MovementTags.WATCH
import com.kilombino.pyblockwatch.data.TxConf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 1.8.13 (Kilombino TG 20427): a move between two wallets of the phone is one notification. */
class OwnMovesTest {
    private val src = MovementTags.Sources(
        ownScripts = mapOf(HOT to setOf("h1", "h2"), WATCH to setOf("w1", "w2"), JAM to setOf("j1")),
        lightningScripts = setOf("ln1"),
    )

    @Test fun aSendThatStayedOnThePhone() {
        assertEquals(listOf(HOT), OwnMoves.outgoing(listOf(HOT), WATCH))
        assertEquals(listOf(WATCH), OwnMoves.outgoing(listOf(WATCH), HOT))
        assertEquals(listOf(LIGHTNING), OwnMoves.outgoing(listOf(LIGHTNING), HOT))
        assertEquals(listOf(HOT, LIGHTNING), OwnMoves.outgoing(listOf(HOT, LIGHTNING), WATCH))
        // any of it outside, or through a pool / JoinBlaket (they tell those), or only within itself: a plain send
        assertNull(OwnMoves.outgoing(listOf(HOT, EXTERNAL), WATCH))
        assertNull(OwnMoves.outgoing(listOf(CJ, HOT), WATCH))
        assertNull(OwnMoves.outgoing(listOf(JB, LIGHTNING), HOT))
        assertNull(OwnMoves.outgoing(listOf(SELF), HOT))
        assertNull(OwnMoves.outgoing(emptyList(), HOT))
    }

    @Test fun whichWalletPaidIt() {
        // every input one other wallet's
        assertEquals(WATCH, OwnMoves.sourceOf(listOf("w1", "w2"), HOT, src))
        assertEquals(HOT, OwnMoves.sourceOf(listOf("h1"), LIGHTNING, src))
        assertEquals(HOT, OwnMoves.sourceOf(listOf("h2"), WATCH, src))
        // the node's own coins paying the HOT wallet
        assertEquals(LIGHTNING, OwnMoves.sourceOf(listOf("ln1"), HOT, src))
        // a stranger's coin among them, an input not on the phone, two wallets, JoinBlaket's wallet: from outside
        assertNull(OwnMoves.sourceOf(listOf("w1", "x"), HOT, src))
        assertNull(OwnMoves.sourceOf(listOf("w1", null), HOT, src))
        assertNull(OwnMoves.sourceOf(listOf("w1", "h1"), LIGHTNING, src))
        assertNull(OwnMoves.sourceOf(listOf("j1"), HOT, src))
        assertNull(OwnMoves.sourceOf(emptyList(), HOT, src))
        // its own coins are not "another wallet"
        assertNull(OwnMoves.sourceOf(listOf("h1"), HOT, src))
    }

    @Test fun watchToHotSaysHotOnTheWayOut() {
        // the WATCH send to a fresh HOT address (known from HOT's keys, in ownScripts): the chip is HOT, not EXTERNAL
        val t = TxConf("f".repeat(64), 0, true, -150_000_209, fee = 209, foreignOuts = listOf("h2"))
        val chips = MovementTags.classify(t, WATCH, src)
        assertEquals(listOf(HOT), chips)
        assertEquals(listOf(HOT), OwnMoves.outgoing(chips, WATCH))
        assertEquals(150_000_000L, t.sent)
    }

    @Test fun titleWithTheChipsWords() {
        assertEquals("WATCH → HOT", OwnMoves.title(WATCH, listOf(HOT)))
        assertEquals("HOT → LIGHTNING", OwnMoves.title(HOT, listOf(LIGHTNING)))
        assertEquals(OpenTab.BTC_HOT, OwnMoves.tab(com.kilombino.pyblockwatch.chain.Chain.BLAKE2B, listOf(HOT)))
        assertEquals(OpenTab.LIGHTNING, OwnMoves.tab(com.kilombino.pyblockwatch.chain.Chain.BLAKE2B, listOf(LIGHTNING)))
    }
}
