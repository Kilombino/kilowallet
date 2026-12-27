package com.kilombino.pyblockwatch.data

import android.content.Context
import com.kilombino.kilowallet.desktop.BuildInfo
import com.kilombino.kilowallet.desktop.i18n.I18n
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The desktop's updater, with the phone's API: download the new release with a progress bar,
 * check its SHA-256 against the signed sums ([UpdateCheck]), and put it in place.
 *
 * An AppImage replaces its own file (renamed over it, so a half-written one never runs) and
 * starts again. A .deb is not installed from here: the wallet never asks for the administrator
 * password itself (anything running as you could swap the file between the check and the
 * install). It is checked, saved to the downloads folder, and the command to install it is shown, with its
 * hash. On Windows the checked .msi is handed to the installer
 * (which replaces this copy once it has closed); on a Mac the checked .dmg is opened for the
 * new Kilowallet.app to be dragged over the old one.
 */
object AppUpdater {
    sealed class State {
        object Idle : State()
        data class Downloading(val percent: Int, val version: String) : State()
        object Verifying : State()
        object NeedsPermission : State()
        object Installing : State()
        data class Failed(val message: String) : State()
        /** A .deb checked and saved at [path]: the dialog offers the commands to install it. */
        data class Saved(val path: String, val sha256: String) : State()
    }

    private const val TAG = "update"
    val state = MutableStateFlow<State>(State.Idle)
    /** One update at a time: a second press while one runs does nothing (it used to start a second download into the same file). */
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Starts the update on a thread of its own (not the shared IO pool: with the wallet busy there,
     * a press could wait unseen), and shows "Downloading… 0%" at once, before the first byte, so
     * the press is always seen. Whatever goes wrong ends in [State.Failed] with the release's page
     * to get it by hand: never in silence.
     */
    fun start(ctx: Context, r: UpdateCheck.Release) {
        if (!running.compareAndSet(false, true)) return
        DiagLog.i(TAG, "update to ${r.version} started (${BuildInfo.packaging()})")
        state.value = State.Downloading(0, r.version)
        try {
            Thread({
                try { update(ctx, r) } catch (t: Throwable) { fail(r, t) } finally { running.set(false) }
            }, "kw-updater").apply { isDaemon = true }.start()
        } catch (t: Throwable) {
            running.set(false); fail(r, t)
        }
    }

    private fun update(ctx: Context, r: UpdateCheck.Release) {
        val url = r.apkUrl ?: error("This release is not signed for in-app updates: update from its page.")
        val f = download(ctx, url, r.version)
        state.value = State.Verifying
        val expected = r.sha256 ?: run { f.delete(); error("No signed hash for this release. Nothing was installed.") }
        check(sha256(f) == expected) { f.delete(); "The downloaded file is not the signed one (SHA-256 differs). Nothing was installed." }
        state.value = State.Installing
        install(f)
        DiagLog.i(TAG, "update to ${r.version}: ${state.value.javaClass.simpleName}")
    }

    private fun fail(r: UpdateCheck.Release, t: Throwable) {
        DiagLog.e(TAG, "update to ${r.version} failed", t)
        state.value = State.Failed(failure(t, r.url))
    }

    /** What the dialog says when the update fails: why, translated, and the page to get it from by hand. */
    internal fun failure(t: Throwable, page: String): String {
        val why = when (t) {
            // These say only a host name, or nothing a person can act on.
            is java.net.UnknownHostException, is java.net.ConnectException, is java.net.NoRouteToHostException ->
                I18n.tr("Could not connect to download it (is this computer online?).")
            is java.net.SocketTimeoutException -> I18n.tr("The download stopped answering.")
            else -> (t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName).let { I18n.tr(it) }
        }
        return I18n.tr("The update failed.") + " " + why + "\n\n" +
            I18n.tr("Download it from its page (GITHUB opens it):") + "\n" + page
    }

    fun resume(ctx: Context) {}

    fun reset() { if (!running.get() && state.value !is State.Installing) state.value = State.Idle }

    private fun download(ctx: Context, url: String, version: String): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, url.substringAfterLast('/'))
        var u = URL(url)
        var c: HttpURLConnection
        // GitHub sends assets through a redirect to another host. Each hop is a fresh connection,
        // set up before it connects: touching one that already answered throws "Already connected".
        var hops = 0
        while (true) {
            c = u.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000; c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", "Kilowallet-desktop")
            if (c.responseCode !in 301..308) break
            check(++hops <= 5) { c.disconnect(); "Download failed: too many redirects" }
            u = URL(u, c.getHeaderField("Location")); c.disconnect()
        }
        try {
            check(c.responseCode == 200) { "Download failed: HTTP ${c.responseCode}" }
            val total = c.contentLengthLong
            var done = 0L; var last = -1
            c.inputStream.use { input -> out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                    if (pct != last) { last = pct; state.value = State.Downloading(pct, version) }
                }
            } }
        } finally { c.disconnect() }
        return out
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(f: File) {
        when (BuildInfo.packaging()) {
            "appimage" -> {
                val target = File(System.getenv("APPIMAGE") ?: error("Not running from an AppImage."))
                val tmp = File(target.parentFile, "." + target.name + ".new")
                f.copyTo(tmp, overwrite = true)
                tmp.setExecutable(true, false)
                check(tmp.renameTo(target)) { tmp.delete(); "Could not replace ${target.path}: is its folder writable?" }
                f.delete()
                restart(listOf(target.path))
            }
            "deb" -> {
                // The system's downloads folder (~/Descargas in Spanish), not always ~/Downloads.
                val out = File(com.kilombino.kilowallet.desktop.Downloads.dir(), f.name)
                f.copyTo(out, overwrite = true); f.delete()
                val sum = sha256(out)
                // Shown as the outcome: the user installs it in a terminal, after checking the hash,
                // with the two commands the dialog lets them copy.
                state.value = State.Saved(out.path, sum)
            }
            "msi" -> {
                com.kilombino.kilowallet.desktop.SingleInstance.release()
                ProcessBuilder("msiexec", "/i", f.absolutePath).start()
                kotlin.system.exitProcess(0)
            }
            "dmg" -> {
                com.kilombino.kilowallet.desktop.Platform.open(f.absolutePath)
                state.value = State.Idle
            }
            else -> error("This copy was not installed from a release package: download the new one from its page.")
        }
    }

    /** Starts the new version and leaves; the old one's tray and window go with it. */
    private fun restart(cmd: List<String>) {
        com.kilombino.kilowallet.desktop.SingleInstance.release()
        ProcessBuilder(cmd).start()
        kotlin.system.exitProcess(0)
    }
}
