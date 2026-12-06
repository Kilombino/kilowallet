package com.kilombino.kilowallet.desktop

import com.kilombino.pyblockwatch.data.UpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The desktop updater trusts only sums signed by the pinned release key (made by packaging/sign-release.py). */
class UpdateCheckTest {
    private val sums = "e80b71cd14d3cbd65f4173abcbfcf01a545dbca32a72d575108b553a648cc96f  Kilowallet-9.9.9-x86_64.AppImage\n"
    private val sig = "200949c9bfe91f4499c362138b2b5574e970bcf9767f3fdc8099872d5d9563da0faeae9f0dd3ce95216c6fb62db9eaa731c8fd164459e0913de9a077d3046ea5"

    @Test fun signedSumsGiveTheHash() =
        assertEquals("e80b71cd14d3cbd65f4173abcbfcf01a545dbca32a72d575108b553a648cc96f",
            UpdateCheck.signedHash(sums, sig, "Kilowallet-9.9.9-x86_64.AppImage"))

    @Test fun aChangedSumsFileIsRefused() {
        assertNull(UpdateCheck.signedHash(sums.replace("e80b", "e80c"), sig, "Kilowallet-9.9.9-x86_64.AppImage"))
        assertNull(UpdateCheck.signedHash(sums, sig.replaceRange(0, 2, "21"), "Kilowallet-9.9.9-x86_64.AppImage"))
        assertNull(UpdateCheck.signedHash(sums, sig, "Kilowallet-9.9.8-x86_64.AppImage"))
    }

    @Test fun versionsOrder() {
        assertTrue(UpdateCheck.isNewer("desktop-v0.1.0-beta2", "0.1.0-beta1"))
        assertTrue(UpdateCheck.isNewer("v0.1.0", "0.1.0-beta9"))
        assertTrue(UpdateCheck.isNewer("v0.2.0-beta1", "0.1.0"))
        assertFalse(UpdateCheck.isNewer("v0.1.0-beta1", "0.1.0-beta1"))
        assertFalse(UpdateCheck.isNewer("v0.1.0-beta1", "0.1.0"))
        assertTrue(UpdateCheck.isNewer("v0.1.0-beta10", "0.1.0-beta9"))
    }

    /** The ROBLO beta: a line of its own on top of a beta, never "updated" back to a build without the tab. */
    @Test fun theRobloBetaIsALineOfItsOwn() {
        val roblo = "0.1.0-beta24-roblo1"
        assertFalse(UpdateCheck.isNewer("v0.1.0-beta23", roblo))   // seen live: was offered before this
        assertFalse(UpdateCheck.isNewer("v0.1.0-beta24", roblo))
        assertFalse(UpdateCheck.isNewer("v0.1.0", roblo))
        assertTrue(UpdateCheck.isNewer("v0.1.0-beta25", roblo))
        assertTrue(UpdateCheck.isNewer("v0.1.0-beta24-roblo2", roblo))
        assertFalse(UpdateCheck.isNewer("v0.1.0-beta24-roblo1", roblo))
        assertTrue(UpdateCheck.isNewer("v0.2.0", roblo))
        // a regular copy is never offered the ROBLO beta
        assertFalse(UpdateCheck.isNewer("v0.1.0-beta24-roblo1", "0.1.0-beta23"))
        assertFalse(UpdateCheck.isNewer("v0.1.0-beta30-roblo1", "0.1.0-beta23"))
    }

    /** beta28 (= Android 1.7.0) is the regular line with ROBLO: newer than every copy out there, and nothing it replaced is offered back. */
    @Test fun beta28ReachesEveryLine() {
        for (old in listOf("0.1.0-beta4", "0.1.0-beta23", "0.1.0-beta25", "0.1.0-beta26", "0.1.0-beta27", "0.1.0-beta24-roblo1", "0.1.0-beta24-roblo2"))
            assertTrue(old, UpdateCheck.isNewer("v0.1.0-beta28", old))
        for (old in listOf("v0.1.0-beta27", "v0.1.0-beta24-roblo2", "v0.1.0-beta9"))
            assertFalse(old, UpdateCheck.isNewer(old, "0.1.0-beta28"))
    }

    @Test fun theVersionComesFromTheSignedFileName() {
        assertEquals("0.1.0-beta6", UpdateCheck.signedVersion("Kilowallet-0.1.0-beta6-x86_64.AppImage"))
        assertEquals("0.1.0-beta6", UpdateCheck.signedVersion("kilowallet_0.1.0-beta6_amd64.deb"))
        assertEquals("0.2.0", UpdateCheck.signedVersion("Kilowallet-0.2.0-windows-x64.msi"))
        assertEquals("0.2.0", UpdateCheck.signedVersion("Kilowallet-0.2.0-macos-arm64.dmg"))
        assertNull(UpdateCheck.signedVersion("SHA256SUMS"))
    }
}
