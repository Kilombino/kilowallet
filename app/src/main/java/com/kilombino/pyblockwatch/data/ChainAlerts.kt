package com.kilombino.pyblockwatch.data

import android.content.Context
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.chain.ElectrumClient
import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.BlockHeader
import com.kilombino.pyblockwatch.crypto.TxParse
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.util.Locale

/**
 * The alerts of Settings → Notifications: price above or below a line, a block height reached,
 * a transaction confirmed, any address paying or being paid, a difficulty change and, if
 * wanted, every block. All of it from the same Electrum server the wallet reads BTC from (plus
 * the price feed for prices); nothing is registered anywhere, no push server knows the phone.
 *
 * [check] compares what the server says now with what was seen last time, so it can run as
 * often as wanted: on every notification of the live connection ([ChainLive]), and from the
 * background watcher's loop when that connection is down. A second look at the same state says
 * nothing.
 */
object ChainAlerts {

    // ---------------------------------------------------------------- what the user asked for

    /** [unit]: "USD", a [Fiat] code, or [POOLSATS]. [above]: fires when the price rises past [value]. */
    data class PriceAlert(val id: String, val unit: String, val above: Boolean, val value: Double)

    /** [confs]: confirmations to wait for (1 = mined). */
    data class TxWatch(val txid: String, val confs: Int, val label: String = "")

    data class AddressWatch(val address: String, val label: String = "")

    data class Config(
        val prices: List<PriceAlert> = emptyList(),
        val heights: List<Long> = emptyList(),
        val txs: List<TxWatch> = emptyList(),
        val addresses: List<AddressWatch> = emptyList(),
        val difficulty: Boolean = false,
        /** [BLOCKS_OFF], [BLOCKS_QUIET] (a notification, no sound) or [BLOCKS_SOUND]. */
        val everyBlock: Int = BLOCKS_OFF,
    ) {
        /** Anything that needs the chain (all but prices). */
        val watchesChain: Boolean get() = heights.isNotEmpty() || txs.isNotEmpty() || addresses.isNotEmpty() || difficulty || everyBlock != BLOCKS_OFF
        val any: Boolean get() = watchesChain || prices.isNotEmpty()
    }

    const val POOLSATS = "POOLSATS"
    const val BLOCKS_OFF = 0
    const val BLOCKS_QUIET = 1
    const val BLOCKS_SOUND = 2

    private const val PREFS = "pyblockwatch"
    private const val KEY_CONFIG = "chain_alerts_v1"
    private const val KEY_STATE = "chain_alerts_state_v1"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun config(ctx: Context): Config = runCatching { fromJson(JSONObject(prefs(ctx).getString(KEY_CONFIG, null) ?: "{}")) }
        .getOrDefault(Config())

    @Synchronized
    fun save(ctx: Context, c: Config) {
        prefs(ctx).edit().putString(KEY_CONFIG, toJson(c).toString()).apply()
        // What changed starts from now: a new address or transaction is first looked at
        // without notifying what it already had.
        val st = state(ctx)
        st.addrStatus.keys.retainAll(c.addresses.map { it.address }.toSet())
        st.addrTxids.keys.retainAll(c.addresses.map { it.address }.toSet())
        st.addrMore.retainAll(c.addresses.map { it.address }.toSet())
        st.addrUnordered.retainAll(c.addresses.map { it.address }.toSet())
        st.txDone.retainAll(c.txs.map { it.txid }.toSet())
        st.priceFired.retainAll(c.prices.map { it.id }.toSet())
        saveState(ctx, st)
    }

    internal fun toJson(c: Config): JSONObject = JSONObject()
        .put("prices", JSONArray(c.prices.map { JSONObject().put("id", it.id).put("unit", it.unit).put("above", it.above).put("value", it.value) }))
        .put("heights", JSONArray(c.heights))
        .put("txs", JSONArray(c.txs.map { JSONObject().put("txid", it.txid).put("confs", it.confs).put("label", it.label) }))
        .put("addresses", JSONArray(c.addresses.map { JSONObject().put("address", it.address).put("label", it.label) }))
        .put("difficulty", c.difficulty)
        .put("everyBlock", c.everyBlock)

