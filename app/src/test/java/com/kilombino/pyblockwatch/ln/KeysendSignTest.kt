package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.ui.LnSign
import com.kilombino.pyblockwatch.ui.lnLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.8.13: keysend payments in the history (with their message), and the sign / verify texts. */
class KeysendSignTest {
    private fun htlc(vararg records: Pair<Long, ByteArray>) =
        Pb().apply { records.forEach { (k, v) -> msg(9, Pb().int(1, k).bytes(2, v)) } }

    @Test fun keysendWithItsMessage() {
        val inv = Pb().string(1, "").int(5, 0).bool(25, true)
            .msg(22, htlc(5482373484L to ByteArray(32), Lnd.KEYSEND_MESSAGE to "thanks for the beer 🍺".toByteArray()))
        val (ks, msg) = Lnd.spontaneous(PbMsg.parse(inv.build()))
        assertTrue(ks)
        assertEquals("thanks for the beer 🍺", msg)
        assertEquals("keysend · “thanks for the beer 🍺”", lnLabel(Lnd.Invoice("", 0, 2100, 0, 0, 1, true, msg)))
        assertEquals("keysend", lnLabel(Lnd.Invoice("", 0, 2100, 0, 0, 1, true, null)))
    }

    @Test fun ampAndPlainInvoices() {
        // AMP (is_amp=27) counts as a spontaneous payment too; with no message record, none
        val (ks, msg) = Lnd.spontaneous(PbMsg.parse(Pb().bool(27, true).msg(22, htlc(1L to byteArrayOf(1))).build()))
        assertTrue(ks); assertNull(msg)
        val (ks2, _) = Lnd.spontaneous(PbMsg.parse(Pb().string(1, "coffee").int(5, 1000).build()))
        assertFalse(ks2)
        assertEquals("coffee", lnLabel(Lnd.Invoice("coffee", 1000, 1000, 0, 0, 1)))
        assertEquals("invoice", lnLabel(Lnd.Invoice("", 1000, 1000, 0, 0, 1)))
        // a message that isn't text is not shown
        val (_, bad) = Lnd.spontaneous(PbMsg.parse(Pb().bool(25, true).msg(22, htlc(Lnd.KEYSEND_MESSAGE to byteArrayOf(0xff.toByte(), 0xfe.toByte()))).build()))
        assertNull(bad)
    }

    @Test fun verdicts() {
        val me = "02" + "a".repeat(64); val other = "03" + "b".repeat(64)
        assertEquals("Not valid: this signature does not sign this message.", LnSign.verdict(false, "", null, me))
        assertEquals("Valid: signed by this node ($me).", LnSign.verdict(true, me, "Kilowallet", me))
        assertEquals("Valid: signed by Kilombino ($other).", LnSign.verdict(true, other, "Kilombino", me))
        assertEquals("Valid: signed by the node $other.", LnSign.verdict(true, other, null, me))
    }
}
