package com.kilombino.pyblockwatch.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import com.kilombino.pyblockwatch.chain.Chain

/**
 * Posts balance notifications, and nothing else. Pulled out of the background service so
 * the SAME wording fires whether the change was caught by the 5-minute background watcher
 * or by the 30-second refresh while the app is open — one voice, one set of channels.
 */
class Notifier(private val context: Context, private val titlePrefix: String = "") {

    /** 1.8.12b: the wallet these notifications are for (HOT, WATCH or JAM), for the movement chips. */
    internal val wallet: String? get() = when (titlePrefix) {
        WatchService.HOT_PREFIX -> com.kilombino.pyblockwatch.ui.MovementTags.HOT
        WatchService.WATCH_PREFIX -> com.kilombino.pyblockwatch.ui.MovementTags.WATCH
        WatchService.JAM_PREFIX -> com.kilombino.pyblockwatch.ui.MovementTags.JAM
        else -> null
    }
    internal val appContext: Context get() = context.applicationContext

    private fun manager() =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val m = manager()
        m.createNotificationChannel(
            NotificationChannel(CHANNEL_ONGOING, "Watching", NotificationManager.IMPORTANCE_MIN)
        )
        m.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Balance changes", NotificationManager.IMPORTANCE_HIGH)
        )
        // Payments that play the app's own chime ([com.kilombino.pyblockwatch.ui.PaymentSound]):
        // the channel itself is silent so the phone's default sound doesn't ring on top of it.
        m.createNotificationChannel(
            NotificationChannel(CHANNEL_PAYMENTS, "Payments", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) }
        )
        // Settings → Notifications. Every block has two channels of its own, quiet and with sound:
        // Android keeps a channel's importance as first created, so the choice can't be one channel.
        m.createNotificationChannel(
            NotificationChannel(CHANNEL_CHAIN, "Price and chain alerts", NotificationManager.IMPORTANCE_HIGH)
        )
        m.createNotificationChannel(
            NotificationChannel(CHANNEL_BLOCKS_QUIET, "Every block (quiet)", NotificationManager.IMPORTANCE_LOW)
        )
        m.createNotificationChannel(
            NotificationChannel(CHANNEL_BLOCKS_SOUND, "Every block (with sound)", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    // ---------------------------------------------------------------- Settings → Notifications

    /** A tap asks first, then opens [url] (the explorer), as the widget's taps do. */
    private fun asksToOpen(code: Int, what: String, url: String): PendingIntent = PendingIntent.getActivity(context, code,
        android.content.Intent(context, com.kilombino.pyblockwatch.widget.WidgetOpenActivity::class.java)
            .putExtra(com.kilombino.pyblockwatch.widget.WidgetOpenActivity.EXTRA_TARGET, com.kilombino.pyblockwatch.widget.WidgetOpenActivity.TARGET_URL)
            .putExtra(com.kilombino.pyblockwatch.widget.WidgetOpenActivity.EXTRA_WHAT, what)
            .putExtra(com.kilombino.pyblockwatch.widget.WidgetOpenActivity.EXTRA_URL, url)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun postAlert(id: Int, title: String, text: String, channel: String, tap: PendingIntent) {
        ensureChannels()
        val shownTitle = inUnit(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(title), "BTC")
        val shownText = inUnit(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(text), "BTC")
        val n = Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(shownTitle)
            .setContentText(shownText)
            .setStyle(Notification.BigTextStyle().bigText(shownText))
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()
        manager().notify(id, n)
    }

    private fun explorer() = Store(context).explorer(Chain.BLAKE2B)

    private fun priceText(unit: String, v: Double): String = when (unit) {
        ChainAlerts.POOLSATS -> String.format(java.util.Locale.US, "%,d Poolsats", Math.round(v))
        else -> Fiat.format(v, unit)
    }

    fun priceAlert(a: ChainAlerts.PriceAlert, now: Double) =
        postAlert(("price:" + a.id).hashCode(),
            (if (a.above) "BTC above " else "BTC below ") + priceText(a.unit, a.value),
            "Now " + priceText(a.unit, now) + " · " + MarketFeed.SOURCE, CHANNEL_CHAIN, OpenTab.pending(context, OpenTab.BTC))

    fun heightReached(height: Long, tip: Long) =
        postAlert(("height:$height").hashCode(), String.format(java.util.Locale.US, "Block %,d reached", height),
            if (tip > height) String.format(java.util.Locale.US, "The chain is at block %,d.", tip) else "It was just mined.",
            CHANNEL_CHAIN, asksToOpen(("height:$height").hashCode(), "The block, on the explorer", "${explorer()}/block/$height"))

    fun difficultyChanged(old: Double, now: Double, pct: Double, height: Long) =
        postAlert(("difficulty:$height").hashCode(), "Difficulty " + com.kilombino.pyblockwatch.widget.WidgetFormat.pct(pct),
            com.kilombino.pyblockwatch.widget.WidgetFormat.difficulty(old) + " → " + com.kilombino.pyblockwatch.widget.WidgetFormat.difficulty(now) +
                String.format(java.util.Locale.US, " at block %,d", height),
            CHANNEL_CHAIN, asksToOpen(("difficulty:$height").hashCode(), "Hashrate and difficulty, on the explorer",
                "${explorer()}/graphs/mining/hashrate-difficulty"))

    /** [count] blocks since the last one notified (more than one after the phone slept). */
    fun newBlock(height: Long, count: Int, details: String, sound: Boolean, test: Boolean = false) {
        val title = (if (test) "Test · " else "") + (if (count > 1) String.format(java.util.Locale.US, "%d new blocks, up to %,d", count, height)
            else String.format(java.util.Locale.US, "New block %,d", height))
        // One notification for blocks, replaced by the next: a day of blocks doesn't pile up 144 of them.
        postAlert(NEW_BLOCK_ID, title, details.ifEmpty { "Bitcoin" }, if (sound) CHANNEL_BLOCKS_SOUND else CHANNEL_BLOCKS_QUIET,
            asksToOpen(NEW_BLOCK_ID, "The block, on the explorer", "${explorer()}/block/$height"))
    }

    fun txConfirmed(w: ChainAlerts.TxWatch, confs: Int, height: Long) =
        postAlert(("txconf:" + w.txid).hashCode(),
            if (confs == 1) "Transaction confirmed" else "Transaction confirmed $confs times",
            (if (w.label.isNotBlank()) w.label + " · " else "") + w.txid.take(8) + "…" + w.txid.takeLast(8) +
                String.format(java.util.Locale.US, " · block %,d", height),
            CHANNEL_CHAIN, asksToOpen(("txconf:" + w.txid).hashCode(), "The transaction, on the explorer", "${explorer()}/tx/${w.txid}"))

    /** [delta]: what the transaction did to the address (null when it could not be worked out). */
    fun addressMoved(a: ChainAlerts.AddressWatch, txid: String, delta: Long?, confirmed: Boolean) {
        val who = a.label.ifBlank { a.address.take(10) + "…" + a.address.takeLast(6) }
        val title = when {
            delta == null -> "Address activity · $who"
            delta >= 0 -> "Address received · $who"
            else -> "Address sent · $who"
        }
        val amount = when {
            delta == null -> "New transaction"
            delta >= 0 -> "+${sats(delta)} sats"
            else -> "−${sats(-delta)} sats"
        }
        postAlert(("addr:" + a.address + txid).hashCode(), title, amount + " · " + (if (confirmed) "confirmed" else "0 conf"),
            CHANNEL_CHAIN, asksToOpen(("addr:" + a.address + txid).hashCode(), "The transaction, on the explorer", "${explorer()}/tx/$txid"))
    }

    /** Tapped, a payment's notification opens the wallet it is about (the other one after the fingerprint). */
    private fun tabFor(chain: Chain) = when {
        chain != Chain.BLAKE2B -> OpenTab.SPAMCOIN
        titlePrefix == WatchService.WATCH_PREFIX -> OpenTab.BTC_WATCH
        titlePrefix == WatchService.HOT_PREFIX -> OpenTab.BTC_HOT
        else -> OpenTab.BTC
    }

    /**
     * Post one alert. [id] is stable per (chain, event, txid) so re-evaluating the same
     * state updates the existing notification instead of stacking duplicates; a payment's
     * first confirmation takes the place of its mempool alert.
     */
    private fun post(id: Int, title: String, text: String, tab: String,
                     chime: com.kilombino.pyblockwatch.ui.PaymentSound.Kind? = null, prefixed: Boolean = true) {
        ensureChannels()
        val sound = chime != null && com.kilombino.pyblockwatch.ui.PaymentSound.enabled(context)
        val coin = if (tab == OpenTab.SPAMCOIN) "Spamcoin" else "BTC"
        val shownTitle = inUnit(com.kilombino.pyblockwatch.ui.i18n.I18n.tr((if (prefixed) titlePrefix else "") + title), coin)
        val shownText = inUnit(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(text), coin)
        val n = Notification.Builder(context, if (sound) CHANNEL_PAYMENTS else CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(shownTitle)
            .setContentText(shownText)
            .setStyle(Notification.BigTextStyle().bigText(shownText))
            .setAutoCancel(true)
            .setContentIntent(OpenTab.pending(context, tab))
            .build()
        manager().notify(id, n)
        // A send seen with the app open already chimed with its celebration (Celebrate).
        val celebrated = chime == com.kilombino.pyblockwatch.ui.PaymentSound.Kind.SENT && com.kilombino.pyblockwatch.ui.AppVisible.value
        if (sound && firstChime(id) && !celebrated) com.kilombino.pyblockwatch.ui.PaymentSound.play(context, chime!!)
    }

    /**
     * Whether notification [id] has not chimed yet. A payment's notification can be posted again
     * (the background watcher and the open app both evaluate it): it rings once.
     */
    private fun firstChime(id: Int): Boolean = synchronized(Notifier::class.java) {
        val prefs = context.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE)
        val seen = prefs.getString("chimed_ids", "").orEmpty().split(',').filter { it.isNotEmpty() }
        if (id.toString() in seen) return false
        prefs.edit().putString("chimed_ids", (seen + id.toString()).takeLast(300).joinToString(",")).apply()
        true
    }

    /**
     * The amounts of a notification in the unit the balance shows (the sats/BTC switch, kept in
     * the same preferences as [com.kilombino.pyblockwatch.ui.BalanceUnit]): with BTC on, every
     * "12 345 sats" of the (already translated) text becomes "0.00012345 BTC" ([coin] on the other chain).
     */
    private fun inUnit(text: String, coin: String): String {
        val btc = context.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE).getBoolean("balance_in_btc", false)
        if (!btc) return text
        return SATS_AMOUNT.replace(text) { m ->
            val v = m.groupValues[1].filter { it.isDigit() }.toLongOrNull() ?: return@replace m.value
            String.format(java.util.Locale.US, "%.8f", v / 100_000_000.0) + " " + coin
        }
    }

    /** Group sats with thin spaces (12 345 678) so an amount reads as an exact count. */
    private fun sats(v: Long): String {
        val digits = kotlin.math.abs(v).toString()
        val sb = StringBuilder()
        for ((i, c) in digits.withIndex()) {
            if (i > 0 && (digits.length - i) % 3 == 0) sb.append(' ')
            sb.append(c)
        }
        return (if (v < 0) "-" else "") + sb
    }

    /** The chain as notifications name it: "Bitcoin" for the BLAKE2b chain, "SHA-256" for the other. */
    internal fun label(chain: Chain): String = if (chain == Chain.BLAKE2B) "Bitcoin" else chain.display

    fun found(chain: Chain, confirmed: Long, unconfirmed: Long) {
        val total = confirmed + unconfirmed
        val text = if (unconfirmed != 0L)
            "${sats(total)} sats · ${sats(unconfirmed)} in the mempool (0 conf)"
        else "${sats(confirmed)} sats · confirmed"
        post(idFor(chain, "found", ""), "${label(chain)}: balance detected", text, tabFor(chain))
    }

    /** Coins arriving at the Lightning node's on-chain wallet (FUND). */
    fun lightningIn(amount: Long, txid: String, confirmed: Boolean) =
        post(("ln:" + (if (confirmed) "conf" else "mem") + ":" + txid).hashCode(),
             if (confirmed) "⚡ Lightning node: payment confirmed" else "⚡ Lightning node: incoming payment",
             "+${sats(amount)} sats on-chain in the Lightning node" + (if (confirmed) " (1 conf)" else " (0 conf)"), OpenTab.LIGHTNING)

    // A Lightning payment is one notification, keyed by its payment hash (or the offer it pays):
    // paid or not paid replaces "on its way" if that was shown.
    fun lightningPaid(amount: Long, key: String) =
        post(("lnpay:$key").hashCode(), "⚡ Lightning: paid", "−${sats(amount)} sats", OpenTab.LIGHTNING, chime = com.kilombino.pyblockwatch.ui.PaymentSound.Kind.SENT)

    fun lightningNotPaid(amount: Long, why: String, key: String) =
        post(("lnpay:$key").hashCode(), "❌ Lightning: ${sats(amount)} sats not paid", why, OpenTab.LIGHTNING)

    fun lightningReceived(amount: Long, memo: String, key: String) =
        post(("lnrecv:$key").hashCode(), "⚡ Lightning: received",
             "+${sats(amount)} sats" + (if (memo.isNotBlank()) "\n“$memo”" else ""), OpenTab.LIGHTNING, chime = com.kilombino.pyblockwatch.ui.PaymentSound.Kind.RECEIVED)

    // A payment is one notification: in the mempool (0 conf), then the same one again at its first
    // block (1 conf), so the two don't pile up. Its wallet is in the title prefix.
    fun mempoolIn(chain: Chain, amount: Long, txid: String) =
        post(idFor(chain, "pay", txid), "Received", "${label(chain)} · +${sats(amount)} sats · 0 conf", tabFor(chain), chime = com.kilombino.pyblockwatch.ui.PaymentSound.Kind.RECEIVED)

    fun mempoolOut(chain: Chain, amount: Long, txid: String, way: String = "") =
        post(idFor(chain, "pay", txid), "Sent", "${label(chain)} · −${sats(amount)} sats$way · 0 conf", tabFor(chain))

    fun firstConfIn(chain: Chain, amount: Long, txid: String) =
        post(idFor(chain, "pay", txid), "Received ✅", "${label(chain)} · +${sats(amount)} sats · 1 conf", tabFor(chain))

    /** A confirmed incoming payment whose proof (merkle + block proof of work) did not check out. */
    fun unprovenIn(chain: Chain, amount: Long, txid: String) =
        post(idFor(chain, "unproven", txid), "⚠ Incoming payment NOT proven",
             "${label(chain)} · +${sats(amount)} sats: the server says it confirmed, but its proof does not check " +
                 "out. Do not count on it; check it on your own node or another server.", tabFor(chain))

    /** A send of ours that only moved coins between this wallet's own addresses: the fee is all it cost. */
    fun movedOwn(chain: Chain, fee: Long, txid: String, confirmed: Boolean) =
        post(idFor(chain, "pay", txid), if (confirmed) "Moved between your addresses ✅" else "Moved between your addresses",
             "${label(chain)} · fee ${sats(fee)} sats · " + if (confirmed) "1 conf" else "0 conf", tabFor(chain))

    /**
     * 1.8.13 (Kilombino TG 20427): money moved between two wallets of this phone, ONE notification
     * for both ("WATCH → HOT"), keyed by the transaction alone: whichever wallet tells it, and its
     * first confirmation, take the same place. [amount]: what reached the other wallet.
     */
    fun ownMove(chain: Chain, from: String, to: List<String>, amount: Long, fee: Long?, txid: String, confirmed: Boolean) =
        post(("ownmove:" + chain.id + txid).hashCode(), OwnMoves.title(from, to) + if (confirmed) " ✅" else "",
             "${label(chain)} · ${sats(amount)} sats" + (fee?.takeIf { it > 0 }?.let { " · fee ${sats(it)} sats" } ?: "") +
                 " · " + (if (confirmed) "1 conf" else "0 conf"),
             OwnMoves.tab(chain, to), prefixed = false)

    fun firstConfOut(chain: Chain, amount: Long, txid: String, way: String = "") =
        post(idFor(chain, "pay", txid), "Sent ✅", "${label(chain)} · −${sats(amount)} sats$way · 1 conf", tabFor(chain))

    // A change we only ever saw already-confirmed (received or spent between two checks,
    // never observed in the mempool). No txid to key on, so it collapses per chain.
    fun receivedConfirmed(chain: Chain, amount: Long) =
        post(idFor(chain, "recv", ""), "Received",
             "${label(chain)} · +${sats(amount)} sats · confirmed", tabFor(chain), chime = com.kilombino.pyblockwatch.ui.PaymentSound.Kind.RECEIVED)

    fun receivedPending(chain: Chain, amount: Long) =
        post(idFor(chain, "recv", ""), "Received",
             "${label(chain)} · +${sats(amount)} sats · in the mempool (0 conf)", tabFor(chain), chime = com.kilombino.pyblockwatch.ui.PaymentSound.Kind.RECEIVED)

    fun sentPending(chain: Chain, amount: Long) =
        post(idFor(chain, "sent", ""), "Sent",
             "${label(chain)} · ${sats(amount)} sats · in the mempool (0 conf)", tabFor(chain))

    fun sentConfirmed(chain: Chain, amount: Long) =
        post(idFor(chain, "sent", ""), "Sent",
             "${label(chain)} · ${sats(amount)} sats · confirmed", tabFor(chain))

    // ---------------------------------------------------------------- JoinMarket fidelity bonds

    private fun bondId(key: String): Int = ("jmbond:$key").hashCode()
    private fun day(epochSeconds: Long) = JoinMarket.date(epochSeconds)

    fun bondUnlocksSoon(amount: Long, locktime: Long, days: Int, key: String) =
        post(bondId(key), if (days == 1) "Fidelity bond unlocks tomorrow" else "Fidelity bond unlocks in $days days",
             "${sats(amount)} sats locked until ${day(locktime)}. Then spend or renew it from Jam.", OpenTab.BTC)

    fun bondUnlocked(amount: Long, locktime: Long, key: String) =
        post(bondId(key), "Fidelity bond unlocked",
             "${sats(amount)} sats, locked until ${day(locktime)}: spend or renew it from Jam.", OpenTab.BTC)

    fun bondValueZero(amount: Long, key: String) =
        post(bondId(key), "Fidelity bond no longer counts",
             "${sats(amount)} sats: its value is now zero. Renew it from Jam to keep being picked as a maker.", OpenTab.BTC)

    // ---------------------------------------------------------------- Ark

    private fun arkId(event: String, key: String): Int = ("ark:$event:$key").hashCode()

    fun arkReceived(kind: String, amount: Long, key: String) =
        post(arkId("in", key), "Ark: ${kind.lowercase()}", "+${sats(amount)} sats, spendable in Ark", OpenTab.ARK, chime = com.kilombino.pyblockwatch.ui.PaymentSound.Kind.RECEIVED)

    fun arkBoarded(amount: Long, key: String) =
        post(arkId("board", key), "Ark: funds moved in", "+${sats(amount)} sats are now spendable in Ark", OpenTab.ARK)

    /** The Ark engine's chain source and the BTC server (verified) disagree. */
    fun arkChainMismatch(text: String) = post(arkId("xcheck", text.take(40)), "Ark: chain sources disagree", text, OpenTab.ARK)

    fun arkWithdrawn(amount: Long, key: String) =
        post(arkId("out", key), "Ark: withdrawal done", "${sats(kotlin.math.abs(amount))} sats left Ark on-chain", OpenTab.ARK)

    /** "payment" for an Ark payment, "Lightning payment" for Lightning: reads right after "Ark:". */
    private fun what(kind: String) = if (kind == "Ark payment") "payment" else kind

    fun arkBoarding(amount: Long, key: String) =
        post(arkId("boarding", key), "Ark: moving funds in",
             "${sats(kotlin.math.abs(amount))} sats on their way into Ark; spendable after 3 confirmations", OpenTab.ARK)

    fun arkSent(kind: String, amount: Long, key: String) =
        post(arkId("sent", key), "Ark: ${what(kind)} sent", "${sats(-kotlin.math.abs(amount))} sats", OpenTab.ARK, chime = com.kilombino.pyblockwatch.ui.PaymentSound.Kind.SENT)

    fun arkFailed(kind: String, amount: Long, key: String) =
        post(arkId("failed", key), "Ark: ${what(kind)} failed",
             "${sats(kotlin.math.abs(amount))} sats did not go out; the coins are still yours", OpenTab.ARK)

    fun arkRenewed(cost: Long, key: String) =
        post(arkId("renew", key), "Ark: coins renewed",
             "Good for about 30 more days" + (if (cost > 0) " · cost ${sats(cost)} sats" else ""), OpenTab.ARK)

    fun arkDeposit(amount: Long, key: String, confirmed: Boolean) =
        post(arkId(if (confirmed) "deposit-conf" else "deposit", key),
             if (confirmed) "Ark: deposit confirmed" else "Ark: deposit in the mempool",
             "+${sats(amount)} sats on-chain" + (if (confirmed) "" else " (0 conf)") +
                 ", not in Ark yet. Open the Ark tab and tap MOVE INTO ARK.", OpenTab.ARK)

    fun arkDepositSent(amount: Long, key: String, confirmed: Boolean) =
        post(arkId(if (confirmed) "dsent-conf" else "dsent", key),
             if (confirmed) "Ark: on-chain send confirmed" else "Ark: on-chain send in the mempool",
             "${sats(-kotlin.math.abs(amount))} sats from the deposit" + (if (confirmed) "" else " (0 conf)"), OpenTab.ARK)

    fun updateAvailable(version: String) =
        post(("update:$version").hashCode(), "Kilowallet $version is out",
             "Tap to update it from inside the app.", OpenTab.UPDATE)

    fun updated(version: String) =
        post(("updated:$version").hashCode(), "Kilowallet $version is installed ✓",
             "Tap to open it.", OpenTab.BTC)

    /** A restored Ark wallet's first look: what it holds in Ark and in its on-chain deposit. */
    fun arkFound(inArk: Long, deposit: Long) =
        post(arkId("found", ""), "Ark: balance found",
             if (deposit > 0) "${sats(inArk)} sats in Ark and ${sats(deposit)} sats in its on-chain deposit" else "${sats(inArk)} sats in Ark", OpenTab.ARK)

    fun arkExpiring(blocks: Int) =
        post(arkId("expiry", ""), if (blocks < 432) "Ark: a coin expires in ${blocks * 10 / 60} hours" else "Ark: a coin expires soon",
             (if (blocks < 144) "In about ${blocks * 10 / 60} hours" else "In about ${blocks * 10 / 1440} days") + " ($blocks blocks). Open the Ark tab and tap RENEW: " +
                 "once it expires, the Ark server can take it.", OpenTab.ARK)

    private fun idFor(chain: Chain, phase: String, txid: String): Int =
        (titlePrefix + chain.id + phase + txid).hashCode()

    companion object {
        /** "12 345 sats": a grouped integer followed by the word sats (not "poolsats"). */
        private val SATS_AMOUNT = Regex("(?<![\\d.])(\\d{1,3}(?:[ \\u00A0\\u202F]\\d{3})*) sats\\b")
        const val CHANNEL_ONGOING = "watch_ongoing"
        const val CHANNEL_ALERTS = "watch_alerts_v2"
        const val CHANNEL_PAYMENTS = "payments_chime_v1"
        const val CHANNEL_CHAIN = "chain_alerts_v1"
        const val CHANNEL_BLOCKS_QUIET = "new_block_quiet_v1"
        const val CHANNEL_BLOCKS_SOUND = "new_block_sound_v1"
        private const val NEW_BLOCK_ID = 0x0b10c
    }
}

/**
 * The balance-diff brain, shared by the background service and the foreground refresh.
 *
 * Given the fresh confirmed/unconfirmed totals and the current transaction list for a
 * chain, it works out what actually happened since the last notification and fires the
 * right alerts — arrival in the mempool, first confirmation, or a change only ever seen
 * confirmed — then advances the stored baseline so nothing fires twice.
 *
 * Amounts are attributed from the aggregate balance delta, which is exact for the common
 * one-movement-at-a-time case; when several land in the same window it degrades to a
 * single grouped figure rather than inventing per-tx splits.
 */
object BalanceWatch {

    /** What the notifications remember of one wallet's chain between two looks. */
    data class State(
        val confirmed: Long, val unconfirmed: Long,
        /** Pending txids with the amount told for them. */
        val pending: Map<String, Long>,
        /** Every txid already accounted for; null before the first look that keeps them (an update from ≤ 1.7.5). */
        val known: Set<String>?,
        val coinjoinsSeen: Set<String>,
    )

    /** One notification to post (see [Notifier]). */
    sealed interface Event {
        data class Found(val confirmed: Long, val unconfirmed: Long) : Event
        data class MempoolIn(val amount: Long, val txid: String) : Event
        data class MempoolOut(val amount: Long, val txid: String) : Event
        data class FirstConfIn(val amount: Long, val txid: String) : Event
        data class FirstConfOut(val amount: Long, val txid: String) : Event
        data class UnprovenIn(val amount: Long, val txid: String) : Event
        data class MovedOwn(val fee: Long, val txid: String, val confirmed: Boolean) : Event
        data class ReceivedConfirmed(val amount: Long) : Event
        data class ReceivedPending(val amount: Long) : Event
        data class SentPending(val amount: Long) : Event
        data class SentConfirmed(val amount: Long) : Event
    }

    /** A transaction that spends coins of this wallet: its net is negative, or its fee is known (every input ours). Never a "received". */
    private fun spendsOurs(t: TxConf?): Boolean = t != null && ((t.amount ?: 0) < 0 || t.fee != null)
    /** A send of ours whose outputs all came back to this wallet (only the fee left). */
    private fun ownMove(t: TxConf?): Boolean = t?.sent == 0L

    /**
     * The decision, without Android: from the last [prev] state (null the first time) and this look, the
     * notifications to post and the state to keep. Keyed by txid (1.7.6): a transaction that spends our coins
     * is told once, as a send (its net: what left the wallet, fee included), or as a move between our own
     * addresses; its change never makes a "received", even when a later look finds the change address; a
     * balance change with no new transaction behind it is not told. A payment from someone else's transaction
     * is told as received, to whatever address of ours it came (a change address included).
     */
    fun decide(prev: State?, confirmed: Long, unconfirmed: Long, txs: List<TxConf>, coinjoins: Set<String> = emptySet()): Pair<List<Event>, State> {
        val events = ArrayList<Event>()
        val newTotal = confirmed + unconfirmed
        val byId = txs.associateBy { it.txid }
        val currentPending = txs.filter { it.pending }.map { it.txid }.toSet()
        val currentConfirmed = txs.filter { !it.pending }.map { it.txid }.toSet()
        val allIds = txs.map { it.txid }.toSet()

        // First look at this chain: the baseline, one ping if there are funds, what is pending already is not new.
        if (prev == null) {
            if (newTotal > 0) events += Event.Found(confirmed, unconfirmed)
            return events to State(confirmed, unconfirmed, currentPending.associateWith { 0L }, allIds, emptySet())
        }

        val prevMap = prev.pending
        val totalDelta = newTotal - (prev.confirmed + prev.unconfirmed)
        val known = prev.known
        val newPending = (currentPending - prevMap.keys - (known ?: emptySet())).toList()
        val nowConfirmed = prevMap.keys.filter { it in currentConfirmed }
        val newAmounts = HashMap<String, Long>()
        val freshCoinjoins = txs.map { it.txid }.filter { it in coinjoins && it !in prev.coinjoinsSeen }

        // 1) New mempool transaction(s). One: its own net amount; several: the balance's change, shared.
        if (newPending.isNotEmpty()) {
            val share = if (newPending.size == 1) totalDelta else totalDelta / newPending.size
            newPending.forEach { newAmounts[it] = byId[it]?.amount ?: share }
            val ours = newPending.filter { it !in coinjoins }
            if (ours.isNotEmpty()) {
                val id = ours.first(); val t = byId[id]
                val amount = if (ours.size == 1) t?.amount ?: totalDelta else totalDelta
                when {
                    ours.size == 1 && ownMove(t) -> events += Event.MovedOwn(t!!.fee ?: 0, id, false)
                    amount < 0 -> events += Event.MempoolOut(-amount, id)
                    ours.size == 1 && spendsOurs(t) -> Unit // our inputs, yet more came back: never a "received"
                    amount > 0 -> events += Event.MempoolIn(amount, id)
                }
            }
        }

        // 2) Pending transactions that just got their first confirmation, with their net as it reads now.
        val unproven = txs.filter { it.spv == false }.map { it.txid }.toSet()
        nowConfirmed.forEach { txid ->
            if (txid in coinjoins) return@forEach
            val t = byId[txid]
            val amount = t?.amount ?: prevMap[txid] ?: 0L
            when {
                ownMove(t) -> events += Event.MovedOwn(t!!.fee ?: 0, txid, true)
                amount < 0 -> events += Event.FirstConfOut(-amount, txid)
                spendsOurs(t) -> Unit
                txid in unproven -> events += Event.UnprovenIn(amount, txid)
                else -> events += Event.FirstConfIn(amount, txid)
            }
        }

        // 3) A balance change never seen in the mempool (received or spent between two looks). Told only when
        //    a transaction new to these notifications is behind it: the change of a send already told (its address
        //    found by a later look) moves the balance with no new transaction, and is not a payment.
        if (newPending.isEmpty() && totalDelta != 0L && freshCoinjoins.isEmpty()) {
            val fresh = if (known == null) null else txs.filter { it.txid !in known && it.txid !in coinjoins && it.txid !in prevMap }
            if (fresh == null || fresh.isNotEmpty()) {
                val one = fresh?.singleOrNull()
                val amount = one?.amount ?: totalDelta
                val stillPending = unconfirmed != prev.unconfirmed
                val freshUnproven = txs.firstOrNull { it.spv == false && it.confirmations in 1..6 }
                when {
                    one != null && ownMove(one) -> events += Event.MovedOwn(one.fee ?: 0, one.txid, !one.pending)
                    amount < 0 -> events += if (stillPending) Event.SentPending(-amount) else Event.SentConfirmed(-amount)
                    fresh != null && fresh.isNotEmpty() && fresh.all { spendsOurs(it) } -> Unit
                    amount > 0 && !stillPending && freshUnproven != null -> events += Event.UnprovenIn(amount, freshUnproven.txid)
                    amount > 0 -> events += if (stillPending) Event.ReceivedPending(amount) else Event.ReceivedConfirmed(amount)
                }
            }
        }

        // The baseline: the pending set now (with each one's current net), and every txid seen.
        val nextMap = currentPending.associateWith { byId[it]?.amount ?: prevMap[it] ?: newAmounts[it] ?: 0L }
        return events to State(confirmed, unconfirmed, nextMap, (known ?: emptySet()) + allIds,
            if (freshCoinjoins.isNotEmpty()) prev.coinjoinsSeen + freshCoinjoins else prev.coinjoinsSeen)
    }

    /**
     * One at a time: the watcher, the app's refresh and a look after a coinjoin round can check
     * the same wallet together, and each must see the baseline the one before it left, or the
     * same payment is told twice.
     */
    @Synchronized
    fun evaluate(
        store: Store,
        notifier: Notifier,
        chain: Chain,
        confirmed: Long,
        unconfirmed: Long,
        txs: List<TxConf>,
        /**
         * This phone's coinjoin transactions: they move the balance as any payment, but their round
         * tells about them (sent, then received in this wallet), so they are counted here in silence.
         */
        coinjoins: Set<String> = emptySet(),
    ) {
        val prevConf = store.lastNotifiedConf(chain)
        val prev = if (prevConf < 0) null else State(prevConf, store.lastNotifiedUnconf(chain), store.pendingMap(chain),
            store.knownTxids(chain), store.coinjoinsSeen(chain))
        val (events, next) = decide(prev, confirmed, unconfirmed, txs, coinjoins)
        // 1.8.12b (Kilombino TG 20349): a send says how and where it went, with the chips' words (the
        // way, then where: "POOL · EXTERNAL"); money in that another wallet of this phone sent is told
        // once, by the wallet that sent it, not again as "received" here.
        val byId = txs.associateBy { it.txid }
        val self = notifier.wallet
        val sources by lazy { runCatching { com.kilombino.pyblockwatch.ui.MovementTags.gather(notifier.appContext, chain) }.getOrNull() }
        fun chips(txid: String): List<String> {
            val t = byId[txid] ?: return emptyList()
            val src = sources ?: return emptyList()
            return com.kilombino.pyblockwatch.ui.MovementTags.classify(t, self ?: return emptyList(), src)
        }
        fun way(txid: String): String = chips(txid).takeIf { it.isNotEmpty() }
            ?.joinToString(" · ", prefix = " · ") { com.kilombino.pyblockwatch.ui.i18n.I18n.tr(com.kilombino.pyblockwatch.ui.MovementTags.label(it)) } ?: ""
        // 1.8.13 (TG 20427): a move between two wallets of the phone is one notification, "WATCH → HOT".
        val ctx = notifier.appContext
        fun ownOut(txid: String): List<String>? = self?.let { OwnMoves.outgoing(chips(txid), it) }
        fun ownIn(txid: String): String? {
            val me = self ?: return null
            val src = sources ?: return null
            // the sending wallet's own movements list it already (it looked first)
            chips(txid).firstOrNull { it != me && it in OwnMoves.WALLETS }?.let { return it }
            return OwnMoves.inputScripts(txid)?.let { OwnMoves.sourceOf(it, me, src) }
        }
        fun move(from: String, to: List<String>, amount: Long, txid: String, confirmed: Boolean) {
            notifier.ownMove(chain, from, to, amount, byId[txid]?.fee, txid, confirmed)
            OwnMoves.mark(ctx, txid, from, to)
        }
        // What reached the other wallet: the send less its fee, when the fee is known.
        fun moved(txid: String, amount: Long): Long = byId[txid]?.sent ?: amount
        fun incoming(txid: String, amount: Long, confirmed: Boolean, plain: () -> Unit) {
            val me = self
            val told = OwnMoves.told(ctx, txid)
            when {
                told != null -> if (confirmed) notifier.ownMove(chain, told.first, told.second, amount, null, txid, true)
                me != null -> ownIn(txid)?.let { from -> move(from, listOf(me), amount, txid, confirmed) } ?: plain()
                else -> plain()
            }
        }
        fun outgoing(txid: String, amount: Long, confirmed: Boolean, plain: () -> Unit) {
            val me = self
            val to = ownOut(txid)
            if (me != null && to != null) move(me, to, moved(txid, amount), txid, confirmed) else plain()
        }
        for (e in events) when (e) {
            is Event.Found -> notifier.found(chain, e.confirmed, e.unconfirmed)
            is Event.MempoolIn -> incoming(e.txid, e.amount, false) { notifier.mempoolIn(chain, e.amount, e.txid) }
            is Event.MempoolOut -> outgoing(e.txid, e.amount, false) { notifier.mempoolOut(chain, e.amount, e.txid, way(e.txid)) }
            is Event.FirstConfIn -> incoming(e.txid, e.amount, true) { notifier.firstConfIn(chain, e.amount, e.txid) }
            is Event.FirstConfOut -> outgoing(e.txid, e.amount, true) { notifier.firstConfOut(chain, e.amount, e.txid, way(e.txid)) }
            is Event.UnprovenIn -> notifier.unprovenIn(chain, e.amount, e.txid)
            is Event.MovedOwn -> notifier.movedOwn(chain, e.fee, e.txid, e.confirmed)
            is Event.ReceivedConfirmed -> notifier.receivedConfirmed(chain, e.amount)
            is Event.ReceivedPending -> notifier.receivedPending(chain, e.amount)
            is Event.SentPending -> notifier.sentPending(chain, e.amount)
            is Event.SentConfirmed -> notifier.sentConfirmed(chain, e.amount)
        }
        store.setPendingMap(chain, next.pending)
        store.setLastNotified(chain, next.confirmed, next.unconfirmed)
        store.setKnownTxids(chain, next.known ?: emptySet())
        if (next.coinjoinsSeen != (prev?.coinjoinsSeen ?: emptySet<String>())) store.setCoinjoinsSeen(chain, next.coinjoinsSeen)
    }
}
