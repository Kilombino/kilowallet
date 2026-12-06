package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import com.kilombino.pyblockwatch.crypto.Secp256k1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/**
 * The reverse swap output and its claim, against vectors from Kiloswap's guard (Go, btcd's musig2
 * and txscript: /opt/kiloswap/guard/internal/swapscript): keys sha256("server") and sha256("user"),
 * preimage sha256("preimage"). The claim below was run through btcd's script engine (VALID).
 */
class SwapScriptTest {
    private fun h(s: String) = Hashes.sha256(s.toByteArray())
    private val serverPriv = BigInteger(1, h("server"))
    private val userPriv = BigInteger(1, h("user"))
    private val server = Secp256k1.compress(Secp256k1.multiply(serverPriv, Secp256k1.G))
    private val user = Secp256k1.compress(Secp256k1.multiply(userPriv, Secp256k1.G))
    private val preimage = h("preimage")
    private val paymentHash = Hashes.sha256(preimage)

    // timeout, server, user, pkScript, claim leaf, refund leaf, claim control block (from the guard's Build)
    private val vectors = """
984500 023af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55 02d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86 51200993b85143c0336187a7eed1fd47c2d919a67a57126ad47c80d68105a1619350 82012088a914249ea89737caf7d83e69d7a4b2c734e2e70ecb088820d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86ac 203af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55ad03b4050fb1 c01ef083b35bee6af8e118163e3328ba5fd3f5fd2117efe14171b3e34b7ff03efda3436880e7d9bcbcda57b6c0495043ac87933ae990ebeadde1cff9cefea26828
16 023af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55 02d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86 5120454ada7a5ff3642a17e399a4cd779cf33722246f5e49df8008f7ce6130d6c594 82012088a914249ea89737caf7d83e69d7a4b2c734e2e70ecb088820d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86ac 203af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55ad60b1 c11ef083b35bee6af8e118163e3328ba5fd3f5fd2117efe14171b3e34b7ff03efd478fa7c5bd724e6b7c65e7fbca5e9ced94b5c142af68ec0a017cc9f092334fad
100 023af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55 02d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86 51208ca240ed393491ae406c62d197cb2da6d3131f01b6756c39017ba646a4a750d3 82012088a914249ea89737caf7d83e69d7a4b2c734e2e70ecb088820d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86ac 203af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55ad0164b1 c01ef083b35bee6af8e118163e3328ba5fd3f5fd2117efe14171b3e34b7ff03efd6b88e960fe75a2cc694da771fadb779ec33fdc7a46b37affa6b8539da0e8001b
128 023af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55 02d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86 5120307073615c2ed1afd91d3e3fcb6514108152f20e4f6ef4a812f45d0138fff8fc 82012088a914249ea89737caf7d83e69d7a4b2c734e2e70ecb088820d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86ac 203af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55ad028000b1 c11ef083b35bee6af8e118163e3328ba5fd3f5fd2117efe14171b3e34b7ff03efdaeb750e2300e89f63c2150b3de5ddd2f25a8bc60c8e20c55817a1084f0eb1bb6
32768 023af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55 02d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86 512008d03bbde406f028a9bd59535f88d94e063831171a9ce035e3e0e98074e3ccfd 82012088a914249ea89737caf7d83e69d7a4b2c734e2e70ecb088820d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86ac 203af446a4bf68093721b83b79b6a2055a6603d2f83b554ab2dfa759b09abcbf55ad03008000b1 c01ef083b35bee6af8e118163e3328ba5fd3f5fd2117efe14171b3e34b7ff03efde7cc80755f4ac7660032868d5ffd44e50cb1ba110b206cf9bfa6b451c6a8b69e
""".trim().lines()

    @Test fun rebuildsTheGuardsOutputs() {
        for (line in vectors) {
            val f = line.split(' ')
            assertEquals(f[1], server.toHex()); assertEquals(f[2], user.toHex())
            val o = SwapScript.reverse(server, user, paymentHash, f[0].toInt())
            assertEquals("pkScript t=${f[0]}", f[3], o.pkScript.toHex())
            assertEquals("claim leaf", f[4], o.claimLeaf.toHex())
            assertEquals("refund leaf t=${f[0]}", f[5], o.refundLeaf.toHex())
            assertEquals("control block t=${f[0]}", f[6], o.claimControlBlock.toHex())
        }
    }

    @Test fun anotherTimeoutHashOrKeyOrderIsAnotherAddress() {
        val o = SwapScript.reverse(server, user, paymentHash, 984500)
        assertTrue(!o.pkScript.contentEquals(SwapScript.reverse(server, user, paymentHash, 984501).pkScript))
        assertTrue(!o.pkScript.contentEquals(SwapScript.reverse(server, user, Hashes.sha256(paymentHash), 984500).pkScript))
        assertTrue(!o.pkScript.contentEquals(SwapScript.reverse(user, server, paymentHash, 984500).pkScript))
    }

