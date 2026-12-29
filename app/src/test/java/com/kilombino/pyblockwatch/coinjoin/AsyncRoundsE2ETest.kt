package com.kilombino.pyblockwatch.coinjoin

import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.Bech32
import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.crypto.Secp256k1
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import com.kilombino.pyblockwatch.coinjoin.PoolSession.Phase

/**
 * Kilojoin v6, asynchronous rounds, end to end: three wallets (the creator an always-on Kilojoin, and two
 * phones) on a relay in this process ([TestRelay], ws://127.0.0.1, so no test pool is ever seen by a real
 * wallet), with a clock the test moves forward so hours of a pool run in seconds, and a chain in memory
 * ([TestChain]) or, with KILOJOIN_REGTEST=1, a BLAKE2b regtest node on 127.0.0.1:18999 (cj/cj, wallet w),
 * so a node checks every signature of the round it mines.
 *
 * These are the interoperability cases of the RedWallet proposal (Kilombino/kilojoin#1).
 */
class AsyncRoundsE2ETest {
    private val offset = AtomicLong(0)
    private fun now() = System.currentTimeMillis() / 1000 + offset.get()
    private lateinit var relay: TestRelay
    private lateinit var chain: Chain
    private val wallets = CopyOnWriteArrayList<W>()
    private val saved = mutableMapOf<String, Any>()
    /** Saved states that did not come back the same (see [W.env]). */
    private val roundTrip = CopyOnWriteArrayList<String>()

    // ------------------------------------------------------------------ the chain: in memory, or a regtest node

    interface Chain {
        fun fund(key: BigInteger, value: Long): CoinjoinTx.Coin
        fun unspent(c: CoinjoinTx.Coin): Boolean
        fun broadcast(raw: String, who: String): String
        fun confirmations(txid: String): Int?
        fun mine()
        /** The coin spent by some other transaction: in a block when [mine], else only in the mempool. */
        fun spendElsewhere(c: CoinjoinTx.Coin, key: BigInteger, mine: Boolean = true)
        /** Confirmations of the transaction spending [c], unless that is [except]; null when unspent. */
        fun conflictDepth(c: CoinjoinTx.Coin, except: String): Int?
        /** Who broadcast, and what (the raw transactions taken). */
        val sent: List<Pair<String, String>>
        /** The spend of [spendElsewhere] vanished: the coin is unspent again (the chain in memory only). */
        fun dropSpendElsewhere(c: CoinjoinTx.Coin): Unit = throw UnsupportedOperationException()
    }

    private inner class MemChain : Chain {
        val c = TestChain()
        override fun fund(key: BigInteger, value: Long) = CoinjoinTx.Coin(randomHex(32), 0, value, pub(key)).also { c.fund(it) }
        override fun unspent(c: CoinjoinTx.Coin) = this.c.unspent(c)
        override fun broadcast(raw: String, who: String) = c.broadcast(raw, who)
        override fun confirmations(txid: String) = c.confirmations(txid)
        override fun mine() = c.mine()
        override fun spendElsewhere(c: CoinjoinTx.Coin, key: BigInteger, mine: Boolean) = this.c.spendElsewhere(c.outpoint, if (mine) 1 else 0)
        override fun conflictDepth(c: CoinjoinTx.Coin, except: String) = this.c.conflictDepth(c.outpoint, except)
        override val sent: List<Pair<String, String>> get() = c.broadcasts
        override fun dropSpendElsewhere(c: CoinjoinTx.Coin) = this.c.dropSpendElsewhere(c.outpoint)
    }

