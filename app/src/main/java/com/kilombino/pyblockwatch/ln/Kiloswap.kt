package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.crypto.Bech32
import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import com.kilombino.pyblockwatch.crypto.Secp256k1
import org.json.JSONObject
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom

/**
 * Lightning → on-chain through Kiloswap (swap.kilombino.com, a Boltz v2 backend on Bitcoin
 * BLAKE2b): frees room in the user's own channels and pays it to a fresh address of their
 * on-chain wallet. A reverse swap, all of it decided on the phone:
 *
 *  1. the pair's limits and fees (GET /v2/swap/reverse);
 *  2. a preimage and a claim key made here, kept only here (encrypted by [Store]); the swap is
 *     created with the preimage's hash and the claim key's public half;
 *  3. its answer is checked before anything is paid: the lockup address rebuilt from our key,
 *     the server's key, the hash and the timeout ([SwapScript]); the hold invoice for exactly
 *     the amount asked and the hash of our preimage; the on-chain amount what the fees say;
 *     enough blocks to the timeout;
 *  4. the hold invoice is paid from the app's own Lightning node (it stays held: Kiloswap can
 *     only settle it with the preimage, which appears on-chain when we claim);
 *  5. the lockup is found in the transaction Kiloswap sends, checked again (script and amount)
 *     and waited for one confirmation on the wallet's own server or node, and only then the
 *     preimage leaves the phone, inside the claim, by the script path.
 *
 * Every step is saved: a restart picks the swap up where it was. If the lockup never comes, the
 * held payment comes back by itself; if the claim never happens, Kiloswap takes the lockup back
 * after the timeout and the payment, never settled, also comes back.
 */
object Kiloswap {
    const val API = "https://swap.kilombino.com"
    const val ONION = "http://swapkqsnxocu2rnmwtaswpvchgl3teooeqgx43ookk5qqhzyx4rzqhid.onion"

    /** Fewer blocks than this before the timeout and a new swap is refused (time to wait for the lockup and claim). */
    const val MIN_BLOCKS_TO_TIMEOUT = 36

    // ------------------------------------------------------------------ the service

    data class Pair(val hash: String, val minimal: Long, val maximal: Long, val percentage: Double,
                    val lockupFee: Long, val claimFee: Long) {
        /** Kiloswap's fee on [amount] (Boltz rounds the percentage up). */
        fun serviceFee(amount: Long): Long = kotlin.math.ceil(amount * percentage / 100.0).toLong()
        /** What the lockup will hold for an invoice of [amount]. */
        fun onchainAmount(amount: Long): Long = amount - serviceFee(amount) - lockupFee
        /** About what lands in the wallet after the claim's own network fee. */
        fun receive(amount: Long): Long = onchainAmount(amount) - claimFee
    }

    /** The service's answer when a swap is created. */
    data class Created(val id: String, val invoice: String, val lockupAddress: String, val refundPublicKey: String,
                       val timeoutBlockHeight: Int, val onchainAmount: Long, val claimLeaf: String, val refundLeaf: String)

    /** Talking to the service: replaceable in tests and the regtest lab. */
    interface Api {
        fun get(path: String): JSONObject
        fun post(path: String, body: JSONObject): JSONObject
    }

