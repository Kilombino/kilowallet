package com.kilombino.kilowallet.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The user's downloads folder, where a checked .deb is saved and where the password screen's
 * commands download to. On Linux it is the one the desktop names (`xdg-user-dir DOWNLOAD`, or
 * XDG_DOWNLOAD_DIR in ~/.config/user-dirs.dirs): ~/Descargas on a Spanish system, ~/Téléchargements
 * on a French one. ~/Downloads only when the system names none (or names the home folder itself).
 */
object Downloads {
    /** For tests: where [dir] points instead. */
    @Volatile internal var override: File? = null

    fun dir(): File {
        val home = File(System.getProperty("user.home"))
        val named = override ?: if (Platform.os == Platform.Os.LINUX) resolve(home, xdgUserDir(), userDirsFile(), System.getenv("XDG_DOWNLOAD_DIR")) else null
        val d = named ?: File(home, "Downloads")
        return d.takeIf { it.isDirectory || it.mkdirs() } ?: home
    }

    /**
     * The downloads folder from what the system says, or null when it names none: [fromCommand] is
     * xdg-user-dir's answer (it prints the home folder when nothing is set), [userDirs] the text of
     * user-dirs.dirs, [fromEnv] the XDG_DOWNLOAD_DIR variable.
     */
    internal fun resolve(home: File, fromCommand: String?, userDirs: String?, fromEnv: String?): File? {
        fun usable(p: String?): File? {
            val s = p?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val f = File(s.replace("\$HOME", home.path).replaceFirst(Regex("^~(?=/|$)"), home.path))
            return f.takeIf { it.isAbsolute && it.absoluteFile.normalize() != home.absoluteFile.normalize() }
        }
        val fromFile = userDirs?.lineSequence()?.map { it.trim() }
            ?.firstOrNull { it.startsWith("XDG_DOWNLOAD_DIR=") }
            ?.substringAfter('=')?.trim()?.removeSurrounding("\"")
        return usable(fromEnv) ?: usable(fromCommand) ?: usable(fromFile)
    }

    private fun xdgUserDir(): String? = runCatching {
        val p = ProcessBuilder("xdg-user-dir", "DOWNLOAD").redirectErrorStream(true).start()
        if (!p.waitFor(3, TimeUnit.SECONDS)) { p.destroy(); return null }
        if (p.exitValue() != 0) return null
        p.inputStream.bufferedReader().readText().lineSequence().firstOrNull()
    }.getOrNull()

    private fun userDirsFile(): String? = runCatching {
        val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.config")
        File(config, "user-dirs.dirs").takeIf { it.isFile }?.readText()
    }.getOrNull()

    /** [path] quoted for a POSIX shell. */
    fun shellQuote(path: String) = "'" + path.replace("'", "'\\''") + "'"
}
