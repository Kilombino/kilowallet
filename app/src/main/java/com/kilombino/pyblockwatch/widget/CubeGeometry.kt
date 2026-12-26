package com.kilombino.pyblockwatch.widget

import kotlin.math.sqrt

/**
 * Where things go in one isometric glass cube of the widget's block row (no Android types, so
 * it can be tested). The cube's vertical edges are [edge] long; seen in isometric view its top is
 * a rhombus [halfWidth] to each side and [halfDepth] up and down. Levels are fractions of the
 * inner height: a block 24.6% full has its water column exactly 24.6% of the edge.
 */
internal class CubeGeometry(val cx: Float, val top: Float, val edge: Float) {
    val halfWidth = edge * sqrt(3f) / 2f
    val halfDepth = edge / 2f

    /** The four corners of the horizontal rhombus at [level] (0 = bottom, 1 = top): back, right, front, left. */
    fun rhombus(level: Float): FloatArray {
        val y = top + edge * (1f - level)
        return floatArrayOf(cx, y, cx + halfWidth, y + halfDepth, cx, y + 2 * halfDepth, cx - halfWidth, y + halfDepth)
    }

    /** The visible left face between two levels: left-top, front-top, front-bottom, left-bottom. */
    fun leftFace(from: Float, to: Float): FloatArray {
        val a = rhombus(to); val b = rhombus(from)
        return floatArrayOf(a[6], a[7], a[4], a[5], b[4], b[5], b[6], b[7])
    }

    /** The visible right face between two levels: front-top, right-top, right-bottom, front-bottom. */
    fun rightFace(from: Float, to: Float): FloatArray {
        val a = rhombus(to); val b = rhombus(from)
        return floatArrayOf(a[4], a[5], a[2], a[3], b[2], b[3], b[4], b[5])
    }

    /** Bottom of the drawing (the front-bottom corner). */
    val bottom: Float get() = top + edge + 2 * halfDepth

    companion object {
        /**
         * Levels of the contents: water from 0 to [waterTop], sewage from there to [full]; a sliver
         * that would not show at all gets [minSliver] of the edge.
         */
        fun levels(full: Float, sewageOfCube: Float, minSliver: Float): Pair<Float, Float> {
            val f = full.coerceIn(0f, 1f)
            if (f <= 0f) return 0f to 0f
            // A block that weighs almost nothing still shows a film of water.
            val shownFull = maxOf(f, minSliver)
            if (sewageOfCube <= 0f) return shownFull to shownFull
            // Sewage keeps its share of what is shown (4.6% of a 4.9% block is a hairline), seen
            // at least as a hairline, and never more than half of a small block.
            val share = (sewageOfCube / f).coerceIn(0f, 1f)
            val hair = minSliver * 0.4f
            val s = maxOf(shownFull * share, hair).coerceAtMost(if (share < 0.5f) shownFull * 0.5f else shownFull)
            return (shownFull - s) to shownFull
        }

        /** The cube that fits a slot [slotW] wide and [h] high, standing on the slot's bottom (room left for its shadow). */
        fun inSlot(left: Float, slotW: Float, h: Float): CubeGeometry {
            val byWidth = slotW * 0.80f / sqrt(3f)
            val byHeight = h * 0.90f / 2f
            val e = minOf(byWidth, byHeight)
            return CubeGeometry(left + slotW / 2f, h * 0.95f - 2 * e, e)
        }
    }
}