    /**
     * swap.kilombino.com, through the app's Tor (its onion) when Tor runs, else straight. The onion
     * is plain http, which the app's network security config refuses to HttpURLConnection ("Cleartext
     * HTTP traffic … not permitted"): it goes as HTTP on a socket of our own through the SOCKS proxy
     * (the onion address is what authenticates the server). If the onion can't be reached, https.
     */
    object Http : Api {
        private fun call(method: String, path: String, body: JSONObject?): JSONObject {
            val proxy = com.kilombino.pyblockwatch.chain.Tor.proxyIfRunning()
            if (proxy != null) {
                val host = URL(ONION).host
                val sock = java.net.Socket(proxy)
                val connected = runCatching {
                    sock.connect(java.net.InetSocketAddress.createUnresolved(host, 80), 30_000); true
                }.getOrDefault(false)
                if (connected) {
                    // Connected: whatever happens now is the answer (a POST is never sent twice).
                    val r = com.kilombino.pyblockwatch.net.HttpLite.request(
                        method, ONION + path,
                        buildMap {
                            put("Accept", "application/json")
                            if (body != null) put("Content-Type", "application/json")
                        },
                        body?.toString()?.toByteArray(),
                        { _, _, _ -> sock }, readTimeoutMs = 60_000)
                    return answer(r.code, r.text())
                }
                runCatching { sock.close() }
            }
            val url = URL(API + path)
            val c = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = method; connectTimeout = 30_000; readTimeout = 60_000
                setRequestProperty("Accept", "application/json"); setRequestProperty("User-Agent", "Kilowallet")
                if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json") }
            }
            try {
                body?.let { b -> c.outputStream.use { it.write(b.toString().toByteArray()) } }
                val code = c.responseCode
                val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: "{}"
                return answer(code, text)
            } finally { c.disconnect() }
        }
        private fun answer(code: Int, text: String): JSONObject {
            val o = runCatching { JSONObject(text.ifBlank { "{}" }) }.getOrElse { throw IllegalStateException("Kiloswap answered HTTP $code") }
            if (code !in 200..299) throw IllegalStateException(o.optString("error", "HTTP $code"))
            return o
        }
        override fun get(path: String) = call("GET", path, null)
        override fun post(path: String, body: JSONObject) = call("POST", path, body)
    }

    fun pair(api: Api): Pair {
        val p = api.get("/v2/swap/reverse").getJSONObject("BTC").getJSONObject("BTC")
        val lim = p.getJSONObject("limits"); val fees = p.getJSONObject("fees"); val mf = fees.getJSONObject("minerFees")
        return Pair(p.getString("hash"), lim.getLong("minimal"), lim.getLong("maximal"), fees.getDouble("percentage"),
            mf.getLong("lockup"), mf.getLong("claim"))
    }

    fun create(api: Api, amount: Long, paymentHash: ByteArray, claimPublicKey: ByteArray, pairHash: String): Created {
        val o = api.post("/v2/swap/reverse", JSONObject().put("from", "BTC").put("to", "BTC").put("invoiceAmount", amount)
            .put("preimageHash", paymentHash.toHex()).put("claimPublicKey", claimPublicKey.toHex()).put("pairHash", pairHash))
        val tree = o.getJSONObject("swapTree")
        return Created(o.getString("id"), o.getString("invoice"), o.getString("lockupAddress"), o.getString("refundPublicKey"),
            o.getInt("timeoutBlockHeight"), o.getLong("onchainAmount"),
            tree.getJSONObject("claimLeaf").getString("output"), tree.getJSONObject("refundLeaf").getString("output"))
    }

    fun status(api: Api, id: String): String = api.get("/v2/swap/$id").getString("status")
    fun lockupHex(api: Api, id: String): String = api.get("/v2/swap/reverse/$id/transaction").getString("hex")

    // ------------------------------------------------------------------ checks before paying

    /** The scriptPubKey of a bc1/bcrt1 segwit address (the lockup address the service gave). */
    fun segwitScript(address: String): ByteArray {
        val a = address.trim().lowercase()
        val hrp = a.substringBefore('1')
        require(hrp == "bc" || hrp == "bcrt" || hrp == "tb") { "not a segwit address: $address" }
        val sw = Bech32.decodeSegwit(hrp, a) ?: throw IllegalArgumentException("bad address checksum: $address")
        val op = if (sw.witnessVersion == 0) 0x00 else (0x50 + sw.witnessVersion)
        return byteArrayOf(op.toByte(), sw.program.size.toByte()) + sw.program
    }

    /** The invoice as this phone's own node decodes it. */
    data class Invoice(val hash: String, val sats: Long, val blake2b: Boolean)

    /**
     * Why the swap the service created must not be paid, or null: the lockup address, the claim
     * leaf and the refund leaf are the ones rebuilt here; the invoice pays exactly [amount] for our
     * preimage's hash, on this chain; the lockup amount is what the fees said (one sat of rounding
     * allowed); the timeout leaves time.
     */
    fun mismatch(c: Created, amount: Long, paymentHash: ByteArray, claimPub: ByteArray, pair: Pair, inv: Invoice, tip: Int): String? {
        val server = runCatching { Hashes.hexToBytes(c.refundPublicKey) }.getOrNull()
        if (server == null || server.size != 33) return "the service's key is not a public key"
        val out = runCatching { SwapScript.reverse(server, claimPub, paymentHash, c.timeoutBlockHeight) }.getOrElse { return "the swap can't be rebuilt: ${it.message}" }
        val addr = runCatching { segwitScript(c.lockupAddress) }.getOrElse { return "the lockup address is not valid" }
        return when {
            !addr.contentEquals(out.pkScript) -> "the lockup address is not the one rebuilt from our key, the hash and the timeout"
            c.claimLeaf.lowercase() != out.claimLeaf.toHex() -> "the claim script is not ours"
            c.refundLeaf.lowercase() != out.refundLeaf.toHex() -> "the refund script is not the expected one"
            inv.hash.lowercase() != paymentHash.toHex() -> "the invoice is not for our secret's hash"
            inv.sats != amount -> "the invoice asks for ${inv.sats} sats, not $amount"
            !inv.blake2b -> "the invoice is not a BTC invoice"
            c.onchainAmount < pair.onchainAmount(amount) - 1 -> "the lockup would hold ${c.onchainAmount} sats, the fees said ${pair.onchainAmount(amount)}"
            c.timeoutBlockHeight - tip < MIN_BLOCKS_TO_TIMEOUT -> "the swap's timeout (block ${c.timeoutBlockHeight}) is too close"
            else -> null
        }
    }

    // ------------------------------------------------------------------ a swap and its steps

    enum class Phase { CREATED, PAID, CLAIMED, DONE, FAILED }

    /**
     * One swap as saved. [preimage] and [claimKey] are the secrets (hex), only ever on the phone.
     * [toScript]: the fresh address of the on-chain wallet the claim pays (as its script).
     */
    data class Swap(
        val id: String, val amount: Long, val preimage: String, val claimKey: String,
        val invoice: String, val serverKey: String, val lockupAddress: String, val timeout: Int, val onchainAmount: Long,
        val toScript: String, val toAddress: String, val created: Long,
        val phase: Phase = Phase.CREATED, val claimTxid: String? = null, val lockupTxid: String? = null,
        val note: String? = null, val claimFeeRate: Long = 1,
    ) {
        val paymentHash: ByteArray get() = Hashes.sha256(Hashes.hexToBytes(preimage))
        val claimPub: ByteArray get() = Secp256k1.compress(Secp256k1.publicPoint(BigInteger(claimKey, 16)))
        fun output(): SwapScript.Output = SwapScript.reverse(Hashes.hexToBytes(serverKey), claimPub, paymentHash, timeout)
        val open: Boolean get() = phase == Phase.CREATED || phase == Phase.PAID || phase == Phase.CLAIMED

        fun toJson(): JSONObject = JSONObject().put("id", id).put("amount", amount).put("invoice", invoice).put("serverKey", serverKey)
            .put("lockupAddress", lockupAddress).put("timeout", timeout).put("onchainAmount", onchainAmount).put("toScript", toScript)
            .put("toAddress", toAddress).put("created", created).put("phase", phase.name).put("claimTxid", claimTxid ?: JSONObject.NULL)
            .put("lockupTxid", lockupTxid ?: JSONObject.NULL).put("note", note ?: JSONObject.NULL).put("claimFeeRate", claimFeeRate)

        companion object {
            fun fromJson(o: JSONObject, preimage: String, claimKey: String) = Swap(
                o.getString("id"), o.getLong("amount"), preimage, claimKey, o.getString("invoice"), o.getString("serverKey"),
                o.getString("lockupAddress"), o.getInt("timeout"), o.getLong("onchainAmount"), o.getString("toScript"),
                o.getString("toAddress"), o.getLong("created"), Phase.valueOf(o.getString("phase")),
                o.optString("claimTxid").takeIf { !o.isNull("claimTxid") && it.isNotEmpty() },
                o.optString("lockupTxid").takeIf { !o.isNull("lockupTxid") && it.isNotEmpty() },
                o.optString("note").takeIf { !o.isNull("note") && it.isNotEmpty() }, o.optLong("claimFeeRate", 1))
        }
    }

    /** Fresh secrets for a new swap: a 32-byte preimage and a claim key, both from the system's CSPRNG. */
    fun newSecrets(rng: SecureRandom = SecureRandom()): kotlin.Pair<ByteArray, BigInteger> {
        val pre = ByteArray(32).also { rng.nextBytes(it) }
        var k: BigInteger
        do { k = BigInteger(1, ByteArray(32).also { rng.nextBytes(it) }) } while (k.signum() == 0 || k >= Secp256k1.N)
        return pre to k
    }

    /** What the wallet around the swap provides: its own node and server, its Lightning node. */
    interface Wallet {
        /** The chain tip as the wallet's own server or node sees it. */
        fun tip(): Int
        /** Confirmations of [txid] paying [script], as the wallet's own server or node sees it (0 = mempool or unseen). */
        fun confirmations(txid: String, script: ByteArray): Int
        /** Sends [hex] through the wallet's own server or node; returns the txid. */
        fun broadcast(hex: String): String
    }

    /**
     * One step of an open swap, from what the service, the chain and the wallet say now. Returns the
     * swap as it is after the step (save it), unchanged when there is nothing to do yet.
     */
    fun step(s: Swap, api: Api, w: Wallet): Swap {
        if (!s.open) return s
        val st = runCatching { status(api, s.id) }.getOrNull()
        when (s.phase) {
            Phase.CLAIMED -> {
                // The claim is out: done once it confirms (Kiloswap then settles the held payment).
                val c = s.claimTxid ?: return s.copy(phase = Phase.PAID)
                if (runCatching { w.confirmations(c, Hashes.hexToBytes(s.toScript)) }.getOrDefault(0) >= 1 || st == "invoice.settled")
                    return s.copy(phase = Phase.DONE, note = null)
                // Not seen yet: send it again (a node that dropped it, a restart before it left).
                runCatching { claimHex(s, lockupHex(api, s.id))?.let { w.broadcast(it) } }
                return s
            }
            else -> {}
        }
        when (st) {
            "swap.expired", "invoice.expired", "transaction.failed", "transaction.refunded", "invoice.failedToPay" ->
                return s.copy(phase = Phase.FAILED, note = st)
        }
        if (st != "transaction.mempool" && st != "transaction.confirmed") {
            if (w.tip() >= s.timeout) return s.copy(phase = Phase.FAILED, note = "timeout passed without a lockup")
            return s
        }
        // The lockup is out: check it ourselves before anything leaves the phone.
        val out = s.output()
        val lockup = SwapScript.findLockup(lockupHex(api, s.id), out, s.onchainAmount).getOrElse {
            return s.copy(note = "lockup refused: ${it.message}")
        }
        // One confirmation on our own server/node: a lockup in the mempool could still be double-spent
        // after the preimage is out.
        val conf = runCatching { w.confirmations(lockup.txid, out.pkScript) }.getOrDefault(0)
        if (conf < 1) return s.copy(lockupTxid = lockup.txid, note = "waiting for the lockup to confirm")
        if (w.tip() >= s.timeout - 2) return s.copy(note = "too close to the timeout to claim safely", lockupTxid = lockup.txid)
        val claim = SwapScript.claim(out, lockup, Hashes.hexToBytes(s.preimage), BigInteger(s.claimKey, 16),
            Hashes.hexToBytes(s.toScript), s.claimFeeRate)
        val sent = runCatching { w.broadcast(claim.hex) }
        // Also handed to Kiloswap, which relays it (and settles the held payment from its witness).
        runCatching { api.post("/v2/chain/BTC/transaction", JSONObject().put("hex", claim.hex)) }
        return s.copy(phase = Phase.CLAIMED, claimTxid = claim.txid, lockupTxid = lockup.txid,
            note = sent.exceptionOrNull()?.let { "claim sent to Kiloswap; our node said: ${it.message}" })
    }

    /** The claim of [s] again, to resend it (same txid: the signature is over the same message). */
    fun claimHex(s: Swap, lockupHex: String): String? = runCatching {
        val out = s.output()
        val l = SwapScript.findLockup(lockupHex, out, s.onchainAmount).getOrThrow()
        SwapScript.claim(out, l, Hashes.hexToBytes(s.preimage), BigInteger(s.claimKey, 16), Hashes.hexToBytes(s.toScript), s.claimFeeRate).hex
    }.getOrNull()

    /** The claim's fee rate: within the claim fee the swap set aside, at least 1 sat/vB. */
    fun claimFeeRate(pair: Pair, toScriptLen: Int): Long = maxOf(1L, pair.claimFee / SwapScript.claimVsize(toScriptLen))
}
