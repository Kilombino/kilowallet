package com.kilombino.pyblockwatch.widget

import org.junit.Assert.assertEquals
import org.junit.Test

/** The cubes' fill: the water column is exactly the block's share of the inner height. */
class CubeGeometryTest {

    @Test fun fillMatchesThePercent() {
        val g = CubeGeometry(64f, 10f, 60f)
        val (waterTop, level) = CubeGeometry.levels(0.246f, 0f, 0.04f)
        assertEquals(0.246f, level, 1e-6f)
        assertEquals(level, waterTop, 1e-6f)
        // The surface's front corner is 24.6% of the edge above the front-bottom corner.
        val front = g.rhombus(level)[5]
        val bottom = g.rhombus(0f)[5]
        assertEquals(0.246f * 60f, bottom - front, 1e-3f)
        assertEquals(g.bottom, bottom, 1e-3f)
    }

    @Test fun sewageFloatsOnTop() {
        // 55.4% full, 1.58% of the weight sewage: a hairline (0.4 of the sliver), not more.
        val (waterTop, level) = CubeGeometry.levels(0.554f, 0.554f * 0.0158f, 0.04f)
        assertEquals(0.554f, level, 1e-6f)
        assertEquals(0.554f - 0.016f, waterTop, 1e-6f)
        val (w2, l2) = CubeGeometry.levels(0.9f, 0.3f, 0.04f)
        assertEquals(0.6f, w2, 1e-5f)
        assertEquals(0.9f, l2, 1e-6f)
    }

    /** Block 987,433: 4.9% full, 4.58% sewage. Mostly water, the sewage a hairline on top. */
    @Test fun tinyFoulBlockIsMostlyWater() {
        val (waterTop, level) = CubeGeometry.levels(0.049f, 0.049f * 0.0458f, 0.04f)
        assertEquals(0.049f, level, 1e-6f)
        assert(level - waterTop < waterTop) { "sewage ${level - waterTop} vs water $waterTop" }
    }

    @Test fun emptyAndTiny() {
        assertEquals(0f to 0f, CubeGeometry.levels(0f, 0f, 0.04f))
        assertEquals(0.04f, CubeGeometry.levels(0.01f, 0f, 0.04f).second, 1e-6f)
    }

    @Test fun cubeFitsItsSlot() {
        val g = CubeGeometry.inSlot(0f, 128f, 140f)
        assertEquals(64f, g.cx, 1e-4f)
        assert(g.cx - g.halfWidth >= 0f && g.cx + g.halfWidth <= 128f)
        assert(g.top >= 0f && g.bottom <= 140f)
    }
}
