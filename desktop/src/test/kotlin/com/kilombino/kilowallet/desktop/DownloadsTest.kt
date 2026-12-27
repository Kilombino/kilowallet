package com.kilombino.kilowallet.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.io.File

/** Where a .deb is saved: the folder the system names for downloads (~/Descargas in Spanish), ~/Downloads only without one. */
class DownloadsTest {
    private val home = File("/home/kilo")
    /** The XDG folders are Linux's (Downloads.dir asks them only there): POSIX paths, not absolute on Windows. */
    private fun linuxPaths() = assumeFalse(System.getProperty("os.name").startsWith("Windows"))
    private val spanish = """
        # This file is written by xdg-user-dirs-update
        XDG_DESKTOP_DIR="${'$'}HOME/Escritorio"
        XDG_DOWNLOAD_DIR="${'$'}HOME/Descargas"
    """.trimIndent()

    @Test fun xdgUserDirAnswerIsUsed() = linuxPaths().let {
        assertEquals(File("/home/kilo/Descargas"), Downloads.resolve(home, "/home/kilo/Descargas\n", null, null)) }

    @Test fun userDirsFileWhenTheCommandIsMissing() = linuxPaths().let {
        assertEquals(File("/home/kilo/Descargas"), Downloads.resolve(home, null, spanish, null)) }

    @Test fun homeMeansNoneIsSet() {
        // xdg-user-dir prints the home folder when nothing is set: that is not a downloads folder.
        assertNull(Downloads.resolve(home, "/home/kilo", null, null))
        assertNull(Downloads.resolve(home, "/home/kilo/", "XDG_DOWNLOAD_DIR=\"${'$'}HOME/\"", null))
    }

    @Test fun nothingSetFallsBackToNull() {
        assertNull(Downloads.resolve(home, null, null, null))
        assertNull(Downloads.resolve(home, "", "", ""))
        assertNull(Downloads.resolve(home, "relative/path", null, null))
    }

    @Test fun environmentFirst() = linuxPaths().let {
        assertEquals(File("/data/dl"), Downloads.resolve(home, "/home/kilo/Descargas", spanish, "/data/dl")) }

    @Test fun overrideIsCreated() {
        val d = kotlin.io.path.createTempDirectory("kw-dl").toFile()
        try {
            Downloads.override = File(d, "Descargas")
            assertEquals(File(d, "Descargas"), Downloads.dir())
            assertEquals(true, File(d, "Descargas").isDirectory)
        } finally { Downloads.override = null; d.deleteRecursively() }
    }

    @Test fun quotesForTheShell() =
        assertEquals("'/home/kilo/My Downloads/it'\\''s'", Downloads.shellQuote("/home/kilo/My Downloads/it's"))
}
