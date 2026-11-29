package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import com.kilombino.pyblockwatch.crypto.Secp256k1
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/** The swap's steps with a mock service and wallet: the preimage only leaves once the lockup is checked and confirmed. */
class KiloswapStepTest {
    private val serverPriv = BigInteger(1, Hashes.sha256("server".toByteArray()))
    private val server = Secp256k1.compress(Secp256k1.multiply(serverPriv, Secp256k1.G))
    private val secrets = Kiloswap.newSecrets()
    private val pre = secrets.first
    private val key = secrets.second
    private val claimPub = Secp256k1.compress(Secp256k1.multiply(key, Secp256k1.G))
    private val hash = Hashes.sha256(pre)
    private val timeout = 1000
    private val out = SwapScript.reverse(server, claimPub, hash, timeout)
    private val to = byteArrayOf(0x00, 0x14) + ByteArray(20) { 3 }
    private val pair = Kiloswap.Pair("h", 10_000, 100_000_000, 0.15, 623, 152)

    private fun lockup(pk: ByteArray, value: Long): String {
        fun u64(v: Long) = ByteArray(8) { ((v ushr (8 * it)) and 0xFF).toByte() }
        return (byteArrayOf(2, 0, 0, 0, 1) + ByteArray(32) { 5 } + byteArrayOf(0, 0, 0, 0, 0, -1, -1, -1, -1, 1) + u64(value) +
            byteArrayOf(pk.size.toByte()) + pk + byteArrayOf(0, 0, 0, 0)).toHex()
    }

    private class FakeApi(var status: String, var lockup: String) : Kiloswap.Api {
        val posted = mutableListOf<JSONObject>()
        override fun get(path: String): JSONObject = when {
            path.endsWith("/transaction") -> JSONObject().put("hex", lockup)
            else -> JSONObject().put("status", status)
        }
        override fun post(path: String, body: JSONObject): JSONObject { posted += body; return JSONObject().put("id", "x") }
    }
    private class FakeWallet(var conf: Int, val tip: Int = 900) : Kiloswap.Wallet {
        val sent = mutableListOf<String>()
        override fun tip() = tip
        override fun confirmations(txid: String, script: ByteArray) = conf
        override fun broadcast(hex: String): String { sent += hex; return "t" }
    }

    private val swap = Kiloswap.Swap("id1", 50_000, pre.toHex(), key.toString(16), "lnbc…", server.toHex(), "bcrt1p…", timeout,
        pair.onchainAmount(50_000), to.toHex(), "a", 0, phase = Kiloswap.Phase.PAID)

    @Test fun waitsForTheLockupThenForItsConfirmationThenClaims() {
        val api = FakeApi("swap.created", "")
        val w = FakeWallet(0)
        assertEquals(swap, Kiloswap.step(swap, api, w))                         // nothing yet
        api.status = "transaction.mempool"; api.lockup = lockup(out.pkScript, swap.onchainAmount)
        val s1 = Kiloswap.step(swap, api, w)
        assertEquals(Kiloswap.Phase.PAID, s1.phase); assertNotNull(s1.lockupTxid)
        assertTrue("nothing broadcast before the lockup confirms", w.sent.isEmpty() && api.posted.isEmpty())
        w.conf = 1
        val s2 = Kiloswap.step(s1, api, w)
        assertEquals(Kiloswap.Phase.CLAIMED, s2.phase)
        assertEquals(1, w.sent.size); assertEquals(w.sent[0], api.posted[0].getString("hex"))
        // The claim carries our preimage, to our address.
        val tx = com.kilombino.pyblockwatch.crypto.TxParse.parse(w.sent[0])
        assertEquals(pre.toHex(), tx.inputs[0].witness[1].toHex())
        assertEquals(to.toHex(), tx.outputs[0].scriptPubKey.toHex())
        // Done once the claim confirms.
        assertEquals(Kiloswap.Phase.DONE, Kiloswap.step(s2, api, w).phase)
    }

    @Test fun aLockupThatIsNotTheSwapsIsNeverClaimed() {
        val w = FakeWallet(6)
        val short = Kiloswap.step(swap, FakeApi("transaction.confirmed", lockup(out.pkScript, swap.onchainAmount - 1)), w)
        assertEquals(Kiloswap.Phase.PAID, short.phase); assertTrue(short.note!!.startsWith("lockup refused"))
        val other = SwapScript.reverse(server, claimPub, hash, timeout + 1)
        val wrong = Kiloswap.step(swap, FakeApi("transaction.confirmed", lockup(other.pkScript, swap.onchainAmount)), w)
        assertEquals(Kiloswap.Phase.PAID, wrong.phase); assertTrue(w.sent.isEmpty())
    }

    @Test fun anExpiredSwapFailsAndNothingIsClaimed() {
        val w = FakeWallet(0)
        assertEquals(Kiloswap.Phase.FAILED, Kiloswap.step(swap, FakeApi("swap.expired", ""), w).phase)
        assertEquals(Kiloswap.Phase.FAILED, Kiloswap.step(swap, FakeApi("swap.created", ""), FakeWallet(0, tip = timeout)).phase)
        assertTrue(w.sent.isEmpty())
    }

    @Test fun tooCloseToTheTimeoutTheClaimIsNotTried() {
        val w = FakeWallet(1, tip = timeout - 1)
        val s = Kiloswap.step(swap, FakeApi("transaction.confirmed", lockup(out.pkScript, swap.onchainAmount)), w)
        assertEquals(Kiloswap.Phase.PAID, s.phase); assertTrue(w.sent.isEmpty())
    }

    @Test fun createdSwapIsCheckedBeforePaying() {
        val addr = com.kilombino.pyblockwatch.crypto.Bech32.encodeSegwit("bc", 1, out.outputKey)
        val c = Kiloswap.Created("id1", "lnbc…", addr, server.toHex(), timeout, pair.onchainAmount(50_000),
            out.claimLeaf.toHex(), out.refundLeaf.toHex())
        val inv = Kiloswap.Invoice(hash.toHex(), 50_000, true)
        assertNull(Kiloswap.mismatch(c, 50_000, hash, claimPub, pair, inv, 900))
        assertNotNull(Kiloswap.mismatch(c.copy(onchainAmount = c.onchainAmount - 10), 50_000, hash, claimPub, pair, inv, 900))
        assertNotNull(Kiloswap.mismatch(c, 50_000, hash, claimPub, pair, inv.copy(hash = "00".repeat(32)), 900))
        assertNotNull(Kiloswap.mismatch(c, 50_000, hash, claimPub, pair, inv.copy(sats = 50_001), 900))
        assertNotNull(Kiloswap.mismatch(c, 50_000, hash, claimPub, pair, inv.copy(blake2b = false), 900))
        assertNotNull(Kiloswap.mismatch(c, 50_000, hash, claimPub, pair, inv, timeout - 10))     // timeout too close
        assertNotNull(Kiloswap.mismatch(c.copy(refundPublicKey = claimPub.toHex()), 50_000, hash, claimPub, pair, inv, 900))
    }

    @Test fun feesAsKiloswapCountsThem() {
        assertEquals(75L, pair.serviceFee(50_000))
        assertEquals(50_000L - 75 - 623, pair.onchainAmount(50_000))
        assertEquals(1L, Kiloswap.claimFeeRate(pair, 22))
    }
}
