package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.Base58
import com.kilombino.pyblockwatch.crypto.Bip32Priv
import com.kilombino.pyblockwatch.crypto.Bip39
import com.kilombino.pyblockwatch.crypto.Ecdsa
import com.kilombino.pyblockwatch.crypto.Schnorr
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.crypto.Secp256k1
import com.kilombino.pyblockwatch.crypto.TxBuilder
import com.kilombino.pyblockwatch.crypto.TxParse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/**
 * Recovering coins sent from the other chain (SHA-256) to the Lightning node's addresses: the keys are LND's
 * (btcwallet's default accounts, coin type 0: BIP-84, BIP-49, BIP-86, receive and change), the scan walks past
 * addresses used on either chain, and the sweep is signed the SHA-256 way, never with the unified sighash.
 */
class LnOtherChainTest {
    private val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")
    private val seed = Bip39.toSeed(words)

    /** btcwallet derives from the master key it is given exactly as BIP-84/49/86 do: the published vectors, from the plain BIP-32 root. */
    @Test fun addressesAreLndsDefaultAccounts() {
        val root = Bip32Priv.fromSeed(seed)
        fun at(base: String, type: ScriptType, i: Int) = LnOtherChain.key(root, base, type, i).address
        assertEquals("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu", at("m/84'/0'/0'/0", ScriptType.P2WPKH, 0))
        assertEquals("bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el", at("m/84'/0'/0'/1", ScriptType.P2WPKH, 0))
        assertEquals("bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr", at("m/86'/0'/0'/0", ScriptType.P2TR, 0))
        assertEquals("bc1p3qkhfews2uk44qtvauqyr2ttdsw7svhkl9nkm9s9c3x4ax5h60wqwruhk7", at("m/86'/0'/0'/1", ScriptType.P2TR, 0))
        assertEquals("37VucYSaXLCAsxYyAPfbSi9eh4iEcbShgf", at("m/49'/0'/0'/0", ScriptType.P2SH_P2WPKH, 0))
        // what LND itself reports for these words (regtest node made from LnSeed.masterXprv): its accounts and first addresses
        val lm = LnOtherChain.master(seed)
        assertEquals("09a8c2216acf3ffe3955e1063b1ddf2ec0bf6b2fea479ddea5a3f1af5b8c2ea4", LnOtherChain.key(lm, "m/86'/0'/0'/0", ScriptType.P2TR, 0).script.copyOfRange(2, 34).joinToString("") { "%02x".format(it) })
        assertEquals("8605cd38e2d2084fd528fc895cd462bcaa5c4833", LnOtherChain.key(lm, "m/84'/0'/0'/0", ScriptType.P2WPKH, 0).script.copyOfRange(2, 22).joinToString("") { "%02x".format(it) })
        assertEquals("c85f5660d581e6e04132b15fe74fe8b85f6bf1b5", LnOtherChain.key(lm, "m/49'/0'/0'/0", ScriptType.P2SH_P2WPKH, 0).script.copyOfRange(2, 22).joinToString("") { "%02x".format(it) })
        // BIP-49 change is P2WPKH in btcwallet (LND lists that account as HYBRID_NESTED_WITNESS_PUBKEY_HASH)
        assertEquals(ScriptType.P2WPKH, LnOtherChain.BRANCHES.single { it.first == "m/49'/0'/0'/1" }.second)
        assertEquals(ScriptType.P2SH_P2WPKH, LnOtherChain.BRANCHES.single { it.first == "m/49'/0'/0'/0" }.second)
        assertEquals(LnOtherChain.BRANCHES.map { it.first }.toSet(),
            setOf("m/84'/0'/0'/0", "m/84'/0'/0'/1", "m/49'/0'/0'/0", "m/49'/0'/0'/1", "m/86'/0'/0'/0", "m/86'/0'/0'/1"))
    }

    /** The master the recovery derives from is the one handed to LND ([LnSeed.masterXprv]), and gives the node's identity key. */
    @Test fun masterIsTheNodes() {
        val m = LnOtherChain.master(seed)
        val x = Base58.decodeChecked(LnSeed.masterXprv(seed))
        assertArrayEquals(x.copyOfRange(13, 45), m.chainCode)
        assertEquals(BigInteger(1, x.copyOfRange(46, 78)), m.key)
        assertEquals(LnSeed.nodePubkey(seed), Bip32Priv.derivePath(m, "m/1017'/0'/6'/0/0").publicKey().joinToString("") { "%02x".format(it) })
    }

    private fun fakeTx(outs: List<Pair<Long, ByteArray>>) = TxParse.Tx(2, listOf(TxParse.In("aa".repeat(32), 0, ByteArray(0), 0xffffffffL, emptyList())),
        outs.map { TxParse.Out(it.first, it.second) }, 0)

