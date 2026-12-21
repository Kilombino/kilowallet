package com.kilombino.pyblockwatch.coinjoin

import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Several Kilojoin relays used as one: the same calls as [RelayClient], over every relay of [urls].
 *
 * - [connect] opens them all at once and returns when every one has answered, or [GRACE_MS] after
 *   the first is up (a slow .onion goes on connecting in the background and joins when it can).
 *   It throws only when none could be reached.
 * - [publish] sends to every connected relay and counts as accepted when one accepted it.
 * - [subscribe] asks every relay; an event that several relays deliver is handed on once.
 * - A relay that drops out is reconnected by [ping] (the callers' keep-alive), which also asks it
 *   again for every open subscription; the others carry on meanwhile. [onClosed] runs only when
 *   none is left.
 *
 * The messages are the same as on one relay: Kilojoin's protocol does not change, it is only
 * carried by more relays, so a pool is not lost with any one of them.
 */
class RelayPool(
    urls: List<String>,
    private val onEvent: (subId: String, event: NostrEvent) -> Unit,
    private val onClosed: (Throwable?) -> Unit = {},
    private val isolation: String? = null,
) {
    private val urls = urls.distinct().ifEmpty { listOf(Protocol.RELAY) }
    private val members = ConcurrentHashMap<String, RelayClient>()
    private val connecting = ConcurrentHashMap.newKeySet<String>()
    private val subs = ConcurrentHashMap<String, List<JSONObject>>()
    @Volatile private var closed = false
    @Volatile private var lastError: Throwable? = null
    /** Event ids already handed on (the newest [SEEN_MAX]). */
    private val seen = Collections.synchronizedSet(Collections.newSetFromMap(object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > SEEN_MAX
    }))

    val connected: Boolean get() = members.values.any { it.connected }
    /** When any relay last sent us anything. */
    val lastHeard: Long get() = members.values.maxOfOrNull { it.lastHeard } ?: 0L
    /** The relays connected now. */
    val live: List<String> get() = members.filter { it.value.connected }.keys.toList()

    fun connect() {
        closed = false
        val first = CompletableFuture<Unit>()
        val all = urls.map { u -> CompletableFuture.runAsync({ open(u); if (members[u]?.connected == true) first.complete(Unit) }, IO) }
        val done = CompletableFuture.allOf(*all.toTypedArray())
        // Every relay answered, or the first is up and the rest had GRACE_MS more.
        runCatching { CompletableFuture.anyOf(done, first).get(CONNECT_MS, TimeUnit.MILLISECONDS) }
        if (!done.isDone && first.isDone) runCatching { done.get(GRACE_MS, TimeUnit.MILLISECONDS) }
        if (!connected) throw (lastError as? Exception ?: IllegalStateException("no Kilojoin relay could be reached"))
    }

    /** Opens [url] if it is not open (or opening) now; asks it for every open subscription. */
    private fun open(url: String) {
        if (closed || members[url]?.connected == true || !connecting.add(url)) return
        try {
            val r = RelayClient(url, { sub, ev -> if (seen.add(ev.id)) onEvent(sub, ev) }, { e -> dropped(url, e) }, isolation)
            r.connect()
            if (closed) { r.close(); return }
            members[url] = r
            subs.forEach { (id, f) -> runCatching { r.subscribe(id, f) } }
        } catch (e: Throwable) {
            lastError = e
        } finally { connecting.remove(url) }
    }

    private fun dropped(url: String, e: Throwable?) {
        members.remove(url)
        if (e != null) lastError = e
        if (!closed && members.values.none { it.connected } && connecting.isEmpty()) onClosed(e)
    }

    fun publish(ev: NostrEvent, timeoutSec: Long = 15): Pair<Boolean, String> {
        val live = members.values.filter { it.connected }
        if (live.isEmpty()) return false to "disconnected"
        val res = live.map { r -> CompletableFuture.supplyAsync({ runCatching { r.publish(ev, timeoutSec) }.getOrElse { false to (it.message ?: "error") } }, IO) }
            .map { runCatching { it.get(timeoutSec + 5, TimeUnit.SECONDS) }.getOrElse { false to "timeout" } }
        return res.firstOrNull { it.first } ?: res.first()
    }

    fun subscribe(subId: String, filters: List<JSONObject>, waitEose: Boolean = true, timeoutSec: Long = 15) {
        subs[subId] = filters
        val live = members.values.filter { it.connected }
        if (!waitEose) { live.forEach { r -> runCatching { r.subscribe(subId, filters, false) } }; return }
        live.map { r -> CompletableFuture.runAsync({ runCatching { r.subscribe(subId, filters, true, timeoutSec) } }, IO) }
            .forEach { runCatching { it.get(timeoutSec + 5, TimeUnit.SECONDS) } }
    }

    fun unsubscribe(subId: String) {
        subs.remove(subId)
        members.values.forEach { it.unsubscribe(subId) }
    }

    /**
     * Pings every connected relay and, in the background, reconnects any of [urls] that is down.
     * True when at least one ping went out.
     */
    fun ping(): Boolean {
        heal()
        return members.values.filter { it.connected }.map { it.ping() }.any { it }
    }

    /** Reconnects, in the background, every relay of [urls] that is down now. */
    fun heal() {
        if (!closed) urls.filter { members[it]?.connected != true && it !in connecting }
            .forEach { u -> Thread({ open(u) }, "relay-reconnect").apply { isDaemon = true }.start() }
    }

    fun close() {
        closed = true
        members.values.forEach { runCatching { it.close() } }
        members.clear()
    }

    companion object {
        const val CONNECT_MS = 75_000L
        const val GRACE_MS = 15_000L
        const val SEEN_MAX = 5_000
        /**
         * Threads of their own for the blocking work (connecting, waiting for an OK or an EOSE): never the
         * common ForkJoinPool, which a busy process may have filled already, so a send can't wait on itself.
         */
        private val IO: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newCachedThreadPool { r ->
            Thread(r, "relay-pool").apply { isDaemon = true }
        }
    }
}
