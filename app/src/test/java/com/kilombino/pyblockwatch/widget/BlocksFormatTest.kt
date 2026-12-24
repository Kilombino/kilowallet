package com.kilombino.pyblockwatch.widget

import com.kilombino.pyblockwatch.data.RecentBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The large widget's jars and fee row, as text and levels. */
class BlocksFormatTest {

    private fun block(weight: Long, sewage: Double?, grade: String?) =
        RecentBlock(987397, "00", 0, 600, weight, 798, null, weight / 8000.0, "Kilombino", grade, null, sewage, null)

    private fun lv(b: RecentBlock) = WidgetFormat.jarLevels(b.weight, b.sewagePct, 800_000)

    @Test fun grades() {
        assertEquals("PRISTINE", WidgetFormat.gradeText("pristine", 0.0))
        assertEquals("FOUL 1.6%", WidgetFormat.gradeText("foul", 1.5769))
        assertEquals("TAINTED <0.1%", WidgetFormat.gradeText("tainted", 0.04))
        assertEquals("RAW 12.0%", WidgetFormat.gradeText("raw", 12.0))
    }

    @Test fun intervals() {
        assertEquals("45 s", WidgetFormat.interval(45))
        assertEquals("12 min", WidgetFormat.interval(12 * 60 + 59))
        assertEquals("1 h 05", WidgetFormat.interval(3900))
        assertEquals("2 d 3 h", WidgetFormat.interval(2 * 86_400 + 3 * 3600 + 10))
        assertEquals("–", WidgetFormat.interval(-20))
    }

    @Test fun feeRow() {
        assertEquals("0.99 sat/vB · fits 222 txs", WidgetFormat.feeRow(0.99, true, 0.1, 222))
        // Room for every clean transaction: the relay minimum is enough.
        assertEquals("0.10 sat/vB · fits 1,204 txs", WidgetFormat.feeRow(0.5, false, 0.1, 1204))
        assertEquals("3 sat/vB", WidgetFormat.feeRow(3.01, true, null, null))
        assertNull(WidgetFormat.feeRow(null, null, null, 222))
    }

    @Test fun agoAndFees() {
        assertEquals("just now", WidgetFormat.ago(20))
        assertEquals("7 min ago", WidgetFormat.ago(7 * 60 + 30))
        assertEquals("54 min ago", WidgetFormat.ago(54 * 60))
        assertEquals("2 h ago", WidgetFormat.ago(2 * 3600 + 100))
        assertEquals("100k sats", WidgetFormat.fees(100_200, false))
        assertEquals("237k sats", WidgetFormat.fees(236_800, false))
        assertEquals("850 sats", WidgetFormat.fees(850, false))
        assertEquals("1.24M sats", WidgetFormat.fees(1_240_000, false))
        assertEquals("0.00237 BTC", WidgetFormat.fees(236_800, true))
        assertEquals("0 sats", WidgetFormat.fees(0, false))
    }

    @Test fun pools() {
        assertEquals("Kilombino", WidgetFormat.shortPool("Kilombino"))
        assertEquals("DATUM mine…", WidgetFormat.shortPool("DATUM miner via Lazarus"))
        assertEquals("unknown", WidgetFormat.shortPool(null))
    }

    /** cesspool.lol's numbers: 685,611 WU is 85.7% of 800,000; a 1.6% sewage block 55.4% full. */
    @Test fun jarLevels() {
        val (full, sewage) = lv(block(685_611, 0.0, "pristine"))
        assertEquals(0.857, full.toDouble(), 0.001)
        assertEquals(0.0, sewage.toDouble(), 1e-9)
        val (f2, s2) = lv(block(443_273, 1.5769, "foul"))
        assertEquals(0.554, f2.toDouble(), 0.001)
        assertEquals(0.554 * 0.015769, s2.toDouble(), 0.0005)
        // Heavier than the limit (an older chain rule): a full jar, never more.
        assertEquals(1.0, lv(block(900_000, null, null)).first.toDouble(), 1e-9)
    }
}