    internal fun fromJson(o: JSONObject): Config {
        fun arr(k: String) = o.optJSONArray(k) ?: JSONArray()
        fun objs(k: String) = arr(k).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
        return Config(
            prices = objs("prices").mapNotNull { p ->
                val v = p.optDouble("value"); if (v.isNaN() || v <= 0) null
                else PriceAlert(p.optString("id").ifEmpty { "p$v" }, p.optString("unit", "USD"), p.optBoolean("above", true), v)
            },
            heights = arr("heights").let { a -> (0 until a.length()).map { a.optLong(it) }.filter { it > 0 } },
            txs = objs("txs").mapNotNull { t ->
                t.optString("txid").lowercase().takeIf { isTxid(it) }?.let { TxWatch(it, t.optInt("confs", 1).coerceIn(1, 100), t.optString("label")) }
            },
            addresses = objs("addresses").mapNotNull { a -> a.optString("address").trim().takeIf { it.isNotEmpty() }?.let { AddressWatch(it, a.optString("label")) } },
            difficulty = o.optBoolean("difficulty", false),
            everyBlock = o.optInt("everyBlock", BLOCKS_OFF).coerceIn(BLOCKS_OFF, BLOCKS_SOUND),
        )
    }

    fun isTxid(s: String): Boolean = s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    /** The scripthash Electrum knows [address] by, or null when it is not a valid address. */
    fun scriptHash(address: String): String? =
        runCatching { Address.electrumScriptHash(Address.decodeToScriptPubKey(address)) }.getOrNull()

    // ---------------------------------------------------------------- what was seen last time

    internal class State(
        var lastHeight: Long = 0,
        var lastBits: Long = 0,
        val addrStatus: MutableMap<String, String?> = HashMap(),
        val addrTxids: MutableMap<String, MutableSet<String>> = HashMap(),
        /** Addresses with more new movements than one look notifies: read again even if their status did not change. */
        val addrMore: MutableSet<String> = HashSet(),
        /**
         * Addresses whose seen ids were saved before 1.8.2, from a HashSet: in no useful order.
         * The first time each one's history is read they are put in history order, or, when the
         * saved window was full (it may have kept any 500), the address starts again silently.
         */
        val addrUnordered: MutableSet<String> = HashSet(),
        val txDone: MutableSet<String> = HashSet(),
        /** Price alerts that fired and wait for the price to come back across before firing again. */
        val priceFired: MutableSet<String> = HashSet(),
    )

    private fun state(ctx: Context): State = stateFrom(prefs(ctx).getString(KEY_STATE, null))

