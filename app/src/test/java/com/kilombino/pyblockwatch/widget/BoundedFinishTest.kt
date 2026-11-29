package com.kilombino.pyblockwatch.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The widget's broadcast is handed back in time even when the refresh hangs (the ANR at 10 s). */
class BoundedFinishTest {
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private val schedule: (Long, Runnable) -> Unit = { ms, r -> timer.schedule(r, ms, TimeUnit.MILLISECONDS) }

    @Test fun slowWorkIsLetGoAtTheDeadlineAndFinishesOnce() {
        val finishes = AtomicInteger(); val finishedAt = CountDownLatch(1); val workDone = CountDownLatch(1)
        val t0 = System.nanoTime()
        var tookMs = 0L
        BoundedFinish.start(work = { Thread.sleep(1_500); workDone.countDown() },
            finish = { finishes.incrementAndGet(); tookMs = (System.nanoTime() - t0) / 1_000_000; finishedAt.countDown() },
            schedule = schedule, budgetMs = 200)
        assertTrue(finishedAt.await(1, TimeUnit.SECONDS))
        assertTrue("finished after $tookMs ms", tookMs in 150..1_000)
        assertTrue(workDone.await(3, TimeUnit.SECONDS))   // the work still ran to its end
        Thread.sleep(100)
        assertEquals(1, finishes.get())                   // and did not finish the broadcast twice
    }

    @Test fun quickWorkFinishesRightAwayAndOnce() {
        val finishes = AtomicInteger(); val latch = CountDownLatch(1)
        BoundedFinish.start(work = {}, finish = { finishes.incrementAndGet(); latch.countDown() }, schedule = schedule, budgetMs = 300)
        assertTrue(latch.await(200, TimeUnit.MILLISECONDS))
        Thread.sleep(400)                                 // past the deadline: no second finish
        assertEquals(1, finishes.get())
    }

    @Test fun failingWorkStillFinishes() {
        val latch = CountDownLatch(1)
        BoundedFinish.start(work = { throw IllegalStateException("network") }, finish = { latch.countDown() }, schedule = schedule, budgetMs = 5_000)
        assertTrue(latch.await(1, TimeUnit.SECONDS))
    }

    @Test fun budgetIsUnderAndroidsTenSeconds() = assertTrue(BoundedFinish.BUDGET_MS <= 8_000)
}
