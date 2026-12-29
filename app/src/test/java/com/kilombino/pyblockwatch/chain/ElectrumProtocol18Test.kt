package com.kilombino.pyblockwatch.chain

import com.kilombino.pyblockwatch.crypto.BlockHeader
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections

/**
 * Electrum protocol 1.8 (paulscode/electrs-pruned docs/electrum-header-v2.md): the client asks for 1.4 up to 1.8,
 * which a server on a chain with 164-byte headers requires (Electrs Pruned refuses anything below), reads headers
 * in both forms at any version by walking bit 31 of each version, and asks for the relay fee by whichever method
 * the server has. The fake server below answers as that server does (its 1.4 method set at 1.8: block.headers as
 * one hex string, blockchain.relayfee, no mempool.get_info), or as Fulcrum/ElectrumX at 1.6.
 */
class ElectrumProtocol18Test {
    /** Headers 961637–961640 of the BTC chain: three of 80 bytes, then the first of 164 (the activation). */
    private val acrossActivation = javaClass.classLoader!!.getResource("headers_across_activation_961637.txt")!!.readText()
        .lines().filter { it.isNotBlank() }

    private class Fake(val maxVersion: String, val listForm: Boolean, val hasGetInfo: Boolean, val hasRelayFee: Boolean,
                       val headers: List<String>, val firstHeight: Int) : AutoCloseable {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
        var versionAsked: JSONArray? = null
        private fun cmp(a: String, b: String): Int {
            val x = a.split('.').map { it.toInt() }; val y = b.split('.').map { it.toInt() }
            for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d }
            return 0
        }
        private val thread = Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    s.use {
                        val input = java.io.PushbackInputStream(s.getInputStream())
                        val first = input.read()
                        if (first == 0x16 || first < 0) return@use   // a TLS hello: a plain-TCP server just hangs up
                        input.unread(first)
                        val r = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
                        val w = s.getOutputStream().bufferedWriter()
                        while (true) {
                            val line = r.readLine() ?: break
                            val q = JSONObject(line); val id = q.get("id"); val m = q.getString("method"); val p = q.getJSONArray("params")
                            asked += m
                            fun ok(v: Any?) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", v ?: JSONObject.NULL)
                            fun err(code: Int, msg: String) = JSONObject().put("jsonrpc", "2.0").put("id", id)
                                .put("error", JSONObject().put("code", code).put("message", msg))
                            val reply = when (m) {
                                "server.version" -> {
                                    versionAsked = p.getJSONArray(1)
                                    val hi = p.getJSONArray(1).getString(1)
                                    val agreed = if (cmp(hi, maxVersion) >= 0) maxVersion else hi
                                    if (maxVersion == "1.8" && cmp(hi, "1.8") < 0) err(1, "unsupported request MinMax(\"${p.getJSONArray(1).getString(0)}\", \"$hi\") by ${p.getString(0)}: " +
                                        "this chain uses 164-byte block headers with a BLAKE2b block hash, which a client below protocol 1.8 cannot read.")
                                    else ok(JSONArray().put("fake").put(agreed))
                                }
                                "blockchain.headers.subscribe" -> ok(JSONObject().put("height", firstHeight + headers.size - 1).put("hex", headers.last()))
                                "blockchain.block.header" -> ok(headers[p.getInt(0) - firstHeight])
                                "blockchain.block.headers" -> {
                                    val from = p.getInt(0) - firstHeight
                                    val run = headers.drop(from).take(p.getInt(1))
                                    ok(if (listForm) JSONObject().put("count", run.size).put("headers", JSONArray(run)).put("max", 2016)
                                       else JSONObject().put("count", run.size).put("hex", run.joinToString("")).put("max", 2016))
                                }
                                "blockchain.relayfee" -> if (hasRelayFee) ok(0.00001) else err(-32601, "unknown method \"blockchain.relayfee\"")
                                "mempool.get_info" -> if (hasGetInfo) ok(JSONObject().put("minrelaytxfee", 0.00002)) else err(-32601, "unknown method mempool.get_info")
                                else -> err(-32601, "unknown method $m")
                            }
                            w.write(reply.toString()); w.write("\n"); w.flush()
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val endpoint get() = NodeEndpoint("127.0.0.1", server.localPort, true)
        override fun close() { server.close() }
    }

    /** As Electrs Pruned on a chain with 164-byte headers: 1.8 exactly, its 1.4 method set, headers as one hex string. */
    private fun electrsPruned() = Fake("1.8", listForm = false, hasGetInfo = false, hasRelayFee = true, headers = acrossActivation, firstHeight = 961637)

    @Test fun negotiatesOneEightWithAServerThatRequiresIt() {
        electrsPruned().use { f ->
            val c = ElectrumClient(f.endpoint, null)
            try {
                c.connect()
                assertEquals("1.8", c.protocol)
                assertEquals(JSONArray().put("1.4").put("1.8").toString(), f.versionAsked.toString())
                assertEquals(961640, c.blockHeight())
                assertEquals(328, c.tipHeaderHex().length)
            } finally { c.close() }
        }
    }

    @Test fun relayFeeFallsBackWhenMempoolGetInfoIsUnknown() {
        electrsPruned().use { f ->
            val c = ElectrumClient(f.endpoint, null)
            try {
                c.connect()
                assertEquals(0.00001, c.relayFeePerKb(), 1e-12)
                assertTrue(f.asked.containsAll(listOf("mempool.get_info", "blockchain.relayfee")))
                // The connection is still good after the server said it doesn't know a method.
                assertEquals(961640, c.blockHeight())
            } finally { c.close() }
        }
        // ElectrumX at 1.6: mempool.get_info only.
        Fake("1.6", listForm = true, hasGetInfo = true, hasRelayFee = false, headers = acrossActivation, firstHeight = 961637).use { f ->
            val c = ElectrumClient(f.endpoint, null)
            try { c.connect(); assertEquals("1.6", c.protocol); assertEquals(0.00002, c.relayFeePerKb(), 1e-12) } finally { c.close() }
        }
        // ElectrumX / electrs-esplora at 1.4: blockchain.relayfee only.
        Fake("1.4", listForm = false, hasGetInfo = false, hasRelayFee = true, headers = acrossActivation, firstHeight = 961637).use { f ->
            val c = ElectrumClient(f.endpoint, null)
            try { c.connect(); assertEquals("1.4", c.protocol); assertEquals(0.00001, c.relayFeePerKb(), 1e-12); assertTrue("blockchain.relayfee" in f.asked && "mempool.get_info" !in f.asked) } finally { c.close() }
        }
    }

    /** A batch across the activation, one hex string at 1.8: walked 80, 80, 80, 164, and each links to the one before. */
    @Test fun concatenatedHeadersAcrossTheActivationAtOneEight() {
        for (list in listOf(false, true)) Fake("1.8", listForm = list, hasGetInfo = false, hasRelayFee = true, headers = acrossActivation, firstHeight = 961637).use { f ->
            val c = ElectrumClient(f.endpoint, null)
            try {
                c.connect()
                val got = c.headers(961637, 4)
                assertEquals(acrossActivation, got)
                assertEquals(listOf(160, 160, 160, 328), got.map { it.length })
                val parsed = got.map(BlockHeader::parse)
                for (i in 1 until parsed.size) {
                    val prev = parsed[i].raw.copyOfRange(4, 36).reversedArray().toHex()
                    assertEquals("header ${961637 + i} links to the one before", BlockHeader.blockHash(parsed[i - 1]), prev)
                }
            } finally { c.close() }
        }
    }

    @Test fun splitHeadersWalksAndChecksTheLength() {
        val hex = acrossActivation.joinToString("")
        assertEquals(acrossActivation, ElectrumClient.splitHeaders(hex, 4))
        assertEquals(acrossActivation.take(2), ElectrumClient.splitHeaders(acrossActivation.take(2).joinToString(""), 2))
        // Too few or too many bytes for the count: refused, never cut on a guessed stride.
        for ((h, n) in listOf(hex to 3, hex to 5, hex.dropLast(2) to 4, hex + "00" to 4)) {
            try { ElectrumClient.splitHeaders(h, n); fail("$n from ${h.length / 2} bytes") } catch (e: ElectrumException) { assertTrue(e.message!!.contains("block.headers")) }
        }
        // The old equal-stride cut gave four headers of 101 bytes here.
        assertEquals(404 * 2, hex.length)
        // List form: a header whose length disagrees with its version is refused.
        val bad = JSONObject().put("count", 1).put("headers", JSONArray().put(acrossActivation[3].take(160)))
        try { ElectrumClient.headersFrom(bad); fail() } catch (e: ElectrumException) { assertTrue(e.message!!.contains("its version says 164")) }
    }

    /** Below 1.8 the server refuses, with its reason in the error: a client that asked only 1.6 never gets in. */
    @Test fun theRefusalBelowOneEightIsWhatTheOldClientSaw() {
        electrsPruned().use { f ->
            val s = java.net.Socket("127.0.0.1", f.server.localPort)
            s.use {
                val w = s.getOutputStream().bufferedWriter(); val r = BufferedReader(InputStreamReader(s.getInputStream()))
                w.write(JSONObject().put("jsonrpc", "2.0").put("id", 0).put("method", "server.version")
                    .put("params", JSONArray().put("PyBlockWatch").put(JSONArray().put("1.4").put("1.6"))).toString() + "\n"); w.flush()
                assertTrue(r.readLine().contains("which a client below protocol 1.8 cannot read"))
            }
        }
    }

    /**
     * Against a real Electrs Pruned (paulscode/electrs-pruned patches on electrs 0.11.1) over a regtest BLAKE2b
     * chain: KW_EHV2=host:port (plain TCP), KW_EHV2_FORK=the activation height. Skipped without them.
     */
    @Test fun liveElectrsPruned() {
        val at = System.getenv("KW_EHV2") ?: return
        val fork = System.getenv("KW_EHV2_FORK")?.toInt() ?: return
        val c = ElectrumClient(NodeEndpoint(at.substringBeforeLast(':'), at.substringAfterLast(':').toInt(), true), null)
        try {
            c.connect()
            assertEquals("1.8", c.protocol)
            val tip = c.blockHeight()
            assertEquals(328, c.tipHeaderHex().length)
            assertEquals(0.00001, c.relayFeePerKb(), 1e-12)
            val from = fork - 5
            val got = c.headers(from, 10)
            assertEquals(10, got.size)
            assertEquals(List(5) { 160 } + List(5) { 328 }, got.map { it.length })
            val parsed = got.map(BlockHeader::parse)
            for (i in 1 until parsed.size)
                assertEquals("header ${from + i} links", BlockHeader.blockHash(parsed[i - 1]), parsed[i].raw.copyOfRange(4, 36).reversedArray().toHex())
            assertEquals(got[7], c.blockHeader(from + 7))
            println("live Electrs Pruned: 1.8, tip $tip, headers ${from}..${from + 9} across the activation at $fork link")
        } finally { c.close() }
    }

    /** KW_LIVE18=1: the default BTC server (Shulcrum behind fulcrum.kilombino.com:17717) and the public SHA-256 ones, asked for up to 1.8. */
    @Test fun liveDefaultAndPublicServers() {
        System.getenv("KW_LIVE18") ?: return
        val b = ElectrumClient(NodeEndpoint.default(Chain.BLAKE2B), null)
        try {
            b.connect()
            val tip = b.blockHeight()
            val hs = b.headers(tip - 2, 3)
            assertEquals(3, hs.size); assertTrue(hs.all { it.length == 328 })
            assertTrue(b.relayFeePerKb() > 0)
            println("BTC default: ${b.serverVersion} at ${b.protocol}, tip $tip, relay fee ${b.relayFeePerKb()}")
        } finally { b.close() }
        for (e in Chain.publicServers) {
            val c = ElectrumClient(e, null)
            val reached = runCatching { c.connect() }.onFailure { println("SHA-256 ${e.host}: not reachable (${it.message})") }.isSuccess
            if (!reached) { c.close(); continue }
            try {
                val tip = c.blockHeight()
                val hs = c.headers(tip - 2, 3)
                assertEquals(3, hs.size); assertTrue(hs.all { it.length == 160 })
                val fee = c.relayFeePerKb()
                assertTrue(fee > 0)
                println("SHA-256 ${e.host}: ${c.serverVersion} at ${c.protocol}, relay fee $fee")
            } finally { c.close() }
        }
    }
}
