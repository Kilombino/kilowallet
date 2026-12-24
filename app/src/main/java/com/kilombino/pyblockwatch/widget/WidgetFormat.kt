package com.kilombino.pyblockwatch.widget

import java.util.Locale
import kotlin.math.abs

/** Plain-text pieces of the widget, kept apart from RemoteViews so they can be unit tested. */
internal object WidgetFormat {

    private val SI = listOf(1e18 to "E", 1e15 to "P", 1e12 to "T", 1e9 to "G", 1e6 to "M", 1e3 to "k")

    private fun unit(d: Double): Pair<Double, String> = SI.firstOrNull { d >= it.first } ?: (1.0 to "")

    private fun number(d: Double, f: Double): String {
        val x = d / f
        return when {
            x >= 100 -> String.format(Locale.US, "%.0f", x)
            x >= 10 -> String.format(Locale.US, "%.1f", x)
            else -> String.format(Locale.US, "%.2f", x)
        }
    }

    /** A difficulty with a metric prefix: 5086468190 -> "5.09 G". */
    fun difficulty(d: Double): String {
        val (f, u) = unit(d)
        val num = number(d, f)
        return if (u.isEmpty()) num else "$num $u"
    }

    /** A change in percent with an arrow, one decimal: 16.592 -> "▲16.6%". */
    fun pct(p: Double): String =
        (if (p >= 0) "▲" else "▼") + String.format(Locale.US, "%.1f%%", abs(p))

    /** The "now" part of the difficulty row. */
    fun difficultyNow(d: Double): String = difficulty(d)

    /** The previous period's difficulty, shown after the current one. */
    fun difficultyPrev(d: Double): String = "prev " + difficulty(d)

    /** The estimate after the next retarget, without its change: "~5.93 G". */
    fun difficultyNext(d: Double): String = "~" + difficulty(d)

    /** Label of the estimate row: "Next in 66 blocks". */
    fun nextLabel(blocks: Long?): String = when {
        blocks == null || blocks <= 0 -> "Next (est.)"
        blocks == 1L -> "Next in 1 block"
        else -> String.format(Locale.US, "Next in %,d blocks", blocks)
    }

    /** "FOUL 1.6%" (the grade in capitals and the block's sewage share); "PRISTINE" alone. */
    fun gradeText(grade: String, sewagePct: Double?): String {
        val g = grade.uppercase(Locale.US)
        if (grade == "pristine" || sewagePct == null) return g
        return g + " " + (if (sewagePct < 0.1 && sewagePct > 0) "<0.1%" else String.format(Locale.US, "%.1f%%", sewagePct))
    }

    /** Time between two blocks: "45 s", "12 min", "1 h 05", "2 d 3 h"; "–" when negative (clock skew). */
    fun interval(s: Long): String = when {
        s < 0 -> "–"
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min"
        s < 86_400 -> String.format(Locale.US, "%d h %02d", s / 3600, (s % 3600) / 60)
        else -> "${s / 86_400} d ${(s % 86_400) / 3600} h"
    }

    /** A fee rate: "0.99", "1.2", "15" (sat/vB, without the unit). */
    fun feeRate(v: Double): String = when {
        v < 1 -> String.format(Locale.US, "%.2f", v)
        v < 10 -> String.format(Locale.US, "%.1f", v).removeSuffix(".0")
        else -> String.format(Locale.US, "%.0f", v)
    }

    /** The widget's fee row: "1.2 sat/vB" or "1.2 · clean 0.99 sat/vB" (any rate fits: "clean: any"). */
    fun feeRow(normal: Double?, clean: Double?, cleanFull: Boolean?): String? {
        val c = when {
            clean == null -> null
            cleanFull == false -> "clean: any fee fits"
            else -> "clean " + feeRate(clean)
        }
        return when {
            normal == null && c == null -> null
            normal == null -> "$c" + if (cleanFull == false) "" else " sat/vB"
            c == null -> feeRate(normal) + " sat/vB"
            cleanFull == false -> feeRate(normal) + " sat/vB · " + c
            else -> feeRate(normal) + " · " + c + " sat/vB"
        }
    }

    /** A pool's name short enough for a jar's column: "DATUM miner via Lazarus" -> "DATUM miner…". */
    fun shortPool(name: String?, max: Int = 11): String {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return "unknown"
        return if (n.length <= max) n else n.take(max - 1).trimEnd() + "…"
    }

    /** How high a jar is filled (0..1, weight out of [limit]) and how much of the jar is sewage. */
    fun jarLevels(weight: Long, sewagePct: Double?, limit: Long): Pair<Float, Float> {
        val full = (weight.toDouble() / limit.coerceAtLeast(1)).coerceIn(0.0, 1.0).toFloat()
        val sewage = ((sewagePct ?: 0.0) / 100.0).coerceIn(0.0, 1.0).toFloat() * full
        return full to sewage
    }
}
