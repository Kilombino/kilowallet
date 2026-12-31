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

    fun of(tag: String): Set<String> {
        val c = app ?: return emptySet()
        return runCatching { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(tag, "")!!.split(',').filter { it.isNotEmpty() }.toSet() }
            .getOrDefault(emptySet())
    }
}
