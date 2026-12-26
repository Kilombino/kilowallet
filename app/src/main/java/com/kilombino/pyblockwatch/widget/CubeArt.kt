package com.kilombino.pyblockwatch.widget

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.kilombino.pyblockwatch.data.RecentBlock

/**
 * The widget's row of recent blocks, each a glass cube in isometric view: filled with clear
 * water as high as the block is heavy (out of the consensus weight limit), a brown layer of
 * sewage floating on top as thick as its share of the block's weight, and the surface in the
 * grade's color. A home-screen widget can't draw, so the row is a bitmap.
 *
 * The newest block is on the left: when a block arrives the row slides one cube to the right.
 */
internal object CubeArt {

    /** Surface colors per grade: clear blue for pristine, darker browns the dirtier it gets. */
    fun gradeColor(grade: String?): Int = when (grade) {
        "pristine" -> 0xFFA8F0FF.toInt()
        "tainted" -> 0xFFC9B26A.toInt()
        "foul" -> 0xFFD9A441.toInt()
        "raw" -> 0xFFA8743A.toInt()
        else -> 0xFF9AA7AB.toInt()
    }

    /** One block's cube on its own bitmap ([b] null: an empty glass), standing on the bitmap's floor. */
    fun single(b: RecentBlock?, w: Int, h: Int, limit: Long): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cube(Canvas(bmp), CubeGeometry.inSlot(0f, w.toFloat(), h.toFloat()), b, limit)
        return bmp
    }

    private fun path(p: FloatArray) = Path().apply {
        moveTo(p[0], p[1]); var i = 2
        while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
        close()
    }

    // A fresh opaque paint each time: a shader is modulated by the paint's alpha, and a paint
    // left translucent by the glass would dim the water (beta1's jars looked almost empty).
    private fun solid(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
    private fun shaded(shader: Shader) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.shader = shader }
    private fun line(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; this.color = color; strokeWidth = width; strokeJoin = Paint.Join.ROUND
    }

    private fun cube(c: Canvas, g: CubeGeometry, b: RecentBlock?, limit: Long) {
        val e = g.edge
        // Soft shadow under the cube.
        val shadow = solid(0x88000000.toInt()).apply { maskFilter = BlurMaskFilter(e * 0.12f, BlurMaskFilter.Blur.NORMAL) }
        val base = g.rhombus(0f)
        c.drawOval(RectF(base[6] - e * 0.05f, base[1] + g.halfDepth * 0.55f, base[2] + e * 0.05f, base[5] + e * 0.10f), shadow)

        val outline = maxOf(1.2f, e * 0.025f)
        // The far edges, seen through the glass.
        val back = line(0x40D8EEF4, outline * 0.8f)
        val top = g.rhombus(1f)
        c.drawLine(base[0], base[1], base[2], base[3], back)
        c.drawLine(base[0], base[1], base[6], base[7], back)
        c.drawLine(base[0], base[1], top[0], top[1], back)
        // The glass of the far faces, faintly.
        c.drawPath(path(floatArrayOf(top[0], top[1], top[2], top[3], base[2], base[3], base[0], base[1])), solid(0x10FFFFFF))
        c.drawPath(path(floatArrayOf(top[0], top[1], top[6], top[7], base[6], base[7], base[0], base[1])), solid(0x14FFFFFF))

        if (b != null) {
            val (full, sewage) = WidgetFormat.jarLevels(b.weight, b.sewagePct, limit)
            val (waterTop, level) = CubeGeometry.levels(full, sewage, 2.5f / e)
            if (level > 0f) {
                // Water: everything that is not sewage. Left face lit, right face in shade.
                if (waterTop > 0f) {
                    val l = g.leftFace(0f, waterTop); val r = g.rightFace(0f, waterTop)
                    c.drawPath(path(l), shaded(LinearGradient(0f, l[1], 0f, l[5], 0xFF9CEBFF.toInt(), 0xFF4FC3EE.toInt(), Shader.TileMode.CLAMP)))
                    c.drawPath(path(r), shaded(LinearGradient(0f, r[3], 0f, r[5], 0xFF74DAF8.toInt(), 0xFF2FA6DA.toInt(), Shader.TileMode.CLAMP)))
                }
                // Sewage floating on it.
                if (level > waterTop) {
                    c.drawPath(path(g.leftFace(waterTop, level)), solid(0xFFA9773C.toInt()))
                    c.drawPath(path(g.rightFace(waterTop, level)), solid(0xFF80562A.toInt()))
                }
                // The surface, in the grade's color, with a light sheen toward the back.
                val s = g.rhombus(level)
                // Water's own clear surface, tinted by the grade: a block with a little sewage keeps
                // looking like water, its grade on the surface and its rim, not a slab of brown.
                c.drawPath(path(s), solid(0xFFC2F5FF.toInt()))
                if (b.grade != "pristine") c.drawPath(path(s), solid((gradeColor(b.grade) and 0x00FFFFFF) or
                    ((0x30 + (0x70 * minOf(1f, (b.sewagePct ?: 0.0).toFloat() / 10f))).toInt() shl 24)))
                c.drawPath(path(s), line((gradeColor(b.grade) and 0x00FFFFFF) or 0xE0000000.toInt(), outline * 1.1f))
                c.drawPath(path(s), shaded(LinearGradient(0f, s[1], 0f, s[5], 0x55FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)))
            }
        }

        // The near glass faces: a faint sheen, a highlight on the left, and the visible edges.
        val left = g.leftFace(0f, 1f); val right = g.rightFace(0f, 1f)
        c.drawPath(path(left), shaded(LinearGradient(left[0], 0f, left[2], 0f, 0x26FFFFFF, 0x08FFFFFF, Shader.TileMode.CLAMP)))
        c.drawPath(path(right), solid(0x0CFFFFFF))
        val edge = line(0xB0E4F4F8.toInt(), outline)
        c.drawPath(path(top), line(0xC0E8F6FA.toInt(), outline))
        c.drawPath(path(left), edge)
        c.drawPath(path(right), edge)
        // A glint along the front edge.
        c.drawLine(left[2], left[3] + e * 0.06f, left[4], left[5] - e * 0.06f, line(0x60FFFFFF, outline * 1.4f))
        if (b == null) c.drawPath(path(floatArrayOf(top[0], top[1], top[2], top[3], base[2], base[3], base[4], base[5], base[6], base[7], top[6], top[7])), solid(0x66101010))
    }
}