    /** A lockup paying the output, as hex (one made-up input, one output). */
    private fun lockup(pk: ByteArray, value: Long, extra: Pair<ByteArray, Long>? = null): String {
        fun u64(v: Long) = ByteArray(8) { ((v ushr (8 * it)) and 0xFF).toByte() }
        val outs = listOfNotNull(pk to value, extra)
        val b = byteArrayOf(2, 0, 0, 0, 1) + ByteArray(32) { 7 } + byteArrayOf(0, 0, 0, 0, 0, -1, -1, -1, -1) +
            byteArrayOf(outs.size.toByte()) + outs.fold(ByteArray(0)) { a, (s, v) -> a + u64(v) + byteArrayOf(s.size.toByte()) + s } + byteArrayOf(0, 0, 0, 0)
        return b.toHex()
    }

    @Test fun findsTheLockupOnlyIfItPaysTheRebuiltOutputEnough() {
        val o = SwapScript.reverse(server, user, paymentHash, 984500)
        val l = SwapScript.findLockup(lockup(o.pkScript, 100_000), o, 100_000).getOrThrow()
        assertEquals(0, l.vout); assertEquals(100_000L, l.value)
        assertTrue(SwapScript.findLockup(lockup(o.pkScript, 99_999), o, 100_000).isFailure)          // less than promised
        val other = SwapScript.reverse(server, user, paymentHash, 984501)
        assertTrue(SwapScript.findLockup(lockup(other.pkScript, 100_000), o, 100_000).isFailure)     // another address
        val change = byteArrayOf(0x00, 0x14) + ByteArray(20) { 1 }
        assertEquals(1, SwapScript.findLockup(lockup(change, 5_000, o.pkScript to 100_000), o, 100_000).getOrThrow().vout)
    }

    @Test fun claimsByTheScriptPath() {
        val o = SwapScript.reverse(server, user, paymentHash, 984500)
        val lockupHex = lockup(o.pkScript, 100_000)
        val l = SwapScript.findLockup(lockupHex, o, 100_000).getOrThrow()
        val to = byteArrayOf(0x00, 0x14) + ByteArray(20) { 9 }
        val c = SwapScript.claim(o, l, preimage, userPriv, to, 2, auxRand = ByteArray(32))
        assertEquals(2 * SwapScript.claimVsize(to.size).toLong(), c.fee)
        assertEquals(100_000 - c.fee, c.value)
        // Checked with btcd's script engine (swapvec verify <pkScript> 100000 <hex> → VALID).
        assertEquals(CLAIM_HEX, c.hex)
        // The signature is the claim key's over the script-path message.
        val tx = com.kilombino.pyblockwatch.crypto.TxParse.parse(c.hex)
        assertEquals(4, tx.inputs[0].witness.size)
        assertEquals(preimage.toHex(), tx.inputs[0].witness[1].toHex())
        // The size estimate is not below the real one (the fee never falls under the rate).
        val total = c.hex.length / 2
        val witness = 2 + 1 + tx.inputs[0].witness.sumOf { 1 + it.size }
        val vsize = ((total - witness) * 3 + total + 3) / 4
        assertTrue("estimate ${SwapScript.claimVsize(to.size)} < real $vsize", SwapScript.claimVsize(to.size) >= vsize)
    }

    @Test fun scriptNumbersAreMinimal() {
        assertEquals("60", SwapScript.scriptNum(16).toHex())
        assertEquals("0164", SwapScript.scriptNum(100).toHex())
        assertEquals("028000", SwapScript.scriptNum(128).toHex())
        assertEquals("03b4050f", SwapScript.scriptNum(984500).toHex())
    }

    companion object {
        const val CLAIM_HEX = "02000000000101be6086fd21b6eafe1541de2d421236c2b89d6d2c8160e36386a663b567eb69ac0000000000fdffffff01828501000000000016001409090909090909090909090909090909090909090440325bb053c0ba8ef2723b39608804e434939c5b67ac84e61c28b0c66e394bfe3680f2dafba1ff5f60581452d1c09a6e7d1b90eacea70b090c1b206bd8e8235e0320107661134f21fc7c02223d50ab9eb3600bc3ffc3712423a1e47bb1f9a9dbf55f3d82012088a914249ea89737caf7d83e69d7a4b2c734e2e70ecb088820d2c1cb1575d323b6120b6e5bcc9ce5ad373e88e73e675030f1c2c5261b4dbc86ac41c01ef083b35bee6af8e118163e3328ba5fd3f5fd2117efe14171b3e34b7ff03efda3436880e7d9bcbcda57b6c0495043ac87933ae990ebeadde1cff9cefea2682800000000"
    }
}
