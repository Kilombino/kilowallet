package com.kilombino.pyblockwatch.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Looks for a newer published release on GitHub (Kilombino/kilowallet). Only the latest
 * non-beta release counts. Whoever runs GitHub sees the request (an IP asking about this
 * repository), so it can be switched off in settings.
 */
object UpdateCheck {
    private const val API = "https://api.github.com/repos/Kilombino/kilowallet/releases/latest"

    /** [sha256]: the signed APK's hash as the release notes publish it ("Signed APK SHA-256: `…`"). */
    class Release(val version: String, val url: String, val apkUrl: String?, val sha256: String? = null)

    /**
     * "0.20.0-beta3" → [0, 20, 0] plus whether it is a pre-release. The ROBLO beta ("1.6.1-roblo")
     * is a build of its own on top of that release, not a pre-release of it: only a higher number
     * is newer, so it is never offered the plain 1.6.1 (which has no ROBLO tab).
     */
    private fun parse(v: String): Pair<List<Int>, Boolean> {
        val clean = v.removePrefix("v").trim()
        val nums = clean.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val suffix = clean.substringAfter('-', "")
        return nums to (clean.contains('-') && !suffix.startsWith("roblo"))
    }

    /** True when [remote] is newer than [current] (a final release beats its own betas). */
    fun isNewer(remote: String, current: String): Boolean {
        val (r, rPre) = parse(remote); val (c, cPre) = parse(current)
        for (i in 0 until maxOf(r.size, c.size)) {
            val a = r.getOrElse(i) { 0 }; val b = c.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return cPre && !rPre
    }

    /** What a check found: a newer release, nothing newer, or no answer from GitHub. */
    sealed class Outcome {
        class Newer(val release: Release) : Outcome()
        object UpToDate : Outcome()
        object Unreachable : Outcome()
    }

    /** The newer release, or null when up to date or unreachable. Blocking: call off the UI thread. */
    fun check(current: String): Release? = (outcome(current) as? Outcome.Newer)?.release

    /**
     * How long an answer is reused. The app (every 5 minutes while open) and the background
     * watcher (on its own loop) both look; at startup they used to ask GitHub twice within
     * seconds. One answer now serves both for a while, and two callers at the same moment wait
     * for the same request.
     */
    const val REUSE_MS = 4 * 60 * 1000L

    private val lock = Any()
    private var cached: Triple<String, Long, Outcome>? = null   // version asked from, when, answer

    /** Clock and network, replaceable in tests. */
    internal var clock: () -> Long = { System.currentTimeMillis() }
    internal var fetch: (String) -> Outcome = { outcomeRaw(it) }

    /** Forgets the last answer and puts back the real clock and network (tests). */
    internal fun reset() = synchronized(lock) {
        cached = null; clock = { System.currentTimeMillis() }; fetch = { outcomeRaw(it) }
    }

    /**
     * Like [check], telling "nothing newer" from "GitHub did not answer". Blocking.
     * A recent answer (within [REUSE_MS], same installed version) is reused unless [fresh]
     * (CHECK NOW); "no answer" is never reused, so the next look tries again.
     */
    fun outcome(current: String, fresh: Boolean = false): Outcome = synchronized(lock) {
        val now = clock()
        val c = cached
        if (!fresh && c != null && c.first == current && now - c.second in 0 until REUSE_MS && c.third !is Outcome.Unreachable)
            return c.third
        fetch(current).also {
            cached = Triple(current, now, it)
            DiagLog.i("update", "check from $current: " + when (it) {
                is Outcome.Newer -> "newer ${it.release.version}${if (it.release.sha256 == null) " (no published hash: page only)" else ""}"
                Outcome.UpToDate -> "up to date"
                Outcome.Unreachable -> "GitHub did not answer"
            })
        }
    }

    private fun outcomeRaw(current: String): Outcome = runCatching<Outcome> {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 10_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Kilowallet")
        val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        c.disconnect()
        val tag = o.getString("tag_name")
        if (!isNewer(tag, current)) return Outcome.UpToDate
        val assets = o.optJSONArray("assets")
        val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url")
        val sha = Regex("Signed APK SHA-256:\\s*`([0-9a-f]{64})`").find(o.optString("body"))?.groupValues?.get(1)
        // Without the hash in its notes a release is only offered as a page to open, never
        // downloaded and installed from inside the app.
        Outcome.Newer(Release(tag.removePrefix("v"), o.getString("html_url"), if (sha != null) apk else null, sha))
    }.getOrDefault(Outcome.Unreachable)
}
