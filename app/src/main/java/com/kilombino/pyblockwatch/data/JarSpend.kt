package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.Bip32
import com.kilombino.pyblockwatch.crypto.Bech32
import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Psbt
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.crypto.TxBuilder

/**
 * A plain (non-coinjoin) spend from the read-only JoinMarket wallet's jars, signed by a signer that
 * holds Jam's seed (SeedSigner BTC), by PSBT: Jam's direct send, without Jam.
 *
 * Every coin is a P2WPKH of jar (mixdepth) J at m/84'/coin'/J'/branch/index, so the PSBT carries each
 * input's BIP-32 derivation from the export's master fingerprint ("f"; 00000000 when the export lacks
 * it, which SeedSigner fills in from its seed) and asks for the unified sighash (0x21), as every PSBT
 * of this wallet does.
 *
 * Change follows JoinMarket's direct send: it goes back to the internal branch (1) of the jar the
 * coins come from, at its next unused index. With coins of several jars (which links them: Jam itself
 * never does that), the change goes back to the lowest of those jars.
 *
 * Bonds and coinbase rewards not yet mature are never spent here; unconfirmed coins neither.
 */
object JarSpend {
    const val DUST = 546L
    const val CHANGE_BRANCH = 1

    /** A coin of a jar with where its key sits. */
    class JarCoin(val coin: JamLedger.Coin, val jar: Int, val branch: Int, val index: Int)

    class Plan(
        val coins: List<Psbt.Coin>, val outputs: List<TxBuilder.Output>, val change: Map<Int, Psbt.Change>,
        val fee: Long, val amount: Long, val changeValue: Long, val changeJar: Int?, val jars: Set<Int>,
    ) {
        val psbt: ByteArray by lazy { Psbt.create(coins, outputs, change) }
        val linksJars: Boolean get() = jars.size > 1
    }

    /** Whether [c] may be spent from here: a jar coin, not a bond, confirmed, mature when a reward. */
    fun spendable(c: JamLedger.Coin): Boolean =
        c.jar != null && !c.bond && !c.pending && c.confirmations > 0 && (!c.coinbase || c.confirmations >= 100)

    /** Where a coin's key sits, from the scanned rows (its address). */
    fun locate(coins: List<JamLedger.Coin>, rows: List<AddressRow>): List<JarCoin> {
        val byAddress = rows.associateBy { it.address }
        return coins.map { c ->
            val r = byAddress[c.address] ?: throw IllegalArgumentException("A coin's address is not one of the jars' (${c.address.take(12)}…).")
            val jar = r.jar ?: throw IllegalArgumentException("A coin is not in a jar.")
            require(r.chainIndex == 0 || r.chainIndex == 1) { "Only jar coins (not bonds) can be sent from here." }
            JarCoin(c, jar, r.chainIndex, r.index)
        }
    }

    fun origin(e: JoinMarket.Export, jar: Int, branch: Int, index: Int): Psbt.Origin = Psbt.Origin(
        Hashes.hexToBytes(e.fingerprint ?: "00000000"),
        listOf(0x80000054L, 0x80000000L + e.coinType, 0x80000000L + jar, branch.toLong(), index.toLong()))

    fun pubkey(e: JoinMarket.Export, jar: Int, branch: Int, index: Int): ByteArray =
        Bip32.derivePath(JoinMarket.parseKey(e.xpubs[jar]), branch, index).pubkey()

    /** The jar's next unused change index (internal branch), from the scanned rows. */
    fun nextChangeIndex(rows: List<AddressRow>, jar: Int): Int =
        (rows.filter { it.jar == jar && it.chainIndex == CHANGE_BRANCH && it.isUsed }.maxOfOrNull { it.index } ?: -1) + 1

    /** vbytes of a spend of [inputs] P2WPKH coins to [outputScripts]: 72-byte signatures, as signed. */
    fun vbytes(inputs: Int, outputScripts: List<ByteArray>): Int {
        fun vlen(n: Int) = if (n < 0xfd) 1 else 3
        val base = 4 + vlen(inputs) + inputs * (32 + 4 + 1 + 4) + vlen(outputScripts.size) +
            outputScripts.sumOf { 8 + vlen(it.size) + it.size } + 4
        val witness = 2 + inputs * (1 + 1 + 72 + 1 + 33)
        return (base * 4 + witness + 3) / 4
    }

