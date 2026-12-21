package com.kilombino.pyblockwatch.coinjoin

import android.content.Context
import org.json.JSONArray

/**
 * The Kilojoin relays this wallet uses, in the user's order (Settings → Kilojoin relays): the
 * first is the preferred one. Every relay of the list carries every pool and message (see
 * [RelayPool]), so anyone running a Kilojoin Relay can add it and talk to everyone else.
 *
 * Defaults: Kilowallet's relay and the first community Kilojoin Relay (by Tor). A pool announces its
 * creator's list ([Protocol.Terms.relays]) and its members use theirs and that one together.
 */
object KjRelays {
    val DEFAULTS = listOf(
        Protocol.DEFAULT_RELAY,
        "ws://p3xwqgeozjqfi5z4yv3hz4ynioyqorkyv7v4abqozs3s3x7gzdzacbad.onion",
    )
    /** Most relays in a user's list. */
    const val MAX_LIST = 10
    /** Most relays one pool is carried on (its creator's and a member's own, together). */
    const val MAX_POOL = 12
    private const val PREFS = "pyblockwatch"
    private const val KEY = "kilojoin_relays"

    private val ONION = Regex("ws://[a-z2-7]{56}\\.onion(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?")
    private val WSS = Regex("wss://[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?")

    /** A relay address Kilowallet can use: wss:// to a host name, or ws:// to a v3 .onion. */
    fun valid(url: String): Boolean = url.length <= 200 && (ONION.matches(url) || WSS.matches(url))

    /** What the user typed, tidied: trimmed, lower-case host, no trailing slash; null if not [valid]. */
    fun normalize(raw: String): String? {
        var u = raw.trim().removeSuffix("/")
        if (!u.contains("://")) u = if (u.substringBefore('/').substringBefore(':').endsWith(".onion")) "ws://$u" else "wss://$u"
        val scheme = u.substringBefore("://").lowercase()
        val rest = u.substringAfter("://")
        val host = rest.substringBefore('/').lowercase()
        val path = rest.substringAfter('/', "").let { if (it.isEmpty()) "" else "/$it" }
        return "$scheme://$host$path".takeIf(::valid)
    }

    fun load(ctx: Context) {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        Protocol.RELAYS = raw?.let { parse(it) }
    }

    internal fun parse(raw: String): List<String>? = runCatching {
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { a.optString(it).takeIf(::valid) }.distinct().take(MAX_LIST)
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** The list in use now, in order. */
    fun current(): List<String> = Protocol.RELAYS?.takeIf { it.isNotEmpty() } ?: DEFAULTS

    /** Saves [list] (at least one relay; at most [MAX_LIST]); the defaults again when it equals them. */
    fun save(ctx: Context, list: List<String>) {
        val clean = list.filter(::valid).distinct().take(MAX_LIST)
        require(clean.isNotEmpty()) { "at least one relay" }
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (clean == DEFAULTS) p.remove(KEY) else p.putString(KEY, JSONArray(clean).toString())
        p.apply()
        Protocol.RELAYS = clean.takeIf { it != DEFAULTS }
    }

    fun reset(ctx: Context) = save(ctx, DEFAULTS)

    /** What [check] found: [ok] null while checking. */
    data class Check(val ok: Boolean?, val seconds: Double = 0.0, val error: String? = null)

    /**
     * Connects to [url] on its own (through Tor for a .onion, starting it if needed) and asks it for
     * Kilojoin pools, as a wallet would. Blocking: call it off the main thread.
     */
    fun check(url: String): Check {
        val t0 = System.nanoTime()
        val r = RelayClient(url, { _, _ -> })
        return try {
            r.connect()
            val answered = r.subscribe("check", listOf(org.json.JSONObject().put("kinds", JSONArray().put(Protocol.KIND_POOL))
                .put("#t", JSONArray().put(Protocol.TAG)).put("limit", 1)), waitEose = true, timeoutSec = 60)
            if (!answered) Check(false, error = "connected, but it did not answer a request for pools")
            else Check(true, (System.nanoTime() - t0) / 1e9)
        } catch (e: java.net.UnknownHostException) {
            Check(false, error = "unknown host: {0}".replace("{0}", e.message ?: url))
        } catch (e: Exception) {
            Check(false, error = (e.message ?: e.javaClass.simpleName).take(120))
        } finally { runCatching { r.close() } }
    }

    /**
     * What a new pool announces: this wallet's list, plus Kilowallet's relay if the user took it
     * out, since wallets before the relay lists (1.7.7 and older) only look there. Nothing in a
     * test or debug build on its own relay.
     */
    fun announce(): List<String> =
        if (Protocol.RELAY != Protocol.DEFAULT_RELAY) emptyList()
        else (current() + Protocol.DEFAULT_RELAY).distinct().take(MAX_POOL)
}
