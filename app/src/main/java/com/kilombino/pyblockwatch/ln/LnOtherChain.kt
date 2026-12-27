package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.Bip32Priv
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.crypto.TxBuilder
import com.kilombino.pyblockwatch.crypto.TxParse

/**
 * Coins sent from the other chain (SHA-256) to the Lightning node's own on-chain addresses (FUND). The node's
 * keys come from [LnSeed]'s master key, and the same scriptPubKey exists on both chains, so whatever landed
 * there on SHA-256 can be moved out with those keys, signed the SHA-256 way (BIP-143 SIGHASH_ALL, BIP-341
 * SIGHASH_DEFAULT; never the unified opt-in, which that chain does not know).
 *
 * LND's on-chain wallet (btcwallet, coin type 0) uses its default accounts: BIP-84 (p2wkh), BIP-49 (np2wkh)
 * and BIP-86 (p2tr, what FUND hands out), each with receive (0) and change (1) branches; BIP-49's change
 * branch holds P2WPKH, not nested segwit (btcwallet's "BIP0049Plus" scope). The node's BTC
 * coins are never touched: nothing here talks to LND, and a SHA-256 coin whose outpoint also exists on BTC
 * (its funding transaction was replayed there) is left out, so the sweep could never be replayed onto the
 * node's own coins.
 */
object LnOtherChain {
    /** The branches LND's default accounts derive addresses on, under the node's master key. */
    val BRANCHES: List<Pair<String, ScriptType>> = listOf(
        "m/86'/0'/0'/0" to ScriptType.P2TR, "m/86'/0'/0'/1" to ScriptType.P2TR,
        "m/84'/0'/0'/0" to ScriptType.P2WPKH, "m/84'/0'/0'/1" to ScriptType.P2WPKH,
        // btcwallet's BIP-49 "plus" scope: nested segwit to receive, but plain P2WPKH for its change
        "m/49'/0'/0'/0" to ScriptType.P2SH_P2WPKH, "m/49'/0'/0'/1" to ScriptType.P2WPKH,
    )

    /**
     * One address of the node: its path, type and public key. No private key: what a scan finds sits in the screen's
     * state until SIGN AND SEND, and the keys are derived again only then ([build]), from the words just unlocked.
     */
    class Key(val path: String, val type: ScriptType, val pubkey: ByteArray) {
        val script: ByteArray by lazy { Address.scriptPubKey(pubkey, type) }
        val address: String by lazy { Address.encode(pubkey, type) }
        val scriptHash: String by lazy { Address.electrumScriptHash(script) }
    }

    /** A coin found on SHA-256 at one of the node's addresses. */
    class Coin(val key: Key, val txid: String, val vout: Int, val value: Long, val height: Int) {
        val outpoint: String get() = "$txid:$vout"
    }

    class Found(
        /** Confirmed, checked against their transaction, and not on BTC: what the sweep moves. */
        val coins: List<Coin>,
        /** Still unconfirmed on SHA-256: they can be moved once confirmed. */
        val unconfirmed: List<Coin>,
        /** Also on BTC (the funding transaction was replayed there): left alone, they are the node's. */
        val alsoOnBtc: List<Coin>,
        /** Addresses of the node used on BTC and on Spamcoin (an address can count in both). */
        val usedOnBtc: Int, val usedOnSha: Int, val scanned: Int,
    ) {
        val total: Long get() = coins.sumOf { it.value }
    }

    /** What the scan needs from the two chains; the app's Electrum clients, or a fake in the tests. */
    interface Chains {
        /** Whether the address was ever used on SHA-256 (Spamcoin). */
        fun usedOnSha(scriptHash: String): Boolean
        /** Whether the address was ever used on BTC. Either chain counts for the gap. */
        fun usedOnBtc(scriptHash: String): Boolean
        /** Its unspent outputs on SHA-256. */
        fun shaUnspent(scriptHash: String): List<Triple<String, Int, Pair<Long, Int>>>
        /** A SHA-256 transaction by txid (checked by the client against its txid). */
        fun shaTx(txid: String): TxParse.Tx
        /**
         * Whether [coin] (the same outpoint) is unspent on BTC too: its funding transaction was replayed there. Such a
         * coin is the node's and is never swept: a SHA-256 signature (no 0x21) would be valid on BTC as well. A coin
         * missing or already spent on BTC can't be replayed there. Must throw when it can't tell (fail closed).
         */
        fun unspentOnBtc(coin: Coin): Boolean
    }

    /** The node's master key from the wallet's BIP-39 seed bytes, as [LnSeed.masterXprv] hands it to LND. */
    fun master(bip39Seed: ByteArray): Bip32Priv.ExtendedPrivKey {
        val i = com.kilombino.pyblockwatch.crypto.Hashes.hmacSha512("Kilowallet Lightning v1".toByteArray(Charsets.UTF_8), bip39Seed)
        return Bip32Priv.ExtendedPrivKey(java.math.BigInteger(1, i.copyOfRange(0, 32)), i.copyOfRange(32, 64), 0).also { i.fill(0) }
    }

