package com.kilombino.pyblockwatch

import com.kilombino.pyblockwatch.data.UpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    @Test fun versions() {
        assertTrue(UpdateCheck.isNewer("v0.20.0", "0.19.0"))
        assertTrue(UpdateCheck.isNewer("v0.20.0", "0.20.0-beta3"))   // the final beats its betas
        assertFalse(UpdateCheck.isNewer("v0.19.0", "0.20.0-beta3"))
        assertFalse(UpdateCheck.isNewer("v0.20.0", "0.20.0"))
        assertTrue(UpdateCheck.isNewer("v0.20.1", "0.20.0"))
        // The ROBLO beta is not a pre-release of its base: the plain 1.6.1 is not offered to it.
        assertFalse(UpdateCheck.isNewer("v1.6.1", "1.6.1-roblo"))
        assertFalse(UpdateCheck.isNewer("v1.6.1", "1.6.1-roblo2"))
        assertFalse(UpdateCheck.isNewer("v1.6.1", "1.6.1-roblo3"))
        assertFalse(UpdateCheck.isNewer("v1.6.0", "1.6.1-roblo"))
        assertTrue(UpdateCheck.isNewer("v1.6.2", "1.6.1-roblo"))
        assertTrue(UpdateCheck.isNewer("v1.0.0", "0.99.9"))
        assertFalse(UpdateCheck.isNewer("v0.9.0", "0.10.0"))
    }

    /** The app and the background watcher both look at startup: GitHub is asked once. */
    @Test fun startupAsksOnce() {
        var calls = 0; var t = 1_000_000L
        UpdateCheck.reset(); UpdateCheck.clock = { t }
        UpdateCheck.fetch = { calls++; UpdateCheck.Outcome.UpToDate }
        try {
            // Two callers at the same moment (activity + watcher threads).
            val ths = (1..2).map { Thread { UpdateCheck.outcome("1.6.6") } }
            ths.forEach { it.start() }; ths.forEach { it.join() }
            t += 28_000; UpdateCheck.check("1.6.6")          // the watcher 28 s later (21:53:40 / 21:54:08)
            assertEquals(1, calls)
            UpdateCheck.outcome("1.6.6", fresh = true)       // CHECK NOW always asks
            assertEquals(2, calls)
            t += UpdateCheck.REUSE_MS; UpdateCheck.outcome("1.6.6")   // 5-minute loop asks again
            assertEquals(3, calls)
            UpdateCheck.outcome("1.6.7")                     // another installed version asks
            assertEquals(4, calls)
            UpdateCheck.fetch = { calls++; UpdateCheck.Outcome.Unreachable }
            t += UpdateCheck.REUSE_MS; UpdateCheck.outcome("1.6.7"); UpdateCheck.outcome("1.6.7")
            assertEquals(6, calls)                           // "no answer" is not reused
        } finally {
            UpdateCheck.reset()
        }
    }
}