    /**
     * FUND handed out 25 Taproot addresses, all used on BTC; the user sent SHA-256 coins to the 25th. A scan with a
     * gap of 10 still reaches it (BTC use counts), checks it against its transaction, and leaves out a coin whose
     * funding transaction also exists on BTC and one still unconfirmed.
     */
    @Test fun scanReachesFarAddressesAndLeavesTheNodesCoins() {
        val m = LnOtherChain.master(seed)
        val fund = (0 until 25).map { LnOtherChain.key(m, "m/86'/0'/0'/0", ScriptType.P2TR, it) }
        val change = LnOtherChain.key(m, "m/84'/0'/0'/1", ScriptType.P2WPKH, 2)
        val usedOnBtc = (fund.map { it.scriptHash } + change.scriptHash).toSet()
        val txs = mapOf("s1" to fakeTx(listOf(50_000L to fund[24].script)), "s2" to fakeTx(listOf(7_000L to fund[3].script)),
            "s3" to fakeTx(listOf(9_000L to change.script)))
        val f = LnOtherChain.scan(m, object : LnOtherChain.Chains {
            override fun usedOnBtc(scriptHash: String) = scriptHash in usedOnBtc
            override fun usedOnSha(scriptHash: String) = scriptHash == fund[24].scriptHash || scriptHash == fund[3].scriptHash || scriptHash == change.scriptHash
            override fun shaUnspent(scriptHash: String) = when (scriptHash) {
                fund[24].scriptHash -> listOf(Triple("s1", 0, 50_000L to 900_100))
                fund[3].scriptHash -> listOf(Triple("s2", 0, 7_000L to 900_000))
                change.scriptHash -> listOf(Triple("s3", 0, 9_000L to 0))
                else -> emptyList()
            }
            override fun shaTx(txid: String) = txs.getValue(txid)
            override fun unspentOnBtc(coin: LnOtherChain.Coin) = coin.txid == "s2"
        }, gap = 10)
        assertEquals(listOf("m/86'/0'/0'/0/24"), f.coins.map { it.key.path })
        assertEquals(50_000L, f.total)
        assertEquals(listOf("s2"), f.alsoOnBtc.map { it.txid })
        assertEquals(listOf("s3"), f.unconfirmed.map { it.txid })
        // 26 addresses used on BTC, 3 of them also on Spamcoin: counted apart, not as "26 used" of either.
        assertEquals(26, f.usedOnBtc)
        assertEquals(3, f.usedOnSha)
    }

    /** A node only ever used on BTC: the scan says so ("on Spamcoin: nothing"), it does not count BTC use as Spamcoin's. */
    @Test fun onlyBtcUseCountsNothingOnSpamcoin() {
        val m = LnOtherChain.master(seed)
        val fund = (0 until 5).map { LnOtherChain.key(m, "m/86'/0'/0'/0", ScriptType.P2TR, it).scriptHash }.toSet()
        var asked = 0
        val f = LnOtherChain.scan(m, object : LnOtherChain.Chains {
            override fun usedOnBtc(scriptHash: String) = scriptHash in fund
            override fun usedOnSha(scriptHash: String) = false
            override fun shaUnspent(scriptHash: String): List<Triple<String, Int, Pair<Long, Int>>> { asked++; return emptyList() }
            override fun shaTx(txid: String) = error("never")
            override fun unspentOnBtc(coin: LnOtherChain.Coin) = false
        }, gap = 10)
        assertEquals(5, f.usedOnBtc)
        assertEquals(0, f.usedOnSha)
        assertEquals(0, asked)
        assertTrue(f.coins.isEmpty())
    }

    /**
     * 1.8.1: when BTC can't be asked whether a coin is there too (server down, node without the coin), the scan stops:
     * before, any error counted as "not on BTC", and a replayed coin of the node could be swept with a replayable signature.
     */
    @Test(expected = IllegalStateException::class) fun aBtcCheckThatFailsStopsTheScan() {
        val m = LnOtherChain.master(seed)
        val k = LnOtherChain.key(m, "m/86'/0'/0'/0", ScriptType.P2TR, 0)
        LnOtherChain.scan(m, object : LnOtherChain.Chains {
            override fun usedOnSha(scriptHash: String) = scriptHash == k.scriptHash
            override fun usedOnBtc(scriptHash: String) = false
            override fun shaUnspent(scriptHash: String) = if (scriptHash == k.scriptHash) listOf(Triple("t", 0, 1_000L to 5)) else emptyList()
            override fun shaTx(txid: String) = fakeTx(listOf(1_000L to k.script))
            override fun unspentOnBtc(coin: LnOtherChain.Coin): Boolean = throw IllegalStateException("BTC server down")
        }, gap = 5)
    }

