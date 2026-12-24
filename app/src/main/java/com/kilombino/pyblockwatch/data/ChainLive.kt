package com.kilombino.pyblockwatch.data

import android.content.Context
import com.kilombino.pyblockwatch.chain.CertificateChangedException
import com.kilombino.pyblockwatch.chain.ElectrumClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * An Electrum connection kept open by the background watcher, so a new block or a payment to a
 * watched address arrives the moment the server sees it (blockchain.headers.subscribe and
 * blockchain.scripthash.subscribe), instead of at the watcher's next round. Each notification
 * runs [ChainAlerts.check], which also refreshes the widget's jars on a new block.
 *
 * Honest limits: Android cuts the network of apps while the phone dozes (screen off, still,
 * on battery), even with this foreground service. The connection then drops; it is opened
 * again as soon as Android lets the app back on the network (its maintenance windows, the
 * screen turning on), and [ChainAlerts.check] then catches up on whatever happened meanwhile:
 * nothing is missed, it just comes late. A node by RPC sends no notifications: then it is
 * asked every minute.
 */
object ChainLive {

    private const val WAIT_MS = 60_000
    private const val PING_EVERY_MS = 4 * 60_000L
    private const val RECHECK_EVERY_MS = 10 * 60_000L
    private const val RETRY_MIN_MS = 15_000L
    private const val RETRY_MAX_MS = 10 * 60_000L

    /** True while connected and subscribed (for the settings screen). */
    @Volatile var connected = false
        private set

    suspend fun run(ctx: Context, scope: CoroutineScope, keepGoing: () -> Boolean) {
        var retry = RETRY_MIN_MS
        while (scope.isActive && keepGoing()) {
            val store = Store(ctx)
            val endpoint = ChainAlerts.endpoint(ctx)
            val client = ElectrumClient(endpoint, store.pinnedFingerprint(endpoint))
            try {
                client.connect()
                ChainAlerts.check(ctx, client)
                connected = true
                retry = RETRY_MIN_MS
                var pinged = System.currentTimeMillis()
                var checked = pinged
                // A block the server's widget data didn't have yet: asked again shortly.
                var widgetBehind = widgetBehind(ctx)
                while (scope.isActive && keepGoing()) {
                    if (client.isOwnNode) {
                        // No notifications from a node: a fresh look every minute (a new client, as
                        // the node backend keeps its tip for the client's life).
                        delay(WAIT_MS.toLong()); break
                    }
                    val note = client.awaitNotification(if (widgetBehind) 30_000 else WAIT_MS)
                    val now = System.currentTimeMillis()
                    if (note != null || now - checked >= RECHECK_EVERY_MS || widgetBehind) {
                        ChainAlerts.check(ctx, client)
                        if (widgetBehind) runCatching {
                            MarketFeed.refreshForBlock(ctx, ChainAlertsTip.last(ctx))
                            com.kilombino.pyblockwatch.widget.XbtWidget.renderAll(ctx)
                        }
                        widgetBehind = widgetBehind(ctx)
                        checked = now; pinged = now
                    } else if (now - pinged >= PING_EVERY_MS) {
                        client.ping(); pinged = now
                    }
                }
            } catch (e: CertificateChangedException) {
                // The wallet's own screens tell about it; the watcher waits long for the user.
                retry = RETRY_MAX_MS
            } catch (e: Exception) {
                retry = minOf(retry * 2, RETRY_MAX_MS)
            } finally {
                connected = false
                client.close()
            }
            if (!scope.isActive || !keepGoing()) break
            delay(retry)
        }
    }

    /** Whether the widget shows an older newest block than the chain has (the server lags a moment). */
    private fun widgetBehind(ctx: Context): Boolean {
        if (!com.kilombino.pyblockwatch.widget.XbtWidget.hasWidgets(ctx) || !Store(ctx).showPrices) return false
        val tip = ChainAlertsTip.last(ctx)
        val m = MarketFeed.cached(ctx) ?: return false
        if (m.recentBlocks == null) return false // an older server: nothing to wait for
        // Only right after a block: after ten minutes the scheduled refreshes take over.
        return tip > MarketFeed.newestBlock(m) && System.currentTimeMillis() - ChainAlertsTip.seenAt(ctx) < 10 * 60_000L
    }
}

/** The tip the alerts last saw, and when it was first seen. */
internal object ChainAlertsTip {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE)
    fun last(ctx: Context): Long = p(ctx).getLong("chain_alerts_tip", 0L)
    fun seenAt(ctx: Context): Long = p(ctx).getLong("chain_alerts_tip_at", 0L)
    fun set(ctx: Context, tip: Long) {
        if (tip != last(ctx)) p(ctx).edit().putLong("chain_alerts_tip", tip).putLong("chain_alerts_tip_at", System.currentTimeMillis()).apply()
    }
}
