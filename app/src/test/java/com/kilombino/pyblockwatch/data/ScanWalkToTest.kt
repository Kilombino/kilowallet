package com.kilombino.pyblockwatch.data

import com.kilombino.pyblockwatch.chain.NodeEndpoint
import com.kilombino.pyblockwatch.crypto.Bip32
import com.kilombino.pyblockwatch.crypto.ScriptType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections

/**
 * The walk of a branch goes past what the wallet is known to have handed out ([Scanner.Account.walkTo])
 * before the gap limit may end it.
 *
 * The case it fixes: one key on two chains. BTC has used change addresses up to index 40, so a
 * send on the spamchain puts its change at index 41. On the spamchain nothing else was ever
 * used on that branch, so a walk that stops after 20 empty addresses (index 19) never reaches
 * 41: the coins are not shown, and the next send there picks index 41 again.
 */
class ScanWalkToTest {
    // BIP-84 test vector account (abandon … about), m/84'/0'/0'.
    private val zpub = "zpub6rFR7y4Q2AijBEqTUquhVz398htDFrtymD9xYYfG1m4wAcvPhXNfE3EfH1r1ADqtfSdVCToUG868RvUUkgDKf31mGDtKsAYz2oz2AGutZYs"
    private val account = Bip32.parseExtendedPubKey(zpub)
    private val receive = Scanner.derivedRange(account, ScriptType.P2WPKH, 0, 100).map { it.second }
    private val change = Scanner.derivedRange(account, ScriptType.P2WPKH, 1, 100).map { it.second }

    /** A plain-TCP Electrum server where only [used] scripts have a history; every script asked about is kept in [asked]. */
    private class FakeElectrum(val used: Set<String>) : AutoCloseable {
        val asked: MutableSet<String> = Collections.synchronizedSet(HashSet())
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val endpoint get() = NodeEndpoint("127.0.0.1", server.localPort, isCustom = true)

        init {
            Thread {
                while (!server.isClosed) {
                    val s = runCatching { server.accept() }.getOrNull() ?: break
                    Thread {
                        s.use {
                            val inp = s.getInputStream().buffered()
                            // A TLS hello is hung up on, so the client talks plain TCP (a local server, no pin).
                            inp.mark(1); if (inp.read() == 0x16) return@Thread; inp.reset()
                            val out = s.getOutputStream()
                            for (line in inp.bufferedReader().lineSequence()) {
                                val req = JSONObject(line)
                                val p = req.getJSONArray("params")
                                val method = req.getString("method")
                                if (method.startsWith("blockchain.scripthash.")) asked += p.getString(0)
                                val result: Any = when (method) {
                                    "server.version" -> JSONArray().put("Fake 1.0").put("1.4")
                                    "blockchain.headers.subscribe" -> JSONObject().put("height", 1000).put("hex", "00".repeat(80))
                                    "blockchain.scripthash.subscribe" ->
                                        if (p.getString(0) in used) "status-" + p.getString(0).take(16) else JSONObject.NULL
                                    // In the mempool: no proof is looked for.
                                    "blockchain.scripthash.get_history" ->
                                        if (p.getString(0) in used) JSONArray().put(JSONObject().put("tx_hash", p.getString(0)).put("height", 0))
                                        else JSONArray()
                                    "blockchain.scripthash.get_balance" ->
                                        JSONObject().put("confirmed", 0).put("unconfirmed", if (p.getString(0) in used) 10_000 else 0)
                                    else -> JSONObject.NULL
                                }
                                val reply = if (method == "blockchain.transaction.get")
                                    JSONObject().put("id", req.get("id")).put("error", JSONObject().put("message", "unknown tx"))
                                else JSONObject().put("id", req.get("id")).put("result", result)
                                out.write((reply.toString() + "\n").toByteArray()); out.flush()
                            }
                        }
                    }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }.start()
        }

        override fun close() = server.close()
    }

    private fun look(server: FakeElectrum, walkTo: Map<Int, Int>): List<AddressRow> = runBlocking {
        val events = Scanner(dispatcher = Dispatchers.IO).scanAccounts(
            listOf(Scanner.Account(zpub, ScriptType.P2WPKH, walkTo = walkTo)), emptyList(), server.endpoint, null, 20,
        ).toList()
        val done = events.filterIsInstance<ScanEvent.Done>().singleOrNull()
        assertTrue("the look failed: ${events.filterIsInstance<ScanEvent.Failed>()}", done != null)
        done!!.rows
    }

    @Test fun changePastTheGapIsMissedWithoutWalkTo() {
        // The spamchain's view: a payment received at 0, the change of a send at 41, nothing else.
        FakeElectrum(setOf(receive[0], change[41])).use { server ->
            val rows = look(server, emptyMap())
            assertEquals(listOf(0 to 0), rows.map { it.chainIndex to it.index })
            // The gap alone: change stops after 20 empty addresses, never asking about 41.
            assertFalse(change[41] in server.asked)
            assertTrue(change[19] in server.asked)
            assertFalse(change[20] in server.asked)
        }
    }

    @Test fun changeUsedOnTheOtherChainIsWalkedPast() {
        FakeElectrum(setOf(receive[0], change[41])).use { server ->
            // BTC used change up to 40 (so the count says 41) and receive 0.
            val rows = look(server, mapOf(0 to 1, 1 to 41))
            assertEquals(listOf(0 to 0, 1 to 41), rows.map { it.chainIndex to it.index })
            assertEquals(10_000L, rows.single { it.chainIndex == 1 }.unconfirmed)
            // Then the gap after the last used one, and not one address further.
            assertTrue(change[61] in server.asked)
            assertFalse(change[62] in server.asked)
            assertTrue(receive[20] in server.asked)
            assertFalse(receive[21] in server.asked)
        }
    }

    @Test fun walkToReachesEveryAddressBelowItEvenWithNothingUsed() {
        // The count says 41 but this chain shows nothing at all: every address below it, then the gap.
        FakeElectrum(emptySet()).use { server ->
            assertTrue(look(server, mapOf(1 to 41)).isEmpty())
            assertTrue((0 until 61).all { change[it] in server.asked })
            assertFalse(change[61] in server.asked)
            assertFalse(receive[20] in server.asked)
        }
    }

    @Test fun walkToBelowTheGapChangesNothing() {
        FakeElectrum(setOf(receive[3], change[5])).use { server ->
            val rows = look(server, mapOf(0 to 2, 1 to 6))
            assertEquals(listOf(0 to 3, 1 to 5), rows.map { it.chainIndex to it.index })
            assertTrue(change[25] in server.asked)
            assertFalse(change[26] in server.asked)
            assertTrue(receive[23] in server.asked)
            assertFalse(receive[24] in server.asked)
        }
    }
}
