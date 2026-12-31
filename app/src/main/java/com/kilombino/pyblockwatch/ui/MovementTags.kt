package com.kilombino.pyblockwatch.ui

import android.content.Context
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.data.TxConf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 1.8.9: where a movement went or came from, as small chips on its card: JAM, WATCH, HOT, SELF,
 * EXTERNAL, LIGHTNING, ARK, POOL, MINING, and the way it went (CJ: a Kilojoin pool, JB:
 * JoinBlaket).
 *
 * Only what this phone already knows is used: the addresses and movements of each of its
 * wallets (saved after each look), the transactions of its Lightning node, Ark and Kiloswap, the
 * Kilojoin rounds and the JoinBlaket CoinJoins it made, and the transactions a look already
 * fetched (a coinbase input, the outputs that are not this wallet's). Nothing is asked to any
 * server or explorer to find out.
 */
object MovementTags {
    const val HOT = "HOT"; const val WATCH = "WATCH"; const val JAM = "JAM"
    const val SELF = "SELF"; const val EXTERNAL = "EXTERNAL"; const val LIGHTNING = "LIGHTNING"; const val ARK = "ARK"
    const val POOL = "POOL"; const val MINING = "MINING"; const val CJ = "CJ"; const val JB = "JB"

    /** What the phone knows, gathered once per list (see [gather]); all of it local. */
    data class Sources(
        /** Per other wallet of the phone (HOT, WATCH, JAM): the script hashes of its addresses. */
        val ownScripts: Map<String, Set<String>> = emptyMap(),
        /** Per other wallet: its movements, txid -> its amount there (+ in, − out). */
        val ownTxs: Map<String, Map<String, Long>> = emptyMap(),
        /** Transactions of the Lightning node's on-chain wallet and of Kiloswap swaps. */
        val lightning: Set<String> = emptySet(),
        /** Transactions of the Ark wallet's on-chain side (boarding, exits). */
        val ark: Set<String> = emptySet(),
        /** Kilojoin rounds (group transactions) this phone took part in. */
        val pools: Set<String> = emptySet(),
        /** JoinBlaket CoinJoins this phone made. */
        val joinblaket: Set<String> = emptySet(),
    )

    /**
     * The chips of [t], seen from the wallet [self] (HOT, WATCH or JAM). Order: where it went or came
     * from, then the way (CJ, JB). Empty when the amount is unknown.
     */
    fun classify(t: TxConf, self: String, src: Sources): List<String> {
        val a = t.amount ?: return emptyList()
        val out = LinkedHashSet<String>()
        val others = src.ownScripts.filterKeys { it != self }
        val viaCj = t.txid in src.pools
        val viaJb = t.txid in src.joinblaket
        if (a < 0) {
            // A send: where its outputs that are not ours went.
            if (t.txid in src.lightning) out += LIGHTNING
            if (t.txid in src.ark) out += ARK
            val foreign = t.foreignOuts
            var external = false
            if (foreign != null) {
                // Every output ours: moved within this wallet (a consolidation, a self-transfer).
                if (foreign.isEmpty()) out += SELF
                for (sh in foreign) {
                    val owner = others.entries.firstOrNull { sh in it.value }?.key
                    if (owner != null) out += owner else external = true
                }
            } else {
                // Outputs not known: the same transaction seen as money in by another wallet of the phone.
                src.ownTxs.filterKeys { it != self }.forEach { (w, m) -> if ((m[t.txid] ?: 0) > 0) out += w }
                external = out.isEmpty()
            }
            // A pool's or a CoinJoin's other outputs are the other people's, not a recipient:
            // CJ / JB says it; a Lightning or Ark transaction pays the node or the Ark wallet.
            if (external && !viaCj && !viaJb && LIGHTNING !in out && ARK !in out) out += EXTERNAL
        } else {
            // Money in: who it came from.
            when {
                t.coinbase -> out += MINING
                viaCj -> out += POOL
                t.txid in src.lightning -> out += LIGHTNING
                t.txid in src.ark -> out += ARK
                else -> {
                    src.ownTxs.filterKeys { it != self }.forEach { (w, m) -> if ((m[t.txid] ?: 0) < 0) out += w }
                    if (out.isEmpty() && !viaJb) out += EXTERNAL
                }
            }
        }
        if (viaCj) out += CJ
        if (viaJb) out += JB
        return out.toList()
    }

    /** The chip's words (English; the screen translates MINING, SELF, EXTERNAL and POOL). */
    fun label(tag: String): String = tag

    /** What each wallet of the phone owns, saved after each of its looks (no amounts of coins, only ids). */
    object OwnIndex {
        private fun file(ctx: Context, wallet: String, chain: Chain) =
            File(File(ctx.noBackupFilesDir, "snapshots"), "own-$wallet-${chain.name}.json")

        fun save(ctx: Context, wallet: String, chain: Chain, scripts: List<String>, txs: List<Pair<String, Long>>) {
            runCatching {
                val f = file(ctx, wallet, chain); f.parentFile?.mkdirs()
                val t = JSONObject(); txs.forEach { (id, a) -> t.put(id, a) }
                val tmp = File(f.path + ".tmp")
                tmp.writeText(JSONObject().put("s", JSONArray(scripts)).put("t", t).toString())
                tmp.renameTo(f)
            }
        }

        fun load(ctx: Context, wallet: String, chain: Chain): Pair<Set<String>, Map<String, Long>>? = runCatching {
            val o = JSONObject(file(ctx, wallet, chain).takeIf { it.exists() }?.readText() ?: return null)
            val s = o.getJSONArray("s").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
            val t = o.getJSONObject("t").let { m -> m.keys().asSequence().associateWith { m.getLong(it) } }
            s to t
        }.getOrNull()

        fun forget(ctx: Context) {
            runCatching { File(ctx.noBackupFilesDir, "snapshots").listFiles()?.filter { it.name.startsWith("own-") }?.forEach { it.delete() } }
        }
    }

    /** Transactions the Lightning, Ark and JoinBlaket parts of the app made or saw, by tag (this phone only). */
    object Registry {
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

    /** Everything [classify] needs, from this phone only (files and memory; nothing asked to a server). */
    fun gather(ctx: Context, chain: Chain): Sources {
        val ownScripts = HashMap<String, Set<String>>(); val ownTxs = HashMap<String, Map<String, Long>>()
        for (w in listOf(HOT, WATCH, JAM)) OwnIndex.load(ctx, w, chain)?.let { (s, t) -> ownScripts[w] = s; ownTxs[w] = t }
        val rounds = runCatching { com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.states.value.mapNotNull { it.txid } }.getOrDefault(emptyList())
        Registry.mark(POOL, rounds)
        val swaps = runCatching {
            com.kilombino.pyblockwatch.ln.KiloswapRunner.swaps.value.flatMap { listOfNotNull(it.claimTxid, it.lockupTxid) }
        }.getOrDefault(emptyList())
        return Sources(ownScripts, ownTxs,
            lightning = Registry.of(LIGHTNING) + swaps,
            ark = Registry.of(ARK),
            pools = Registry.of(POOL) + rounds,
            joinblaket = Registry.of(JB))
    }
}
