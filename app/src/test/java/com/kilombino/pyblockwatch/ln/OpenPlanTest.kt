package com.kilombino.pyblockwatch.ln

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.8.10: the confirmation before opening a channel (Kilombino TG 20273). */
class OpenPlanTest {
    private val p = "bc1p" + "x".repeat(58)
    private val q = "bc1q" + "x".repeat(38)

    @Test fun anAmountFromTickedCoinsConsolidatesTheRest() {
        val plan = OpenPlan.of(100_000, listOf(80_000L to p, 50_000L to q), emptyList(), 2)
        // 10.5 + 57.5 + 68 + 43 + 43 = 222 vB
        assertEquals(222, plan.vsize)
        assertEquals(444, plan.fee)
        assertEquals(100_000, plan.channel)
        assertEquals(130_000 - 100_000 - 444, plan.change)
        assertEquals(100_444, plan.leaving)
    }

    @Test fun noAmountPutsAllTheTickedCoinsInTheChannel() {
        val plan = OpenPlan.of(0, listOf(80_000L to p), emptyList(), 3)
        assertEquals(0, plan.change)
        // 10.5 + 57.5 + 43 = 111 vB
        assertEquals(333, plan.fee)
        assertEquals(80_000 - 333, plan.channel)
        assertEquals(80_000, plan.leaving)
    }

    @Test fun noneTickedTheNodeChoosesTheLargestFirst() {
        val plan = OpenPlan.of(60_000, emptyList(), listOf(10_000L to p, 70_000L to p, 30_000L to p), 1)
        assertTrue(plan.nodeChooses)
        assertEquals(listOf(70_000L), plan.inputs)
        assertEquals(60_000, plan.channel)
    }

    @Test fun dustChangeGoesToTheFee() {
        val plan = OpenPlan.of(79_700, listOf(80_000L to p), emptyList(), 1)
        assertEquals(0, plan.change)
        assertEquals(300, plan.fee)
    }
}