    /** A BLAKE2b regtest node (Knots with -testactivationheight=blake2b@…): it checks every signature. */
    private inner class RegtestChain : Chain {
        override val sent = CopyOnWriteArrayList<Pair<String, String>>()
        /** outpoint → the transaction that spends it, for those sent from here. */
        private val spentBy = java.util.concurrent.ConcurrentHashMap<String, String>()
        private fun noteSpends(raw: String) {
            val tx = com.kilombino.pyblockwatch.crypto.TxParse.parse(raw)
            val id = com.kilombino.pyblockwatch.crypto.TxParse.txid(tx)
            tx.inputs.forEach { spentBy["${it.txid}:${it.vout}"] = id }
        }
        fun rpc(method: String, vararg params: Any): Any? {
            val c = URL("http://127.0.0.1:18999/wallet/w").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("cj:cj".toByteArray()))
            c.outputStream.write(JSONObject().put("method", method).put("params", JSONArray(params.toList())).toString().toByteArray())
            val body = (if (c.responseCode == 200) c.inputStream else c.errorStream).bufferedReader().readText()
            val o = JSONObject(body)
            if (!o.isNull("error")) throw IllegalStateException(o.getJSONObject("error").getString("message"))
            return o.opt("result")
        }
        override fun fund(key: BigInteger, value: Long): CoinjoinTx.Coin {
            val addr = Bech32.encodeSegwit("bcrt", 0, Hashes.hash160(pub(key)))
            val txid = rpc("sendtoaddress", addr, "%.8f".format(java.util.Locale.ROOT, value / 1e8)) as String
            mine()
            val tx = rpc("getrawtransaction", txid, true) as JSONObject
            val outs = tx.getJSONArray("vout")
            val vout = (0 until outs.length()).first { outs.getJSONObject(it).getJSONObject("scriptPubKey").optString("address") == addr }
            return CoinjoinTx.Coin(txid, vout, value, pub(key))
        }
        override fun unspent(c: CoinjoinTx.Coin): Boolean {
            val o = rpc("gettxout", c.txid, c.vout, true) as? JSONObject ?: return false
            return Math.round(o.getDouble("value") * 1e8) == c.value && o.getJSONObject("scriptPubKey").getString("hex") == c.script.toHex()
        }
        // A node takes the same transaction again without complaint: each one is noted once, with who sent it first.
        override fun broadcast(raw: String, who: String): String = (rpc("sendrawtransaction", raw) as String)
            .also { noteSpends(raw); synchronized(sent) { if (sent.none { it.second == raw }) sent.add(who to raw) } }
        override fun confirmations(txid: String): Int? =
            runCatching { (rpc("getrawtransaction", txid, true) as JSONObject).optInt("confirmations", 0) }.getOrNull()
        override fun mine() { rpc("generatetoaddress", 1, rpc("getnewaddress") as String) }
        override fun conflictDepth(c: CoinjoinTx.Coin, except: String): Int? {
            if (unspent(c)) return null
            val by = spentBy[c.outpoint] ?: return null
            return if (by == except) null else confirmations(by)
        }
        override fun spendElsewhere(c: CoinjoinTx.Coin, key: BigInteger, mine: Boolean) {
            // A plain spend of the coin back to the node's wallet, signed with the unified sighash (BLAKE2b chain).
            val to = Address.scriptPubKey(pub(key.add(BigInteger.valueOf(77))), ScriptType.P2WPKH)
            val tb = com.kilombino.pyblockwatch.crypto.TxBuilder
            val ins = listOf(com.kilombino.pyblockwatch.crypto.TxBuilder.Input(c.txid, c.vout, c.value, key, c.pubkey, 0xfffffffdL, ScriptType.P2WPKH))
            val outs = listOf(com.kilombino.pyblockwatch.crypto.TxBuilder.Output(to, c.value - 500))
            val raw = tb.assemble(ins, outs, listOf(tb.witnessSignature(2L, ins, outs, 0, 0L, unified = true, grindLowR = true)), 2L, 0L).rawHex
            rpc("sendrawtransaction", raw); noteSpends(raw); if (mine) mine()
        }
    }

    // ------------------------------------------------------------------ wallets

    private fun pub(k: BigInteger) = Secp256k1.compress(Secp256k1.multiply(k, Secp256k1.G))
    private fun script(k: BigInteger) = Address.scriptPubKey(pub(k), ScriptType.P2WPKH)
    private fun randomHex(n: Int) = ByteArray(n).also { java.security.SecureRandom().nextBytes(it) }.toHex()

    /** One wallet: its coin and key, its session, and what it last saved (to come back from, as after a restart). */
    private inner class W(val name: String, value: Long = 25_000) {
        val key: BigInteger = BigInteger(1, ByteArray(31).also { java.security.SecureRandom().nextBytes(it) }).add(BigInteger.TEN)
        val coin = chain.fund(key, value)
        val mix = script(key.add(BigInteger.ONE)); val change = script(key.add(BigInteger.TWO))
        @Volatile var savedJson: String? = null
        lateinit var session: PoolSession
        val log = CopyOnWriteArrayList<String>()
        val env = object : PoolSession.Env {
            override fun coinUnspent(coin: CoinjoinTx.Coin) = chain.unspent(coin)
            override fun broadcast(rawHex: String): String = chain.broadcast(rawHex, name)
            override fun confirmations(txid: String): Int? = chain.confirmations(txid)
            override fun conflictDepth(coin: CoinjoinTx.Coin, roundTxid: String): Int? = chain.conflictDepth(coin, roundTxid)
            override fun now(): Long = this@AsyncRoundsE2ETest.now()
            override fun save(state: PoolSession.State) {
                val j = state.toJson().toString()
                // What is saved must come back as it was (the restart tests depend on it). Noted, not thrown: the
                // session would swallow it. The test fails on it at the end.
                val back = runCatching { PoolSession.State.parse(JSONObject(j)).toJson().toString() }.getOrElse { it.toString() }
                if (runCatching { canon(JSONObject(back)) != canon(JSONObject(j)) }.getOrDefault(true)) roundTrip.add("$name: $j\n -> $back")
                savedJson = j
            }
            override fun event(e: PoolSession.Event) { if (e !is PoolSession.Event.Changed) log.add(e.javaClass.simpleName) }
            override fun log(msg: String) { log.add(msg); if (System.getenv("KILOJOIN_VERBOSE") != null) println("[$name] $msg") }
        }
        val st: PoolSession.State get() = session.state

        /** [payments]: a v5 pool, the creator paying these (its seat's outputs are the payments). */
        fun open(minPeers: Int = 2, maxPeers: Int = 5, async: Boolean = true, payments: List<Long> = emptyList()): Protocol.Terms {
            val np = PoolSession.newPool(10_000, 1.0, maxPeers, 2, minPeers, v3 = true, payments = payments, async = async)
            val outs = if (payments.isEmpty()) listOf(mix) else payments.indices.map { script(key.add(BigInteger.valueOf(20L + it))) }
            session = PoolSession(env, PoolSession.newState(np.terms, true, np.secret, listOf(coin), listOf(key), listOf("m/$name"),
                outs, change, creatorSecret = np.creatorSecret, blindPriv = np.blindPriv))
            wallets += this
            session.start()
            waitFor("$name opens") { st.phase == Phase.OPEN }
            return np.terms
        }

        fun join(t: Protocol.Terms) {
            session = PoolSession(env, PoolSession.newState(t, false, null, listOf(coin), listOf(key), listOf("m/$name"), listOf(mix), change))
            wallets += this
            session.start()
            waitFor("$name welcomed") { st.phase == Phase.OPEN && st.token != null }
        }

        /** Offline: the process is gone, only what it saved stays. */
        fun stop() { session.stop() }

        /** Back: a new process from what was saved, as Kilojoin and the app load their rounds. */
        fun restart() {
            session.stop()
            session = PoolSession(env, PoolSession.State.parse(JSONObject(savedJson!!)))
            session.start()
        }

        fun sign() = session.sign(listOf(key))
    }

    // ------------------------------------------------------------------ helpers

    private fun waitFor(what: String, seconds: Int = 60, cond: () -> Boolean) {
        val until = System.currentTimeMillis() + seconds * 1000L
        while (System.currentTimeMillis() < until) { if (runCatching(cond).getOrDefault(false)) return; Thread.sleep(100) }
        wallets.forEach { w -> println("--- ${w.name}: ${runCatching { w.st.phase }.getOrNull()} ${runCatching { w.st.reason }.getOrNull()}"); w.log.takeLast(25).forEach { println("   $it") } }
        throw AssertionError("timed out waiting for: $what")
    }

    /**
     * The clock forward by [seconds], in steps of at most 9 minutes with the sessions' timers between them,
     * as time would pass for real: the creator keeps re-announcing its pool every 10 minutes as it does.
     */
    private fun advance(seconds: Long, stepMax: Long = 540L) {
        var left = seconds
        while (left > 0) { val step = minOf(left, stepMax); offset.addAndGet(step); left -= step; Thread.sleep(1300) }
    }

    /** The open pools on the relay, as a wallet lists them. */
    private fun listPools(): List<Protocol.Terms> {
        val found = java.util.concurrent.ConcurrentHashMap<String, Protocol.Terms>()
        val r = RelayClient(Protocol.RELAY, { _, ev -> Protocol.Terms.parse(ev)?.let { t -> if ((found[t.id]?.createdAt ?: 0) <= t.createdAt) found[t.id] = t } })
        r.connect()
        r.subscribe("pools", listOf(JSONObject().put("kinds", JSONArray().put(Protocol.KIND_POOL)).put("#t", JSONArray().put(Protocol.TAG))))
        r.close()
        val n = now()
        return found.values.filter { it.state == "open" && it.expiresAt > n && it.peers < it.maxPeers && !Protocol.isTest(it) }
    }

    /** A channel message as the pool's members read it (the test holds the pool's secret through its creator). */
    private fun read(a: W, ev: JSONObject): JSONObject? {
        val t = a.st.terms
        val p = (0 until ev.getJSONArray("tags").length()).map { ev.getJSONArray("tags").getJSONArray(it) }
            .firstOrNull { it.getString(0) == "p" }?.getString(1) ?: return null
        if (p != t.poolPub) return null
        val k = BigInteger(a.st.poolSecret!!, 16)
        val author = ev.getString("pubkey")
        if (author != t.poolPub && author != t.creatorPub) return null
        val m = Nip44.decrypt(ev.getString("content"), Nip44.conversationKey(k, Hashes.hexToBytes(author))) ?: return null
        return runCatching { JSONObject(m) }.getOrNull()
    }

    /** A JSON value with its objects' keys in order, to compare two serialisations whatever order their keys come in. */
    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().toList().sorted().associateWith { canon(v.get(it)) }
        is JSONArray -> (0 until v.length()).map { canon(v.get(it)) }
        else -> v
    }

    private fun msgs(a: W, type: String) = relay.published.mapNotNull { read(a, it) }.filter { it.optString("type") == type }
    private fun th(w: W) = Protocol.tokenHash(w.st.token!!)

    @Before fun setUp() {
        relay = TestRelay()
        chain = if (System.getenv("KILOJOIN_REGTEST") != null) RegtestChain() else MemChain()
        saved["relay"] = Protocol.RELAY; saved["net"] = Protocol.NETWORK; saved["clock"] = NostrEvent.clock
        Protocol.RELAY = relay.url
        Protocol.NETWORK = "blake2b-localtest"
        NostrEvent.clock = { now() }
        PoolSession.TICK_SECONDS = 1; PoolSession.OUTPUT_DELAY = 0..1; PoolSession.RESEND_SECONDS = 3; PoolSession.OUTPUT_ACK_WAIT = 3
        PoolSession.RESOLVE_EVERY = 2; PoolSession.SYNC_EVERY = 5; PoolSession.RECLOSE_AFTER = 2
        PoolSession.REPOST_EVERY = 86_400
    }

    @Suppress("UNCHECKED_CAST")
    @After fun tearDown() {
        wallets.forEach { runCatching { it.session.stop() } }
        relay.close()
        Protocol.RELAY = saved["relay"] as String; Protocol.NETWORK = saved["net"] as String; NostrEvent.clock = saved["clock"] as () -> Long
        PoolSession.TICK_SECONDS = 15; PoolSession.OUTPUT_DELAY = 3..42; PoolSession.RESEND_SECONDS = 30; PoolSession.OUTPUT_ACK_WAIT = 20
        PoolSession.RESOLVE_EVERY = 120; PoolSession.SYNC_EVERY = 120; PoolSession.RECLOSE_AFTER = 15
        PoolSession.REPOST_EVERY = 86_400
        assertTrue("states that did not survive a restart: ${roundTrip.take(2)}", roundTrip.isEmpty())
    }

    /** A creator and two members in a v6 pool, found on the relay's listing, everyone seated. */
    private fun threeInAPool(): Triple<W, W, W> {
        val a = W("A"); val b = W("B"); val c = W("C")
        val t = a.open()
        val listed = listPools().single { it.id == t.id }
        assertTrue(listed.v6); assertEquals(t.async, listed.async)
        b.join(listed); c.join(listed)
        waitFor("everyone sees three seats") { listOf(a, b, c).all { it.st.seats.size == 3 } }
        return Triple(a, b, c)
    }

    private fun allSigning(vararg ws: W) = waitFor("signing", 90) { ws.all { it.st.phase == Phase.SIGNING } }

    // ------------------------------------------------------------------ the cases

    /**
     * Three people approve at different times (10 and 35 minutes apart, past v5's 10-minute vote), the first
     * signer goes offline once the relay took its signature, the others sign 40 and 70 minutes later (past
     * v5's 20-minute signing), and the last one broadcasts the one transaction everyone planned.
     */
    @Test fun approveAtDifferentTimesFirstSignerOfflineLastBroadcasts() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose()
        waitFor("vote open everywhere") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        assertEquals(b.st.voteId, b.st.voteAcked) // the creator's vote_open is its record of B's yes
        val deadline = a.st.voteDeadline
        assertTrue("the vote window is the announced one", deadline - now() > Protocol.VOTE_SECONDS)

        advance(10 * 60)
        c.session.vote(true)
        waitFor("C's vote recorded by the creator") { c.st.voteAcked == c.st.voteId }
        assertEquals(Phase.VOTING, a.st.phase)

        advance(25 * 60)
        a.session.vote(true)
        // Unanimous: the round closes at once, not at the deadline.
        waitFor("closing") { a.st.phase != Phase.VOTING }
        assertTrue(now() < deadline)
        allSigning(a, b, c)
        // Every output handed in (each from its own fresh key) is in the transaction every member signs.
        listOf(a, b, c).forEach { w ->
            val outs = w.session.plan()!!.outputs.map { it.scriptPubKey.toList() }
            listOf(b, c).forEach { o -> assertTrue("${w.name}'s plan has ${o.name}'s output", o.st.mixScript.toList() in outs) }
        }
        // And acknowledged by the creator: the acknowledgment may come a moment after SIGNING (it still counts).
        waitFor("outputs acknowledged") { listOf(b, c).all { it.st.handedIn.size == 1 && it.st.postedOutput } }

        b.sign()
        assertTrue("the relay took B's signature", b.st.postedSig)
        b.stop()

        advance(40 * 60)
        a.sign()
        advance(30 * 60)
        assertEquals("not broadcast before the last signature", 0, chain.sent.size)
        c.sign()
        waitFor("broadcast") { chain.sent.isNotEmpty() && a.st.txid != null && c.st.txid != null }
        assertEquals("C, the last to sign, broadcast it", "C", chain.sent.first().first)
        assertEquals(1, chain.sent.size)
        val planned = a.session.plannedTxid()
        assertEquals(planned, c.st.txid); assertEquals(planned, a.st.txid)
        assertEquals(c.session.plan()!!.let { CoinjoinTx.assemble(it, a.st.sigs.mapValues { e -> Hashes.hexToBytes(e.value) }).rawHex },
            chain.sent.first().second)

        repeat(PoolSession.DEPTH) { chain.mine() }
        waitFor("confirmed") { a.st.phase == Phase.CONFIRMED && c.st.phase == Phase.CONFIRMED }
        // B, offline all along since signing, comes back and finds its round done.
        b.restart()
        waitFor("B sees it", 60) { b.st.phase == Phase.CONFIRMED }
        assertEquals(planned, b.st.txid)
    }

    /** The creator's acknowledgments to the fresh keys the outputs were handed in from (held back by the relay below). */
    private fun outputAck(a: W, ev: JSONObject): Boolean {
        val t = a.st.terms
        if (ev.getString("pubkey") != t.creatorPub) return false
        val p = (0 until ev.getJSONArray("tags").length()).map { ev.getJSONArray("tags").getJSONArray(it) }
            .firstOrNull { it.getString(0) == "p" }?.getString(1) ?: return false
        // An output is handed in from a key of its own, to the creator, and is no channel message.
        return p != t.poolPub && relay.published.any { o -> o.getString("pubkey") == p && read(a, o) == null && o.toString().contains(t.creatorPub!!) }
    }

    /**
     * A late acknowledgment (1.8.3): every output reached the creator, so the round went on to SIGNING, but the
     * creator's acknowledgment of each came only after. It still counts: the outputs are handed in, and when the
     * round then ends unsigned their addresses stay reserved (the creator has seen them), never handed out again.
     */
    @Test fun anOutputAcknowledgedAfterSigningStartedCountsAndStaysReserved() {
        PoolSession.OUTPUT_ACK_WAIT = 60
        val (a, b, c) = threeInAPool()
        relay.hold = { ev -> outputAck(a, ev) }
        b.session.requestClose()
        waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        c.session.vote(true)
        a.session.vote(true)
        allSigning(a, b, c)
        waitFor("both acknowledgments held") { relay.published.count { outputAck(a, it) } >= 2 }
        listOf(b, c).forEach { assertTrue("${it.name}: nothing acknowledged yet", it.st.handedIn.isEmpty() && !it.st.postedOutput) }
        assertTrue(relay.release() >= 2)
        relay.hold = { false }
        waitFor("acknowledged in SIGNING") { listOf(b, c).all { it.st.handedIn.size == 1 && it.st.postedOutput } }
        listOf(b, c).forEach { assertEquals(Phase.SIGNING, it.st.phase); assertTrue(it.st.keepsMixScripts) }

        // Nobody signs: past the signing time the round ends, and the addresses the creator saw stay reserved.
        advance(a.st.phaseDeadline - now() + 180, stepMax = 3000)
        waitFor("ended unsigned", 90) { listOf(b, c).all { it.st.phase == Phase.ABORTED } }
        listOf(b, c).forEach { assertTrue("${it.name}'s address stays reserved", it.st.postedOutput && it.st.keepsMixScripts) }
        assertEquals(0, chain.sent.size)
    }

    /**
     * The gap 1.8.3 left (1.8.4): every output reached the creator and the round went on to SIGNING, but no
     * acknowledgment came back before the round ended unsigned. The addresses were handed in all the same (the
     * creator saw them): they stay reserved, never handed out again as receive addresses.
     */
    @Test fun anOutputHandedInButNeverAcknowledgedStaysReservedAfterAnAbort() {
        PoolSession.OUTPUT_ACK_WAIT = 60
        val (a, b, c) = threeInAPool()
        relay.hold = { ev -> outputAck(a, ev) }
        b.session.requestClose()
        waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        c.session.vote(true)
        a.session.vote(true)
        allSigning(a, b, c)
        waitFor("both acknowledgments held") { relay.published.count { outputAck(a, it) } >= 2 }
        listOf(b, c).forEach { assertTrue("${it.name}: handed in, not acknowledged", it.st.outputSent && it.st.handedIn.isEmpty() && !it.st.postedOutput) }

        // Nobody signs and the acknowledgments never arrive: past the signing time the round ends.
        advance(a.st.phaseDeadline - now() + 180, stepMax = 3000)
        waitFor("ended unsigned", 90) { listOf(b, c).all { it.st.phase == Phase.ABORTED } }
        listOf(b, c).forEach {
            assertTrue("${it.name}: never acknowledged", !it.st.postedOutput)
            assertTrue("${it.name}'s address stays reserved", it.st.keepsMixScripts)
            // And so after a restart, from what was kept.
            assertTrue(PoolSession.State.parse(it.st.toJson()).keepsMixScripts)
        }
        assertEquals(0, chain.sent.size)
    }

    /**
     * Lost acknowledgments: the creator's first vote_ack to C is lost (and every snapshot of the vote), the first
     * output handed in never reaches the creator (so it never acknowledges it), and B never hears the relay's OK
     * for its first signature. Each is sent again and counted once.
     */
    @Test fun lostAcknowledgments() {
        val (a, b, c) = threeInAPool()
        val lostAck = java.util.concurrent.atomic.AtomicBoolean(false)
        val lostOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val noOkSig = java.util.concurrent.atomic.AtomicBoolean(false)
        val cTh = th(c); val bTh = th(b)
        relay.lose = { ev ->
            val m = read(a, ev)
            when {
                m != null && m.optString("type") == "vote_ack" && m.optString("token_hash") == cTh && lostAck.compareAndSet(false, true) -> true
                // Snapshots during the vote too, so C learns nothing of its yes but by an acknowledgment.
                m != null && m.optString("type") == "state" && m.optString("phase") == "voting" -> true
                // The first output handed in (from its fresh key to the creator): taken by the relay, never delivered,
                // so no acknowledgment comes back and it is handed in again.
                m == null && ev.getString("pubkey") !in setOf(a.st.terms.poolPub, a.st.terms.creatorPub) &&
                    ev.toString().contains(a.st.terms.creatorPub!!) && lostOut.compareAndSet(false, true) -> true
                else -> false
            }
        }
        relay.noOk = { ev -> val m = read(a, ev); m != null && m.optString("type") == "sig" && b.st.seat.coin.outpoint == m.optString("outpoint") && noOkSig.compareAndSet(false, true) }

        b.session.requestClose()
        waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        c.session.vote(true)
        waitFor("C's yes recorded by the creator after its first acknowledgment was lost") { c.st.voteAcked == c.st.voteId }
        assertTrue(lostAck.get())
        val cVotes = msgs(a, "vote").count { it.optString("token_hash") == cTh }
        assertTrue("C sent its yes again: $cVotes", cVotes >= 2)
        assertEquals("counted once", 2, a.st.accepts.size)
        a.session.vote(true)
        allSigning(a, b, c)
        assertTrue(lostOut.get())
        // Counted once: the round closed over three seats, three yes.
        assertEquals(3, a.st.round.size)
        val handedIn = relay.published.count { it.getString("pubkey") !in setOf(a.st.terms.poolPub, a.st.terms.creatorPub) &&
            it.getInt("kind") == Protocol.KIND_MSG && it.toString().contains(a.st.terms.creatorPub!!) }
        assertTrue("an output was handed in again after its lost acknowledgment ($handedIn)", handedIn >= 3)
        assertEquals("the creator lists each output once", 3, a.st.outputs.size)

        b.sign()
        assertFalse("B never heard the OK", b.st.postedSig)
        waitFor("B's signature sent again and taken") { b.st.postedSig }
        assertTrue(msgs(a, "sig").count { it.optString("outpoint") == b.st.seat.coin.outpoint } >= 2)
        a.sign(); c.sign()
        waitFor("broadcast") { listOf(a, b, c).all { it.st.txid != null } }
        assertEquals(1, chain.sent.map { it.second }.toSet().size)
        assertEquals(bTh, th(b))
    }

    /**
     * Every event delivered twice, and every replay in random order: votes are counted once, rosters and votes
     * applied in their own order, and a member restarted mid-round converges on the same round.
     */
    @Test fun duplicateAndReorderedEvents() {
        relay.duplicate = true; relay.shuffle = true
        val (a, b, c) = threeInAPool()
        b.session.requestClose()
        waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        c.session.vote(true)
        waitFor("C recorded") { c.st.voteAcked == c.st.voteId }
        // The same vote event again, straight to the relay (a replay).
        val again = relay.published.first { read(a, it)?.optString("type") == "vote" }
        val r = RelayClient(Protocol.RELAY, { _, _ -> }); r.connect(); r.publish(NostrEvent.parse(again)); r.close()
        assertEquals(2, a.st.accepts.size)
        // C restarts: its replay comes shuffled and doubled.
        c.restart()
        Thread.sleep(2000)
        assertEquals(Phase.VOTING, c.st.phase); assertEquals(b.st.voteId, c.st.voteId)
        a.session.vote(true)
        allSigning(a, b, c)
        assertEquals(3, a.st.round.size)
        listOf(a, b, c).forEach { it.sign() }
        waitFor("broadcast") { listOf(a, b, c).all { it.st.txid != null } }
        assertEquals(1, chain.sent.size)
    }

    /**
     * A vote expires with C silent: no round of two comes out of it. C leaves the roster and a new vote starts
     * over the new one, where B's earlier yes doesn't count: B answers again, and only then does it close.
     * C, back later, finds itself out of the pool, its coin free.
     */
    @Test fun expiredVoteBecomesANewVoteOverTheNewRoster() {
        val (a, b, c) = threeInAPool()
        val cTh = th(c)
        c.stop()
        b.session.requestClose()
        waitFor("voting") { a.st.phase == Phase.VOTING && b.st.phase == Phase.VOTING }
        val first = a.st.voteId
        a.session.vote(true)
        waitFor("A recorded") { th(a) in a.st.accepts }
        advance(61 * 60)
        waitFor("a new vote") { a.st.voteId != null && a.st.voteId != first && b.st.voteId == a.st.voteId }
        assertEquals(2, a.st.seats.size); assertTrue(a.st.seats.none { it.tokenHash == cTh })
        assertEquals(listOf(Phase.VOTING, Phase.VOTING), listOf(a.st.phase, b.st.phase))
        assertTrue("no round came out of the expired vote", msgs(a, "closing").isEmpty())
        assertEquals("timeout", msgs(a, "reopen").single().optString("outcome"))
        Thread.sleep(3000)
        assertEquals("still waiting for B's new answer", Phase.VOTING, a.st.phase)
        b.session.vote(true)
        allSigning(a, b)
        assertEquals(2, a.st.round.size)
        a.sign(); b.sign()
        waitFor("broadcast") { a.st.txid != null && b.st.txid != null }
        c.restart()
        waitFor("C out of the pool") { c.st.phase == Phase.ABORTED }
        assertTrue(c.st.reason, c.st.reason.contains("left the pool"))
    }

    /**
     * The signing window and the final time pass with C's signature missing: A and B signed, so their coins
     * stay reserved (not cancelled, not free); C, which never signed, is out. Then C's coin is spent elsewhere,
     * first only in the mempool (it could still be replaced or evicted): still reserved, and through five blocks
     * too. At six confirmations of that spend the round can never go out, and A's and B's coins are free.
     */
    @Test fun signedInputsStayReservedUntilResolved() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign(); b.sign()
        advance(a.st.terms.signSeconds + 120)
        Thread.sleep(3000)
        assertEquals(Phase.ABORTED, c.st.phase)
        assertEquals(Phase.SIGNING, a.st.phase); assertEquals(Phase.SIGNING, b.st.phase)
        assertTrue(a.session.reserved && b.session.reserved)
        // Past the pool's final time too: still reserved.
        advance(a.st.terms.async!!.final - now() + 600)
        Thread.sleep(3000)
        assertTrue(a.session.reserved && b.session.reserved)
        chain.spendElsewhere(c.st.seat.coin, c.key, mine = false)
        Thread.sleep(5000)
        assertTrue("an unconfirmed conflict frees nothing", a.session.reserved && b.session.reserved)
        repeat(PoolSession.DEPTH - 1) { chain.mine() }
        Thread.sleep(5000)
        assertEquals(PoolSession.DEPTH - 1, chain.conflictDepth(c.st.seat.coin, ""))
        assertTrue("a conflict ${PoolSession.DEPTH - 1} deep frees nothing", a.session.reserved && b.session.reserved)
        chain.mine()
        waitFor("resolved") { a.st.phase == Phase.ABORTED && b.st.phase == Phase.ABORTED }
        assertTrue(a.st.reason, a.st.reason.contains("spent elsewhere"))
    }

    /**
     * C signs but its signature never reaches anyone (lost), and it goes offline. The window passes: A and B,
     * having signed, wait reserved. C comes back hours later and sends it again: the round goes out.
     */
    /**
     * Signing checks what the user looked at (1.8.6): another transaction than the one shown is refused under the
     * session's lock, nothing signed; past the time to sign, nothing is signed either. The shown one signs.
     */
    @Test fun signingIsRefusedForAnotherTransactionOrPastItsTime() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        val shown = CoinjoinTx.txid(a.session.planSnapshot ?: a.session.plan()!!)
        val other = runCatching { a.session.sign(listOf(a.key), "00".repeat(32)) }.exceptionOrNull()
        assertTrue("$other", other?.message?.contains("changed since you checked it") == true)
        assertFalse(a.st.seat.coin.outpoint in a.st.sigs)
        b.session.sign(listOf(b.key), shown)
        assertTrue(b.st.seat.coin.outpoint in b.st.sigs)
        advance(c.st.phaseDeadline - now() + 5)
        val late = runCatching { c.session.sign(listOf(c.key), shown) }.exceptionOrNull()
        assertTrue("$late", late?.message?.contains("time to sign is over") == true)
        assertFalse(c.st.seat.coin.outpoint in c.st.sigs)
    }

    @Test fun aLateSignatureStillCompletesAReservedRound() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        val cOut = c.st.seat.coin.outpoint
        relay.lose = { ev -> read(a, ev)?.let { it.optString("type") == "sig" && it.optString("outpoint") == cOut } ?: false }
        // C signs first, its signature is lost on the way, and it goes offline before the others sign.
        c.sign()
        c.stop()
        a.sign(); b.sign()
        advance(a.st.terms.signSeconds + 3600)
        Thread.sleep(3000)
        assertTrue("A ${a.st.phase} ${a.st.sigs.size} ${a.st.reason} / B ${b.st.phase} ${b.st.sigs.size} ${b.st.reason}",
            a.session.reserved && b.session.reserved)
        assertEquals(0, chain.sent.size)
        relay.lose = { false }
        // C comes back: it has its own signature and finds the others' on the relay, so it broadcasts; or, the
        // creator's snapshot missing its signature, it sends it again and A or B broadcast. Either way, one transaction.
        c.restart()
        waitFor("broadcast", 90) { chain.sent.isNotEmpty() }
        assertEquals(1, chain.sent.size)
        waitFor("everyone has it") { listOf(a, b, c).all { it.st.txid != null } }
    }

    /**
     * FREE MY COIN (1.7.3): a held round frees its coins only when the user asks, and only once the round is over
     * in time. During the signing window nothing can be freed; past it, A and B stay held until A asks. A's
     * choice is A's alone (B stays held), it is kept across a restart and logged, and nothing is sent. A then
     * spends its coin; six blocks deep, the round resolves for everyone as before.
     */
    @Test fun freeMyCoinReleasesAHeldRoundOnlyWhenAsked() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign(); b.sign()
        waitFor("signed") { a.session.signed && b.session.signed }
        assertFalse("not while the round can still finish in time", a.session.holdOver || a.session.release())
        assertEquals(0L, a.st.freedAt)
        // Signing in its window: the update prompt waits for it, and it is IN PROGRESS.
        assertTrue(a.st.busy(now()) && !a.st.inHistory)
        advance(a.st.terms.signSeconds + 120)
        Thread.sleep(3000)
        assertEquals(Phase.ABORTED, c.st.phase)
        // The default stays as it was: held, not freed, until asked.
        assertTrue(a.session.reserved && b.session.reserved && a.session.holdOver && b.session.holdOver)
        assertFalse(a.session.freed || b.session.freed)
        // Held after its time: nobody is waited on, so it no longer holds back the update prompt; still IN PROGRESS.
        assertFalse(a.st.busy(now())); assertFalse(a.st.inHistory)
        // 1.8.0: not within the hour after the time to sign (the last signatures may be on their way).
        assertFalse("not within the grace", a.st.releasable(now()) || a.session.release())
        advance(PoolSession.RELEASE_GRACE)
        Thread.sleep(2000)
        assertTrue(a.st.releasable(now()))
        val sentBefore = chain.sent.size
        assertTrue(a.session.release())
        assertFalse("freed: nothing more to release", a.st.releasable(now()))
        assertTrue(a.session.freed && a.st.freedAt > 0)
        assertFalse("per round, per wallet", b.session.freed)
        // Freed: out of IN PROGRESS and into HISTORY, though the session keeps watching it.
        assertTrue(a.st.inHistory); assertFalse(b.st.inHistory); assertFalse(a.session.done)
        assertEquals("nothing is sent", sentBefore, chain.sent.size)
        assertEquals("still watched", Phase.SIGNING, a.st.phase)
        assertTrue(a.log.any { it.startsWith("held coins freed by the user") })
        // Kept: a new process from what was saved still has it freed.
        a.restart()
        assertTrue(a.session.freed)
        Thread.sleep(3000)
        assertEquals(Phase.SIGNING, a.st.phase)
        // A spends its freed coin; once that is buried the round resolves for everyone, as before.
        chain.spendElsewhere(a.st.seat.coin, a.key)
        repeat(PoolSession.DEPTH - 1) { chain.mine() }
        waitFor("resolved") { a.st.phase == Phase.ABORTED && b.st.phase == Phase.ABORTED }
        assertTrue(b.st.reason, b.st.reason.contains("spent elsewhere"))
    }

    /**
     * A coin stuck in a pool (1.8.1, TG 19608): A and B signed, C never did. Not within the hour after the time to sign;
     * then A spends its coin from coin control, which frees it (no transaction of its own) and pays with it: as soon as
     * that payment is seen, in the mempool, the round leaves the Pools tab (spendSeen) and no longer holds back the update
     * notice; it ends for everyone once the payment is 6 deep. B's coin is never touched.
     */
    @Test fun aStuckCoinSpentLeavesThePoolsTabAtOnce() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign(); b.sign()
        waitFor("signed") { a.session.signed && b.session.signed }
        advance(a.st.terms.signSeconds + 120)
        Thread.sleep(3000)
        assertTrue(a.session.holdOver)
        assertFalse(a.st.holdsUpdate(now()))
        assertFalse("not within the hour of grace", a.session.release())
        advance(PoolSession.RELEASE_GRACE)
        Thread.sleep(2000)
        val sentBefore = chain.sent.size
        assertTrue("ticked in coin control: freed", a.session.release())
        assertEquals("no transaction of its own", sentBefore, chain.sent.size)
        assertFalse(a.st.spendSeen)
        // The payment with it, in the mempool: the round is out of the Pools tab right away.
        chain.spendElsewhere(a.st.seat.coin, a.key, mine = false)
        assertTrue(a.session.noteRelease("cd".repeat(32)))
        assertTrue(a.st.spendSeen); assertFalse(a.st.holdsUpdate(now()))
        assertFalse(b.session.freed); assertTrue(chain.unspent(b.st.seat.coin))
        repeat(PoolSession.DEPTH) { chain.mine() }
        waitFor("ended") { a.st.phase == Phase.ABORTED && b.st.phase == Phase.ABORTED }
        assertFalse(a.st.spendSeen)
    }

    /**
     * Any spend of a held round's coin hides the round, ours or not, freed or not (another phone with the same words);
     * if that spend vanishes (replaced away, dropped from the mempool) the round shows again, held as before, and the
     * coin is stuck again; nothing else changes.
     */
    @Test fun aSpendSeenHidesAHeldRoundAndItsVanishingShowsItAgain() {
        assumeTrue(chain is MemChain)
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign(); b.sign()
        waitFor("signed") { a.session.signed && b.session.signed }
        advance(a.st.terms.signSeconds + 120)
        Thread.sleep(3000)
        assertTrue(a.session.holdOver && !a.session.freed)
        chain.spendElsewhere(a.st.seat.coin, a.key, mine = false)
        waitFor("seen by A and B") { a.st.spendSeen && b.st.spendSeen }
        assertEquals(Phase.SIGNING, a.st.phase)
        chain.dropSpendElsewhere(a.st.seat.coin)
        waitFor("shown again") { !a.st.spendSeen && !b.st.spendSeen }
        assertTrue(a.session.holdOver && a.session.reserved)
        assertTrue(chain.unspent(a.st.seat.coin))
    }

    /**
     * RELEASE MY COIN (1.8.0): A and B signed, C never did, and the time to sign is over. Within the hour after it
     * nothing can be released; then A frees its coin and moves it to an address of its own (a spend of the coin the
     * round signed, here first in the mempool). A shows "releasing" with that spend's depth, 0 to 5 of 6, while the
     * round stays held for both (B never asked anything); at 6 the round can never go out and ends for everyone.
     * B's coin was never touched. What A saved keeps the release across a restart.
     */
    @Test fun releaseMyCoinMovesItAndTheRoundEndsSixDeep() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign(); b.sign()
        waitFor("signed") { a.session.signed && b.session.signed }
        assertFalse(a.st.releasable(now()))
        advance(a.st.terms.signSeconds + 120)
        Thread.sleep(3000)
        assertEquals(Phase.ABORTED, c.st.phase)
        assertTrue(a.session.holdOver && a.session.reserved)
        assertFalse("not within the grace", a.st.releasable(now()) || a.session.release())
        assertEquals(a.st.phaseDeadline + PoolSession.RELEASE_GRACE, a.st.releasableFrom)
        advance(PoolSession.RELEASE_GRACE)
        Thread.sleep(2000)
        assertTrue(a.st.releasable(now()) && b.st.releasable(now()))
        assertFalse("only a freed round notes a release", a.session.noteRelease("ab".repeat(32)))
        assertTrue(a.session.release())
        // A's own transaction moves its coin home: in the mempool first.
        chain.spendElsewhere(a.st.seat.coin, a.key, mine = false)
        assertTrue(a.session.noteRelease("ab".repeat(32)))
        assertEquals("ab".repeat(32), a.st.releaseTxid)
        waitFor("A releasing 0/6") { a.st.releasing && a.st.conflictConfs == 0 }
        assertEquals(Phase.SIGNING, a.st.phase)
        assertFalse("B asked nothing", b.session.freed || b.st.releasing)
        assertTrue(chain.unspent(b.st.seat.coin))
        repeat(PoolSession.DEPTH - 1) { chain.mine() }
        waitFor("A releasing ${PoolSession.DEPTH - 1}/6") { a.st.conflictConfs == PoolSession.DEPTH - 1 }
        assertTrue(a.st.releasing)
        assertTrue("still held below 6", a.st.phase == Phase.SIGNING && b.st.phase == Phase.SIGNING && b.session.reserved)
        // Kept: a new process from what was saved still shows it releasing.
        a.restart()
        assertTrue(a.st.releasing && a.session.freed)
        chain.mine()
        waitFor("resolved") { a.st.phase == Phase.ABORTED && b.st.phase == Phase.ABORTED }
        assertTrue(a.st.reason, a.st.reason.contains("spent elsewhere"))
        assertFalse("over: no more releasing", a.st.releasing)
        assertTrue("B's coin was never touched", chain.unspent(b.st.seat.coin))
        assertEquals(0, chain.sent.size)
    }

    /**
     * The round's own transaction turns up first (C's lost signature, C back online, past the grace): the round
     * goes on, nothing is releasable any more and RELEASE refuses; the coins left in the round, so no spend of them
     * can follow. It confirms six deep as usual.
     */
    @Test fun theRoundsTransactionSeenFirstWinsOverARelease() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        val cOut = c.st.seat.coin.outpoint
        relay.lose = { ev -> read(a, ev)?.let { it.optString("type") == "sig" && it.optString("outpoint") == cOut } ?: false }
        c.sign()
        c.stop()
        a.sign(); b.sign()
        advance(a.st.terms.signSeconds + PoolSession.RELEASE_GRACE + 120)
        Thread.sleep(3000)
        assertTrue("A may release now", a.st.releasable(now()))
        relay.lose = { false }
        c.restart()
        waitFor("broadcast", 90) { chain.sent.isNotEmpty() }
        waitFor("A sees it sent") { a.st.txid != null && a.st.phase == Phase.BROADCAST }
        assertFalse("nothing to release once it went out", a.st.releasable(now()) || a.session.release())
        assertFalse(a.session.freed || a.st.releasing)
        assertFalse("A's coin is in the round's transaction", chain.unspent(a.st.seat.coin))
        repeat(PoolSession.DEPTH) { chain.mine() }
        waitFor("confirmed") { a.st.phase == Phase.CONFIRMED && b.st.phase == Phase.CONFIRMED }
    }

    /**
     * 1.7.4 (an ANR on a phone with a held round): what the screen reads of a session never waits for the session's
     * lock, which start() holds while it waits on the relay. Here a thread holds that lock for seconds, as a relay
     * that does not answer would, and the screen's getters still answer at once.
     */
    @Test fun theScreensGettersNeverWaitForTheSessionLock() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign()
        waitFor("signed") { a.session.signed }
        assertNotNull("the plan is there for the screen while signing", a.session.planSnapshot)
        val held = java.util.concurrent.CountDownLatch(1)
        val blocker = Thread { synchronized(a.session) { held.countDown(); Thread.sleep(4000) } }.apply { start() }
        held.await()
        val t0 = System.nanoTime()
        val plan = a.session.planSnapshot
        val flags = listOf(a.session.holdOver, a.session.freed, a.session.signed, a.session.reserved, a.session.done)
        val st = a.session.state; st.inHistory; st.busy(now()); st.holdOver(now())
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("the screen's getters took $ms ms with the lock held", ms < 500)
        assertNotNull(plan); assertEquals(5, flags.size)
        blocker.join()
    }

    /**
     * A round freed by hand whose transaction still turns up: C's signature was lost and C went offline; A frees
     * its coin; C comes back and the round goes out after all. A shows it as usual: sent, then confirmed six deep.
     */
    @Test fun aFreedRoundStillShowsItsLateTransaction() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        val cOut = c.st.seat.coin.outpoint
        relay.lose = { ev -> read(a, ev)?.let { it.optString("type") == "sig" && it.optString("outpoint") == cOut } ?: false }
        c.sign()
        c.stop()
        a.sign(); b.sign()
        advance(a.st.terms.signSeconds + PoolSession.RELEASE_GRACE + 120)
        Thread.sleep(3000)
        assertTrue(a.session.holdOver)
        assertTrue(a.session.release())
        relay.lose = { false }
        c.restart()
        waitFor("broadcast", 90) { chain.sent.isNotEmpty() }
        waitFor("A shows it sent") { a.st.txid != null && a.st.phase == Phase.BROADCAST }
        assertTrue(a.session.freed)
        // Still in HISTORY, and the event the app turns into "a round you freed went out after all" was given.
        assertTrue(a.st.inHistory)
        // The event follows the saved phase (save, then event): waited for, not read at once (a slow runner saw it late).
        waitFor("A's Broadcast event") { a.log.contains("Broadcast") }
        val (title, text) = PoolSession.freedWentOutNote(a.st, "10 000")
        assertEquals("Coinjoin: a round you freed went out after all", title)
        assertTrue(text, text.startsWith("10 000 sats pool · its transaction appeared"))
        repeat(PoolSession.DEPTH) { chain.mine() }
        waitFor("A shows it confirmed") { a.st.phase == Phase.CONFIRMED }
    }

    /**
     * The round's transaction one block deep, then reorged out and gone from every mempool: nobody takes it as
     * confirmed, the wallets holding every signature send it again, and it counts as confirmed only six blocks deep.
     */
    @Test fun aRoundReorgedOutIsSentAgainAndConfirmedOnlySixDeep() {
        org.junit.Assume.assumeTrue("a reorg that also empties the mempool: the chain in memory only", chain is MemChain)
        val mem = (chain as MemChain).c
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign(); b.sign(); c.sign()
        waitFor("broadcast") { listOf(a, b, c).all { it.st.txid != null && it.st.sigs.size == 3 } }
        val txid = a.st.txid!!
        assertEquals(1, chain.sent.size)
        chain.mine()
        waitFor("one confirmation seen") { listOf(a, b, c).all { it.st.confs == 1 } }
        Thread.sleep(3000)
        assertTrue("one block deep is not confirmed", listOf(a, b, c).all { it.st.phase == Phase.BROADCAST })
        mem.reorgOut(txid)
        assertNull(chain.confirmations(txid))
        waitFor("sent again") { chain.sent.size == 2 && chain.confirmations(txid) == 0 }
        assertEquals(txid, com.kilombino.pyblockwatch.crypto.TxParse.txid(com.kilombino.pyblockwatch.crypto.TxParse.parse(chain.sent[1].second)))
        assertTrue(listOf(a, b, c).none { it.st.phase == Phase.CONFIRMED })
        repeat(PoolSession.DEPTH - 1) { chain.mine() }
        waitFor("five confirmations seen") { listOf(a, b, c).all { it.st.confs == PoolSession.DEPTH - 1 } }
        Thread.sleep(3000)
        assertTrue(listOf(a, b, c).all { it.st.phase == Phase.BROADCAST })
        chain.mine()
        waitFor("confirmed six deep") { listOf(a, b, c).all { it.st.phase == Phase.CONFIRMED } }
        assertEquals(2, chain.sent.size)
    }

    /**
     * The creator opens a new vote by itself only if a whole round (vote, outputs, signing, each its full window) still
     * fits before `final`. The first vote opens ten minutes before the pool's open time ends, the latest it can: D says
     * nothing, and the default `final` leaves room for the second vote. C says nothing to that one: a third would end
     * past `final`, so there is none (the rule before, the outputs window only, would have opened it).
     */
    @Test fun aNewVoteOnlyWhenAWholeRoundStillFits() {
        val (a, b, c) = threeInAPool()
        val d = W("D"); d.join(listPools().single { it.id == a.st.poolId })
        waitFor("four seats") { listOf(a, b, c, d).all { it.st.seats.size == 4 } }
        val t = a.st.terms; val w = t.async!!
        assertEquals("the default final", t.expiresAt + 2 * w.vote + 2 * w.outputs + w.sign, w.final)
        advance(t.expiresAt - now() - 600)
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c, d).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        waitFor("A and C recorded") { th(a) in a.st.accepts && th(c) in a.st.accepts }
        advance(w.vote + 60)
        waitFor("a second vote over A, B and C") { listOf(a, b, c).all { it.st.voteN == 2 && it.st.phase == Phase.VOTING } }
        assertEquals(3, a.st.seats.size)
        assertTrue(now() + w.vote + w.outputs + w.sign <= w.final)
        a.session.vote(true); b.session.vote(true)
        waitFor("A and B recorded") { th(a) in a.st.accepts && th(b) in a.st.accepts }
        advance(w.vote + 60)
        waitFor("the second vote over") { a.st.phase != Phase.VOTING }
        Thread.sleep(3000)
        assertTrue("a whole round no longer fits", now() + w.vote + w.outputs + w.sign > w.final)
        assertTrue("the outputs window alone would", now() + w.outputs < w.final)
        assertEquals(2, a.st.voteN); assertEquals(1, a.st.revotes)
        assertEquals(2, msgs(a, "vote_open").size)
        assertEquals(listOf("timeout", "timeout"), msgs(a, "reopen").map { it.optString("outcome") })
        assertTrue(listOf(a, b).none { it.st.phase == Phase.VOTING })
    }

    /**
     * A member open again after a vote that timed out, past the pool's `timeout`, waits for the creator's new vote
     * (PROTOCOL §14: a v6 pool lives until `final`); it used to leave at once with "the pool expired" whenever its
     * timer ran between the creator's reopen and that vote. The relay holds the new vote back, so it always does
     * here: B and C stay open, then take the vote when it comes, and the round goes through.
     */
    @Test fun aMemberOpenAgainPastTimeoutWaitsForTheNewVote() {
        val (a, b, c) = threeInAPool()
        val d = W("D"); d.join(listPools().single { it.id == a.st.poolId })
        waitFor("four seats") { listOf(a, b, c, d).all { it.st.seats.size == 4 } }
        val t = a.st.terms; val w = t.async!!
        advance(t.expiresAt - now() - 600)
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c, d).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        waitFor("A and C recorded") { th(a) in a.st.accepts && th(c) in a.st.accepts }
        fun newVote(m: JSONObject) = m.optString("type") == "vote_open" && m.optInt("n") >= 2
        relay.hold = { ev -> read(a, ev)?.let { m -> newVote(m) || m.optString("type") == "state" &&
            m.optJSONArray("replay")?.let { r -> (0 until r.length()).any { newVote(r.getJSONObject(it).getJSONObject("msg")) } } == true } ?: false }
        advance(w.vote + 60)
        waitFor("the creator's second vote") { a.st.voteN == 2 && a.st.phase == Phase.VOTING }
        waitFor("B and C open again") { listOf(b, c).all { it.st.phase == Phase.OPEN && it.st.voteN == 1 } }
        assertTrue("past the pool's timeout", now() > t.expiresAt)
        assertTrue(now() < w.final)
        Thread.sleep(5000) // five ticks of every timer
        assertEquals(listOf(Phase.OPEN, Phase.OPEN), listOf(b, c).map { it.st.phase })
        relay.hold = { false }
        assertTrue("the second vote was held", relay.release() > 0)
        waitFor("B and C in the second vote") { listOf(b, c).all { it.st.voteN == 2 && it.st.phase == Phase.VOTING } }
        b.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        a.sign(); b.sign(); c.sign()
        waitFor("broadcast") { chain.sent.isNotEmpty() && listOf(a, b, c).all { it.st.txid != null } }
        assertEquals(1, chain.sent.size)
    }

    /**
     * A reserved round outlives a relay that keeps events a week (relay.kilombino.com). C signs, its signature is
     * lost, and it goes offline; A (the creator) and B sign and wait reserved. Eight days later the relay has
     * dropped everything older than seven days, and C's requests for a snapshot are lost too: what C finds is A's
     * and B's daily reposts of their signatures (and A's snapshot), so it holds every signature and broadcasts.
     */
    @Test fun aReservedRoundOutlivesAWeekOfRelayRetention() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        val cOut = c.st.seat.coin.outpoint
        relay.lose = { ev -> read(a, ev)?.let { it.optString("type") == "sig" && it.optString("outpoint") == cOut } ?: false }
        c.sign()
        c.stop()
        a.sign(); b.sign()
        val firstSigs = relay.stored.filter { read(a, it)?.optString("type") == "sig" }.map { it.getString("id") }.toSet()
        assertEquals(2, firstSigs.size)
        val week = 7 * 86_400L
        advance(8 * 86_400L, stepMax = 4 * 3600L)
        assertTrue(a.session.reserved && b.session.reserved)
        assertEquals(0, chain.sent.size)
        val dropped = relay.forget { it.getLong("created_at") < now() - week }
        assertTrue(dropped > 0)
        val sigsLeft = relay.stored.mapNotNull { read(a, it) }.filter { it.optString("type") == "sig" }
        assertTrue("only reposts are left", relay.stored.none { it.getString("id") in firstSigs })
        assertEquals(setOf(a.st.seat.coin.outpoint, b.st.seat.coin.outpoint), sigsLeft.map { it.getString("outpoint") }.toSet())
        assertTrue("A's snapshots go on", relay.stored.mapNotNull { read(a, it) }.any { it.optString("type") == "state" })
        relay.lose = { ev -> read(a, ev)?.optString("type") == "sync" }
        c.restart()
        waitFor("broadcast", 90) { chain.sent.isNotEmpty() }
        assertEquals(1, chain.sent.size)
        waitFor("everyone has it") { listOf(a, b, c).all { it.st.txid != null } }
        assertEquals(3, c.st.sigs.size)
    }

    /**
     * The roster changes during a vote (D leaves): the vote ends ("withdrawn"), it never closes with the three
     * left although all of them said yes, and a late yes to the old vote is answered "superseded" and not
     * counted. A new vote over the new roster closes with three.
     */
    @Test fun changedRosterEndsTheVote() {
        val (a, b, c) = threeInAPool()
        val d = W("D")
        d.join(listPools().single { it.id == a.st.poolId })
        waitFor("four seats") { listOf(a, b, c, d).all { it.st.seats.size == 4 } }
        b.session.requestClose()
        waitFor("voting") { listOf(a, b, c, d).all { it.st.phase == Phase.VOTING } }
        val old = a.st.voteId!!
        a.session.vote(true); c.session.vote(true)
        waitFor("A and C recorded") { a.st.accepts.size == 3 }
        d.session.leave()
        waitFor("vote over") { listOf(a, b, c).all { it.st.phase == Phase.OPEN && it.st.seats.size == 3 } }
        Thread.sleep(2000)
        assertTrue("no round of the three left", msgs(a, "closing").isEmpty())
        assertEquals("withdrawn", msgs(a, "reopen").last().optString("outcome"))
        // A yes to the old vote, now: superseded, not counted.
        val tok = c.st.token!!
        val cKey = BigInteger(c.st.poolSecret!!, 16)
        val late = JSONObject().put("type", "vote").put("token_hash", th(c)).put("vote_id", old).put("accept", true).put("mac", Protocol.mac(tok, "vote", old, true))
        val ev = NostrEvent.sign(cKey, Protocol.KIND_MSG, listOf(listOf("p", a.st.terms.poolPub)),
            Nip44.encrypt(late.toString(), Nip44.conversationKey(cKey, Hashes.hexToBytes(a.st.terms.poolPub))))
        val r = RelayClient(Protocol.RELAY, { _, _ -> }); r.connect(); r.publish(ev); r.close()
        waitFor("superseded") { msgs(a, "vote_ack").any { it.optString("vote_id") == old && it.optString("status") == "superseded" } }
        assertEquals(Phase.OPEN, a.st.phase); assertTrue(a.st.accepts.isEmpty())
        c.session.requestClose()
        waitFor("new vote") { listOf(a, b, c).all { it.st.phase == Phase.VOTING && it.st.voteSeq == a.st.rosterSeq } }
        a.session.vote(true); b.session.vote(true)
        allSigning(a, b, c)
        assertEquals(3, a.st.round.size)
    }

    /**
     * The creator restarts three times, from what it saved: during the vote (C answers while it is down), while
     * outputs come in, and while people sign. Nothing is counted twice, the round keeps its id, and it completes.
     */
    @Test fun restartedCreator() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true)
        waitFor("A recorded") { a.st.accepts.size == 2 }
        a.stop()
        c.session.vote(true)
        Thread.sleep(2000)
        assertTrue("no acknowledgment while the creator is down", c.st.voteAcked != c.st.voteId)
        advance(20 * 60)
        a.restart()
        waitFor("C recorded after the restart") { c.st.voteAcked == c.st.voteId }
        // Down again as soon as its round is called: the outputs come in while it's away.
        waitFor("closing") { a.st.phase == Phase.CLOSING }
        val round = a.st.roundId
        a.stop()
        advance(5 * 60)
        a.restart()
        allSigning(a, b, c)
        assertEquals(round, a.st.roundId)
        assertEquals(3, a.st.outputs.size)
        b.sign()
        a.stop()
        advance(30 * 60)
        a.restart()
        a.sign(); c.sign()
        waitFor("broadcast") { listOf(a, b, c).all { it.st.txid != null } }
        assertEquals(1, chain.sent.size)
    }

    /**
     * Missing history never authorizes signing: C never answered the vote, and a closing that includes it
     * (here forged with the creator's own key, as a lying creator would) is ignored; so is a snapshot's
     * closing. C never reaches signing, never signs.
     */
    @Test fun missingHistoryNeverAuthorizesSigning() {
        val (a, b, c) = threeInAPool()
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        val t = a.st.terms
        val ck = BigInteger(a.st.creatorSecret!!, 16)
        val forged = JSONObject().put("type", "closing").put("why", "agreed").put("seats", Protocol.seatsJson(a.st.seats))
            .put("deadline", now() + 600).put("round_id", "00".repeat(8)).put("vote_id", a.st.voteId).put("n", a.st.voteN).put("seq", a.st.voteSeq)
        fun send(o: JSONObject) {
            val ev = NostrEvent.sign(ck, Protocol.KIND_MSG, listOf(listOf("p", t.poolPub)),
                Nip44.encrypt(o.toString(), Nip44.conversationKey(ck, Hashes.hexToBytes(t.poolPub))))
            val r = RelayClient(Protocol.RELAY, { _, _ -> }); r.connect(); r.publish(ev); r.close()
        }
        send(forged)
        send(JSONObject().put("type", "state").put("n", 999).put("replay", JSONArray().put(JSONObject().put("at", now()).put("msg", forged))))
        Thread.sleep(3000)
        assertEquals("C never said yes: no round for it", Phase.VOTING, c.st.phase)
        assertNull(c.st.roundId)
        assertTrue(c.log.any { it.contains("never said yes") })
        assertFalse(c.st.seat.coin.outpoint in c.st.sigs)
    }

    /** A v5 wallet doesn't list a v6 pool; a v6 wallet lists both, and a v5 pool's round runs as it always has. */
    @Test fun v5PoolsUnchanged() {
        val a = W("A"); val b = W("B")
        val t = a.open(async = false)
        assertEquals(Protocol.V3, t.version); assertNull(t.async)
        val listed = listPools().single { it.id == t.id }
        assertFalse(listed.v6)
        b.join(listed)
        waitFor("two seats") { a.st.seats.size == 2 && b.st.seats.size == 2 }
        b.session.requestClose(); waitFor("voting") { a.st.phase == Phase.VOTING }
        assertEquals(Protocol.VOTE_SECONDS, a.st.voteDeadline - now(), 5.0)
        a.session.vote(true)
        allSigning(a, b)
        assertTrue(relay.published.none { read(a, it)?.optString("type") in setOf("vote_ack", "state") })
        a.sign(); b.sign()
        waitFor("broadcast") { a.st.txid != null && b.st.txid != null }
    }

    // ------------------------------------------------------------------ v3–v5 rounds after signing (1.5.1)

    /** Three wallets in a pool before v6: v3 (blind outputs), or v5 when [payments] (the creator pays them). */
    private fun threeInAnOldPool(payments: List<Long> = emptyList()): Triple<W, W, W> {
        val a = W("A"); val b = W("B"); val c = W("C")
        val t = a.open(async = false, payments = payments)
        assertEquals(if (payments.isEmpty()) Protocol.V3 else Protocol.V5, t.version); assertNull(t.async)
        val listed = listPools().single { it.id == t.id }
        b.join(listed); c.join(listed)
        waitFor("everyone sees three seats") { listOf(a, b, c).all { it.st.seats.size == 3 } }
        b.session.requestClose(); waitFor("voting") { listOf(a, b, c).all { it.st.phase == Phase.VOTING } }
        a.session.vote(true); c.session.vote(true)
        allSigning(a, b, c)
        return Triple(a, b, c)
    }

    /**
     * v3: C's coin is spent elsewhere, in the mempool only, before C signs. Every wallet then holds every signature and
     * its broadcast fails: before 1.5.1 that cancelled the round at once; now the round stays sent-pending (its coins
     * reserved) while that spend could still be replaced or reorged away, five blocks deep too, and is given up only
     * when the spend is six blocks deep.
     */
    @Test fun oldPoolAnUnconfirmedConflictKeepsTheRoundAndSixDeepFreesIt() {
        org.junit.Assume.assumeTrue(chain is MemChain)
        val (a, b, c) = threeInAnOldPool()
        a.sign(); b.sign()
        chain.spendElsewhere(c.st.seat.coin, c.key, mine = false)
        c.sign()
        waitFor("every signature everywhere") { listOf(a, b, c).all { it.st.sigs.size == 3 && it.st.phase == Phase.BROADCAST } }
        assertTrue(chain.sent.isEmpty())
        assertTrue(listOf(a, b, c).all { it.st.reason.startsWith(PoolSession.NOT_SENT) })
        advance(13 * 3600L, stepMax = 4 * 3600L)
        repeat(PoolSession.DEPTH - 1) { chain.mine() }
        Thread.sleep(5000)
        assertEquals(PoolSession.DEPTH - 1, chain.conflictDepth(c.st.seat.coin, ""))
        assertTrue("a conflict ${PoolSession.DEPTH - 1} deep frees nothing", listOf(a, b, c).all { it.st.phase == Phase.BROADCAST })
        chain.mine()
        waitFor("given up") { listOf(a, b, c).all { it.st.phase == Phase.ABORTED } }
        assertTrue(a.st.reason, a.st.reason.contains("spent elsewhere"))
        assertTrue(chain.sent.isEmpty())
    }

    /**
     * v3: every broadcast refused (a node's full mempool) for thirteen hours while the round's coins stay unspent.
     * Before 1.5.1 the round was cancelled at the first failure (and a round unseen for 12 h was given up): now it is
     * sent again and again, its coins never freed, and once a node takes it, everyone is told and it confirms 6 deep.
     */
    @Test fun oldPoolUnseenForTwelveHoursWithItsCoinsUnspentIsSentAgainNotFreed() {
        org.junit.Assume.assumeTrue(chain is MemChain)
        val mem = (chain as MemChain).c
        val (a, b, c) = threeInAnOldPool()
        mem.refuse = true
        a.sign(); b.sign(); c.sign()
        waitFor("held") { listOf(a, b, c).all { it.st.phase == Phase.BROADCAST && it.st.txid != null } }
        val tried = mem.attempts.get()
        advance(13 * 3600L, stepMax = 4 * 3600L)
        Thread.sleep(3000)
        assertTrue("A ${a.st.phase} ${a.st.reason}", listOf(a, b, c).all { it.st.phase == Phase.BROADCAST })
        assertTrue("sent again meanwhile", mem.attempts.get() > tried)
        assertTrue(listOf(a, b, c).all { w -> chain.unspent(w.st.seat.coin) })
        assertTrue(chain.sent.isEmpty())
        mem.refuse = false
        waitFor("taken") { chain.sent.size == 1 }
        val txid = a.st.txid!!
        waitFor("everyone told") { relay.published.mapNotNull { read(a, it) }.any { it.optString("type") == "tx" && it.optString("txid") == txid } }
        waitFor("no longer pending") { listOf(a, b, c).any { !it.st.reason.startsWith(PoolSession.NOT_SENT) } }
        repeat(PoolSession.DEPTH) { chain.mine() }
        waitFor("confirmed") { listOf(a, b, c).all { it.st.phase == Phase.CONFIRMED } }
    }

    /**
     * v5 (a payment pool): the round's transaction one block deep, then reorged out and gone from every mempool.
     * Before 1.5.1 one confirmation ended the round; now it shows confirmed 1/6, is sent again, and is confirmed
     * only six blocks deep.
     */
    @Test fun oldPaymentPoolReorgedAfterOneBlockIsSentAgainAndConfirmedOnlySixDeep() {
        org.junit.Assume.assumeTrue(chain is MemChain)
        val mem = (chain as MemChain).c
        val (a, b, c) = threeInAnOldPool(payments = listOf(4_000L, 6_000L))
        assertEquals(2, b.st.payOutputs.size)
        a.sign(); b.sign(); c.sign()
        waitFor("broadcast") { listOf(a, b, c).all { it.st.txid != null } }
        val txid = a.st.txid!!
        assertEquals(1, chain.sent.size)
        chain.mine()
        waitFor("one confirmation seen") { listOf(a, b, c).all { it.st.confs == 1 } }
        Thread.sleep(3000)
        assertTrue("one block deep is not confirmed", listOf(a, b, c).all { it.st.phase == Phase.BROADCAST })
        mem.reorgOut(txid)
        waitFor("sent again") { chain.sent.size == 2 && chain.confirmations(txid) == 0 }
        waitFor("back to 0") { listOf(a, b, c).all { it.st.confs == 0 } }
        repeat(PoolSession.DEPTH - 1) { chain.mine() }
        Thread.sleep(4000)
        assertTrue(listOf(a, b, c).none { it.st.phase == Phase.CONFIRMED })
        chain.mine()
        waitFor("confirmed six deep") { listOf(a, b, c).all { it.st.phase == Phase.CONFIRMED } }
    }

    private fun assertEquals(expected: Long, actual: Long, delta: Double) = org.junit.Assert.assertEquals(expected.toDouble(), actual.toDouble(), delta)
}