    internal fun stateFrom(json: String?): State = runCatching {
        val o = JSONObject(json ?: "{}")
        val st = State(o.optLong("lastHeight"), o.optLong("lastBits"))
        o.optJSONObject("addrStatus")?.let { m -> m.keys().forEach { k -> st.addrStatus[k] = if (m.isNull(k)) null else m.getString(k) } }
        o.optJSONObject("addrTxids")?.let { m -> m.keys().forEach { k ->
            val a = m.getJSONArray(k); st.addrTxids[k] = (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) } } }
        o.optJSONArray("addrMore")?.let { a -> (0 until a.length()).forEach { st.addrMore += a.getString(it) } }
        if (!o.has("addrOrdered")) st.addrUnordered += st.addrTxids.keys
        else o.optJSONArray("addrUnordered")?.let { a -> (0 until a.length()).forEach { st.addrUnordered += a.getString(it) } }
        o.optJSONArray("txDone")?.let { a -> (0 until a.length()).forEach { st.txDone += a.getString(it) } }
        o.optJSONArray("priceFired")?.let { a -> (0 until a.length()).forEach { st.priceFired += a.getString(it) } }
        st
    }.getOrDefault(State())

    private fun saveState(ctx: Context, st: State) {
        prefs(ctx).edit().putString(KEY_STATE, stateJson(st)).apply()
    }

    internal fun stateJson(st: State): String {
        val o = JSONObject().put("lastHeight", st.lastHeight).put("lastBits", st.lastBits)
            .put("addrStatus", JSONObject().also { m -> st.addrStatus.forEach { (k, v) -> m.put(k, v ?: JSONObject.NULL) } })
            .put("addrTxids", JSONObject().also { m -> st.addrTxids.forEach { (k, v) -> m.put(k, JSONArray(v.toList().takeLast(ADDRESS_WINDOW))) } })
            .put("addrMore", JSONArray(st.addrMore.toList()))
            .put("addrOrdered", true)
            .put("addrUnordered", JSONArray(st.addrUnordered.toList()))
            .put("txDone", JSONArray(st.txDone.toList()))
            .put("priceFired", JSONArray(st.priceFired.toList()))
        return o.toString()
    }

    private const val ADDRESS_WINDOW = 500
    private const val ADDRESS_BATCH = 5

    // ---------------------------------------------------------------- prices

    /** Each fresh answer of the price feed: alerts whose line the price crossed, once per crossing. */
    @Synchronized
    fun onPrice(ctx: Context, m: MarketData) {
        val c = config(ctx)
        if (c.prices.isEmpty()) return
        val st = state(ctx)
        val n = Notifier(ctx)
        var changed = false
        for (a in c.prices) {
            val now = priceIn(m, a.unit) ?: continue
            when (priceStep(a, now, a.id in st.priceFired)) {
                PriceStep.FIRE -> { st.priceFired += a.id; changed = true; n.priceAlert(a, now) }
                PriceStep.REARM -> { st.priceFired -= a.id; changed = true }
                PriceStep.NONE -> Unit
            }
        }
        if (changed) saveState(ctx, st)
    }

    fun priceIn(m: MarketData, unit: String): Double? = when (unit) {
        POOLSATS -> m.xbtPoolsats?.toDouble()
        else -> m.xbtIn(unit)
    }

    enum class PriceStep { NONE, FIRE, REARM }

    /**
     * An alert fires when the price is past its line and it had not fired yet; once fired, it
     * fires again only after the price came back 1% across the line (so a price hovering at the
     * line doesn't ring every refresh).
     */
    fun priceStep(a: PriceAlert, now: Double, fired: Boolean): PriceStep {
        val past = if (a.above) now >= a.value else now <= a.value
        if (!fired) return if (past) PriceStep.FIRE else PriceStep.NONE
        val back = if (a.above) now < a.value * 0.99 else now > a.value * 1.01
        return if (back) PriceStep.REARM else PriceStep.NONE
    }

    // ---------------------------------------------------------------- the chain

    /** Whether a live Electrum connection is worth keeping: chain alerts, or the widget's jars. */
    fun wantsLive(ctx: Context): Boolean =
        config(ctx).watchesChain || com.kilombino.pyblockwatch.widget.XbtWidget.hasWidgets(ctx)

    /**
     * One look with [client] (connected to the BTC server): new blocks, block heights, the
     * difficulty, transactions and addresses. Returns the tip height.
     */
    @Synchronized
    fun check(ctx: Context, client: ElectrumClient): Int {
        val c = config(ctx)
        val st = state(ctx)
        val (tip, tipHex) = client.tip()
        ChainAlertsTip.set(ctx, tip.toLong())
        val n = Notifier(ctx)
        val last = st.lastHeight
        val tipBits = tipHex?.let { runCatching { BlockHeader.parse(it).bits }.getOrNull() } ?: 0L
        if (last == 0L || tip < last - 6) {
            // First look (or the server is on another chain's height): this is where counting starts.
            st.lastHeight = tip.toLong(); if (tipBits != 0L) st.lastBits = tipBits
        } else if (tip > last) {
            newBlocks(ctx, c, st, client, n, last, tip.toLong(), tipHex)
            st.lastHeight = tip.toLong()
            if (tipBits != 0L) st.lastBits = tipBits
        }
        saveState(ctx, st)
        if (c.txs.isNotEmpty()) runCatching { checkTxs(ctx, c, client, n, tip.toLong()) }
        if (c.addresses.isNotEmpty()) runCatching { checkAddresses(ctx, c, client, n) }
        return tip
    }

    private fun newBlocks(ctx: Context, c: Config, st: State, client: ElectrumClient, n: Notifier,
                          last: Long, tip: Long, tipHex: String?) {
        // The widget's jars and the every-block notification's details (pool, how full, grade).
        var m = runCatching { MarketFeed.refreshForBlock(ctx, tip) }.getOrNull()
        // The server learns of a block a few seconds after the Electrum server: when the every-block
        // notification would go without its details, it waits once for them (on the watcher's thread).
        if (c.everyBlock != BLOCKS_OFF && Store(ctx).showPrices && m?.recentBlocks != null && MarketFeed.newestBlock(m) < tip) {
            Thread.sleep(22_000)
            m = runCatching { MarketFeed.refreshForBlock(ctx, tip) }.getOrNull() ?: m
        }
        runCatching { com.kilombino.pyblockwatch.widget.XbtWidget.renderAll(ctx) }

        // Block heights reached.
        val reached = c.heights.filter { it in (last + 1)..tip }
        if (reached.isNotEmpty()) {
            reached.forEach { h -> n.heightReached(h, tip) }
            save(ctx, c.copy(heights = c.heights - reached.toSet()))
        }

        // Difficulty: the bits of the new tip against the last ones seen.
        val newBits = tipHex?.let { runCatching { BlockHeader.parse(it).bits }.getOrNull() }
        if (c.difficulty && newBits != null && st.lastBits != 0L && newBits != st.lastBits) {
            val old = explorerDifficulty(st.lastBits); val now = explorerDifficulty(newBits)
            n.difficultyChanged(old, now, (now / old - 1) * 100, tip)
        }

        // Every block.
        if (c.everyBlock != BLOCKS_OFF) {
            val b = m?.recentBlocks?.firstOrNull { it.height == tip }
            val interval = b?.interval ?: runCatching {
                val prev = BlockHeader.parse(client.blockHeader((tip - 1).toInt()))
                tipHex?.let { headerTime(BlockHeader.parse(it).raw) - headerTime(prev.raw) }
            }.getOrNull()
            n.newBlock(tip, (tip - last).toInt(), blockText(b, interval), sound = c.everyBlock == BLOCKS_SOUND)
        }
    }

    private fun headerTime(raw: ByteArray): Long = (0 until 4).fold(0L) { a, i -> a or ((raw[68 + i].toLong() and 0xff) shl (8 * i)) }

    /** "Lazarus · 44.6% full · FOUL 2.3% · 12 min after the previous one" (what is known of it). */
    fun blockText(b: RecentBlock?, interval: Long?): String {
        val parts = mutableListOf<String>()
        b?.pool?.let { parts += it }
        b?.let { parts += String.format(Locale.US, "%.1f%% full", it.fullPct) }
        b?.grade?.let { g -> parts += com.kilombino.pyblockwatch.widget.WidgetFormat.gradeText(g, b.sewagePct) }
        interval?.let { parts += com.kilombino.pyblockwatch.widget.WidgetFormat.interval(it) + " after the previous one" }
        return parts.joinToString(" · ")
    }

    /**
     * Difficulty on the explorer's scale (the node's difficulty_blake2b / 2^32, ~6 G), from a
     * header's compact target: 2^224 / target.
     */
    fun explorerDifficulty(bits: Long): Double {
        val t = BlockHeader.target(bits)
        if (t.signum() <= 0) return 0.0
        return BigDecimal(BigInteger.ONE.shiftLeft(224)).divide(BigDecimal(t), MathContext.DECIMAL64).toDouble()
    }

    private fun checkTxs(ctx: Context, c: Config, client: ElectrumClient, n: Notifier, tip: Long) {
        val st = state(ctx)
        var changed = false
        for (w in c.txs) {
            if (w.txid in st.txDone) continue
            val height = runCatching { txHeight(ctx, client, w.txid) }.getOrNull() ?: continue
            if (height <= 0) continue
            val confs = tip - height + 1
            if (confs >= w.confs) {
                n.txConfirmed(w, confs.toInt(), height.toLong())
                st.txDone += w.txid; changed = true
            }
        }
        if (changed) {
            saveState(ctx, st)
            // Done: off the list, so the screen shows what is still waited for.
            save(ctx, config(ctx).let { cc -> cc.copy(txs = cc.txs.filter { it.txid !in st.txDone }) })
        }
    }

    /**
     * The block a transaction is in (0 while in the mempool, null if the server doesn't know
     * it). Electrum has no "where is this txid": its first output's script is looked up and the
     * txid found in that script's history. The script is kept, so the transaction is fetched once.
     */
    private fun txHeight(ctx: Context, client: ElectrumClient, txid: String): Int? {
        val p = prefs(ctx)
        val key = "chain_alerts_txsh_$txid"
        val sh = p.getString(key, null) ?: run {
            val tx = TxParse.parse(client.transaction(txid))
            val script = tx.outputs.firstOrNull()?.scriptPubKey ?: return null
            Address.electrumScriptHash(script).also { p.edit().putString(key, it).apply() }
        }
        return client.history(sh).firstOrNull { it.txid.equals(txid, ignoreCase = true) }?.height
    }

    private fun checkAddresses(ctx: Context, c: Config, client: ElectrumClient, n: Notifier) {
        val st = state(ctx)
        val watched = c.addresses.mapNotNull { a -> scriptHash(a.address)?.let { a to it } }
        if (watched.isEmpty()) return
        // One round trip; over a live connection this also subscribes them, so a payment
        // arrives as a notification.
        val statuses = client.statuses(watched.map { it.second })
        var changed = false
        for ((i, pair) in watched.withIndex()) {
            val (a, sh) = pair
            val status = statuses.getOrNull(i)
            val known = st.addrStatus.containsKey(a.address)
            if (known && a.address !in st.addrMore && st.addrStatus[a.address] == status) continue
            val history = runCatching { client.history(sh) }.getOrNull() ?: continue
            for (h in addressBatch(st, a.address, known, history)) {
                val delta = runCatching { amountFor(client, h.txid, Address.decodeToScriptPubKey(a.address)) }.getOrNull()
                n.addressMoved(a, h.txid, delta, h.height > 0)
            }
            st.addrStatus[a.address] = status
            changed = true
        }
        if (changed) saveState(ctx, st)
    }

    /**
     * The movements of [address] to notify now, from its [history], marking them seen in [st]:
     * none the first time (what it already had), then at most [ADDRESS_BATCH] a look, in history
     * order; more than that sets [State.addrMore] so the next look reads it again even if its
     * status did not change. Repeated rows count once. Seen ids are kept in history order; in a
     * full window, what comes before the first id still kept aged out and is not replayed.
     * (1.8.2: before, only five were notified and every other new one was marked seen and lost.)
     */
    internal fun addressBatch(st: State, address: String, known: Boolean, history: List<ElectrumClient.HistoryItem>): List<ElectrumClient.HistoryItem> {
        val seen = st.addrTxids.getOrPut(address) { LinkedHashSet() }
        val rows = history.distinctBy { it.txid }
        // Saved before 1.8.2 (unordered): a full window may have kept any 500 ids, so what is
        // missing from it can't be told new: start again silently. A partial one held every id
        // seen, so it is only put in history order.
        var restart = false
        if (address in st.addrUnordered) {
            if (seen.size >= ADDRESS_WINDOW) restart = true
            else {
                val ordered = rows.map { it.txid }.filter { it in seen }
                val gone = seen.filter { it !in ordered }
                seen.clear(); seen += gone; seen += ordered
            }
            st.addrUnordered -= address
        }
        if (!known || restart) {
            seen.clear()
            rows.takeLast(ADDRESS_WINDOW).forEach { seen += it.txid }
            st.addrMore -= address
            return emptyList()
        }
        val start = if (seen.size < ADDRESS_WINDOW) 0 else rows.indexOfFirst { it.txid in seen }.coerceAtLeast(0)
        val next = rows.asSequence().drop(start).filter { it.txid !in seen }.take(ADDRESS_BATCH + 1).toList()
        val now = next.take(ADDRESS_BATCH)
        now.forEach { seen += it.txid }
        if (next.size > ADDRESS_BATCH) st.addrMore += address else st.addrMore -= address
        return now
    }

    /** What [txid] did to [script]: received minus spent, in sats, or null when that can't be told. */
    private fun amountFor(client: ElectrumClient, txid: String, script: ByteArray): Long? =
        addressDelta(TxParse.parse(client.transaction(txid)), script) { TxParse.parse(client.transaction(it)) }

    /**
     * Received minus spent by [script] in [tx]; each input's previous output looked up by
     * [previous], at most 25. Null (a neutral "address activity") when there are more inputs or one
     * can't be read: a partial sum could show a spend as a receipt. A coinbase looks nothing up.
     */
    internal fun addressDelta(tx: TxParse.Tx, script: ByteArray, previous: (String) -> TxParse.Tx): Long? {
        if (tx.inputs.size > 25) return null
        val received = tx.outputs.filter { it.scriptPubKey.contentEquals(script) }.sumOf { it.value }
        var spent = 0L
        for (inp in tx.inputs) {
            if (tx.inputs.size == 1 && inp.txid == "0".repeat(64)) continue
            val prev = runCatching { previous(inp.txid) }.getOrNull() ?: return null
            val o = prev.outputs.getOrNull(inp.vout) ?: return null
            if (o.scriptPubKey.contentEquals(script)) spent += o.value
        }
        return received - spent
    }

    /** The BTC server the wallet reads from, as the background watcher reaches it. */
    fun endpoint(ctx: Context) = Store(ctx).endpoint(Chain.BLAKE2B)

    /** A sample of what these alerts look like, from the settings screen. */
    fun test(ctx: Context) {
        val c = config(ctx)
        Notifier(ctx).newBlock(987_404, 1, "Lazarus · 44.6% full · FOUL 2.3% · 12 min after the previous one",
            sound = c.everyBlock == BLOCKS_SOUND, test = true)
    }
}
