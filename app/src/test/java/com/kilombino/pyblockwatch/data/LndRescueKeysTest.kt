package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.chain.OtherChain
import com.kilombino.pyblockwatch.crypto.Aezeed
import com.kilombino.pyblockwatch.crypto.Bip32Priv
import com.kilombino.pyblockwatch.crypto.LnKeys
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.crypto.Secp256k1
import com.kilombino.pyblockwatch.crypto.TxParse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The LND rescue keeps no private key in what it found (the review on screen): each is derived again
 * from the seed when signing, and only from the same seed. Whether a SHA-256 close can be replayed on
 * BLAKE2b is asked the one fail-closed way (OtherChain): every coin it spends still unspent there.
 */
class LndRescueKeysTest {
    private fun seed(b: Int) = Aezeed.Seed(ByteArray(16) { (it + b).toByte() }, 0)

    @Test fun keysAreDerivedAgainFromTheSameSeedOnly() {
        val path = "m/84'/0'/0'/0/3"
        val pub = Bip32Priv.derivePath(Bip32Priv.fromSeed(seed(1).entropy), path).publicKey()
        val key = LndRescue.Key(path, ScriptType.P2WPKH, pub)
        val priv = LndRescue(seed(1)).privateKey(key)
        assertArrayEquals(pub, Secp256k1.compress(Secp256k1.publicPoint(priv)))
        try { LndRescue(seed(2)).privateKey(key); fail("another seed signed") } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("not the ones the scan used"))
        }
    }

    @Test fun aToLocalKeyIsTweakedAgain() {
        val path = "m/1017'/0'/4'/0/0"
        val base = Bip32Priv.derivePath(Bip32Priv.fromSeed(seed(1).entropy), path).publicKey()
        val cp = LnKeys.commitmentPoint(ByteArray(32) { 7 })
        val delayed = LnKeys.tweakPub(base, cp)
        val key = LndRescue.Key("to_local x state 1", ScriptType.P2WPKH, delayed, keyPath = path, tweak = cp, csv = 144)
        assertArrayEquals(delayed, Secp256k1.compress(Secp256k1.publicPoint(LndRescue(seed(1)).privateKey(key))))
    }

    /** No field of a found key holds the private scalar. */
    @Test fun aFoundKeyHoldsNoPrivateKey() {
        val fields = LndRescue.Key::class.java.declaredFields.map { it.type }
        assertFalse(fields.contains(java.math.BigInteger::class.java))
    }

    private val close = TxParse.Tx(2, listOf(TxParse.In("aa".repeat(32), 0, ByteArray(0), 0, emptyList()),
        TxParse.In("bb".repeat(32), 1, ByteArray(0), 0, emptyList())), emptyList(), 0)
    private val prev: (String, Int) -> TxParse.Out? = { _, vout -> TxParse.Out(100_000L + vout, ByteArray(34) { 0x51 }) }

    @Test fun replayableOnlyWhileEverythingItSpendsIsUnspentOnBlake2b() {
        val r = LndRescue(seed(1))
        assertTrue(r.replayable(close, prev) { _, _, _, _, _ -> true })
        // One of its coins already spent on BLAKE2b (closed there): not replayed.
        assertFalse(r.replayable(close, prev) { _, txid, _, _, _ -> txid.startsWith("aa") })
        assertFalse(r.replayable(close, prev) { _, _, _, _, _ -> false })
    }

    @Test fun aServerThatCantTellStopsTheScan() {
        val r = LndRescue(seed(1))
        try { r.replayable(close, prev) { _, _, _, _, _ -> throw java.io.IOException("server down") }; fail() } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("BLAKE2b server"))
        }
        try { r.replayable(close, { _, _ -> throw java.io.IOException("no answer") }, OtherChain.Lookup { _, _, _, _, _ -> true }); fail() } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("SHA-256 chain"))
        }
    }
}