    /** The key at [index] of [base] under [master]. */
    fun key(master: Bip32Priv.ExtendedPrivKey, base: String, type: ScriptType, index: Int): Key =
        Key("$base/$index", type, Bip32Priv.derivePath(master, "$base/$index").publicKey())

    /**
     * Walks every branch until [gap] addresses in a row were never used on either chain (an address the node
     * handed out and used on BTC counts, so a SHA-256 payment far down the branch is still reached), and
     * gathers what the SHA-256 side holds at them, each coin checked against the transaction that made it.
     */
    fun scan(master: Bip32Priv.ExtendedPrivKey, chains: Chains, gap: Int, progress: (String) -> Unit = {}): Found {
        val coins = ArrayList<Coin>(); val unconfirmed = ArrayList<Coin>(); val onBtc = ArrayList<Coin>()
        var usedBtc = 0; var usedSha = 0; var scanned = 0
        for ((base, type) in BRANCHES) {
            val branch = Bip32Priv.derivePath(master, base)
            var i = 0; var empty = 0
            while (empty < gap) {
                val k = Key("$base/$i", type, Bip32Priv.deriveChild(branch, i).publicKey())
                scanned++
                val onSha = chains.usedOnSha(k.scriptHash)
                val onBtcChain = chains.usedOnBtc(k.scriptHash)
                if (onBtcChain) usedBtc++
                if (onSha) usedSha++
                if (onSha || onBtcChain) empty = 0 else empty++
                // Only an address used on SHA-256 can hold coins there.
                if (onSha) {
                    for ((txid, vout, vh) in chains.shaUnspent(k.scriptHash)) {
                        val c = Coin(k, txid, vout, vh.first, vh.second)
                        val out = chains.shaTx(txid).outputs.getOrNull(vout)
                        require(out != null && out.value == c.value && out.scriptPubKey.contentEquals(k.script)) {
                            "The server's data about a coin (${txid.take(8)}…:$vout) does not match the transaction itself. Nothing was signed; try another server."
                        }
                        when {
                            chains.unspentOnBtc(c) -> onBtc += c
                            c.height <= 0 -> unconfirmed += c
                            else -> coins += c
                        }
                    }
                }
                if (scanned % 10 == 0) progress("checked $scanned addresses…")
                i++
            }
        }
        return Found(coins, unconfirmed, onBtc, usedBtc, usedSha, scanned)
    }

    /**
     * The sweep: every coin to [toScript] in one transaction, signed for SHA-256 (no unified sighash), replaceable
     * (sequence 0xfffffffd), the fee taken from the amount.
     */
    fun build(master: Bip32Priv.ExtendedPrivKey, coins: List<Coin>, toScript: ByteArray, fee: Long): TxBuilder.Signed {
        require(coins.isNotEmpty()) { "Nothing to move." }
        val amount = coins.sumOf { it.value } - fee
        require(amount > 546) { "The coins (${coins.sumOf { it.value }} sats) do not cover the fee ($fee sats)." }
        return TxBuilder.build(
            coins.map { c ->
                // The key again, from the master just unlocked: it must be the one the scan found the coin with.
                val priv = Bip32Priv.derivePath(master, c.key.path)
                require(priv.publicKey().contentEquals(c.key.pubkey)) { "A coin's key does not match. Nothing was signed." }
                TxBuilder.Input(c.txid, c.vout, c.value, priv.key, c.key.pubkey, 0xfffffffdL, c.key.type)
            },
            listOf(TxBuilder.Output(toScript, amount)),
            unified = false, grindLowR = true,
        )
    }

    /**
     * The fee for sweeping [coins] at [rate] sat/vB, from a real signature of the same shape, made with a throwaway
     * key (no private key is needed to size it: signatures and scripts of a type are the same size whatever the key).
     */
    fun fee(coins: List<Coin>, toScript: ByteArray, rate: Double): Long {
        val dummy = java.math.BigInteger.ONE
        val dummyPub = com.kilombino.pyblockwatch.crypto.Secp256k1.compress(com.kilombino.pyblockwatch.crypto.Secp256k1.publicPoint(dummy))
        val probe = TxBuilder.build(
            coins.map { TxBuilder.Input(it.txid, it.vout, it.value, dummy, dummyPub, 0xfffffffdL, it.key.type) },
            listOf(TxBuilder.Output(toScript, coins.sumOf { it.value })), unified = false, grindLowR = true)
        return kotlin.math.ceil(probe.vbytes * rate.coerceIn(0.1, 1000.0)).toLong()
    }
}
