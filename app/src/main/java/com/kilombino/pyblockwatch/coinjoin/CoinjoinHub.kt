package com.kilombino.pyblockwatch.coinjoin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.chain.ElectrumClient
import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.Bip32Priv
import com.kilombino.pyblockwatch.crypto.ScriptType
import com.kilombino.pyblockwatch.data.Store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The app's side of coinjoin: keeps every pool this wallet is in (persisted, so a round
 * survives the app being killed), runs their sessions while [CoinjoinService] is up, lists
 * the open pools on the relay, and turns session events into notifications.
 */
object CoinjoinHub {
    private const val PREFS = "coinjoin"
    private const val KEY_SESSIONS = "sessions"
    private const val KEY_LAST_POOL_SEEN = "last_pool_seen"
    private const val KEY_POOLS_NOTIFIED = "pools_notified"
    private const val KEY_TEST_POOLS = "test_pools"
    const val CHANNEL = "coinjoin"

    private val sessions = linkedMapOf<String, PoolSession>()
    private val _states = MutableStateFlow<List<PoolSession.State>>(emptyList())
    /** Our pools, newest first, refreshed on every change. */
    val states: StateFlow<List<PoolSession.State>> = _states.asStateFlow()
    /**
     * Bumped on every change. The states are mutated in place, so a new list of the same
     * objects compares equal and [states] alone would not tell the screen anything changed.
     */
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun persist(ctx: Context) {
        val a = JSONArray(); sessions.values.forEach { a.put(it.state.toJson()) }
        val e = prefs(ctx).edit().putString(KEY_SESSIONS, a.toString())
        // Kilojoin v6: a pool this phone runs acknowledges votes and outputs only once they are kept: on disk first.
        // So is a v6 member's own signature: once the relay may have it, the coins stay reserved even after a crash.
        if (sessions.values.any { it.state.terms.v6 && !it.done && (it.state.creator || it.state.signedAt > 0) }) e.commit() else e.apply()
        // Keys kept for rounds on their own: only while the round is live and still on its own.
        AutoKeyVault.keepOnly(ctx, sessions.values.filter { !it.done && it.autoKeys != null }.map { it.state.key }.toSet())
        _states.value = sessions.values.map { it.state }.sortedByDescending { it.created }
        _version.value++
    }

    /** Load saved pools (once per process). Finished ones older than a week are dropped. */
    @Synchronized
    fun load(ctx: Context) {
        if (sessions.isNotEmpty()) return
        val raw = prefs(ctx).getString(KEY_SESSIONS, null) ?: return
        val weekAgo = System.currentTimeMillis() / 1000 - 7 * 86400
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return
        for (i in 0 until a.length()) {
            val st = runCatching { PoolSession.State.parse(a.getJSONObject(i)) }.getOrNull() ?: continue
            val finished = st.phase in setOf(PoolSession.Phase.CONFIRMED, PoolSession.Phase.ABORTED, PoolSession.Phase.REJECTED)
            if (finished && st.created < weekAgo) continue
            val s = PoolSession(env(ctx, st), st)
            // A round on its own carries on after the app was closed: its keys come back from the vault.
            if (!finished) AutoKeyVault.load(ctx, st.key)?.let { s.autoKeys = it }
            // Each seat under its own key: a pool's first seat (and every round saved before
            // 1.3.3) under the pool's id, as before; another seat in the same pool next to it.
            sessions[st.key] = s
        }
        appCtx = ctx.applicationContext
        _states.value = sessions.values.map { it.state }.sortedByDescending { it.created }
        _version.value++
        // Rounds are dropped after a week: their mixed outputs are kept for good first.
        runCatching { MixedCoins.keep(ctx) }
        // Rounds a perfect coin joined on its own before 1.4.1 have no note of where their outputs go:
        // found once from the wallets' addresses (away from the caller), and noted ("HOT|" when none has them).
        val unnoted = sessions.values.map { it.state }.filter { !Destination.noted(ctx, it.key) && it.mixScripts.isNotEmpty() }
        if (unnoted.isNotEmpty()) Thread {
            for (st in unnoted) runCatching {
                val kind = Destination.guess(ctx, st.terms.script, st.mixScripts)
                Destination.rememberNote(ctx, st.key, kind?.let { Destination.note(ctx, it) } ?: "HOT|")
            }
            _version.value++
        }.apply { isDaemon = true }.start()
    }

