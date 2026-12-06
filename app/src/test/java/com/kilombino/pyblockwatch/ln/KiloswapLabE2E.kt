package com.kilombino.pyblockwatch.ln

import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import com.kilombino.pyblockwatch.crypto.Secp256k1
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightning → on-chain against Kiloswap's REGTEST lab (/mnt/datos2/kiloswap-lab, `kiloswap-lab start`),
 * never production: the app's code creates the swap, checks it, waits for the lockup, checks it
 * again and claims by the script path; the lab's lnd-user pays the hold invoice (standing in for
 * the app's own node) and its knots mines. Run with KW_KILOSWAP_LAB=http://127.0.0.1:29001.
 */
class KiloswapLabE2E {
    private val lab = System.getenv("KW_KILOSWAP_LAB")
    private val dir = File("/mnt/datos2/kiloswap-lab/src/swap/deploy/regtest")

    private fun sh(vararg cmd: String): String {
        val p = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText(); p.waitFor()
        return out.trim()
    }
    private fun knots(vararg a: String) = sh("docker", "compose", "exec", "-T", "knots", "bitcoin-cli", "-regtest", "-rpcuser=lab", "-rpcpassword=lab", *a)
    private fun lncli(vararg a: String) = sh("docker", "compose", "exec", "-T", "lnd-user", "lncli", "--network=regtest", *a)
    private fun mine(n: Int) { knots("generatetoaddress", "$n", knots("-rpcwallet=boltz", "getnewaddress")) }

    private val api = object : Kiloswap.Api {
        fun call(m: String, path: String, body: JSONObject?): JSONObject {
            val c = URL(lab + path).openConnection() as HttpURLConnection
            c.requestMethod = m; c.setRequestProperty("Content-Type", "application/json")
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) } }
            val code = c.responseCode
            val t = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
            val o = JSONObject(t)
            if (code !in 200..299) throw IllegalStateException(o.optString("error", "HTTP $code"))
            return o
        }
        override fun get(path: String) = call("GET", path, null)
        override fun post(path: String, body: JSONObject) = call("POST", path, body)
    }

    private val wallet = object : Kiloswap.Wallet {
        override fun tip() = knots("getblockcount").toInt()
        override fun confirmations(txid: String, script: ByteArray): Int {
            for (v in 0..3) {
                val r = knots("gettxout", txid, "$v", "true")
                if (r.isBlank()) continue
                val o = JSONObject(r)
                if (o.getJSONObject("scriptPubKey").getString("hex") == script.toHex()) return o.optInt("confirmations")
            }
            return 0
        }
        override fun broadcast(hex: String): String = knots("sendrawtransaction", hex)
    }

    @Test fun reverseSwapEndToEnd() {
        assumeTrue("set KW_KILOSWAP_LAB to the regtest lab's API", lab != null)
        val pair = Kiloswap.pair(api)
        val amount = 50_000L
        assertTrue(amount in pair.minimal..pair.maximal)
        val (pre, key) = Kiloswap.newSecrets()
        val claimPub = Secp256k1.compress(Secp256k1.publicPoint(key))
        val hash = Hashes.sha256(pre)
        val c = Kiloswap.create(api, amount, hash, claimPub, pair.hash)
        // The invoice as a node decodes it (here the lab's lnd-user; in the app, the phone's own node).
        val d = JSONObject(lncli("decodepayreq", c.invoice))
        val feats = d.optJSONObject("features")?.keys()?.asSequence()?.toSet() ?: emptySet()
        val inv = Kiloswap.Invoice(d.getString("payment_hash"), d.getString("num_satoshis").toLong(), "512" in feats || "513" in feats)
        assertNull(Kiloswap.mismatch(c, amount, hash, claimPub, pair, inv, wallet.tip()))
        // A tampered answer is refused before paying.
        assertTrue(Kiloswap.mismatch(c.copy(timeoutBlockHeight = c.timeoutBlockHeight + 1), amount, hash, claimPub, pair, inv, wallet.tip()) != null)
        assertTrue(Kiloswap.mismatch(c, amount, Hashes.sha256(hash), claimPub, pair, inv, wallet.tip()) != null)
        assertTrue(Kiloswap.mismatch(c, amount + 1, hash, claimPub, pair, inv, wallet.tip()) != null)

        val to = byteArrayOf(0x00, 0x14) + Hashes.hash160(Secp256k1.compress(Secp256k1.publicPoint(java.math.BigInteger.valueOf(424242))))
        var s = Kiloswap.Swap(c.id, amount, pre.toHex(), key.toString(16), c.invoice, c.refundPublicKey, c.lockupAddress,
            c.timeoutBlockHeight, c.onchainAmount, to.toHex(), "lab", System.currentTimeMillis() / 1000,
            claimFeeRate = Kiloswap.claimFeeRate(pair, to.size))
        // Pays in the background: the hold invoice stays held until the claim reveals the preimage.
        val payer = ProcessBuilder("docker", "compose", "exec", "-T", "lnd-user", "lncli", "--network=regtest", "payinvoice", "--force",
            "--timeout", "300s", c.invoice).directory(dir).redirectErrorStream(true).start()
        s = s.copy(phase = Kiloswap.Phase.PAID)
        var sawUnconfirmed = false
        val deadline = System.currentTimeMillis() + 240_000
        while (s.phase == Kiloswap.Phase.PAID && System.currentTimeMillis() < deadline) {
            val before = s
            s = Kiloswap.step(s, api, wallet)
            if (s.note == "waiting for the lockup to confirm") { sawUnconfirmed = true; assertEquals(Kiloswap.Phase.PAID, s.phase); mine(1) }
            if (s === before) Thread.sleep(2_000)
        }
        assertEquals("claimed (note: ${s.note})", Kiloswap.Phase.CLAIMED, s.phase)
        assertTrue("the preimage only went out after the lockup confirmed", sawUnconfirmed)
        mine(1)
        repeat(30) { if (s.phase != Kiloswap.Phase.DONE) { s = Kiloswap.step(s, api, wallet); Thread.sleep(2_000) } }
        assertEquals(Kiloswap.Phase.DONE, s.phase)
        assertTrue(wallet.confirmations(s.claimTxid!!, to) >= 1)
        // The hold invoice got settled from the claim's witness.
        payer.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)
        val st = Kiloswap.status(api, s.id)
        println("swap ${s.id}: claimed ${s.claimTxid} (lockup ${s.lockupTxid}), status $st, payer: ${payer.inputStream.bufferedReader().readText().take(300)}")
        assertTrue(st == "invoice.settled" || st == "transaction.claimed")
    }
}
