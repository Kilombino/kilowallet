package com.kilombino.pyblockwatch.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.8.1: the in-app updater installs only an APK signed with Kilowallet's release certificate. */
class ReleaseCertTest {
    private val release = "b8d7ad679fbfbe39f5640bce01d675347f52b27b7ae6f3731d2ad982c92ef135"

    @Test fun onlyTheReleaseCertificate() {
        assertTrue(ReleaseCert.signedByRelease(setOf(release)))
        assertTrue(ReleaseCert.signedByRelease(setOf(release.uppercase())))
        assertFalse(ReleaseCert.signedByRelease(emptySet()))
        assertFalse(ReleaseCert.signedByRelease(setOf("00".repeat(32))))
        // Signed with ours and another one too: not ours alone.
        assertFalse(ReleaseCert.signedByRelease(setOf(release, "11".repeat(32))))
    }
}