    private const val KEY_OWN_TXIDS = "own_txids"
    private val plannedTxids = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * The transactions of this phone's coinjoins: sent, or signed and about to be (a member's wallet can
     * see it in the mempool before the round tells it so). The wallets' balance watch counts them in
     * silence: the round's own notifications say it was sent, and where it was received.
     */
    fun ownTxids(ctx: Context): Set<String> {
        val kept = prefs(ctx).getStringSet(KEY_OWN_TXIDS, emptySet())!!
        val live = synchronized(this) { sessions.values.map { it.state } }.mapNotNull { it.txid ?: plannedTxids[it.key] }
        return kept + live
    }

    /** Notes [st]'s transaction (the one signed, or the one sent) among this phone's own, for good. */
    private fun keepTxid(ctx: Context, st: PoolSession.State) {
        val txid = st.txid ?: if (st.phase == PoolSession.Phase.SIGNING) plannedTxids[st.key]
            ?: session(st.key)?.plannedTxid()?.also { plannedTxids[st.key] = it } else null
        txid ?: return
        val p = prefs(ctx)
        val kept = p.getStringSet(KEY_OWN_TXIDS, emptySet())!!
        if (txid !in kept) p.edit().putStringSet(KEY_OWN_TXIDS, (kept.toList() + txid).takeLast(200).toSet()).apply()
        // 1.8.12 (Kilombino TG 20335): the movement chips know the round (POOL) and where it paid
        // (its mixed outputs) from the moment it is signed, not only while the round is in memory.
        runCatching {
            com.kilombino.pyblockwatch.data.MovementRegistry.mark("POOL", listOf(txid))
            com.kilombino.pyblockwatch.data.MovementRegistry.markDest(txid,
                st.mixScripts.map { com.kilombino.pyblockwatch.crypto.Address.electrumScriptHash(it) })
        }
    }

    /** Whether this user wants to see (and be told about) test pools under 10 000 sats. */
    fun testPools(@Suppress("UNUSED_PARAMETER") ctx: Context): Boolean = false // betas only
    fun setTestPools(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean(KEY_TEST_POOLS, on).apply()

    /** Pull-to-refresh on the COINJOIN tab: the screen reloads the pool list when this moves. */
    private val _refreshRequests = MutableStateFlow(0)
    val refreshRequests: StateFlow<Int> = _refreshRequests.asStateFlow()
    fun requestRefresh() { _refreshRequests.value++; _version.value++ }

    /** Drop what is in memory and load again from storage (after a restore). */
    fun reload(ctx: Context) {
        stopAll()
        synchronized(this) { sessions.clear() }
        load(ctx)
        if (hasActive(ctx)) CoinjoinService.start(ctx)
    }

    /** The seat kept under [key] ([PoolSession.State.key]: the pool's id for its first seat). */
    fun session(key: String): PoolSession? = synchronized(this) { sessions[key] }

    /** This phone's seats in pool [poolId] that are not over, the first one taken first. */
    fun seatsIn(poolId: String): List<PoolSession.State> = synchronized(this) {
        sessions.values.filter { it.state.poolId == poolId && !it.done }.map { it.state }.sortedBy { it.created }
    }

    /**
     * "seat 2 of 2" when this phone has more than one seat in [st]'s pool (going or over, as the list
     * shows them), null for the usual one seat.
     */
    fun seatLabel(st: PoolSession.State): String? {
        val all = synchronized(this) { sessions.values.map { it.state }.filter { it.poolId == st.poolId }.sortedBy { it.created } }
        if (all.size < 2) return null
        return "seat ${all.indexOfFirst { it.key == st.key } + 1} of ${all.size}"
    }

    /**
     * The token hashes of this phone's seats in [poolId] (going or over, once welcomed): one person,
     * however many seats. Read from the last published list, without the hub's lock: a session asks
     * while holding its own, and the hub stops sessions while holding this one.
     */
    fun ownSeatsIn(poolId: String): Set<String> =
        _states.value.filter { it.poolId == poolId }.mapNotNull { it.token?.let { t -> Protocol.tokenHash(t) } }.toSet()

    /** The people in [st]'s pool as this phone sees them: its own seats count as one. */
    fun people(st: PoolSession.State): Int {
        // Never through the session's lock: the screen asks, and a session holds it while it waits on the relay.
        val list = if (st.round.isNotEmpty() && st.phase !in setOf(PoolSession.Phase.OPEN, PoolSession.Phase.VOTING)) st.round else st.seats
        return runCatching { PoolSession.distinctPeople(list.toList().map { it.tokenHash }, ownSeatsIn(st.poolId)) }.getOrElse { list.size }
    }

    /** Pools a live seat of this phone is in. */
    fun busyPools(ctx: Context): Set<String> {
        load(ctx)
        return synchronized(this) { sessions.values.filter { !it.done }.map { it.state.poolId }.toSet() }
    }

    /**
     * A round past the open stage (voting, closing, signing): not the moment for interruptions. A round that only
     * holds signed coins after its time (or was freed by hand) waits on nobody: it does not count ([PoolSession.State.busy]).
     */
    fun inRound(): Boolean {
        val now = System.currentTimeMillis() / 1000
        return synchronized(this) { sessions.values.map { it.state } }.any { it.busy(now) }
    }

    /** Whether the automatic update notice should wait: a round needing the user now, its window still open ([PoolSession.State.holdsUpdate]). */
    fun holdsUpdate(): Boolean {
        val now = System.currentTimeMillis() / 1000
        return synchronized(this) { sessions.values.map { it.state } }.any { it.holdsUpdate(now) }
    }

    /** True while some pool still needs this phone online. */
    fun hasActive(ctx: Context): Boolean {
        load(ctx)
        // A perfect coin waiting for its confirmation keeps the service up too: it joins on its own.
        return synchronized(this) { sessions.values.any { !it.done || it.state.phase == PoolSession.Phase.BROADCAST } } ||
            PerfectCoin.hasWaiting(ctx) || Perpetual.hasLive(ctx)
    }

    /** Coins already promised to a pool that is not over: a normal send must leave them alone. */
    fun lockedOutpoints(ctx: Context): Set<String> {
        load(ctx)
        // Only a round being built (outputs posted, signatures asked) holds its coins: spending
        // one then would spoil it for everyone. A pool still waiting for people, or voting,
        // lets its coins be spent ([waitingOutpoints]); the spend leaves that pool. A round sent but not seen (its
        // broadcast failed, or it was reorged out) holds them too until it confirms 6 deep or is given up.
        return synchronized(this) {
            // A round the user freed by hand (over in time, its transaction only ever paying back to this wallet)
            // no longer holds them: see [PoolSession.release].
            sessions.values.filter { !it.done && it.state.phase in setOf(PoolSession.Phase.CLOSING, PoolSession.Phase.SIGNING, PoolSession.Phase.BROADCAST) &&
                    !(it.state.phase == PoolSession.Phase.SIGNING && it.freed) }
                .flatMap { st -> st.state.seat.coins.map { it.outpoint } }.toSet()
        }
    }

    /** Coins seated in a pool that has not started its round, outpoint → seat key: spendable, at the cost of the seat. */
    fun waitingOutpoints(ctx: Context): Map<String, String> {
        load(ctx)
        return synchronized(this) {
            sessions.values.filter { !it.done && it.state.phase in setOf(PoolSession.Phase.JOINING, PoolSession.Phase.OPEN, PoolSession.Phase.VOTING) }
                .flatMap { st -> st.state.seat.coins.map { it.outpoint to st.state.key } }.toMap()
        }
    }

    /** A coin of ours held by a v6 round we signed past its time ([PoolSession.State.holdOver]), not freed yet. */
    class Held(val key: String, val releasableFrom: Long, val pay: Boolean)

    /**
     * Coins held by a signed round past its time, outpoint → its round: still out of a normal send's automatic
     * choice ([lockedOutpoints]), but coin control offers them with a warning, and from [Held.releasableFrom] on
     * the user may take them back ([release]). Only ever this wallet's own coins: the other members' are theirs.
     */
    fun heldOutpoints(ctx: Context, now: Long = System.currentTimeMillis() / 1000): Map<String, Held> {
        load(ctx)
        val app = ctx.applicationContext
        return synchronized(this) {
            sessions.values.map { it.state }.filter { !it.inHistory && it.holdOver(now) && it.freedAt == 0L && !it.spendSeen }
                .flatMap { st ->
                    val h = Held(st.key, st.releasableFrom, runCatching { Destination.of(app, st.key) == Destination.Kind.PAY }.getOrDefault(false))
                    st.seat.coins.map { it.outpoint to h }
                }.toMap()
        }
    }

    /**
     * Frees the held round [key] by hand ([PoolSession.release]), past its grace: its coins are then the user's to
     * move. Blocking (the session's lock): never on the main thread.
     */
    fun release(ctx: Context, key: String): Boolean {
        load(ctx)
        return session(key)?.let { runCatching { it.release() }.getOrDefault(false) } ?: false
    }

    /**
     * This wallet's transaction [txid] just spent [outpoints]: a freed round holding one of them shows "releasing"
     * until that spend is 6 deep ([PoolSession.noteRelease]). Off the main thread.
     */
    fun noteSpent(ctx: Context, outpoints: Collection<String>, txid: String) {
        if (outpoints.isEmpty()) return
        load(ctx)
        val set = outpoints.toSet()
        val ss = synchronized(this) {
            sessions.values.filter { s -> s.state.freedAt > 0 && s.state.phase == PoolSession.Phase.SIGNING &&
                s.state.seat.coins.any { it.outpoint in set } }
        }
        if (ss.isEmpty()) return
        Thread { ss.forEach { runCatching { it.noteRelease(txid) } } }.start()
    }

    /** Give up the seats [keys] (their coin was just spent): the others are told, off the main thread. */
    fun leavePools(ctx: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        load(ctx)
        val ss = synchronized(this) { keys.mapNotNull { sessions[it] } }
        Thread { ss.forEach { runCatching { it.leave() } } }.start()
    }

    /** Start every live session; called by the service. */
    fun startAll(ctx: Context) {
        load(ctx)
        val live = synchronized(this) { sessions.values.filter { !it.done } }
        live.forEach { s -> Thread { runCatching { s.start() } }.start() }
    }

    // Stopped outside the hub's lock: a session's stop() waits for its own lock, which start() holds while it waits
    // on the relay, and the screen takes the hub's lock to read the rounds.
    fun stopAll() { synchronized(this) { sessions.values.toList() }.forEach { runCatching { it.stop() } } }

    // ------------------------------------------------------------------------------- joining

    /** One of our coins for a seat, with the key that spends it. */
    class PickCoin(val txid: String, val vout: Int, val value: Long, val coinKey: Bip32Priv.ExtendedPrivKey, val coinPath: String)

    /** Our coins (all of [type]), with fresh addresses of that type for the round: one per mixed output, and the change. */
    class Pick(
        val coins: List<PickCoin>, val type: ScriptType,
        val mixScripts: List<ByteArray>, val changeScript: ByteArray,
        /** The hot wallet's receive index of the (single) mixed output, when it is one of its own; -1 otherwise. */
        val mixIndex: Int = -1,
        /** A perpetual coinjoin's start: the hot wallet's receive branch key of [type], for the rounds after this one. */
        val perpBranch: Bip32Priv.ExtendedPrivKey? = null,
        /** And its change branch's, for opening the first pool again with coins on change addresses. */
        val perpChangeBranch: Bip32Priv.ExtendedPrivKey? = null,
    ) {
        fun txCoins(): List<CoinjoinTx.Coin> = coins.map { CoinjoinTx.Coin(it.txid, it.vout, it.value, it.coinKey.publicKey(), type) }
    }

    // ------------------------------------------------------------------------------- on its own

    /**
     * Pools that run on their own: the keys of OUR coins in them, unlocked once at join and kept
     * in memory only (never written anywhere) until the round ends. With them the wallet accepts
     * a request to close, asks to close itself when the pool is about to expire with enough
     * people, and signs, always after [PoolSession] has checked that the transaction pays our
     * exact output and our change at our fee share (it refuses to sign otherwise). If the app is
     * killed the keys are gone and the round asks for the fingerprint as before.
     */
    fun isAuto(key: String): Boolean = session(key)?.autoKeys != null

    /** Whether new pools run on their own; on unless the user turned it off. */
    fun autoDefault(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("cj_auto", true)

    fun setAutoDefault(ctx: Context, on: Boolean) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("cj_auto", on).apply()

    @Volatile private var appCtx: Context? = null

    /** Run a round already joined on its own from now: [keys] of its coins, one unlock. */
    fun startAuto(key: String, keys: List<java.math.BigInteger>) {
        val s = session(key) ?: return
        s.autoKeys = keys
        appCtx?.let { AutoKeyVault.save(it, key, keys) }
        // Already asked to close, or waiting for a signature: answer now, through the same checks.
        if (s.state.phase == PoolSession.Phase.VOTING && s.state.votedOn != s.state.voteId) runCatching { s.vote(true) }
        if (s.state.phase == PoolSession.Phase.SIGNING && !s.state.postedSig) runCatching { s.sign(keys) }
        _version.value++
    }

    /** Stop running [poolId] on its own: its keys are dropped, and the next steps ask again. */
    fun stopAuto(key: String) {
        session(key)?.autoKeys = null
        appCtx?.let { AutoKeyVault.remove(it, key) }
        _version.value++
    }

    private fun add(ctx: Context, st: PoolSession.State, keys: List<java.math.BigInteger>? = null): PoolSession {
        val s = PoolSession(env(ctx, st), st)
        s.autoKeys = keys
        appCtx = ctx.applicationContext
        if (keys != null) AutoKeyVault.save(ctx, st.key, keys)
        synchronized(this) { sessions[st.key] = s }
        persist(ctx)
        CoinjoinService.start(ctx)
        return s
    }

    /** Open a new pool with our coin as the first seat. */
    fun create(
        ctx: Context, pick: Pick, amount: Long, feeRate: Double, maxPeers: Int, hours: Int,
        minPeers: Int = Protocol.MIN_PEERS, password: String? = null, maxInputs: Int = 1, auto: Boolean = false,
        outputs: Int = 1,
        /** v5: the payments [pick]'s outputs pay, one per script, summing to [outputs] × [amount]. */
        payments: List<Long> = emptyList(),
        /** A perpetual coin's round ([Perpetual]): its id; the pool opens after a random wait. */
        perpId: String? = null,
        /** Kilojoin v6: asynchronous rounds (longer windows, every answer acknowledged); this phone runs it and must stay online. */
        async: Boolean = false,
    ): PoolSession.State {
        // New pools are v3 (outputs registered blindly), v4 with several outputs each; older
        // wallets keep joining v1 and v2 ones. Asynchronous ones are v6.
        val np = PoolSession.newPool(amount, feeRate, maxPeers, hours, minPeers, !password.isNullOrEmpty(),
            pick.type, maxInputs, v3 = true, outputs = outputs, payments = payments, async = async)
        val st = PoolSession.newState(np.terms, true, np.secret, pick.txCoins(), pick.coins.map { it.coinKey.key }, pick.coins.map { it.coinPath },
            pick.mixScripts, pick.changeScript, password?.ifEmpty { null }, np.creatorSecret, np.blindPriv, perpId = perpId)
        add(ctx, st, if (auto || perpId != null) pick.coins.map { it.coinKey.key } else null)
        CoinjoinAlerts.follow(ctx, st)
        return st
    }

    /**
     * Joins [terms] with [pick]. A pool this phone already has a seat in (not over) gets another seat:
     * one more member, with its own join key, its own connection (and Tor circuit), joining after a
     * random wait of [EXTRA_SEAT_DELAY] so the two don't show up together. The protocol is the same:
     * to the creator it is one more person.
     */
    fun join(ctx: Context, terms: Protocol.Terms, pick: Pick, password: String? = null, auto: Boolean = false,
             perpId: String? = null, passwordKey: ByteArray? = null): PoolSession.State {
        require(pick.type == terms.script) { "these coins are not of the pool's address type" }
        require(pick.mixScripts.size == terms.outputs) { "this pool gives ${terms.outputs} mixed outputs each" }
        load(ctx)
        val taken = synchronized(this) { sessions.filter { !it.value.done }.keys.toSet() }
        val seated = synchronized(this) { sessions.values.filter { !it.done }.flatMap { s -> s.state.seat.coins.map { it.outpoint } }.toSet() }
        require(pick.coins.none { it.let { c -> "${c.txid}:${c.vout}" } in seated }) { "that coin already has a seat" }
        val seatId = newSeatId(terms.id, taken)
        val wait = if (seatId.isEmpty()) 0L else System.currentTimeMillis() / 1000 + extraSeatDelay()
        val st = PoolSession.newState(terms, false, null, pick.txCoins(), pick.coins.map { it.coinKey.key }, pick.coins.map { it.coinPath },
            pick.mixScripts, pick.changeScript, password?.ifEmpty { null }, seatId = seatId, joinAfter = wait, perpId = perpId,
            passwordKey = passwordKey)
        add(ctx, st, if (auto || perpId != null) pick.coins.map { it.coinKey.key } else null)
        return st
    }

    /** Forget a finished seat from the list. */
    fun remove(ctx: Context, key: String) {
        // Off the caller's thread: the screen calls this, and stop() waits for the session's lock.
        synchronized(this) { sessions.remove(key) }?.let { s -> Thread { runCatching { s.stop() } }.start() }
        persist(ctx)
    }

    /** The random wait before another seat joins a pool this phone is already in: 20 to 90 seconds. */
    fun extraSeatDelay(): Long = EXTRA_SEAT_DELAY.first + java.security.SecureRandom().nextInt((EXTRA_SEAT_DELAY.last - EXTRA_SEAT_DELAY.first + 1).toInt())
    val EXTRA_SEAT_DELAY = 20L..90L

    /**
     * The [PoolSession.State.seatId] of a new seat in [poolId]: "" while no live seat of this phone is
     * in it (the pool's id is then its key, as it always was), a fresh random one otherwise.
     */
    internal fun newSeatId(poolId: String, taken: Set<String>): String {
        if (poolId !in taken) return ""
        while (true) {
            val id = ByteArray(4).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            if (PoolSession.State.keyOf(poolId, id) !in taken) return id
        }
    }

    // ------------------------------------------------------------------------------- the open pools

    /**
     * Open pools on the relay right now (BLAKE2b, not expired), newest first. Only listings from the
     * last [sinceSeconds] are asked for: an open pool is announced again every few minutes and one not
     * heard of for [Protocol.STALE_AFTER] is left out anyway, so asking for three days (as before)
     * downloaded and checked hundreds of old listings on every look, slow over Tor.
     */
    fun fetchPools(sinceSeconds: Long = 2 * Protocol.STALE_AFTER): List<Protocol.Terms> {
        val found = java.util.concurrent.ConcurrentHashMap<String, Protocol.Terms>()
        val r = RelayPool(Protocol.relays(), { _, ev ->
            Protocol.Terms.parse(ev)?.let { t ->
                val old = found[t.id]
                if (old == null || old.createdAt < t.createdAt) found[t.id] = t
            }
        })
        try {
            r.connect()
            r.subscribe("pools", listOf(JSONObject().put("kinds", JSONArray().put(Protocol.KIND_POOL))
                .put("#t", JSONArray().put(Protocol.TAG))
                .put("since", System.currentTimeMillis() / 1000 - sinceSeconds)))
        } finally { r.close() }
        val now = System.currentTimeMillis() / 1000
        return found.values.filter {
            it.state == "open" && it.expiresAt > now && it.peers < it.maxPeers && now - it.createdAt < Protocol.STALE_AFTER
        }
            .sortedByDescending { it.createdAt }
    }

    /**
     * Right after the user switches coinjoin notifications on: tell them about the newest pool
     * that is open now, if any, so they see what a notification looks like straight away.
     */
    fun notifyOpenNow(ctx: Context) {
        load(ctx)
        val ours = synchronized(this) { sessions.values.map { it.state.poolId }.toSet() }
        val open = fetchPools().filter { !Protocol.isTest(it) && !it.private && it.id !in ours }
        open.maxOfOrNull { it.createdAt }?.let { prefs(ctx).edit().putLong(KEY_LAST_POOL_SEEN, it).apply() }
        open.firstOrNull { firstNotice(ctx, it.id) }?.let { t -> notify(ctx, t.id.hashCode(), "Coinjoin pool open now",
            "${amountOf(t)} sats${kind(t)} · ${t.peers}/${t.maxPeers} people · ${t.feeRate} sat/vB", com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_POOLS) }
    }

    /**
     * True the first time a pool is to be notified, and remembered: its creator publishes it again
     * on every change (someone joins, a vote), with a newer time, and each of those read as a new
     * pool. Kept three days, longer than any pool stays open.
     */
    private fun firstNotice(ctx: Context, poolId: String): Boolean {
        val p = prefs(ctx)
        val now = System.currentTimeMillis() / 1000
        val kept = (p.getStringSet(KEY_POOLS_NOTIFIED, null) ?: emptySet())
            .filter { (it.substringAfterLast(':').toLongOrNull() ?: 0) > now - 3 * 86400 }
        if (kept.any { it.substringBeforeLast(':') == poolId }) return false
        p.edit().putStringSet(KEY_POOLS_NOTIFIED, (kept + "$poolId:$now").toSet()).apply()
        return true
    }

    /** For the background watcher: notify pools opened since the last look, other than ours. */
    fun checkNewPools(ctx: Context) {
        load(ctx)
        if (!Store(ctx).coinjoinNotify) return
        val p = prefs(ctx)
        val last = p.getLong(KEY_LAST_POOL_SEEN, System.currentTimeMillis() / 1000 - 3600)
        val ours = synchronized(this) { sessions.values.map { it.state.poolId }.toSet() }
        val test = testPools(ctx)
        // Test pools only for whoever switched them on; private pools are announced by their creator.
        val pools = fetchPools().filter {
            it.createdAt > last && it.id !in ours && (test || !Protocol.isTest(it)) && !it.private
        }
        pools.maxOfOrNull { it.createdAt }?.let { p.edit().putLong(KEY_LAST_POOL_SEEN, it).apply() }
        for (t in pools.asSequence().filter { firstNotice(ctx, it.id) }.take(3)) notify(ctx, t.id.hashCode(), "New coinjoin pool" + if (Protocol.isTest(t)) " (test)" else "",
            "${amountOf(t)} sats${kind(t)} · ${t.peers}/${t.maxPeers} people · ${t.feeRate} sat/vB", com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_POOLS)
    }

    // ------------------------------------------------------------------------------- environment

    private fun env(ctx: Context, st: PoolSession.State): PoolSession.Env {
        val app = ctx.applicationContext
        return object : PoolSession.Env {
            private fun <T> electrum(f: (ElectrumClient) -> T): T {
                val store = Store(app)
                val e = store.endpoint(Chain.BLAKE2B)
                val c = ElectrumClient(e, store.pinnedFingerprint(e))
                return try { c.connect(); f(c) } finally { c.close() }
            }
            override fun coinUnspent(coin: CoinjoinTx.Coin): Boolean = electrum { c ->
                c.isUnspent(Address.electrumScriptHash(coin.script), coin.txid, coin.vout, coin.value, coin.script)
            }
            override fun coinsUnspent(coins: List<CoinjoinTx.Coin>): List<Boolean?> = runCatching {
                electrum { c -> coins.map { coin -> runCatching {
                    c.isUnspent(Address.electrumScriptHash(coin.script), coin.txid, coin.vout, coin.value, coin.script) }.getOrNull() } }
            }.getOrElse { coins.map { null } }
            override fun broadcast(rawHex: String): String = electrum { it.broadcast(rawHex) }
            override fun confirmations(txid: String): Int? = electrum { c ->
                // Our mixed output's address sees the transaction, confirmed or not.
                val h = c.history(Address.electrumScriptHash(st.mixScript)).firstOrNull { it.txid == txid } ?: return@electrum null
                if (h.height <= 0) 0 else c.blockHeight() - h.height + 1
            }
            override fun conflictDepth(coin: CoinjoinTx.Coin, roundTxid: String): Int? = runCatching { electrum { c ->
                // The coin's address sees the transaction that spends it: the one, other than the round's, that has it as an input.
                for (h in c.history(Address.electrumScriptHash(coin.script))) {
                    if (h.txid == coin.txid || h.txid == roundTxid) continue
                    val tx = com.kilombino.pyblockwatch.crypto.TxParse.parse(c.transaction(h.txid))
                    if (tx.inputs.any { it.txid == coin.txid && it.vout == coin.vout })
                        return@electrum if (h.height <= 0) 0 else c.blockHeight() - h.height + 1
                }
                null
            } }.getOrNull()
            override fun save(state: PoolSession.State) {
                diagPhase(state)
                // Left on purpose ("not yet", LEAVE): nothing to keep, and the pool goes back
                // to the open list so the user can join again straight away.
                if (state.phase == PoolSession.Phase.ABORTED && state.reason == PoolSession.LEFT_BY_CHOICE) {
                    // The bot follows the pool, not each seat: "left" only once no other seat of ours is in it.
                    if (sessions.containsKey(state.key) && othersLive(state).isEmpty() && CoinjoinAlerts.enabled(app))
                        CoinjoinAlerts.event(app, state.poolId, "left")
                    val gone = synchronized(this@CoinjoinHub) { sessions.remove(state.key) }
                    Thread { runCatching { gone?.stop() } }.start()
                }
                persist(app)
            }
            override fun event(e: PoolSession.Event) = onEvent(app, st, e)
            override fun ownSeats(poolId: String): Set<String> = ownSeatsIn(poolId)
        }
    }

    private val diagPhases = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Each seat's phase changes (joined, voting, signing, sent, confirmed, aborted and why), in the diagnostic log. */
    private fun diagPhase(st: PoolSession.State) {
        val now = st.phase.name + (if (st.reason.isNotBlank()) ": ${st.reason}" else "") +
            (if (st.freedAt > 0) " · held coins freed by the user" else "")
        if (diagPhases.put(st.key, now) == now) return
        // Seats come and go: only the newest few hundred are remembered.
        if (diagPhases.size > 300) diagPhases.keys.take(diagPhases.size - 200).forEach { diagPhases.remove(it) }
        val level = if (st.phase == PoolSession.Phase.ABORTED || st.phase == PoolSession.Phase.REJECTED) com.kilombino.pyblockwatch.data.DiagLog.Level.WARN
            else com.kilombino.pyblockwatch.data.DiagLog.Level.INFO
        com.kilombino.pyblockwatch.data.DiagLog.write(level, "kilojoin",
            "pool ${st.poolId.take(10)} (${amountOf(st.terms)} sats, v${st.terms.version}${kind(st.terms)}) seat ${st.key.take(6)}: $now")
    }

    private fun sats(v: Long): String = "%,d".format(v).replace(',', ' ')
    /** " · Taproot" for a Taproot pool (bc1p coins only); nothing for the usual bc1q ones. */
    private fun kind(t: Protocol.Terms): String = if (t.script == ScriptType.P2TR) " · Taproot" else ""
    /** "4 × 1 000 000" for a v4 pool, the plain amount otherwise. */
    private fun amountOf(t: Protocol.Terms): String = if (t.outputs > 1) "${t.outputs} × ${sats(t.amount)}" else sats(t.amount)

    /** This phone's other seats in [st]'s pool that are not over. */
    private fun othersLive(st: PoolSession.State): List<PoolSession.State> =
        seatsIn(st.poolId).filter { it.key != st.key }

    /**
     * Whether [st] speaks for the pool in what is the same for all of this phone's seats in it (someone
     * joined, a vote, closing, sent, confirmed): the first seat still going, so it is said once.
     */
    private fun leads(st: PoolSession.State): Boolean {
        val live = seatsIn(st.poolId)
        return live.isEmpty() || live.first().key == st.key || live.none { it.key == st.key }
    }

    private fun onEvent(ctx: Context, st: PoolSession.State, e: PoolSession.Event) {
        if (st.phase in setOf(PoolSession.Phase.SIGNING, PoolSession.Phase.BROADCAST, PoolSession.Phase.CONFIRMED))
            runCatching { keepTxid(ctx, st) }
        alert(ctx, st, e)
        if (e is PoolSession.Event.Broadcast || e is PoolSession.Event.Confirmed) runCatching { MixedCoins.keep(ctx) }
        // Mixed outputs going to the watch-only wallet: that wallet is looked at now, so what
        // reached it is told (once) like any payment to it, not only at the watcher's next round.
        runCatching { Destination.watchLookAfter(e, Destination.of(ctx, st.key))?.let {
            com.kilombino.pyblockwatch.data.WatchService.lookAtWatchSoon(ctx, it) } }
        // A perpetual coin goes on as soon as its round ends, not at the next minute.
        if (st.perpId != null && (e is PoolSession.Event.Confirmed || e is PoolSession.Event.Aborted || e is PoolSession.Event.Rejected))
            Thread { runCatching { Perpetual.check(ctx) } }.apply { isDaemon = true }.start()
        // A round is one notification that follows it (you are in → someone joined → closing → sent → received),
        // whichever seat of ours saw each step: two seats in a pool don't say each thing twice. Only a seat
        // that ends while another of ours goes on (refused, cancelled) has a notification of its own.
        // Steps that ask nothing of the user update it without a sound.
        val id = ("cj" + st.poolId).hashCode()
        val own = if (othersLive(st).isEmpty()) id else ("cj" + st.key).hashCode()
        val pool = "${amountOf(st.terms)} sats pool"
        when (e) {
            is PoolSession.Event.Changed -> return
            is PoolSession.Event.Welcomed -> notify(ctx, id, "Coinjoin: you are in", "$pool · waiting for more people · min. ${st.terms.minPeers}")
            is PoolSession.Event.Rejected -> notify(ctx, own, "Coinjoin: join refused", e.reason, com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_HISTORY)
            is PoolSession.Event.Joined -> if (leads(st)) notify(ctx, id, "Coinjoin: someone joined", "$pool · ${e.peers}/${st.terms.maxPeers} people · min. ${st.terms.minPeers}", quiet = true)
            // Each seat answers for itself: one waiting on the user is told so.
            is PoolSession.Event.CloseRequested -> if (!e.byMe && !isAuto(st.key))
                notify(ctx, id, "Coinjoin: close now?", "$pool · ${e.peers} people. Open the app to accept or refuse.")
            is PoolSession.Event.CloseRefused -> if (leads(st)) notify(ctx, id, "Coinjoin: stays open", "$pool · someone said no", quiet = true)
            is PoolSession.Event.Closing -> if (leads(st)) notify(ctx, id, "Coinjoin: closing", "$pool · ${e.peers} people, collecting outputs", quiet = true)
            is PoolSession.Event.DidAlone -> if (leads(st)) notify(ctx, id, when (e.what) {
                PoolSession.Alone.ACCEPTED -> "Coinjoin: closing"
                PoolSession.Alone.ASKED_TO_CLOSE -> "Coinjoin: asking to close"
                PoolSession.Alone.SIGNED -> "Coinjoin: signed on its own"
            }, when (e.what) {
                PoolSession.Alone.ACCEPTED -> "$pool · accepted on its own"
                PoolSession.Alone.ASKED_TO_CLOSE -> "$pool · enough people and under an hour left: asked on its own"
                PoolSession.Alone.SIGNED -> "$pool · your output and change checked out"
            }, quiet = true)
            is PoolSession.Event.SignNeeded -> notify(ctx, id, "Coinjoin: sign now",
                "$pool · the transaction is ready. Open the app and sign within ${Protocol.SIGN_SECONDS / 60} min.")
            // Two notes for the whole round, in place of the wallets' own (which stay quiet for it): sent,
            // with what it cost; then received, in the wallet it went to.
            // A round freed by hand whose transaction turned up after all: said once, plainly.
            is PoolSession.Event.Broadcast -> if (st.freedAt > 0) {
                if (told.add("f:" + e.txid)) PoolSession.freedWentOutNote(st, amountOf(st.terms)).let { (t, x) ->
                    notify(ctx, own, t, x, com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_HISTORY) }
            } else roundNote(ctx, st, e.txid, id, confirmed = false)
            is PoolSession.Event.Confirmed -> roundNote(ctx, st, e.txid, id, confirmed = true)
            // A freed round ends quietly (a coin of it spent elsewhere): the user already let it go.
            is PoolSession.Event.Aborted -> if (st.freedAt == 0L)
                notify(ctx, own, "Coinjoin cancelled", "$pool · ${e.reason}. Your coin did not move.", com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_HISTORY)
            is PoolSession.Event.ExpiringSoon -> if (leads(st)) notify(ctx, id, "Coinjoin: under an hour left",
                "$pool · ${e.peers}/${st.terms.maxPeers} people, enough to mix. It expires in ${e.minutes} min: open the app and tap ASK TO CLOSE NOW.")
        }
        CoinjoinService.refresh(ctx)
    }

    /** Rounds already told sent ("s:" + txid) or received ("c:" + txid) in this process. */
    private val told = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Where [st]'s outputs went, as its notifications say it. */
    private fun walletOf(ctx: Context, st: PoolSession.State): String = when (Destination.of(ctx, st.key)) {
        Destination.Kind.HOT -> "Hot wallet"
        Destination.Kind.WATCH -> "Watch-only" + (Destination.whichOf(ctx, st.key)?.let { " · $it" } ?: "")
        Destination.Kind.JAM -> "JoinMarket · Apricot"
        Destination.Kind.PAY -> "the recipients"
    }

    /**
     * The round [txid] of [st]'s pool went out ([confirmed] false: 0 conf) or got its first block. One
     * note for all of this phone's seats in it: what they got, where, and (sent) the fees they paid.
     */
    private fun roundNote(ctx: Context, st: PoolSession.State, txid: String, id: Int, confirmed: Boolean) {
        if (!told.add((if (confirmed) "c:" else "s:") + txid)) return
        val seats = synchronized(this) { sessions.values.map { it.state } }
            // Its other seats may not have taken the transaction yet: the ones signing or sent in it count too.
            .filter { it.poolId == st.poolId && (it.txid ?: txid) == txid && it.phase in setOf(PoolSession.Phase.SIGNING,
                PoolSession.Phase.BROADCAST, PoolSession.Phase.CONFIRMED) }.ifEmpty { listOf(st) }
        val pay = seats.any { Destination.of(ctx, it.key) == Destination.Kind.PAY }
        val got = seats.sumOf { it.terms.mixTotal }
        val fee = seats.sumOf { it.seat.inputValue - it.terms.mixTotal - it.seat.changeValue }
        val where = seats.map { walletOf(ctx, it) }.distinct().joinToString(" + ")
        val list = com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_HISTORY
        if (pay) {
            val n = seats.sumOf { it.terms.payments.size }
            if (confirmed) notify(ctx, id, "Coinjoin payment confirmed ✅", "${sats(got)} sats to $n recipient(s) · 1 conf", list)
            else notify(ctx, id, "Coinjoin payment sent", "${sats(got)} sats to $n recipient(s) · 0 conf · fee −${sats(fee)} sats", list)
        } else if (confirmed) notify(ctx, id, "Coinjoin received in $where ✅", "+${sats(got)} sats · 1 conf", list)
        else notify(ctx, id, "Coinjoin sent to $where", "${sats(got)} sats · 0 conf · fee −${sats(fee)} sats",
            com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_ROUNDS)
    }

    /** Telegram alerts (optional): the steps only this app can see, for the user's own pools. */
    private fun alert(ctx: Context, st: PoolSession.State, e: PoolSession.Event) {
        if (!CoinjoinAlerts.enabled(ctx)) return
        val vote = st.voteId ?: ""
        // The bot follows pools, not seats: with two seats of ours in one, each step goes once (from the
        // first seat still going), and the pool's end only once the last of them is over.
        val lead = leads(st)
        val last = othersLive(st).isEmpty()
        when (e) {
            is PoolSession.Event.Welcomed -> if (last) CoinjoinAlerts.follow(ctx, st)
            is PoolSession.Event.CloseRequested, is PoolSession.Event.CloseRefused, is PoolSession.Event.SignNeeded -> if (!lead) return
            is PoolSession.Event.Confirmed, is PoolSession.Event.Aborted -> if (!last) return
            else -> {}
        }
        when (e) {
            is PoolSession.Event.CloseRequested -> CoinjoinAlerts.event(ctx, st.poolId, if (e.byMe) "close_asked" else "close_requested", vote)
            is PoolSession.Event.CloseRefused -> CoinjoinAlerts.event(ctx, st.poolId, "close_refused", vote)
            is PoolSession.Event.SignNeeded -> CoinjoinAlerts.event(ctx, st.poolId, "sign_needed")
            is PoolSession.Event.Confirmed -> CoinjoinAlerts.event(ctx, st.poolId, "confirmed")
            // No free text: an abort reason can be another member's own words.
            is PoolSession.Event.Aborted -> CoinjoinAlerts.event(ctx, st.poolId,
                if (e.reason == PoolSession.LEFT_BY_CHOICE) "left" else "aborted")
            else -> {}
        }
    }

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Coinjoin", NotificationManager.IMPORTANCE_HIGH))
    }

    /** The coinjoin tab, on the list a notification is about ([OpenTab.COINJOIN_ROUNDS] by default: IN PROGRESS). */
    fun openApp(ctx: Context, list: String = com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_ROUNDS): PendingIntent =
        com.kilombino.pyblockwatch.data.OpenTab.pending(ctx, list)

    /** An alert from outside a round (the perfect coin). */
    fun notifyPublic(ctx: Context, title: String, text: String, list: String = com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_ROUNDS) =
        notify(ctx, 4300 + (title.hashCode() and 0xff), title, text, list)

    /** [quiet]: a step that asks nothing of the user updates the round's notification without a sound. */
    private fun notify(ctx: Context, id: Int, title: String, text: String, list: String = com.kilombino.pyblockwatch.data.OpenTab.COINJOIN_ROUNDS,
                       quiet: Boolean = false) {
        ensureChannel(ctx)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync).setOnlyAlertOnce(quiet)
            .setContentTitle(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(title)).setContentText(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(text))
            .setStyle(Notification.BigTextStyle().bigText(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(text)))
            .setAutoCancel(true).setContentIntent(openApp(ctx, list)).build()
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
    }

    /** A hot wallet's own account is native SegWit; its Taproot one (if on) can do Taproot pools. */
    fun supported(store: Store): Boolean = store.scriptType == ScriptType.P2WPKH
}