    /** A server that lies about a coin's amount is caught before anything is signed. */
    @Test(expected = IllegalArgumentException::class) fun aLyingServerStopsTheScan() {
        val m = LnOtherChain.master(seed)
        val k = LnOtherChain.key(m, "m/86'/0'/0'/0", ScriptType.P2TR, 0)
        LnOtherChain.scan(m, object : LnOtherChain.Chains {
            override fun usedOnSha(scriptHash: String) = scriptHash == k.scriptHash
            override fun usedOnBtc(scriptHash: String) = false
            override fun shaUnspent(scriptHash: String) = if (scriptHash == k.scriptHash) listOf(Triple("t", 0, 90_000L to 5)) else emptyList()
            override fun shaTx(txid: String) = fakeTx(listOf(1_000L to k.script))
            override fun unspentOnBtc(coin: LnOtherChain.Coin) = false
        }, gap = 5)
    }

    private fun der(b: ByteArray): Ecdsa.Signature {
        var i = 2
        val rl = b[i + 1].toInt(); val r = BigInteger(1, b.copyOfRange(i + 2, i + 2 + rl)); i += 2 + rl
        val sl = b[i + 1].toInt(); val s = BigInteger(1, b.copyOfRange(i + 2, i + 2 + sl))
        return Ecdsa.Signature(r, s)
    }

    /**
     * The sweep, one coin of each type: every input replaceable, the ECDSA ones signed BIP-143 with SIGHASH_ALL
     * (0x01) and the Taproot one BIP-341 SIGHASH_DEFAULT (64 bytes): the SHA-256 chain's rules, checked against
     * the signatures themselves. Never the unified opt-in (0x21), which only BTC knows.
     */
    @Test fun sweepIsSignedTheSha256Way() {
        val m = LnOtherChain.master(seed)
        val keys = listOf(LnOtherChain.key(m, "m/86'/0'/0'/0", ScriptType.P2TR, 1), LnOtherChain.key(m, "m/84'/0'/0'/0", ScriptType.P2WPKH, 4),
            LnOtherChain.key(m, "m/49'/0'/0'/0", ScriptType.P2SH_P2WPKH, 0))
        val coins = keys.mapIndexed { i, k -> LnOtherChain.Coin(k, "%064x".format(i + 7), i, 40_000L + i, 900_000) }
        val to = Address.decodeToScriptPubKey("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        val fee = LnOtherChain.fee(coins, to, 2.0)
        val signed = LnOtherChain.build(m, coins, to, fee)
        // The probe's fee (a throwaway key) is the real one: same size as the signed transaction.
        assertEquals(kotlin.math.ceil(signed.vbytes * 2.0).toLong(), fee)
        val tx = TxParse.parse(signed.rawHex)
        assertEquals(coins.sumOf { it.value } - fee, tx.outputs.single().value)
        assertArrayEquals(to, tx.outputs.single().scriptPubKey)
        assertTrue(tx.inputs.all { it.sequence == 0xfffffffdL })
        val inputs = coins.map { TxBuilder.Input(it.txid, it.vout, it.value, BigInteger.ONE, it.key.pubkey, 0xfffffffdL, it.key.type) }
        val outputs = listOf(TxBuilder.Output(to, tx.outputs.single().value))
        // Taproot key path: 64 bytes, valid for the tweaked output key under the BIP-341 message.
        val tr = tx.inputs[0].witness.single()
        assertEquals(64, tr.size)
        assertTrue(Schnorr.verify(keys[0].script.copyOfRange(2, 34), TxBuilder.taprootSighash(2, inputs, outputs, 0, 0), tr))
        // P2WPKH and nested P2WPKH: DER + 0x01, valid under BIP-143.
        for (i in 1..2) {
            val (sig, pub) = tx.inputs[i].witness
            assertEquals(0x01, sig.last().toInt())
            assertTrue(Ecdsa.verify(Secp256k1.decompress(pub), TxBuilder.sighash(2, inputs, outputs, i, 0), der(sig.copyOf(sig.size - 1))))
        }
        assertTrue(tx.inputs[2].scriptSig.isNotEmpty())
        // Not the BTC way: a unified build of the same coins differs.
        assertFalse(signed.rawHex == TxBuilder.build(coins.map { TxBuilder.Input(it.txid, it.vout, it.value, Bip32Priv.derivePath(m, it.key.path).key, it.key.pubkey, 0xfffffffdL, it.key.type) },
            listOf(TxBuilder.Output(to, tx.outputs.single().value)), unified = true, grindLowR = true).rawHex)
    }

    /** 1.8.1: what a scan finds carries no private key, and signing with another master is refused. */
    @Test fun foundCoinsHoldNoPrivateKey() {
        assertTrue(LnOtherChain.Key::class.java.declaredFields.none { it.type == Bip32Priv.ExtendedPrivKey::class.java || it.type == BigInteger::class.java })
        val m = LnOtherChain.master(seed)
        val k = LnOtherChain.key(m, "m/84'/0'/0'/0", ScriptType.P2WPKH, 4)
        val coin = LnOtherChain.Coin(k, "%064x".format(9), 0, 40_000, 900_000)
        val to = Address.decodeToScriptPubKey("bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        val other = LnOtherChain.master(ByteArray(64) { 7 })
        assertTrue(runCatching { LnOtherChain.build(other, listOf(coin), to, 500) }.isFailure)
    }
}
