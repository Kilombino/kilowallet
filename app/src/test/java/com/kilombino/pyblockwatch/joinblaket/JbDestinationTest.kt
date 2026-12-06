package com.kilombino.pyblockwatch.joinblaket

import com.kilombino.pyblockwatch.crypto.Address
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [JbDestination] (1.7.1): PAY THROUGH JOINBLAKET takes any plain address, warns for every kind
 * but a single-key bc1q, refuses silent payments and user@domain names; [Fees.extraOutputVbytes]
 * gives the size its output adds over a P2WPKH one.
 */
class JbDestinationTest {
    private val p2wpkh = "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"
    private val p2wsh = "bc1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qccfmv3"
    private val p2tr = "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0"
    private val p2sh = "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"
    private val p2pkh = "1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2"

    @Test fun everyPlainAddressKind() {
        assertEquals(JbDestination.P2WPKH, JbDestination.of(p2wpkh))
        assertEquals(JbDestination.P2WSH, JbDestination.of(p2wsh))
        assertEquals(62, p2wsh.length) // the 62-character bc1q that 1.7.0 refused
        assertEquals(JbDestination.P2TR, JbDestination.of(p2tr))
        assertEquals(JbDestination.P2SH, JbDestination.of(p2sh))
        assertEquals(JbDestination.P2PKH, JbDestination.of(p2pkh))
        assertEquals(JbDestination.P2WSH, JbDestination.of("  ${p2wsh.uppercase()} "))
    }

    @Test fun onlySingleKeyBc1qBlendsIn() {
        assertFalse(JbDestination.P2WPKH.standsOut)
        for (k in listOf(JbDestination.P2WSH, JbDestination.P2TR, JbDestination.P2SH, JbDestination.P2PKH)) assertTrue(k.name, k.standsOut)
    }

    @Test fun notPlainAddresses() {
        assertNull(JbDestination.of("sp1qqgste7k9hx0qftg6qmwlkqtwuy6cycyavzmzj85c6qdfhjdpdjtdgqjuexzk6murw56suy3e0rd2cgqvycxttddwsvgxe2usfpxumr70xc9pkqwv"))
        assertNull(JbDestination.of("satoshi@example.com"))
        assertNull(JbDestination.of("₿satoshi@example.com"))
        assertNull(JbDestination.of("lnbc1u1p3xnhl2pp5"))
        assertNull(JbDestination.of(p2wpkh.dropLast(1) + "5")) // bad checksum
        assertNull(JbDestination.of(""))
    }

    @Test fun outputSizes() {
        fun spk(a: String) = Address.decodeToScriptPubKey(a)
        assertEquals(31L, Fees.outputVbytes(spk(p2wpkh)))
        assertEquals(43L, Fees.outputVbytes(spk(p2wsh)))
        assertEquals(43L, Fees.outputVbytes(spk(p2tr)))
        assertEquals(32L, Fees.outputVbytes(spk(p2sh)))
        assertEquals(34L, Fees.outputVbytes(spk(p2pkh)))
        assertEquals(listOf(0L, 12L, 12L, 1L, 3L), listOf(p2wpkh, p2wsh, p2tr, p2sh, p2pkh).map { Fees.extraOutputVbytes(spk(it)) })
        // the estimate grows by exactly the extra bytes, and the fee with it
        assertEquals(Fees.vsizeEstimate(3, 5) + 12, Fees.vsizeEstimate(3, 5, 12))
        assertEquals(Fees.txFee(3, 5, 2.0) + 24, Fees.txFee(3, 5, 2.0, 12))
    }
}
