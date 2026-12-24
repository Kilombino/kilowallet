package com.kilombino.pyblockwatch.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.kilombino.pyblockwatch.data.RecentBlock

/**
 * The widget's row of recent blocks, each drawn as a glass jar: filled as high as the block is
 * heavy (out of the consensus weight limit), clear water for everything that is not sewage and
 * a brown layer of sewage floating on it, as deep as its share of the block's weight. The
 * surface takes the grade's color. A home-screen widget can't draw, so the row is a bitmap.
 *
 * The newest block is on the left: when a block arrives the row slides one jar to the right.
 */
internal object JarArt {

    /** Surface colors per grade: clear blue for pristine, darker browns the dirtier it gets. */
    fun gradeColor(grade: String?): Int = when (grade) {
        "pristine" -> 0xFF8FE6FF.toInt()
        "tainted" -> 0xFFC9B26A.toInt()
        "foul" -> 0xFFD9A441.toInt()
        "raw" -> 0xFFA8743A.toInt()
        else -> 0xFF9AA7AB.toInt()
    }

    fun draw(blocks: List<RecentBlock>, slots: Int, w: Int, h: Int, limit: Long): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val slotW = w.toFloat() / slots
        for (i in 0 until slots) {
            val left = i * slotW
            jar(c, RectF(left + slotW * 0.17f, h * 0.04f, left + slotW * 0.83f, h * 0.93f), blocks.getOrNull(i), limit)
        }
        return bmp
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun jar(c: Canvas, r: RectF, b: RecentBlock?, limit: Long) {
        val jw = r.width()
        val lidH = r.height() * 0.11f
        val neckH = r.height() * 0.05f
        val bodyTop = r.top + lidH + neckH
        val radius = jw * 0.2f

        // Shadow on the "shelf".
        fill.shader = null
        fill.color = 0x55000000
        c.drawOval(RectF(r.left + jw * 0.02f, r.bottom - jw * 0.06f, r.right - jw * 0.02f, r.bottom + jw * 0.08f), fill)

        // The body's outline: shoulders narrowing into the neck.
        val body = Path().apply {
            val neckIn = jw * 0.12f
            moveTo(r.left + neckIn, r.top + lidH)
            lineTo(r.right - neckIn, r.top + lidH)
            lineTo(r.right - neckIn, bodyTop - neckH * 0.2f)
            quadTo(r.right, bodyTop, r.right, bodyTop + radius)
            lineTo(r.right, r.bottom - radius)
            quadTo(r.right, r.bottom, r.right - radius, r.bottom)
            lineTo(r.left + radius, r.bottom)
            quadTo(r.left, r.bottom, r.left, r.bottom - radius)
            lineTo(r.left, bodyTop + radius)
            quadTo(r.left, bodyTop, r.left + neckIn, bodyTop - neckH * 0.2f)
            close()
        }

        // Glass.
        fill.color = 0x24FFFFFF
        c.drawPath(body, fill)

        if (b != null) {
            val (full, sewage) = WidgetFormat.jarLevels(b.weight, b.sewagePct, limit)
            // What is inside, from the bottom of the body up to the fill line (a block of
            // almost nothing still shows a film of water).
            val inner = r.bottom - bodyTop
            val level = r.bottom - maxOf(inner * full, if (full > 0f) 2.5f else 0f)
            val sewageTop = level
            val waterTop = if (sewage > 0f) minOf(r.bottom, level + maxOf(inner * sewage, 2.5f)) else level
            c.save()
            c.clipPath(body)
            // Water: everything that is not sewage.
            if (waterTop < r.bottom) {
                fill.shader = LinearGradient(0f, waterTop, 0f, r.bottom, 0xFF5CC6EC.toInt(), 0xFF1E6F9F.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(r.left, waterTop, r.right, r.bottom, fill)
                fill.shader = null
                // A few bubbles, the same ones for the same block.
                var seed = b.height * 2654435761L
                fill.color = 0x55FFFFFF
                repeat(4) {
                    seed = seed * 6364136223846793005L + 1442695040888963407L
                    val fx = ((seed ushr 33) % 1000) / 1000f
                    val fy = ((seed ushr 13) % 1000) / 1000f
                    val y = waterTop + (r.bottom - waterTop) * (0.15f + 0.75f * fy)
                    if (r.bottom - waterTop > jw * 0.15f) c.drawCircle(r.left + jw * (0.2f + 0.6f * fx), y, jw * 0.025f + jw * 0.02f * fx, fill)
                }
            }
            // Sewage floating on top.
            if (sewage > 0f) {
                fill.shader = LinearGradient(0f, sewageTop, 0f, waterTop, 0xFF9C6B33.toInt(), 0xFF6A4520.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(r.left, sewageTop, r.right, waterTop, fill)
                fill.shader = null
            }
            // The surface, in the grade's color.
            if (full > 0f) {
                val sh = maxOf(jw * 0.07f, 2f)
                fill.color = gradeColor(b.grade)
                c.drawRect(r.left, level, r.right, minOf(r.bottom, level + sh * 0.6f), fill)
                fill.color = 0x40FFFFFF
                c.drawRect(r.left, level, r.right, minOf(r.bottom, level + 1.5f), fill)
            }
            c.restore()
        }

        // Highlight streak and outline of the glass.
        fill.shader = LinearGradient(r.left, 0f, r.left + jw * 0.3f, 0f, 0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(r.left + jw * 0.08f, bodyTop + radius * 0.6f, r.left + jw * 0.26f, r.bottom - radius * 0.9f, fill)
        fill.shader = null
        stroke.strokeWidth = maxOf(1.5f, jw * 0.025f)
        stroke.color = 0x88D8E6EA.toInt()
        c.drawPath(body, stroke)

        // The lid: a metal band with a couple of threads.
        val lid = RectF(r.left + jw * 0.06f, r.top, r.right - jw * 0.06f, r.top + lidH)
        fill.shader = LinearGradient(lid.left, 0f, lid.right, 0f,
            intArrayOf(0xFF5A6066.toInt(), 0xFFB9C0C6.toInt(), 0xFF6B7178.toInt(), 0xFF40454A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRoundRect(lid, lidH * 0.25f, lidH * 0.25f, fill)
        fill.shader = null
        stroke.strokeWidth = maxOf(1f, lidH * 0.07f)
        stroke.color = 0x66000000
        for (k in 1..2) {
            val y = lid.top + lidH * k / 3f
            c.drawLine(lid.left + 2f, y, lid.right - 2f, y, stroke)
        }
        if (b == null) {
            // An empty place on the shelf: just the glass, dimmed.
            fill.color = Color.argb(90, 10, 10, 10)
            c.drawPath(body, fill)
        }
    }
}
