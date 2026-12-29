package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.chain.NodeEndpoint
import com.kilombino.pyblockwatch.ln.Lnd
import com.kilombino.pyblockwatch.ui.i18n.I18n
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** 1.8.6: the server's state said truthfully, a resize's depth from the wallet's own server, and their texts. */
class Release186Test {
    private val dir = listOf(File("src/main/assets/i18n"), File("app/src/main/assets/i18n"), File("../app/src/main/assets/i18n")).first { it.isDirectory }

    @Before fun tables() {
        I18n.loader = { l -> File(dir, "$l.json").takeIf { it.exists() }?.readText() }
    }

    private fun splice(state: String, confs: Int = 0, lock: Int = 6, we: Boolean = false, peer: Boolean = false, dead: Boolean = false) =
        Lnd.Splice(state, 748_816, "40".repeat(32), confs, lock, dead, "in_mempool", 1_348_816, 478, we, peer, "40".repeat(32) + ":0")

    /**
     * The report: the phone's node (neutrino) says "broadcast", 0 confirmations, for a resize the explorer
     * shows confirmed. The wallet's own server's count is shown instead, and SPEED UP goes away.
     */
    @Test fun aResizeConfirmedOnChainIsNotShownAsWaiting() {
        val sp = splice("broadcast")
        assertTrue(spliceUnconfirmed(sp, null))
        assertTrue(spliceUnconfirmed(sp, 0))
        assertEquals("Waiting for its first confirmation. The channel works meanwhile.", spliceLines(sp, null).second)
        assertFalse(spliceUnconfirmed(sp, 3))
        assertEquals("3/6 confirmations. The channel works meanwhile.", spliceLines(sp, 3).second)
        // The report's case later on: deeper than this node's depth, not locked in yet.
        assertEquals("17 confirmations. Waiting for both nodes to lock it in; the channel works meanwhile.", spliceLines(sp, 17).second)
        assertEquals("Resizing+748816→1348816sats", spliceLines(sp, 3).first.filter { it.isLetterOrDigit() || it in "+→" })
        // Locked in by this node, the other one not yet: said so, whatever the count.
        assertEquals("Confirmed. Waiting for the other node to lock it in (it may wait for more confirmations).",
            spliceLines(splice("confirmed", we = true), 7).second)
        assertTrue(spliceLines(splice("broadcast", dead = true), null).first.startsWith("Resize failed"))
        assertFalse(spliceUnconfirmed(splice("broadcast", dead = true), null))
        // The node's own count, when it has one, is never lowered by a server that lags.
        assertEquals("5/6 confirmations. The channel works meanwhile.", spliceLines(splice("confirmed", confs = 5), 2).second)
    }

    @Test fun whichServerIsNotAnswering() {
        assertEquals("Your Electrum server 192.168.1.20:50001 isn't answering.",
            ServerStatus.notAnswering(NodeEndpoint("192.168.1.20", 50001, isCustom = true)))
        assertEquals("Kilombino's server isn't answering.", ServerStatus.notAnswering(NodeEndpoint("fulcrum.kilombino.com", 17717)))
        assertNull(ServerStatus.answered(ChainState()))
        assertEquals("Not answering now: the balance shown is the last one seen.", ServerStatus.answered(ChainState(unreachable = "timed out")))
        assertTrue(ServerStatus.answered(ChainState(answeredAt = 1_798_569_394_000))!!.startsWith("Answered at "))
    }

    @Test fun theNewTextsInEveryLanguage() {
        val keys = listOf("Your node isn't answering.", "Your Electrum server {0} isn't answering.", "Kilombino's server isn't answering.",
            "Not answering now: the balance shown is the last one seen.", "Answered at {0}.", "Its last answer was at {0}.",
            "It hasn't answered since the app opened.", "Only this server is used, never another one instead.",
            "Resizing {0} → {1} sats", "{0}/{1} confirmations. The channel works meanwhile.", "{0} confirmations. The channel works meanwhile.",
            "Waiting for its first confirmation. The channel works meanwhile.",
            "Confirmed. Waiting for the other node to lock it in (it may wait for more confirmations).",
            com.kilombino.pyblockwatch.roblo.RobloLn.PENDING,
            "the time to sign is over: nothing was signed", "the transaction changed since you checked it: nothing was signed")
        for (l in I18n.LANGUAGES.map { it.first }.filter { it != I18n.EN }) {
            val o = JSONObject(File(dir, "$l.json").readText())
            keys.forEach { k -> assertTrue("$l lacks \"$k\"", o.has(k) && o.getString(k) != k) }
        }
        I18n.lang.value = I18n.ES
        assertEquals("Tu servidor Electrum 192.168.1.20:50001 no responde.", I18n.tr("Your Electrum server 192.168.1.20:50001 isn't answering."))
        assertEquals("3/6 confirmaciones. Mientras, el canal funciona.", I18n.tr("3/6 confirmations. The channel works meanwhile."))
        I18n.lang.value = I18n.EN
    }
}
