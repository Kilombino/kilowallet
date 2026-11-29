package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Ripemd160
import com.kilombino.pyblockwatch.crypto.Schnorr
import com.kilombino.pyblockwatch.crypto.Secp256k1
import com.kilombino.pyblockwatch.crypto.TxParse
import java.io.ByteArrayOutputStream
import java.math.BigInteger

/**
 * A Boltz v2 (taproot) reverse swap's output, rebuilt on the phone from data it checks, and the
 * script-path claim that spends it. Same construction as Kiloswap's guard
 * (/opt/kiloswap/guard/internal/swapscript, boltz-core):
 *
 *   internal key  MuSig2 KeyAgg (BIP-327) of [server, user], unsorted
 *   claim leaf    OP_SIZE 32 OP_EQUALVERIFY OP_HASH160 <ripemd160(paymentHash)> OP_EQUALVERIFY <user x-only> OP_CHECKSIG
 *   refund leaf   <server x-only> OP_CHECKSIGVERIFY <timeout> OP_CHECKLOCKTIMEVERIFY
 *
 * Kiloswap signs nothing cooperatively, so the claim always goes by the script path: witness
 * [signature, preimage, claim leaf, control block]. The signature is BIP-341/342 with
 * SIGHASH_DEFAULT, the message every Bitcoin BLAKE2b node accepts (the opt-in unified sighash
 * is for anti-replay; this coin only exists on the BLAKE2b chain, so there is nothing to replay).
 */
object SwapScript {
    private const val LEAF_VERSION = 0xc0

    class Output(
        val claimLeaf: ByteArray,
        val refundLeaf: ByteArray,
        /** x-only internal key (the MuSig2 aggregate). */
        val internalKey: ByteArray,
        /** x-only output key, and whether its point has an odd y (the control block's parity bit). */
        val outputKey: ByteArray,
        val outputOddY: Boolean,
    ) {
        val pkScript: ByteArray get() = byteArrayOf(0x51, 0x20) + outputKey
        val claimLeafHash: ByteArray get() = leafHash(claimLeaf)
        /** Spending through the claim leaf: the refund leaf is its only sibling. */
        val claimControlBlock: ByteArray get() =
            byteArrayOf((LEAF_VERSION or if (outputOddY) 1 else 0).toByte()) + internalKey + leafHash(refundLeaf)
    }

    // ---------------------------------------------------------------- building

    /** The reverse swap's output for [server]'s and [user]'s 33-byte keys, the payment hash and the timeout height. */
    fun reverse(server: ByteArray, user: ByteArray, paymentHash: ByteArray, timeout: Int): Output {
        require(server.size == 33 && user.size == 33) { "33-byte compressed keys" }
        require(paymentHash.size == 32) { "a 32-byte payment hash" }
        require(timeout in 1 until 500_000_000) { "the timeout must be a block height" }
        val claim = byteArrayOf(0x82.toByte(), 0x01, 0x20, 0x88.toByte(), 0xa9.toByte(), 0x14) + Ripemd160.digest(paymentHash) +
            byteArrayOf(0x88.toByte(), 0x20) + xOnly(user) + byteArrayOf(0xac.toByte())
        val refund = byteArrayOf(0x20) + xOnly(server) + byteArrayOf(0xad.toByte()) + scriptNum(timeout.toLong()) + byteArrayOf(0xb1.toByte())
        val agg = keyAgg(listOf(server, user))
        val internalX = Secp256k1.xOnly(agg)
        val root = branch(leafHash(claim), leafHash(refund))
        val t = BigInteger(1, Hashes.taggedHash("TapTweak", internalX + root))
        require(t < Secp256k1.N) { "tweak out of range" }
        val q = Secp256k1.add(Secp256k1.liftX(BigInteger(1, internalX)), Secp256k1.multiply(t, Secp256k1.G))
        return Output(claim, refund, internalX, Secp256k1.xOnly(q), q.y!!.testBit(0))
    }

