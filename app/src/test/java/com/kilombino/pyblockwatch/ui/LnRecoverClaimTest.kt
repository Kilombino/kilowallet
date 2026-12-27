package com.kilombino.pyblockwatch.ui

import com.kilombino.pyblockwatch.ln.LnOtherChain
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 1.8.3 (reported and patched for iOS by Russo, iOS publisher): SIGN AND SEND's approval belongs to the
 * exact review it was given on, claimed before the unlock, never to whatever review is on screen when
 * the unlock answers.
 */
class LnRecoverClaimTest {
    private val found = LnOtherChain.Found(emptyList(), emptyList(), emptyList(), 0, 0, 0)

    @Test fun aReplacementWithTheSameFindingsNeedsItsOwnApproval() {
        val old = LnRecoverPhase.Review(found)
        val replacement = LnRecoverPhase.Review(found)
        val phase = MutableStateFlow<LnRecoverPhase>(old)
        phase.value = replacement
        assertNull(phase.claimReview(old, "signing"))
        assertSame(replacement, phase.value)
        assertNotNull(phase.claimReview(replacement, "signing"))
        // Claimed once: a second tap does nothing.
        assertNull(phase.claimReview(replacement, "signing"))
    }

    @Test fun aStaleClaimCantTakeOverANewerOne() {
        val first = LnRecoverPhase.Review(found)
        val phase = MutableStateFlow<LnRecoverPhase>(first)
        val stale = phase.claimReview(first, "signing")!!
        // The panel closed (reset), then a new review with the same text and coins.
        phase.value = LnRecoverPhase.Idle
        val next = LnRecoverPhase.Review(found)
        phase.value = next
        val current = phase.claimReview(next, "signing")!!
        assertFalse(phase.compareAndSet(stale, LnRecoverPhase.Busy("signing for Spamcoin…")))
        assertSame(current, phase.value)
    }

    @Test fun aResetDropsALateScanResult() {
        val scanning = LnRecoverPhase.Busy("looking at the node's addresses…")
        val phase = MutableStateFlow<LnRecoverPhase>(scanning)
        phase.value = LnRecoverPhase.Idle
        // What the scan finds after the reset does not come back on screen.
        assertFalse(phase.compareAndSet(scanning, LnRecoverPhase.Review(found)))
        assertSame(LnRecoverPhase.Idle, phase.value)
    }
}
