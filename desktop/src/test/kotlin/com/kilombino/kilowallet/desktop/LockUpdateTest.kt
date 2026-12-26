package com.kilombino.kilowallet.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The commands the password screen offers for a newer release: download with the sums, check, install. */
class LockUpdateTest {
    private val base = "https://github.com/Kilombino/kilowallet-desktop/releases/download/v0.1.0-beta99"

    @Test fun debDownloadsChecksAndInstalls() {
        val c = commands("$base/kilowallet_0.1.0-beta99_amd64.deb", "kilowallet_0.1.0-beta99_amd64.deb")!!.map { it.second }
        assertEquals(listOf(
            "cd ~/Downloads && wget -N $base/kilowallet_0.1.0-beta99_amd64.deb $base/SHA256SUMS",
            "sha256sum -c --ignore-missing SHA256SUMS",
            "sudo apt install ./kilowallet_0.1.0-beta99_amd64.deb"), c)
    }

    @Test fun appImageIsMadeRunnable() {
        val c = commands("$base/Kilowallet-0.1.0-beta99-x86_64.AppImage", "Kilowallet-0.1.0-beta99-x86_64.AppImage")!!.map { it.second }
        assertEquals("chmod +x Kilowallet-0.1.0-beta99-x86_64.AppImage && ./Kilowallet-0.1.0-beta99-x86_64.AppImage", c.last())
        assertEquals("sha256sum -c --ignore-missing SHA256SUMS", c[1])
    }

    @Test fun windowsAndMacGetThePage() {
        assertNull(commands("$base/Kilowallet-0.1.0-beta99-windows-x64.msi", "Kilowallet-0.1.0-beta99-windows-x64.msi"))
        assertNull(commands("$base/Kilowallet-0.1.0-beta99-macos-arm64.dmg", "Kilowallet-0.1.0-beta99-macos-arm64.dmg"))
    }
}