    /**
     * The spend of [picked] to [destination]: [amount] sats, or everything ([amount] null, no change),
     * at [feeRate] sat/vB. [rows] give the change index. Throws with a readable reason.
     */
    fun plan(e: JoinMarket.Export, picked: List<JarCoin>, rows: List<AddressRow>, destination: String, amount: Long?, feeRate: Double,
             /** The coins' previous transactions by txid (raw), put in the PSBT once checked; empty for a preview. */
             prevTxs: Map<String, ByteArray> = emptyMap()): Plan {
        require(picked.isNotEmpty()) { "Pick at least one coin." }
        require(picked.map { "${it.coin.txid}:${it.coin.vout}" }.toSet().size == picked.size) { "The same coin twice." }
        picked.forEach { require(spendable(it.coin)) { "Only confirmed jar coins can be sent (not bonds, not immature rewards)." } }
        require(feeRate >= 1.0 && feeRate <= 1000.0) { "The fee rate must be between 1 and 1000 sat/vB." }
        val to = runCatching { JoinMarket.scriptPubKey(e, destination) }.getOrElse { throw IllegalArgumentException("That destination address is not valid.") }
        val coins = picked.map { p ->
            val pub = pubkey(e, p.jar, p.branch, p.index)
            // The key the path gives must pay the coin's own address: a wrong row would make a PSBT no one can sign.
            require(segwitAddress(e, pub) == p.coin.address) { "A coin's key does not match its address. Look at the wallet again." }
            val prev = prevTxs[p.coin.txid]?.also { raw ->
                // Never trust the server's copy: it must hash to the coin's txid and pay the coin's amount to its script.
                val tx = com.kilombino.pyblockwatch.crypto.TxParse.parse(raw.toHexString())
                require(com.kilombino.pyblockwatch.crypto.TxParse.txid(tx) == p.coin.txid) { "A coin's previous transaction does not match its txid." }
                val o = tx.outputs.getOrNull(p.coin.vout)
                require(o != null && o.value == p.coin.value && o.scriptPubKey.contentEquals(Address.scriptPubKey(pub, ScriptType.P2WPKH))) {
                    "A coin's previous transaction does not match the coin."
                }
            }
            Psbt.Coin(p.coin.txid, p.coin.vout, p.coin.value, ScriptType.P2WPKH, pub, origin(e, p.jar, p.branch, p.index), prevTx = prev)
        }
        val total = picked.sumOf { it.coin.value }
        val jars = picked.map { it.jar }.toSortedSet()
        val changeJar = jars.first()
        val changeIndex = nextChangeIndex(rows, changeJar)
        val changePub = pubkey(e, changeJar, CHANGE_BRANCH, changeIndex)
        val changeScript = Address.scriptPubKey(changePub, ScriptType.P2WPKH)
        require(!changeScript.contentEquals(to)) { "The destination is this wallet's next change address." }
        if (amount == null) {
            val fee = kotlin.math.ceil(vbytes(coins.size, listOf(to)) * feeRate).toLong()
            val out = total - fee
            require(out >= DUST) { "The fee would take everything." }
            return Plan(coins, listOf(TxBuilder.Output(to, out)), emptyMap(), fee, out, 0, null, jars)
        }
        require(amount >= DUST) { "The amount is below the dust limit ($DUST sats)." }
        val feeWithChange = kotlin.math.ceil(vbytes(coins.size, listOf(to, changeScript)) * feeRate).toLong()
        val change = total - amount - feeWithChange
        if (change >= DUST) return Plan(coins, listOf(TxBuilder.Output(to, amount), TxBuilder.Output(changeScript, change)),
            mapOf(1 to Psbt.Change(changePub, ScriptType.P2WPKH, origin(e, changeJar, CHANGE_BRANCH, changeIndex))),
            feeWithChange, amount, change, changeJar, jars)
        // Too little left for a change output: it goes to the fee, as long as the coins cover it.
        val feeNoChange = kotlin.math.ceil(vbytes(coins.size, listOf(to)) * feeRate).toLong()
        require(total - amount >= feeNoChange) { "The coins picked (${total} sats) don't cover ${amount} sats and the fee." }
        return Plan(coins, listOf(TxBuilder.Output(to, amount)), emptyMap(), total - amount, amount, 0, null, jars)
    }

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }

    private fun segwitAddress(e: JoinMarket.Export, pub: ByteArray): String =
        Bech32.encodeSegwit(e.hrp, 0, Hashes.hash160(pub))
}
