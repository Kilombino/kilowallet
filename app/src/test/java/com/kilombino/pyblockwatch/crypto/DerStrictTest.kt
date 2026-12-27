package com.kilombino.pyblockwatch.crypto

import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/** 1.8.1: every signature read from outside (PSBT, Kilojoin peers, JoinMarket) is strict DER (BIP-66). */
class DerStrictTest {
    private fun h(s: String) = Hashes.hexToBytes(s.replace(" ", ""))
    private val r32 = "7f" + "11".repeat(31)
    private val s32 = "22".repeat(32)
    private val good = h("30 44 02 20 $r32 02 20 $s32")

    private fun refused(hex: String) =
        assertTrue("accepted: $hex", runCatching { Ecdsa.parseDerStrict(h(hex)) }.isFailure)

    @Test fun ourOwnSignaturesRoundTrip() {
        repeat(30) { i ->
            val sig = Ecdsa.sign(BigInteger.valueOf(1234L + i), Hashes.sha256(byteArrayOf(i.toByte())))
            val der = Ecdsa.der(sig)
            val back = Ecdsa.parseDerStrict(der)
            assertEquals(sig.r, back.r); assertEquals(sig.s, back.s); assertTrue(Ecdsa.isLowS(back))
            assertEquals(der.toHex(), Psbt.der(der).let { Ecdsa.der(it) }.toHex())
        }
        Ecdsa.parseDerStrict(good)
        // A high r with its 0x00 pad is fine (33 bytes).
        Ecdsa.parseDerStrict(h("30 45 02 21 00 ${"80" + "11".repeat(31)} 02 20 $s32"))
    }

    @Test fun laxAndMalformedEncodingsAreRefused() {
        refused("30 45 02 20 $r32 02 20 $s32")                      // total length says one more
        refused("30 44 02 20 $r32 02 20 $s32 00")                   // trailing byte
        refused("31 44 02 20 $r32 02 20 $s32")                      // not a SEQUENCE
        refused("30 44 03 20 $r32 02 20 $s32")                      // r not an INTEGER
        refused("30 44 02 20 $r32 03 20 $s32")                      // s not an INTEGER
        refused("30 45 02 21 00 $r32 02 20 $s32")                   // r padded with a needless 0x00
        refused("30 45 02 20 $r32 02 21 00 $s32")                   // s padded with a needless 0x00
        refused("30 44 02 20 ${"80" + "11".repeat(31)} 02 20 $s32") // negative r (high bit, no pad)
        refused("30 44 02 20 $r32 02 20 ${"80" + "22".repeat(31)}") // negative s
        refused("30 25 02 00 02 21 00 ${"80" + "22".repeat(31)}")   // zero-length r
        refused("30 06 02 01 00 02 01 01")                          // r = 0
        refused("30 06 02 01 01 02 01 00")                          // s = 0
        refused("30 44 02 30 $r32 02 20 $s32")                      // r length past the end
        refused("30 06 02 01 01 02")                                // cut short
        refused("30")                                               // far too short
        // r = N: out of range.
        refused("30 45 02 21 00 ${Secp256k1.N.toString(16)} 02 20 $s32")
        // 73 bytes of DER: longer than any real signature.
        refused("30 47 02 22 00 00 ${r32} 02 21 00 ${"80" + "22".repeat(31)}")
    }

    @Test fun psbtAndPeersUseTheStrictReader() {
        assertTrue(runCatching { Psbt.der(h("30 45 02 21 00 $r32 02 20 $s32")) }.isFailure)
        assertTrue(runCatching { com.kilombino.pyblockwatch.coinjoin.CoinjoinTx.parseDer(h("30 45 02 21 00 $r32 02 20 $s32")) }.isFailure)
        assertNull(com.kilombino.pyblockwatch.joinblaket.JmSig.parseStrictDer(h("30 45 02 21 00 $r32 02 20 $s32")))
        // JoinMarket also wants low S.
        val highS = Secp256k1.N.subtract(BigInteger.ONE)
        val hs = Ecdsa.der(Ecdsa.Signature(BigInteger("7f" + "11".repeat(31), 16), highS))
        assertTrue(runCatching { Ecdsa.parseDerStrict(hs) }.isSuccess)
        assertFalse(Ecdsa.isLowS(Ecdsa.parseDerStrict(hs)))
        assertNull(com.kilombino.pyblockwatch.joinblaket.JmSig.parseStrictDer(hs))
    }
}
