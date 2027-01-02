package com.kilombino.pyblockwatch.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * 1.8.13 (Kilombino TG 20427): a label on each coin ("txid:vout"), of any wallet of the phone (HOT,
 * WATCH, the Lightning node's on-chain coins, the JoinMarket wallet's): typed once on the coin,
 * shown wherever coins are picked (coin control in SEND, opening or resizing a channel, pools,
 * JoinBlaket), so each coin says what it is.
 *
 * Kept in the app's settings (so the encrypted backup file carries them, and a restore brings them
 * back), and exported / imported as BIP-329 (one JSON object per line, `{"type":"output",
 * "ref":"txid:vout","label":"…"}`), the format Sparrow and other wallets read.
 */
object CoinLabels {
    private const val PREFS = "pyblockwatch"
    private const val KEY = "coin_labels"
    /** Long enough for a note, short enough for a row. */
    const val MAX = 80

    private val _all = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Every label, for the screens (they redraw when one changes). */
    val all: StateFlow<Map<String, String>> = _all
    @Volatile private var loaded = false

    fun load(ctx: Context): Map<String, String> {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                _all.value = decode(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
                loaded = true
            }
        }
        return _all.value
    }

    /** After a restore wrote the settings back: read them again. */
    fun reload(ctx: Context) { synchronized(this) { loaded = false }; load(ctx) }

    fun get(ctx: Context, outpoint: String): String? = load(ctx)[outpoint]

    /** Sets [outpoint]'s label; blank removes it. */
    fun set(ctx: Context, outpoint: String, label: String) = synchronized(this) {
        val now = load(ctx)
        val clean = clean(label)
        val next = if (clean.isEmpty()) now - outpoint else now + (outpoint to clean)
        save(ctx, next)
    }

    private fun save(ctx: Context, m: Map<String, String>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, encode(m)).apply()
        _all.value = m
    }

    /** One line, trimmed, at most [MAX] characters. */
    fun clean(label: String): String = label.replace(Regex("\\s+"), " ").trim().take(MAX)

    fun isOutpoint(ref: String): Boolean = Regex("^[0-9a-fA-F]{64}:\\d{1,6}$").matches(ref)

    fun encode(m: Map<String, String>): String = JSONObject().apply { m.toSortedMap().forEach { (k, v) -> put(k, v) } }.toString()

    fun decode(s: String?): Map<String, String> = runCatching {
        val o = JSONObject(s ?: return emptyMap())
        o.keys().asSequence().associateWith { o.getString(it) }.filter { (k, v) -> isOutpoint(k) && v.isNotBlank() }
    }.getOrDefault(emptyMap())

    /** BIP-329: one `{"type":"output","ref":"txid:vout","label":"…"}` per line. [origin] (a descriptor) when known. */
    fun toBip329(m: Map<String, String>, origin: String? = null): String =
        m.toSortedMap().entries.joinToString("\n", postfix = if (m.isEmpty()) "" else "\n") { (ref, label) ->
            // In the BIP's order (type, ref, label, origin): org.json would shuffle the keys.
            "{\"type\":\"output\",\"ref\":" + JSONObject.quote(ref) + ",\"label\":" + JSONObject.quote(label) +
                (origin?.let { ",\"origin\":" + JSONObject.quote(it) } ?: "") + "}"
        }

    /**
     * The output labels of a BIP-329 file (other records, addresses and transactions, are left:
     * a coin here is an output). Lines that aren't JSON are skipped, as the BIP asks.
     */
    fun fromBip329(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in text.lineSequence()) {
            val o = runCatching { JSONObject(line.trim()) }.getOrNull() ?: continue
            if (o.optString("type") != "output") continue
            val ref = o.optString("ref").lowercase()
            val label = clean(o.optString("label"))
            if (isOutpoint(ref) && label.isNotEmpty()) out[ref] = label
        }
        return out
    }

    fun exportBip329(ctx: Context): String = toBip329(load(ctx))

    /** Adds (or replaces) the labels of a BIP-329 file; returns how many it had. */
    fun importBip329(ctx: Context, text: String): Int = synchronized(this) {
        val got = fromBip329(text)
        if (got.isNotEmpty()) save(ctx, load(ctx) + got)
        got.size
    }
}
