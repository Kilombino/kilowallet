package com.kilombino.pyblockwatch.ui

import android.content.Context
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.data.MovementRegistry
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
        /** 1.8.10: script hashes of the Lightning node's FUND addresses this app showed. */
        val lightningScripts: Set<String> = emptySet(),
        /** 1.8.10: per CoinJoin or pool this phone made, the script hashes it paid (its destination). */
        val dests: Map<String, Set<String>> = emptyMap(),
    )

    /**
     * The chips of [t], seen from the wallet [self] (HOT, WATCH or JAM). Order: where it went or came
     * from, then the way (CJ, JB). Empty when the amount is unknown.
     */
    fun classify(t: TxConf, self: String, src: Sources): List<String> {
        val a = t.amount ?: return emptyList()
        val out = LinkedHashSet<String>()
        // 1.8.12b (Kilombino TG 20349): never a JAM chip. The JoinMarket wallet watched here is the
        // one JoinBlaket runs on, and its addresses showed up where they mean nothing to the HOT
        // wallet (its maker outputs in the HOT wallet's own JoinBlaket payments, a round's outputs):
        // it counts as outside the phone's wallets (EXTERNAL), like any other wallet.
        val others = src.ownScripts.filterKeys { it != self && it != JAM }
        val ownTxs = src.ownTxs.filterKeys { it != self && it != JAM }
        val mine = src.ownScripts[self].orEmpty()
        val viaCj = t.txid in src.pools
        val viaJb = t.txid in src.joinblaket
        val mixed = viaCj || viaJb
        /** Which wallet of the phone (or Lightning) a script hash is, if any. */
        fun ownerOf(sh: String): String? = when {
            sh in mine -> SELF
            sh in src.lightningScripts -> LIGHTNING
            else -> others.entries.firstOrNull { sh in it.value }?.key
        }
        if (a < 0) {
            // A send: where its outputs that are not ours went.
            if (t.txid in src.lightning) out += LIGHTNING
            if (t.txid in src.ark) out += ARK
            val dest = src.dests[t.txid]
            if (mixed && !dest.isNullOrEmpty()) {
                // 1.8.10: a CoinJoin or a pool knows where it paid: that is its destination, the
                // other outputs are the other people's.
                for (sh in dest) out += ownerOf(sh) ?: EXTERNAL
                // A destination of the phone beats "outside" when the node or Ark also saw it.
                if (out.size > 1) out.remove(EXTERNAL)
            } else {
                val foreign = t.foreignOuts
                var external = false
                if (foreign != null) {
                    // Every output ours: moved within this wallet (a consolidation, a self-transfer).
                    if (foreign.isEmpty()) out += SELF
                    for (sh in foreign) {
                        val owner = ownerOf(sh)?.takeIf { it != SELF }
                        if (owner != null) out += owner else external = true
                    }
                } else {
                    // Outputs not known: the same transaction seen as money in by another wallet of the phone.
                    ownTxs.forEach { (w, m) -> if ((m[t.txid] ?: 0) > 0) out += w }
                    external = out.isEmpty()
                }
                // A pool's or a CoinJoin's other outputs are the other people's, not a recipient:
                // CJ / JB says it; a Lightning or Ark transaction pays the node or the Ark wallet.
                if (external && !mixed && LIGHTNING !in out && ARK !in out) out += EXTERNAL
                // 1.8.12 (Kilombino TG 20335): a CoinJoin or pool whose destination was never kept
                // (made before 1.8.10) still says where it went: nothing left the wallet but the fee,
                // so back to itself (SELF); otherwise out of the phone (EXTERNAL).
                if (mixed && out.isEmpty()) out += if (t.sent == 0L) SELF else EXTERNAL
            }
        } else {
            // Money in: who it came from.
            when {
                t.coinbase -> out += MINING
                // 1.8.12: the way chip of a pool reads POOL: the wallet of the phone that paid into
                // the round if there is one, nothing more otherwise (no "POOL POOL").
                viaCj -> ownTxs.forEach { (w, m) -> if ((m[t.txid] ?: 0) < 0) out += w }
                t.txid in src.lightning -> out += LIGHTNING
                t.txid in src.ark -> out += ARK
                else -> {
                    ownTxs.forEach { (w, m) -> if ((m[t.txid] ?: 0) < 0) out += w }
                    // A CoinJoin into this wallet from outside the phone: someone else paid through it.
                    if (out.isEmpty()) out += EXTERNAL
                }
            }
        }
        // 1.8.12b: the way first (POOL / JOINBLAKET), then where it went or came from.
        val way = listOfNotNull(CJ.takeIf { viaCj }, JB.takeIf { viaJb })
        return way + out.filter { it != JAM }
    }

    /**
     * 1.8.10: the chips of an on-chain movement of the Lightning node's wallet (the FUND list), seen
     * from the node: a channel opened, closed or swept moves within it (SELF); money in or out says
     * which wallet of the phone it came from or went to, else EXTERNAL; and the way (CJ, JB).
     */
    fun lightningChain(txid: String, sats: Long, label: String, src: Sources): List<String> {
        val out = LinkedHashSet<String>()
        val l = label.lowercase()
        val viaCj = txid in src.pools
        val viaJb = txid in src.joinblaket
        when {
            l == "external-close" -> out += EXTERNAL
            "openchannel" in l || "closechannel" in l || "close" in l || "sweep" in l -> out += SELF
            else -> {
                // The same transaction the other way round in another wallet of the phone.
                src.ownTxs.filterKeys { it != JAM }.forEach { (w, m) -> val o = m[txid] ?: 0; if ((sats > 0 && o < 0) || (sats < 0 && o > 0)) out += w }
                if (out.isEmpty()) when {
                    txid in src.ark -> out += ARK
                    sats > 0 && viaCj -> {} // the way chip (POOL) says it
                    else -> out += EXTERNAL
                }
            }
        }
        val way = listOfNotNull(CJ.takeIf { viaCj }, JB.takeIf { viaJb })
        return way + out.filter { it != JAM }
    }

    /**
     * 1.8.10: the chips of a Lightning payment (the PAY and INVOICE lists): one paid to a Kiloswap swap
     * says the wallet its coins went to ([swapTo]: payment hash -> script hash of the swap's address),
     * anything else is someone outside the phone (EXTERNAL). Always LIGHTNING as the way.
     */
    fun lightningPayment(hash: String?, src: Sources, swapTo: Map<String, String> = emptyMap()): List<String> {
        val sh = hash?.let { swapTo[it] }
        val dest = sh?.let { s -> src.ownScripts.filterKeys { it != JAM }.entries.firstOrNull { s in it.value }?.key } ?: EXTERNAL
        return listOf(LIGHTNING, dest)
    }

    /**
     * The chip's words (English; the screen translates MINING, SELF, EXTERNAL and POOL). 1.8.12
     * (Kilombino TG 20335): the way reads POOL for a Kilojoin pool and JOINBLAKET in full.
     */
    fun label(tag: String): String = when (tag) { CJ -> "POOL"; JB -> "JOINBLAKET"; else -> tag }

    /** 1.8.12: each chip in the colour of what it names (ARGB), the same everywhere in the app. */
    fun colorOf(tag: String): Long = when (tag) {
        HOT -> 0xFFF7931A        // the hot wallet's orange
        WATCH -> 0xFFB39DDB      // watch-only
        JAM -> 0xFF2EC4B6        // JoinMarket's teal (JamTeal)
        LIGHTNING -> 0xFFF5B83D  // LnGold
        ARK -> 0xFFE5484D        // ArkRed
        CJ, POOL -> 0xFF278BF5   // Kilojoin's blue (CoinjoinBlue)
        JB -> 0xFF34D399         // JoinBlaket's green (its sheet)
        MINING -> 0xFFFFC53D     // Warn
        SELF -> 0xFFE4EAF4       // the text colour
        else -> 0xFFA7B4C8       // EXTERNAL: the soft text colour
    }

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

        /**
         * 1.8.13: the background watcher's look at [wallet]: its addresses (with the gap) and its
         * transactions, merged with what the app saved (the app's view may hold older movements).
         */
        fun saveScripts(ctx: Context, wallet: String, chain: Chain, scripts: List<String>, txs: List<Pair<String, Long>>) {
            val old = load(ctx, wallet, chain)
            save(ctx, wallet, chain, ((old?.first ?: emptySet()) + scripts).toList(),
                ((old?.second ?: emptyMap()) + txs.toMap()).toList())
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

    /** Everything [classify] needs, from this phone only (files and memory; nothing asked to a server). */
    fun gather(ctx: Context, chain: Chain): Sources {
        val ownScripts = HashMap<String, Set<String>>(); val ownTxs = HashMap<String, Map<String, Long>>()
        for (w in listOf(HOT, WATCH, JAM)) OwnIndex.load(ctx, w, chain)?.let { (s, t) -> ownScripts[w] = s; ownTxs[w] = t }
        // 1.8.13: and every address HOT and WATCH could be paid to now (used + the gap, from their keys):
        // a send to the other wallet's fresh address is that wallet's, not EXTERNAL (TG 20427).
        for ((w, store) in listOf(HOT to com.kilombino.pyblockwatch.data.Store.HOT, WATCH to com.kilombino.pyblockwatch.data.Store.WATCH)) {
            val known = com.kilombino.pyblockwatch.data.WatchService.knownScripts(ctx, store, chain)
            if (known.isNotEmpty()) ownScripts[w] = (ownScripts[w] ?: emptySet()) + known
        }
        val rounds = runCatching { com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.states.value.mapNotNull { it.txid } }.getOrDefault(emptyList()) +
            // 1.8.12: and every round of this phone kept since (not only those still in memory)
            runCatching { com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.ownTxids(ctx).toList() }.getOrDefault(emptyList())
        MovementRegistry.mark(POOL, rounds)
        val swaps = runCatching {
            com.kilombino.pyblockwatch.ln.KiloswapRunner.swaps.value.flatMap { listOfNotNull(it.claimTxid, it.lockupTxid) }
        }.getOrDefault(emptyList())
        // 1.8.10: where each round paid (its mixed outputs: this phone's wallets or a payment's recipients).
        runCatching {
            com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.states.value.forEach { st ->
                val id = st.txid ?: return@forEach
                MovementRegistry.markDest(id, st.mixScripts.map { com.kilombino.pyblockwatch.crypto.Address.electrumScriptHash(it) })
            }
        }
        val lnScripts = com.kilombino.pyblockwatch.ln.Lightning.fundAddresses(ctx)
            .mapNotNull { a -> runCatching { com.kilombino.pyblockwatch.crypto.Address.let { it.electrumScriptHash(it.decodeToScriptPubKey(a)) } }.getOrNull() }
            .toSet()
        return Sources(ownScripts, ownTxs,
            lightning = MovementRegistry.of(LIGHTNING) + swaps,
            ark = MovementRegistry.of(ARK),
            pools = MovementRegistry.of(POOL) + rounds,
            joinblaket = MovementRegistry.of(JB),
            lightningScripts = lnScripts,
            dests = MovementRegistry.dests())
    }
}
