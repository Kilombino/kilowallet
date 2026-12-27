package com.kilombino.pyblockwatch.data

import com.kilombino.kilowallet.desktop.Downloads
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * UPDATE is always seen to do something: the progress shows at once, a second press does not start a
 * second download, and every failure ends in a message with the release's page; a .deb is saved in
 * the system's downloads folder.
 */
class AppUpdaterTest {
    private lateinit var tmp: File
    private lateinit var server: HttpServer
    private val hits = AtomicInteger()
    private var gate = CountDownLatch(0)
    private var body = ByteArray(0)
    private var code = 200
    private val page = "https://github.com/Kilombino/kilowallet-desktop/releases/tag/v0.1.0-beta99"
    private val ctx by lazy { object : android.content.Context() { override val cacheDir: File get() = File(tmp, "cache") } }

    @Before fun up() {
        tmp = kotlin.io.path.createTempDirectory("kw-upd").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            hits.incrementAndGet()
            gate.await(10, TimeUnit.SECONDS)
            ex.sendResponseHeaders(code, if (code == 200) body.size.toLong() else -1)
            ex.responseBody.use { if (code == 200) it.write(body) }
        }
        server.start()
        AppUpdater.state.value = AppUpdater.State.Idle
    }

    @After fun down() {
        gate.countDown(); server.stop(0)
        waitDone()
        AppUpdater.state.value = AppUpdater.State.Idle
        System.clearProperty("compose.application.resources.dir")
        Downloads.override = null
        tmp.deleteRecursively()
    }

    private fun url(name: String) = "http://127.0.0.1:${server.address.port}/$name"
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun waitDone(): AppUpdater.State {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            val s = AppUpdater.state.value
            if (s is AppUpdater.State.Failed || s is AppUpdater.State.Saved || s is AppUpdater.State.Idle) return s
            Thread.sleep(20)
        }
        return AppUpdater.state.value
    }

    @Test fun pressShowsProgressAtOnceAndASecondPressIsIgnored() {
        gate = CountDownLatch(1); code = 500
        val r = UpdateCheck.Release("0.1.0-beta99", page, url("kilowallet_0.1.0-beta99_amd64.deb"), "00".repeat(32))
        AppUpdater.start(ctx, r)
        // Before the server has answered anything.
        assertEquals(AppUpdater.State.Downloading(0, "0.1.0-beta99"), AppUpdater.state.value)
        AppUpdater.start(ctx, r)
        Thread.sleep(300)
        gate.countDown()
        val s = waitDone()
        assertTrue("$s", s is AppUpdater.State.Failed)
        assertEquals(1, hits.get())
        assertTrue((s as AppUpdater.State.Failed).message, s.message.contains("HTTP 500") && s.message.endsWith(page))
    }

    @Test fun unreachableEndsInAMessageWithThePage() {
        val r = UpdateCheck.Release("0.1.0-beta99", page, "http://127.0.0.1:1/kilowallet_0.1.0-beta99_amd64.deb", "00".repeat(32))
        AppUpdater.start(ctx, r)
        val s = waitDone()
        assertTrue("$s", s is AppUpdater.State.Failed && s.message.endsWith(page))
    }

    @Test fun noConnectionSaysSoNotJustAHostName() {
        com.kilombino.pyblockwatch.ui.i18n.I18n.lang.value = com.kilombino.pyblockwatch.ui.i18n.I18n.EN
        val m = AppUpdater.failure(java.net.UnknownHostException("github.com"), page)
        assertTrue(m, m.contains("Could not connect to download it") && m.endsWith(page))
        com.kilombino.pyblockwatch.ui.i18n.I18n.lang.value = "es"
        val es = AppUpdater.failure(java.net.UnknownHostException("github.com"), page)
        assertTrue(es, es.contains("No se pudo conectar para descargarla") && es.contains("Descárgala desde su página") && es.endsWith(page))
        com.kilombino.pyblockwatch.ui.i18n.I18n.lang.value = com.kilombino.pyblockwatch.ui.i18n.I18n.EN
    }

    @Test fun wrongHashEndsInAMessageWithThePage() {
        body = "not the release".toByteArray()
        System.setProperty("compose.application.resources.dir", "/opt/kilowallet/lib/app/resources")
        AppUpdater.start(ctx, UpdateCheck.Release("0.1.0-beta99", page, url("kilowallet_0.1.0-beta99_amd64.deb"), "00".repeat(32)))
        val s = waitDone()
        assertTrue("$s", s is AppUpdater.State.Failed && s.message.contains("SHA-256") && s.message.endsWith(page))
    }

    @Test fun debIsSavedInTheSystemDownloadsFolder() {
        body = ByteArray(300_000) { (it % 251).toByte() }
        System.setProperty("compose.application.resources.dir", "/opt/kilowallet/lib/app/resources")
        val descargas = File(tmp, "Descargas")
        Downloads.override = descargas
        AppUpdater.start(ctx, UpdateCheck.Release("0.1.0-beta99", page, url("kilowallet_0.1.0-beta99_amd64.deb"), sha(body)))
        val s = waitDone()
        assertTrue("$s", s is AppUpdater.State.Saved)
        val saved = File((s as AppUpdater.State.Saved).path)
        assertEquals(File(descargas, "kilowallet_0.1.0-beta99_amd64.deb"), saved)
        assertEquals(sha(body), s.sha256)
        assertTrue(saved.readBytes().contentEquals(body))
    }

    @Test fun notAReleasePackageEndsInAMessageWithThePage() {
        body = "x".toByteArray()
        // Run from the build ("dev"): nothing to replace, so the page is offered.
        AppUpdater.start(ctx, UpdateCheck.Release("0.1.0-beta99", page, url("Kilowallet-0.1.0-beta99-x86_64.AppImage"), sha(body)))
        val s = waitDone()
        assertTrue("$s", s is AppUpdater.State.Failed && s.message.endsWith(page))
    }
}