    /** BIP-327 KeyAgg, keys in the order given (boltz-core does not sort): the aggregate point. */
    fun keyAgg(keys: List<ByteArray>): Secp256k1.Point {
        val l = Hashes.taggedHash("KeyAgg list", keys.fold(ByteArray(0)) { a, k -> a + k })
        val second = keys.firstOrNull { !it.contentEquals(keys[0]) }
        var q = Secp256k1.INFINITY
        for (k in keys) {
            val a = if (second != null && k.contentEquals(second)) BigInteger.ONE
                else BigInteger(1, Hashes.taggedHash("KeyAgg coefficient", l + k)).mod(Secp256k1.N)
            q = Secp256k1.add(q, Secp256k1.multiply(a, Secp256k1.decompress(k)))
        }
        require(!q.isInfinity) { "the keys add up to nothing" }
        return q
    }

    fun leafHash(script: ByteArray): ByteArray =
        Hashes.taggedHash("TapLeaf", byteArrayOf(LEAF_VERSION.toByte()) + compactSize(script.size.toLong()) + script)

    private fun branch(a: ByteArray, b: ByteArray): ByteArray {
        val (x, y) = if (compare(a, b) <= 0) a to b else b to a
        return Hashes.taggedHash("TapBranch", x + y)
    }

    private fun compare(a: ByteArray, b: ByteArray): Int {
        for (i in a.indices) { val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff); if (d != 0) return d }
        return 0
    }

    private fun xOnly(k: ByteArray) = k.copyOfRange(1, 33)

    /** A minimal script number push (as btcd's AddInt64 / bitcoinjs' script.number.encode). */
    internal fun scriptNum(n: Long): ByteArray {
        if (n == 0L) return byteArrayOf(0x00)
        if (n in 1..16) return byteArrayOf((0x50 + n).toByte())
        val out = ArrayList<Byte>()
        var v = n
        while (v > 0) { out.add((v and 0xff).toByte()); v = v ushr 8 }
        if (out.last().toInt() and 0x80 != 0) out.add(0)
        return byteArrayOf(out.size.toByte()) + out.toByteArray()
    }

    // ---------------------------------------------------------------- checking the lockup

    /** Where the swap's coins are in [lockupHex]: the one output paying [output] exactly [amount]. */
    class Lockup(val txid: String, val vout: Int, val value: Long)

    /**
     * Why the lockup transaction is not the one the swap promised, or the lockup itself: one output
     * whose script is the rebuilt [output] and whose value is at least [expected] sats. Checked
     * before the preimage leaves the phone.
     */
    fun findLockup(lockupHex: String, output: Output, expected: Long): Result<Lockup> = runCatching {
        val tx = TxParse.parse(lockupHex)
        val hits = tx.outputs.withIndex().filter { it.value.scriptPubKey.contentEquals(output.pkScript) }
        require(hits.isNotEmpty()) { "the lockup transaction does not pay the swap's address (rebuilt here)" }
        require(hits.size == 1) { "the lockup transaction pays the swap's address more than once" }
        val o = hits[0]
        require(o.value.value >= expected) { "the lockup holds ${o.value.value} sats, the swap promised $expected" }
        Lockup(TxParse.txid(tx), o.index, o.value.value)
    }

    // ---------------------------------------------------------------- claiming

    /** The claim's virtual size (one script-path input, one output of [outScriptLen] bytes), for its fee. */
    fun claimVsize(outScriptLen: Int): Int {
        // base: version 4 + in count 1 + outpoint 36 + script len 1 + sequence 4 + out count 1 + value 8 + len 1 + script + locktime 4
        val base = 4 + 1 + 36 + 1 + 4 + 1 + 8 + 1 + outScriptLen + 4
        // witness: marker+flag 2, items count 1, sig 1+64, preimage 1+32, leaf 1+~73, control 1+65
        val wit = 2 + 1 + 65 + 33 + (1 + 73) + (1 + 65)
        return (base * 4 + wit + 3) / 4
    }

    class Claim(val hex: String, val txid: String, val fee: Long, val value: Long)

    /**
     * The claim transaction: [lockup] spent through the claim leaf to [toScript], paying [feeRate]
     * sat/vB. [claimKey] is the swap's claim private key, [preimage] the secret behind the invoice.
     */
    fun claim(output: Output, lockup: Lockup, preimage: ByteArray, claimKey: BigInteger, toScript: ByteArray,
              feeRate: Long, auxRand: ByteArray? = null): Claim {
        require(preimage.size == 32) { "a 32-byte preimage" }
        val fee = feeRate * claimVsize(toScript.size)
        val value = lockup.value - fee
        require(value >= 330) { "after the network fee (${fee} sats) the claim would be dust" }
        val version = 2L; val locktime = 0L; val sequence = 0xfffffffdL
        val outpoint = Hashes.hexToBytes(lockup.txid).reversedArray() + u32le(lockup.vout.toLong())
        val sighash = scriptPathSighash(version, locktime, outpoint, lockup.value, output.pkScript, sequence,
            listOf(toScript to value), output.claimLeafHash)
        val sig = if (auxRand != null) Schnorr.sign(claimKey, sighash, auxRand) else Schnorr.sign(claimKey, sighash)
        val base = ByteArrayOutputStream().apply {
            write(u32le(version)); write(1); write(outpoint); write(0); write(u32le(sequence))
            write(1); write(u64le(value)); write(compactSize(toScript.size.toLong())); write(toScript); write(u32le(locktime))
        }.toByteArray()
        val witness = listOf(sig, preimage, output.claimLeaf, output.claimControlBlock)
        val full = ByteArrayOutputStream().apply {
            write(u32le(version)); write(0); write(1)
            write(1); write(outpoint); write(0); write(u32le(sequence))
            write(1); write(u64le(value)); write(compactSize(toScript.size.toLong())); write(toScript)
            write(compactSize(witness.size.toLong())); witness.forEach { write(compactSize(it.size.toLong())); write(it) }
            write(u32le(locktime))
        }.toByteArray()
        val txid = Hashes.doubleSha256(base).reversedArray().let { b -> b.joinToString("") { "%02x".format(it) } }
        return Claim(full.joinToString("") { "%02x".format(it) }, txid, fee, value)
    }

    /** BIP-341 signature message for a script-path spend of the only input (ext_flag 1, no annex), hashed. */
    internal fun scriptPathSighash(version: Long, locktime: Long, outpoint: ByteArray, amount: Long, spentScript: ByteArray,
                                   sequence: Long, outputs: List<Pair<ByteArray, Long>>, leafHash: ByteArray): ByteArray {
        val m = ByteArrayOutputStream()
        m.write(0x00)                                  // epoch
        m.write(0x00)                                  // SIGHASH_DEFAULT
        m.write(u32le(version)); m.write(u32le(locktime))
        m.write(Hashes.sha256(outpoint))
        m.write(Hashes.sha256(u64le(amount)))
        m.write(Hashes.sha256(compactSize(spentScript.size.toLong()) + spentScript))
        m.write(Hashes.sha256(u32le(sequence)))
        val o = ByteArrayOutputStream(); outputs.forEach { (s, v) -> o.write(u64le(v)); o.write(compactSize(s.size.toLong())); o.write(s) }
        m.write(Hashes.sha256(o.toByteArray()))
        m.write(0x02)                                  // spend type: ext_flag 1 (script path), no annex
        m.write(u32le(0))                              // input index
        m.write(leafHash)
        m.write(0x00)                                  // key_version
        m.write(u32le(0xffffffffL))                    // codesep_pos: none
        return Hashes.taggedHash("TapSighash", m.toByteArray())
    }

    private fun u32le(v: Long) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())
    private fun u64le(v: Long) = ByteArray(8) { ((v ushr (8 * it)) and 0xFF).toByte() }
    private fun compactSize(n: Long): ByteArray = when {
        n < 0xfd -> byteArrayOf(n.toByte())
        n <= 0xffff -> byteArrayOf(0xfd.toByte(), n.toByte(), (n ushr 8).toByte())
        else -> byteArrayOf(0xfe.toByte()) + u32le(n)
    }
}
