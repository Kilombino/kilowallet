package com.kilombino.pyblockwatch.widget

import org.junit.Assert.assertTrue
import org.junit.Test

/** The heights from which the widget shows its blocks: in order, and growing with the font size. */
class WidgetSizesTest {
    @Test fun thresholdsInOrderAndScaleWithFont() {
        val (h1, t1, x1) = XbtWidget.blockThresholds(1f)
        assertTrue(h1 < t1 && t1 < x1)
        // One row needs ~475 dp at font scale 1: a widget ~430 dp tall shows no blocks rather than cut lines.
        assertTrue(h1 > 430f && h1 < 500f)
        val (h2, t2, x2) = XbtWidget.blockThresholds(1.3f)
        assertTrue(h2 > h1 && t2 > t1 && x2 > x1)
    }
}
