package com.kilombino.pyblockwatch.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.kilombino.pyblockwatch.R
import com.kilombino.pyblockwatch.data.MarketData
import com.kilombino.pyblockwatch.data.MarketFeed
import com.kilombino.pyblockwatch.data.RecentBlock
import com.kilombino.pyblockwatch.data.Store
import com.kilombino.pyblockwatch.ui.MainActivity
import com.kilombino.pyblockwatch.ui.i18n.I18n
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The XBT price widget (formerly the separate "XBT Widget" app), now part of the wallet.
 *
 * No WorkManager on purpose: the wallet keeps its dependency list minimal for the
 * reproducible build. Refreshes come from an alarm every [EVERY_MS] (shown as a countdown
 * next to the refresh button), Android's own 30-minute update, the wallet's background
 * watcher and the refresh button — all through [MarketFeed], which decides whether the
 * server may be asked.
 */
class XbtWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        scheduleNext(ctx)
        renderAll(ctx)
        refreshAsync(ctx, force = false)
    }

    override fun onDisabled(ctx: Context) {
        alarm(ctx)?.cancel(tickIntent(ctx))
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, opts: Bundle) {
        render(ctx, mgr, id)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        // The button also restarts the countdown: the next automatic refresh is
        // five minutes after this one, not after the previous one.
        if (intent.action == ACTION_REFRESH) { scheduleNext(ctx); refreshAsync(ctx, force = true) }
        if (intent.action == ACTION_TICK) { scheduleNext(ctx); refreshAsync(ctx, force = false) }
    }

    private fun refreshAsync(ctx: Context, force: Boolean) {
        val app = ctx.applicationContext
        // Button press: the arrow starts spinning at once, so the tap visibly registered.
        val gen = if (force) { spinning = true; ++spinGen } else 0
        if (force) renderAll(app)
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        // The spinner never stays on: cleared after SPIN_GIVE_UP_MS even if the network hangs.
        if (force) main.postDelayed({ if (spinning && spinGen == gen) { spinning = false; renderAll(app) } }, SPIN_GIVE_UP_MS)
        // The broadcast is handed back within 8 s (Android reports an ANR at 10 s); the refresh
        // itself goes on in its thread and draws the widget again when it ends.
        val pending = goAsync()
        BoundedFinish.start(
            work = {
                val t0 = System.currentTimeMillis()
                try {
                    MarketFeed.refresh(app, force)
                    // Keep it spinning for a moment even when the answer is instant (or the
                    // ten-second limit says "not yet"), otherwise it only flickers.
                    if (force) Thread.sleep(maxOf(0L, MIN_SPIN_MS - (System.currentTimeMillis() - t0)))
                } finally {
                    if (force && spinGen == gen) spinning = false
                    renderAll(app)
                }
            },
            finish = { pending.finish() },
            schedule = { ms, r -> main.postDelayed(r, ms) },
        )
    }

    companion object {
        const val ACTION_REFRESH = "com.kilombino.pyblockwatch.widget.REFRESH"
        private const val ACTION_TICK = "com.kilombino.pyblockwatch.widget.TICK"
        private const val EVERY_MS = 5 * 60_000L

        /** When the next automatic refresh is due (elapsed-realtime clock), for the countdown. */
        @Volatile private var nextTickElapsed = 0L

        private fun alarm(ctx: Context) = ctx.getSystemService(android.app.AlarmManager::class.java)

        private fun tickIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
            ctx, 7, Intent(ctx, XbtWidget::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        /**
         * The next automatic refresh in [EVERY_MS]. An exact alarm, so the countdown on the
         * widget reaches zero when the refresh happens: an inexact one may fire minutes late
         * and the countdown would run on into negative numbers meanwhile. Falls back to the
         * inexact alarm if exact ones are not allowed (then the countdown is not shown).
         */
        fun scheduleNext(ctx: Context) {
            if (!hasWidgets(ctx)) return
            val am = alarm(ctx) ?: return
            val at = android.os.SystemClock.elapsedRealtime() + EVERY_MS
            val exact = android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) {
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME, at, tickIntent(ctx))
            } else {
                am.setAndAllowWhileIdle(android.app.AlarmManager.ELAPSED_REALTIME, at, tickIntent(ctx))
            }
            nextTickElapsed = if (exact) at else 0L
        }

        private const val MIN_SPIN_MS = 1500L

        /** True while a refresh asked for with the button is running. */
        @Volatile private var spinning = false
        /** Which button press the spinner belongs to (a later press owns it). */
        @Volatile private var spinGen = 0
        /** Longest the spinner shows, whatever the network does (its timeouts add up to ~20 s). */
        private const val SPIN_GIVE_UP_MS = 25_000L

        private const val FULL_MIN_WIDTH_DP = 180
        private const val FULL_MIN_HEIGHT_DP = 100
        private const val LARGE_MIN_HEIGHT_DP = 250

        /** [SMALL]: one row (CALC in it, no coin); [SMALL2]: two rows (the coin back, CALC by the 24h change). */
        private enum class Size { SMALL, SMALL2, FULL, LARGE, HUGE, TALL, XTALL }
        /** From this height a small widget shows its second row. */
        private const val SMALL2_MIN_HEIGHT_DP = 60

        /** Rows of five cubes, the newest first (top left). */
        private const val ROW = 5
        private const val CUBE_W = 112
        private const val CUBE_H = 104
        /** Height of a cube's picture: small where the rows just fit; with more room they grow. */
        private const val CUBE_DP_SMALL = 36f
        private const val CUBE_DP_BIG = 62f

        /**
         * The heights (dp) from which the blocks show: one row ([Size.HUGE]), two rows ([Size.TALL])
         * and two rows with bigger cubes and lines ([Size.XTALL]). Worked out from what the large
         * layout needs, its text growing with the phone's font size, so the five lines under each
         * cube and the footer always fit: a launcher only gets a layout it has the height for.
         * Measured on the emulator at font scale 1: everything above the blocks plus the footer
         * takes ~375 dp, a row ~100 dp (36 dp cube, 5 lines of 9 sp, margin), 56 dp more for the
         * bigger cubes and lines of two rows.
         */
        internal fun blockThresholds(fontScale: Float): Triple<Float, Float, Float> {
            val fs = fontScale.coerceIn(0.8f, 2f)
            val base = 290f * fs + 85f
            val row = CUBE_DP_SMALL + 58f * fs + 6f
            val huge = base + row
            val tall = base + 2 * row
            val xtall = tall + 2 * (CUBE_DP_BIG - CUBE_DP_SMALL) + 2 * 58f * fs * (10.5f / 9f - 1f) + 10f
            return Triple(huge, tall, xtall)
        }
        /** How long the slide of a new block takes, plus a margin: no second copy is written meanwhile. */
        private const val SLIDE_MS = 1_500L

        /** Which copy of the blocks (0 or 1) shows, and for which newest block; per process and in prefs. */
        private const val PREFS = "xbt_widget"
        private const val KEY_CHILD = "jars_child"
        private const val KEY_TIP = "jars_tip"
        @Volatile private var slidAt = 0L

        private val ROW_B = intArrayOf(R.id.jrowb_0, R.id.jrowb_1)
        private val IMG = arrayOf(
            arrayOf(intArrayOf(R.id.jimga_0_0, R.id.jimga_0_1, R.id.jimga_0_2, R.id.jimga_0_3, R.id.jimga_0_4),
                intArrayOf(R.id.jimgb_0_0, R.id.jimgb_0_1, R.id.jimgb_0_2, R.id.jimgb_0_3, R.id.jimgb_0_4)),
            arrayOf(intArrayOf(R.id.jimga_1_0, R.id.jimga_1_1, R.id.jimga_1_2, R.id.jimga_1_3, R.id.jimga_1_4),
                intArrayOf(R.id.jimgb_1_0, R.id.jimgb_1_1, R.id.jimgb_1_2, R.id.jimgb_1_3, R.id.jimgb_1_4)),
        )
        private val COL = arrayOf(
            arrayOf(intArrayOf(R.id.jcola_0_0, R.id.jcola_0_1, R.id.jcola_0_2, R.id.jcola_0_3, R.id.jcola_0_4),
                intArrayOf(R.id.jcolb_0_0, R.id.jcolb_0_1, R.id.jcolb_0_2, R.id.jcolb_0_3, R.id.jcolb_0_4)),
            arrayOf(intArrayOf(R.id.jcola_1_0, R.id.jcola_1_1, R.id.jcola_1_2, R.id.jcola_1_3, R.id.jcola_1_4),
                intArrayOf(R.id.jcolb_1_0, R.id.jcolb_1_1, R.id.jcolb_1_2, R.id.jcolb_1_3, R.id.jcolb_1_4)),
        )
        private val TXT = arrayOf(
            arrayOf(intArrayOf(R.id.jtxta_0_0, R.id.jtxta_0_1, R.id.jtxta_0_2, R.id.jtxta_0_3, R.id.jtxta_0_4),
                intArrayOf(R.id.jtxtb_0_0, R.id.jtxtb_0_1, R.id.jtxtb_0_2, R.id.jtxtb_0_3, R.id.jtxtb_0_4)),
            arrayOf(intArrayOf(R.id.jtxta_1_0, R.id.jtxta_1_1, R.id.jtxta_1_2, R.id.jtxta_1_3, R.id.jtxta_1_4),
                intArrayOf(R.id.jtxtb_1_0, R.id.jtxtb_1_1, R.id.jtxtb_1_2, R.id.jtxtb_1_3, R.id.jtxtb_1_4)),
        )

        fun hasWidgets(ctx: Context): Boolean =
            AppWidgetManager.getInstance(ctx)
                .getAppWidgetIds(ComponentName(ctx, XbtWidget::class.java)).isNotEmpty()

        fun renderAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            for (id in mgr.getAppWidgetIds(ComponentName(ctx, XbtWidget::class.java))) render(ctx, mgr, id)
        }

        fun render(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val m = MarketFeed.cached(ctx)
            val fiat = Store(ctx).fiat
            val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Android 12+: the launcher picks the layout from the widget's real size.
                val jars = jarsStep(ctx, m)
                val (hugeH, tallH, xtallH) = blockThresholds(ctx.resources.configuration.fontScale)
                RemoteViews(mapOf(
                    SizeF(110f, 40f) to build(ctx, m, fiat, Size.SMALL),
                    SizeF(110f, SMALL2_MIN_HEIGHT_DP.toFloat()) to build(ctx, m, fiat, Size.SMALL2),
                    SizeF(FULL_MIN_WIDTH_DP.toFloat(), FULL_MIN_HEIGHT_DP.toFloat()) to build(ctx, m, fiat, Size.FULL),
                    SizeF(FULL_MIN_WIDTH_DP.toFloat(), LARGE_MIN_HEIGHT_DP.toFloat()) to build(ctx, m, fiat, Size.LARGE),
                    SizeF(FULL_MIN_WIDTH_DP.toFloat(), hugeH) to build(ctx, m, fiat, Size.HUGE, jars),
                    SizeF(FULL_MIN_WIDTH_DP.toFloat(), tallH) to build(ctx, m, fiat, Size.TALL, jars),
                    SizeF(FULL_MIN_WIDTH_DP.toFloat(), xtallH) to build(ctx, m, fiat, Size.XTALL, jars),
                ))
            } else {
                val o = mgr.getAppWidgetOptions(id)
                // In portrait a launcher lays the widget out minWidth wide and maxHeight high.
                val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110))
                val (hugeH, tallH, xtallH) = blockThresholds(ctx.resources.configuration.fontScale)
                val size = when {
                    w < FULL_MIN_WIDTH_DP || h < FULL_MIN_HEIGHT_DP -> if (h < SMALL2_MIN_HEIGHT_DP) Size.SMALL else Size.SMALL2
                    h >= xtallH -> Size.XTALL
                    h >= tallH -> Size.TALL
                    h >= hugeH -> Size.HUGE
                    h >= LARGE_MIN_HEIGHT_DP -> Size.LARGE
                    else -> Size.FULL
                }
                build(ctx, m, fiat, size, if (size == Size.HUGE || size == Size.TALL || size == Size.XTALL) jarsStep(ctx, m) else null)
            }
            mgr.updateAppWidget(id, views)
        }

        /**
         * What the cubes' row does on this render. [slide]: a newer block than the one drawn, so the
         * new row goes into the hidden copy ([child]) and slides in. Otherwise both copies get the
         * same row and the shown one stays put: re-showing a ViewFlipper's child replays its
         * animation, and whichever copy a launcher shows after rebuilding the widget is right.
         */
        private class JarsStep(val child: Int, val slide: Boolean, val limit: Long) {
            // One bitmap per block and size for the whole render, shared by every size of the widget
            // and both copies: RemoteViews sends a bitmap used many times only once.
            val small = HashMap<Long, android.graphics.Bitmap?>()
            var empty: android.graphics.Bitmap? = null
        }

        @Synchronized
        private fun jarsStep(ctx: Context, m: MarketData?): JarsStep? {
            val blocks = m?.recentBlocks ?: return null
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var child = p.getInt(KEY_CHILD, 0)
            val tip = blocks.first().height
            val drawn = p.getLong(KEY_TIP, 0L)
            val slide = drawn in 1 until tip
            if (slide) {
                child = 1 - child
                slidAt = System.currentTimeMillis()
            }
            if (drawn != tip) p.edit().putInt(KEY_CHILD, child).putLong(KEY_TIP, tip).apply()
            return JarsStep(child, slide, m.blockWeightLimit ?: 800_000L)
        }

        private fun smallCube(step: JarsStep, b: RecentBlock?): android.graphics.Bitmap? =
            if (b == null) step.empty ?: runCatching { CubeArt.single(null, CUBE_W, CUBE_H, step.limit) }.getOrNull().also { step.empty = it }
            else step.small.getOrPut(b.height) { runCatching { CubeArt.single(b, CUBE_W, CUBE_H, step.limit) }.getOrNull() }

        @Volatile private var i18nReady = false

        /** A block's lines: height, pool, grade, fees (when the server sends them) and how long ago. */
        private fun jarColumn(ctx: Context, b: RecentBlock, big: Boolean, inBtc: Boolean, nowS: Long): CharSequence {
            val t = SpannableStringBuilder()
            val ink = ctx.getColor(R.color.widget_ink)
            val start = t.length
            t.append(String.format(Locale.US, "%,d", b.height))
            t.setSpan(ForegroundColorSpan(ink), start, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            t.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (big) t.setSpan(android.text.style.RelativeSizeSpan(1.25f), start, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            t.append("\n").append(WidgetFormat.shortPool(b.pool, if (big) 24 else 11))
            t.append("\n")
            if (b.grade != null) colored(t, WidgetFormat.gradeText(b.grade, b.sewagePct), CubeArt.gradeColor(b.grade))
            else t.append(I18n.tr("not graded"))
            b.totalFees?.let { t.append("\n").append(WidgetFormat.fees(it, inBtc)) }
            if (b.time > 0) t.append("\n").append(I18n.tr(WidgetFormat.ago(maxOf(0L, nowS - b.time))))
            return t
        }

        /**
         * A block's tap: cesspool.lol's latest blocks (its home page, the row of the ~14 newest, so
         * the neighbours show) while the block is among them, else that block's own page. It asks
         * first, as every tap on the widget does.
         */
        private fun blockLink(ctx: Context, v: RemoteViews, id: Int, code: Int, b: RecentBlock, tip: Long) {
            val recent = tip - b.height < CESSPOOL_LATEST
            val url = if (recent) "https://cesspool.lol/" else b.url ?: "https://cesspool.lol/block/${b.height}/"
            val what = if (recent) "cesspool.lol's latest blocks, {0} among them".replace("{0}", String.format(Locale.US, "%,d", b.height))
                else "Block {0} on cesspool.lol".replace("{0}", String.format(Locale.US, "%,d", b.height))
            v.setOnClickPendingIntent(id, PendingIntent.getActivity(ctx, code,
                Intent(ctx, WidgetOpenActivity::class.java)
                    .putExtra(WidgetOpenActivity.EXTRA_TARGET, WidgetOpenActivity.TARGET_URL)
                    .putExtra(WidgetOpenActivity.EXTRA_WHAT, what)
                    .putExtra(WidgetOpenActivity.EXTRA_TITLE, if (recent) "Open cesspool.lol's latest blocks?"
                        else "Open block {0} on cesspool.lol?".replace("{0}", String.format(Locale.US, "%,d", b.height)))
                    .putExtra(WidgetOpenActivity.EXTRA_URL, url)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }

        /** How many of the newest blocks cesspool.lol's home page shows. */
        private const val CESSPOOL_LATEST = 14

        /**
         * The blocks, newest first: one row of five ([Size.HUGE]), two rows of five ([Size.TALL]),
         * and the same two rows with bigger cubes and lines when the widget fills the screen
         * ([Size.XTALL]). A new block slides each row one cube to the right: the animation moves a
         * whole copy of the rows (RemoteViews can't move one cube from a row into the next), so the
         * cube leaving row 1 on the right is the one that appears at the start of row 2.
         */
        private fun jarsRows(ctx: Context, v: RemoteViews, m: MarketData?, step: JarsStep?, size: Size) {
            val blocks = m?.recentBlocks
            if (step == null || blocks == null) { v.setViewVisibility(R.id.jars_box, View.GONE); return }
            if (!i18nReady) { runCatching { I18n.init(ctx) }; i18nReady = true }
            v.setViewVisibility(R.id.jars_box, View.VISIBLE)
            // The fees in the unit the balance shows (the sats/BTC switch).
            val inBtc = ctx.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE).getBoolean("balance_in_btc", false)
            val nowS = System.currentTimeMillis() / 1000
            val rows = if (size == Size.HUGE) 1 else 2
            val big = size == Size.XTALL
            // During a slide only the incoming copy is written: the outgoing one is still moving.
            val copies = if (step.slide || System.currentTimeMillis() - slidAt < SLIDE_MS) listOf(step.child) else listOf(0, 1)
            for (k in copies) {
                v.setViewVisibility(ROW_B[k], if (rows == 2) View.VISIBLE else View.GONE)
                for (r in 0 until rows) for (i in 0 until ROW) {
                    val b = blocks.getOrNull(r * ROW + i)
                    val img = IMG[k][r][i]
                    smallCube(step, b)?.let { v.setImageViewBitmap(img, it) }
                    // Android 12+: the cube's height per size (older ones keep the layout's).
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) v.setViewLayoutHeight(img,
                        if (big) CUBE_DP_BIG else CUBE_DP_SMALL, android.util.TypedValue.COMPLEX_UNIT_DIP)
                    val txt = TXT[k][r][i]
                    v.setTextViewTextSize(txt, android.util.TypedValue.COMPLEX_UNIT_SP, if (big) 10.5f else 9f)
                    v.setTextViewText(txt, if (b == null) "" else jarColumn(ctx, b, false, inBtc, nowS))
                    // The whole column (cube and lines) opens the block: a tap on the cube alone used
                    // to fall through to the widget's own tap, which opens the wallet.
                    if (b != null) blockLink(ctx, v, COL[k][r][i], 40 + k * 10 + r * ROW + i, b, blocks.first().height)
                }
            }
            if (step.slide) v.setDisplayedChild(R.id.jars_flipper, step.child)
        }

        /**
         * CALC opens the converter straight away (Kilombino TG 19566): a button that says what it does needs no
         * "open this?" question, and it is there even at the widget's smallest size.
         */
        private fun calc(ctx: Context, v: RemoteViews, id: Int) = v.setOnClickPendingIntent(id, PendingIntent.getActivity(ctx, 2,
            Intent(ctx, com.kilombino.pyblockwatch.ui.ConverterActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))

        private fun build(ctx: Context, m: MarketData?, fiat: String, size: Size, jars: JarsStep? = null): RemoteViews {
            val v = RemoteViews(ctx.packageName, when (size) {
                Size.SMALL, Size.SMALL2 -> R.layout.widget_small
                Size.FULL -> R.layout.widget_full
                Size.LARGE, Size.HUGE, Size.TALL, Size.XTALL -> R.layout.widget_large
            })
            // Every tap asks first what it opens (WidgetOpenActivity): the wallet elsewhere on the
            // widget, the converter, or the page where a figure can be checked — the exchange for
            // prices, the explorer for the chain, the rental market for hashrate prices. The round
            // arrow asks for fresh data.
            fun ask(id: Int, code: Int, target: String, what: String = "", url: String? = null) =
                v.setOnClickPendingIntent(id, PendingIntent.getActivity(ctx, code,
                    Intent(ctx, WidgetOpenActivity::class.java)
                        .putExtra(WidgetOpenActivity.EXTRA_TARGET, target)
                        .putExtra(WidgetOpenActivity.EXTRA_WHAT, what)
                        .putExtra(WidgetOpenActivity.EXTRA_URL, url)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            var code = 10
            fun link(id: Int, what: String, url: String) = ask(id, code++, WidgetOpenActivity.TARGET_URL, what, url)
            ask(R.id.root, 0, WidgetOpenActivity.TARGET_APP)
            // The exchange the price comes from: NonKYC (Neoxa closed), USDT and BTC pairs.
            val trade = "https://nonkyc.io/market/"
            val explorer = "https://${MarketFeed.SOURCE}"
            val graph = "$explorer/graphs/mining/hashrate-difficulty"
            link(R.id.price, "The price, on the exchange it comes from", trade + "XBT_USDT")
            link(R.id.change, "The price, on the exchange it comes from", trade + "XBT_USDT")
            if (size != Size.SMALL && size != Size.SMALL2) {
                link(R.id.range, "The price, on the exchange it comes from", trade + "XBT_USDT")
                link(R.id.poolsats, "The price in Poolsats, on the exchange it comes from", trade + "XBT_BTC")
                link(R.id.poolsats_change, "The price in Poolsats, on the exchange it comes from", trade + "XBT_BTC")
                link(R.id.hashrate, "Hashrate and difficulty, on the explorer", graph)
                link(R.id.diff_row, "Hashrate and difficulty, on the explorer", graph)
                link(R.id.block, "The latest block, on the explorer", m?.height?.let { "$explorer/block/$it" } ?: explorer)
            }
            if (size == Size.LARGE || size == Size.HUGE || size == Size.TALL || size == Size.XTALL || size == Size.XTALL) {
                link(R.id.diff_next_row, "Hashrate and difficulty, on the explorer", graph)
                link(R.id.earns, "Mining, on the explorer", "$explorer/mining")
                link(R.id.kwh, "Mining, on the explorer", "$explorer/mining")
                link(R.id.ysh, "YSH, the explorer's tool", "$explorer/es/tools/ysh")
                link(R.id.chain, "The chain, on the explorer", explorer)
                link(R.id.rent, "Hashrate rental prices, on MiningRigRentals", "https://www.miningrigrentals.com/rigs/blake2b")
                // CALC sits in the header at every large size (it used to be a big button at the bottom).
                calc(ctx, v, R.id.convert_small)
                v.setViewVisibility(R.id.convert, View.GONE)
            } else if (size == Size.SMALL2) {
                // Two rows: the coin is back and CALC goes by the 24h change.
                calc(ctx, v, R.id.calc2)
                v.setViewVisibility(R.id.calc, View.GONE); v.setViewVisibility(R.id.calc2, View.VISIBLE)
                v.setViewVisibility(R.id.coin, View.VISIBLE)
            } else if (size == Size.SMALL) {
                // One row (the smallest widget): CALC beside the price, the coin left out to make room for it.
                calc(ctx, v, R.id.calc)
                v.setViewVisibility(R.id.calc, View.VISIBLE); v.setViewVisibility(R.id.calc2, View.GONE)
                v.setViewVisibility(R.id.coin, View.GONE)
            } else calc(ctx, v, R.id.calc)
            if (nextTickElapsed > android.os.SystemClock.elapsedRealtime()) {
                v.setChronometer(R.id.countdown, nextTickElapsed, null, true)
                v.setChronometerCountDown(R.id.countdown, true)
                v.setViewVisibility(R.id.countdown, View.VISIBLE)
            } else v.setViewVisibility(R.id.countdown, View.GONE)
            v.setOnClickPendingIntent(R.id.refresh, PendingIntent.getBroadcast(
                ctx, 1, Intent(ctx, XbtWidget::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            v.setViewVisibility(R.id.refresh_icon, if (spinning) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.refresh_spin, if (spinning) View.VISIBLE else View.GONE)

            val sym = fiat
            val px = m?.xbtIn(fiat)
            // High/low and the mining figures come in USD; convert with the same rate as the price
            // (none for a currency whose rate is missing: those show "–" rather than dollars).
            val rate = m?.perUsd(fiat) ?: Double.NaN
            v.setTextViewText(R.id.price, money(sym, px))
            val ch = m?.changePct
            v.setTextViewText(R.id.change, if (ch == null) (if (m == null) "Loading…" else "")
                else changeText(ch) + " 24h")
            v.setTextColor(R.id.change, ctx.getColor(changeColor(ch)))
            if (size == Size.SMALL || size == Size.SMALL2) return v

            v.setTextViewText(R.id.poolsats, m?.xbtPoolsats?.let { String.format(Locale.US, "%,d Poolsats", it) } ?: "–")
            val pch = m?.poolsatsChangePct
            v.setTextViewText(R.id.poolsats_change, if (pch == null) "" else changeText(pch) + " 24h")
            v.setTextColor(R.id.poolsats_change, ctx.getColor(changeColor(pch)))
            v.setTextViewText(R.id.hashrate, m?.networkHashps?.let { hashrate(it) } ?: "–")
            difficultyRows(ctx, v, m, compact = size == Size.FULL)
            v.setTextViewText(R.id.range,
                if (m?.low24Usd == null || m.high24Usd == null) "–"
                else "${money(sym, m.low24Usd * rate)} – ${money(sym, m.high24Usd * rate)}")
            v.setTextViewText(R.id.block, m?.height?.let { String.format(Locale.US, "#%,d", it) } ?: "–")
            v.setTextViewText(R.id.updated, if (m == null) MarketFeed.SOURCE else {
                val t = DateFormat.getTimeInstance(DateFormat.MEDIUM, Locale.US).format(Date(m.fetchedMs))
                // Fully expanded, the cubes' grades are credited here (cesspool.lol asks for it).
                MarketFeed.SOURCE + (if ((size == Size.HUGE || size == Size.TALL || size == Size.XTALL) && m.recentBlocks != null) " · grades cesspool.lol" else "") +
                    " · " + (if (MarketFeed.isStale(m)) "⚠ last data $t" else "updated $t")
            })
            if (size == Size.LARGE || size == Size.HUGE || size == Size.TALL || size == Size.XTALL || size == Size.XTALL) {
                // What it takes to get into our spam-free next block, and how many it holds.
                val fee = WidgetFormat.feeRow(m?.cleanFee, m?.cleanFeeFull, m?.minRelayFee, m?.cleanBlockTxs)
                v.setViewVisibility(R.id.fee_row, if (fee == null) View.GONE else View.VISIBLE)
                if (fee != null) {
                    if (!i18nReady) { runCatching { I18n.init(ctx) }; i18nReady = true }
                    v.setTextViewText(R.id.fee, I18n.tr(fee))
                    link(R.id.fee_row, "Fees, on the explorer", explorer)
                }
                jarsRows(ctx, v, m, if (size == Size.HUGE || size == Size.TALL || size == Size.XTALL) jars else null, size)
                v.setTextViewText(R.id.earns, m?.thsXbtDay?.let {
                    String.format(Locale.US, "%.4f BTC/d", it) + (m.thsUsdDay?.let { u -> " · " + money(sym, u * rate) } ?: "")
                } ?: "–")
                v.setTextViewText(R.id.rent, m?.rentPoolsatsPerThDay?.let {
                    String.format(Locale.US, "%,d Poolsats/d", it.roundToLong()) +
                        (m.rentUsdPerThDay?.let { u -> " · " + money(sym, u * rate) } ?: "")
                } ?: "–")
                v.setTextViewText(R.id.kwh, m?.kwhPerXbt?.let { String.format(Locale.US, "%,d kWh", it.roundToLong()) } ?: "–")
                v.setTextViewText(R.id.ysh, m?.yshValue?.let { String.format(Locale.US, "%.2f %s", it, m.yshUnit ?: "") } ?: "–")
                v.setTextViewText(R.id.chain, m?.chainSizeGB?.let { String.format(Locale.US, "%,.2f GB", it) } ?: "–")
            }
            return v
        }

        /**
         * Large widget: "Difficulty   5.09 G ▲10.0%  prev 4.63 G" and "Next in 66 blocks   ~5.93 G ▲16.6%".
         * Medium widget ([compact], no room for two rows): "Difficulty   5.09 G ▲10.0% → ~5.93 G ▲16.6%",
         * the last retarget's change standing for the previous period.
         * Changes are colored like the price's; nothing shows with an older server.
         */
        private fun difficultyRows(ctx: Context, v: RemoteViews, m: MarketData?, compact: Boolean) {
            val d = m?.difficulty
            v.setViewVisibility(R.id.diff_row, if (d == null) View.GONE else View.VISIBLE)
            if (d == null) {
                if (!compact) v.setViewVisibility(R.id.diff_next_row, View.GONE)
                return
            }
            val muted = ctx.getColor(R.color.widget_muted)
            val t = SpannableStringBuilder(WidgetFormat.difficultyNow(d))
            m.difficultyPrevChangePct?.let { c ->
                t.append(" ")
                colored(t, WidgetFormat.pct(c), ctx.getColor(changeColor(c)))
            }
            val next = m.difficultyNext
            if (compact) {
                if (next != null) {
                    colored(t, " → ", muted)
                    t.append(WidgetFormat.difficultyNext(next))
                    m.difficultyChangePct?.let { c ->
                        t.append(" ")
                        colored(t, WidgetFormat.pct(c), ctx.getColor(changeColor(c)))
                    }
                }
                v.setTextViewText(R.id.difficulty, t)
                return
            }
            m.difficultyPrev?.let { p ->
                t.append("  ")
                colored(t, WidgetFormat.difficultyPrev(p), muted)
            }
            v.setTextViewText(R.id.difficulty, t)
            v.setViewVisibility(R.id.diff_next_row, if (next == null) View.GONE else View.VISIBLE)
            if (next != null) {
                v.setTextViewText(R.id.diff_next_label, WidgetFormat.nextLabel(m.difficultyRemainingBlocks))
                val n = SpannableStringBuilder(WidgetFormat.difficultyNext(next))
                m.difficultyChangePct?.let { c ->
                    n.append(" ")
                    colored(n, WidgetFormat.pct(c), ctx.getColor(changeColor(c)))
                }
                v.setTextViewText(R.id.diff_next, n)
            }
        }

        private fun colored(b: SpannableStringBuilder, text: String, color: Int) {
            val start = b.length
            b.append(text)
            b.setSpan(ForegroundColorSpan(color), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        private fun changeText(pct: Double): String =
            (if (pct >= 0) "▲ " else "▼ ") + String.format(Locale.US, "%.2f%%", abs(pct))

        private fun changeColor(pct: Double?): Int = when {
            pct == null -> R.color.widget_muted
            pct >= 0 -> R.color.widget_up
            else -> R.color.widget_down
        }

        private fun hashrate(hps: Double): String {
            val units = listOf(1e18 to "EH/s", 1e15 to "PH/s", 1e12 to "TH/s", 1e9 to "GH/s")
            val (f, u) = units.firstOrNull { hps >= it.first } ?: (1.0 to "H/s")
            return String.format(Locale.US, "%.2f %s", hps / f, u)
        }

        /** [code]: the chosen currency; "–" with no value (or no rate to convert it). */
        private fun money(code: String, v: Double?): String =
            if (v == null || v.isNaN()) "–" else com.kilombino.pyblockwatch.data.Fiat.format(v, code)
    }
}
