package com.kilombino.pyblockwatch.chain

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import org.torproject.jni.TorService

/**
 * Tor inside the app, started only when a connection needs it: a node reached by .onion,
 * Lightning. While it runs, its SOCKS port carries those connections. The desktop's copy of the
 * Tor object Android had up to 1.1.6: TorService here is the Tor Project's tor run as a child
 * process (desktop org.torproject.jni.TorService); Android itself now runs Arti.
 */
object Tor {
    @Volatile private var service: TorService? = null
    @Volatile private var bound = false
    private val lock = Object()

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = (binder as? TorService.LocalBinder)?.service
            synchronized(lock) { lock.notifyAll() }
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null }
    }

    /** Tor ships for arm64 only (like the Ark engine): on another processor a .onion can't be reached. */
    @Volatile var available: Boolean = false
        private set

    /**
     * The SOCKS proxy when Tor is already running, else null: for requests that go through Tor
     * when it is on (so they don't wait for it to start), and directly otherwise.
     */
    fun proxyIfRunning(): java.net.Proxy? = if (running) proxy(0) else null

    /** Tor is up: started for something else (a node reached by .onion) and its SOCKS port open. */
    val running: Boolean get() = bound && runCatching { (service?.socksPort ?: -1) > 0 }.getOrDefault(false)

    /**
     * Who needs Tor up, as on Android (shared [TorOwners]). Everything that used Tor before (a .onion
     * node, Electrum through Tor, Lightning, coinjoin, JoinBlaket) calls [start], which keeps it up
     * until the app ends, as always. The ROBLO tab and its watcher [acquire] it under their own name
     * and [release] it: tor stops then only if nobody else holds it and nothing started it the old way.
     */
    internal val owners = TorOwners()
    private val startLock = Any()

    /** Tor for [owner], until [release]; started now if it is not running (and may be). */
    fun acquire(ctx: Context, owner: String) {
        owners.acquire(owner)
        launch(ctx)
    }

    /** [owner] no longer needs Tor: stopped if nobody else does. */
    fun release(ctx: Context, owner: String) {
        if (owners.release(owner)) synchronized(startLock) { if (owners.mayStop()) unbind(ctx) }
    }

    /** Tor for the rest of the app's life (every use of Tor before the owners existed). */
    fun start(ctx: Context) {
        owners.keepForever()
        launch(ctx)
    }

    private fun launch(ctx: Context) = synchronized(startLock) {
        if (bound || !available) return
        writeTorrc(ctx.applicationContext)
        bound = ctx.applicationContext.bindService(Intent(ctx.applicationContext, TorService::class.java), conn, Context.BIND_AUTO_CREATE)
    }

    /** Tor's own log, kept for crash reports: Tor stops with abort() and says why only here. */
    fun logFile(ctx: Context) = java.io.File(ctx.applicationContext.noBackupFilesDir, "tor.log")

    /** The end of [logFile], to show and copy: tor logs no addresses or keys at notice level. */
    fun logTail(ctx: Context, lines: Int = 40): String =
        runCatching { logFile(ctx).readLines().takeLast(lines).joinToString("\n") }.getOrDefault("")

    /** Tor's last line worth showing ("Bootstrapped 45%…", a warning): why it is not up yet, or why it stopped. */
    val lastLine: String get() = TorService.lastLine

    /** Tor's process is alive (up, or still connecting). */
    val alive: Boolean get() = bound && runCatching { service?.alive == true }.getOrDefault(false)

    /** Tor reads this torrc on start: its log goes to [logFile], cut back when it grows. */
    private fun writeTorrc(app: Context) = runCatching {
        val log = logFile(app)
        TorService.logTo = log
        if (log.length() > 256_000) log.writeText(log.readText().takeLast(32_000))
        TorService.getTorrc(app).writeText("Log notice file ${log.path}\n")
    }

    /** Stops Tor, unless an owner still holds it ([acquire]). */
    fun stop(ctx: Context) = synchronized(startLock) {
        if (!owners.stopAllowed()) return
        unbind(ctx)
    }

    private fun unbind(ctx: Context) {
        if (!bound) return
        runCatching { ctx.applicationContext.unbindService(conn) }
        bound = false; service = null
    }

    /** The SOCKS proxy, waiting up to [waitMs] for Tor to come up; null if it does not. */
    fun proxy(waitMs: Long = 90_000): java.net.Proxy? {
        val until = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < until) {
            val port = runCatching { service?.socksPort ?: -1 }.getOrDefault(-1)
            if (port > 0) return java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress("127.0.0.1", port))
            synchronized(lock) { lock.wait(1000) }
        }
        return null
    }

    /** Setting: every Electrum server through Tor ([ElectrumClient.throughTor]), as on Android 1.3.3+. */
    const val ELECTRUM_TOR = "electrum_through_tor"

    fun setElectrumThroughTor(ctx: Context, on: Boolean) {
        ctx.applicationContext.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE).edit().putBoolean(ELECTRUM_TOR, on).apply()
        ElectrumClient.throughTor = on
    }

    /** Hook Tor into the node and Electrum connections: started the first time a .onion is used. */
    /** Whether the user has ever set "Connect to the server through Tor" (here or in settings). */
    fun electrumTorChosen(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE).contains(ELECTRUM_TOR)

    /** The switch in "One person, one node" before it is touched (as Android's Tor). */
    fun reminderDefault(available: Boolean, chosen: Boolean, current: Boolean): Boolean = available && (!chosen || current)

    /** How a lookup at the explorer goes out ([lookupRoute]). */
    enum class Route { DIRECT, TOR, START_TOR, NONE }

    /** Lightning's lookups at mempool.kilombino.com follow the Electrum server's Tor setting, as on Android. */
    fun lookupRoute(throughTor: Boolean, available: Boolean, running: Boolean): Route = when {
        running -> Route.TOR
        !throughTor -> Route.DIRECT
        available -> Route.START_TOR
        else -> Route.NONE
    }

    /** The proxy for such a lookup: null to go direct; throws when Tor is wanted and not up. Not on the main thread. */
    fun forLookup(ctx: Context): java.net.Proxy? = when (lookupRoute(com.kilombino.pyblockwatch.chain.ElectrumClient.throughTor, available, running)) {
        Route.DIRECT -> null
        Route.TOR -> proxy(0) ?: throw java.io.IOException(NOT_UP)
        Route.START_TOR -> { start(ctx); proxy() ?: throw java.io.IOException(NOT_UP) }
        Route.NONE -> throw java.io.IOException(NOT_UP)
    }

    private const val NOT_UP = "Connecting through Tor is on, but Tor is not running on this computer (or did not start): nothing was sent without it."

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        available = java.io.File(app.applicationInfo.nativeLibraryDir, "libtor.so").exists()
        NodeRpcBackend.torProxy = { if (available) { start(app); proxy() } else null }
        ElectrumClient.torProxy = { if (available) { start(app); proxy() } else null }
        // A Kilojoin relay by .onion (the community's Kilojoin Relays)
        com.kilombino.pyblockwatch.coinjoin.RelayClient.torProxy = { if (available) { start(app); proxy() } else null }
        ElectrumClient.throughTor = app.getSharedPreferences("pyblockwatch", Context.MODE_PRIVATE).getBoolean(ELECTRUM_TOR, false)
    }
}
