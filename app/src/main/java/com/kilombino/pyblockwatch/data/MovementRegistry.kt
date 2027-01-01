package com.kilombino.pyblockwatch.data

import android.content.Context

/**
 * 1.8.9: transactions the Lightning, Ark, Kilojoin and JoinBlaket parts of the app made or saw, by
 * tag (ui/MovementTags), kept on this phone only. Outside ui/ so the parts the server also builds
 * (JoinBlaket, Ark) can mark them.
 */
object MovementRegistry {
    private const val PREFS = "movement_tags"
    private const val MAX = 2000
    private const val DEST = "dest"
    @Volatile var app: Context? = null

    fun init(ctx: Context) { app = ctx.applicationContext }

    fun mark(tag: String, txids: Collection<String>) {
        val c = app ?: return
        val ids = txids.filter { it.length == 64 }
        if (ids.isEmpty()) return
        runCatching {
            val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val cur = LinkedHashSet(p.getString(tag, "")!!.split(',').filter { it.isNotEmpty() })
            if (cur.containsAll(ids)) return
            cur.addAll(ids)
            p.edit().putString(tag, cur.toList().takeLast(MAX).joinToString(",")).apply()
        }
    }

    /**
     * 1.8.10: where a CoinJoin or a pool sent this phone's money (the script hashes of the outputs
     * it paid: a JoinBlaket recipient, a round's mixed outputs), so its movement can say the
     * destination as well as the way. Only on this phone.
     */
    fun markDest(txid: String, scriptHashes: Collection<String>) {
        val c = app ?: return
        if (txid.length != 64 || scriptHashes.isEmpty()) return
        runCatching {
            val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val o = org.json.JSONObject(p.getString(DEST, "{}") ?: "{}")
            val cur = o.optJSONArray(txid)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
            if (cur.containsAll(scriptHashes)) return
            o.put(txid, org.json.JSONArray((cur + scriptHashes).toList()))
            // The oldest go first once there are too many.
            while (o.length() > MAX) o.remove(o.keys().next())
            p.edit().putString(DEST, o.toString()).apply()
        }
    }

    /** What [markDest] kept: txid -> the script hashes it paid. */
    fun dests(): Map<String, Set<String>> {
        val c = app ?: return emptyMap()
        return runCatching {
            val o = org.json.JSONObject(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DEST, "{}") ?: "{}")
            o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }
        }.getOrDefault(emptyMap())
    }

    fun of(tag: String): Set<String> {
        val c = app ?: return emptySet()
        return runCatching { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(tag, "")!!.split(',').filter { it.isNotEmpty() }.toSet() }
            .getOrDefault(emptySet())
    }
}
