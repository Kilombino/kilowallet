package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.data.TxConf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A send shows what went to the recipient with the fee apart; without a known fee, the total as before. */
class MovementAmountTest {
    private fun s(x: String) = x.replace(' ', ' ')

    @Test fun sendWithKnownFee() {
        val t = TxConf("aa", 3, false, amount = -50_210, fee = 210)
        assertEquals(50_000L, t.sent)
        assertEquals("−50 000 sats · fee 210", s(movementAmount(t, "sats")))
    }

    @Test fun sendWithUnknownFeeKeepsTheTotal() {
        val t = TxConf("bb", 1, false, amount = -50_210, fee = null)   // a foreign input (coinjoin)
        assertNull(t.sent)
        assertEquals("−50 210 sats · fee incl.", s(movementAmount(t, "sats")))
    }

    @Test fun receiveUnchanged() {
        assertEquals("+12 000 sats", s(movementAmount(TxConf("cc", 0, true, amount = 12_000, fee = 150), "sats")))
        assertNull(TxConf("cc", 0, true, amount = 12_000, fee = 150).sent)
    }

    @Test fun moveBetweenOwnAddresses() {
        val t = TxConf("dd", 6, false, amount = -300, fee = 300)
        assertEquals(0L, t.sent)
        assertEquals("−300 sats · fee only (to your own addresses)", s(movementAmount(t, "sats")))
    }
}
