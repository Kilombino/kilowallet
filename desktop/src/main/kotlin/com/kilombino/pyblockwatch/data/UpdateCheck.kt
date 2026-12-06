package com.kilombino.pyblockwatch.data

import com.kilombino.kilowallet.desktop.BuildInfo
import com.kilombino.pyblockwatch.crypto.Hashes
import com.kilombino.pyblockwatch.crypto.Schnorr
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/**
 * The desktop's update check, with the phone's API (the shared screen offers what it finds).
 * Releases live in Kilombino/kilowallet-desktop; betas count while the desktop app is a beta.
 *
 * A release is offered for download only when its SHA256SUMS file carries a valid BIP-340
 * signature (SHA256SUMS.sig) by the release key pinned below: the hash the download is then
 * checked against comes from that signed file, not from anything GitHub could change alone.
 * So does the version: it is read from the file's name in the signed list (every release file
 * is named with its version), and it must be newer than this copy. A release whose tag says one
 * thing and whose signed files another, or an older signed release under a new tag, is not
 * offered. Betas are offered only to a copy that is itself a beta.
 */
object UpdateCheck {
    private const val API = "https://api.github.com/repos/Kilombino/kilowallet-desktop/releases?per_page=100"
    /** Kilombino's release key for the desktop app (x-only public key, BIP-340). */
    const val RELEASE_PUBKEY = "3e2fcd910f0e78ab222bacadb1c438f5deb7677319e8f95b01417a603c01f257"

    /** [apkUrl]: the file to install (AppImage, .deb, .msi or .dmg, whichever this copy is); [sha256]: from the signed sums. */
    class Release(val version: String, val url: String, val apkUrl: String?, val sha256: String? = null)

    /**
     * "0.1.0-beta23" → numbers, pre-release, beta number. "0.1.0-beta24-roblo1" is the ROBLO beta
     * (the Roblosats tab) built on beta24: a line of its own, numbered by its roblo build.
     */
    private data class V(val nums: List<Int>, val pre: Boolean, val preNum: Int, val roblo: Int?)

    private fun parse(v: String): V {
        val clean = v.removePrefix("desktop-").removePrefix("v").trim()
        val nums = clean.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val suffix = clean.substringAfter('-', "")
        val pre = clean.contains('-')
        val preNum = if (pre) Regex("""(\d+)""").find(suffix)?.value?.toIntOrNull() ?: 0 else 0
        val roblo = Regex("""-roblo(\d*)$""").find(clean)?.groupValues?.get(1)?.let { it.toIntOrNull() ?: 0 }
        return V(nums, pre, preNum, roblo)
    }

    /**
     * True when [remote] is newer than [current]: by number, then a final beats its betas, then
     * beta2 beats beta1. The ROBLO beta is never offered to a regular copy, and a ROBLO copy is
     * offered only a later beta (or version) than the one it was built on, or a later ROBLO build
     * of that same beta: never the plain beta it came from, which has no ROBLO tab.
     */
    fun isNewer(remote: String, current: String): Boolean {
        val r = parse(remote); val c = parse(current)
        if (r.roblo != null && c.roblo == null) return false
        for (i in 0 until maxOf(r.nums.size, c.nums.size)) {
            val a = r.nums.getOrElse(i) { 0 }; val b = c.nums.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        if (c.roblo != null) {
            if (r.pre && r.preNum != c.preNum) return r.preNum > c.preNum
            if (!r.pre) return false
            return r.roblo != null && r.roblo > c.roblo
        }
        if (c.pre != r.pre) return c.pre
        return r.pre && r.preNum > c.preNum
    }

    sealed class Outcome {
        class Newer(val release: Release) : Outcome()
        object UpToDate : Outcome()
        object Unreachable : Outcome()
    }

    fun check(current: String): Release? = (outcome(current) as? Outcome.Newer)?.release

    /**
     * One answer serves the app and its background check for [REUSE_MS] (Android 1.6.6: GitHub was
     * asked twice at every start); two callers at once wait for the same request; [fresh] (CHECK NOW)
     * always asks, and "no answer" is never reused.
     */
    const val REUSE_MS = 4 * 60 * 1000L
    private val lock = Any()
    private var cached: Triple<String, Long, Outcome>? = null
    internal var clock: () -> Long = { System.currentTimeMillis() }
    internal var fetch: (String) -> Outcome = { outcomeRaw(it) }
    internal fun reset() = synchronized(lock) { cached = null; clock = { System.currentTimeMillis() }; fetch = { outcomeRaw(it) } }

    fun outcome(current: String, fresh: Boolean = false): Outcome = synchronized(lock) {
        val now = clock()
        val c = cached
        if (!fresh && c != null && c.first == current && now - c.second in 0 until REUSE_MS && c.third !is Outcome.Unreachable)
            return c.third
        fetch(current).also { cached = Triple(current, now, it) }
    }

    private fun outcomeRaw(current: String): Outcome = runCatching<Outcome> {
        val list = JSONArray(get(API))
        val newest = (0 until list.length()).map { list.getJSONObject(it) }
            .filter { !it.optBoolean("draft") }
            .filter { !it.optBoolean("prerelease") || parse(current).pre }
            .maxWithOrNull { a, b -> if (isNewer(a.getString("tag_name"), b.getString("tag_name"))) 1 else if (isNewer(b.getString("tag_name"), a.getString("tag_name"))) -1 else 0 }
            ?: return Outcome.UpToDate
        val tag = newest.getString("tag_name")
        if (!isNewer(tag, current)) return Outcome.UpToDate
        val assets = newest.optJSONArray("assets") ?: JSONArray()
        fun asset(pred: (String) -> Boolean) = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { pred(it.optString("name")) }
        val file = asset { BuildInfo.releaseFile(it) }
        val sums = asset { it == "SHA256SUMS" }?.optString("browser_download_url")
        val sig = asset { it == "SHA256SUMS.sig" }?.optString("browser_download_url")
        val version = tag.removePrefix("desktop-").removePrefix("v")
        val name = file?.getString("name")
        val sha = if (name != null && sums != null && sig != null && signedVersion(name) == version && isNewer(version, current))
            signedHash(get(sums), get(sig), name) else null
        // Without a valid signature the release is only offered as a page to open.
        Outcome.Newer(Release(version, newest.getString("html_url"), if (sha != null) file?.optString("browser_download_url") else null, sha))
    }.getOrDefault(Outcome.Unreachable)

    /** The version in a release file's name (Kilowallet-<v>-x86_64.AppImage, kilowallet_<v>_amd64.deb, …), or null. */
    internal fun signedVersion(name: String): String? =
        Regex("^Kilowallet-(.+)-(x86_64\\.AppImage|windows-x64\\.msi|macos-(arm64|x64)\\.dmg)$").find(name)?.groupValues?.get(1)
            ?: Regex("^kilowallet_(.+)_amd64\\.deb$").find(name)?.groupValues?.get(1)

    /** The hash of [name] in [sums], only when [sigHex] is the release key's signature of the whole file. */
    internal fun signedHash(sums: String, sigHex: String, name: String): String? {
        val sig = runCatching { Hashes.hexToBytes(sigHex.trim()) }.getOrNull()?.takeIf { it.size == 64 } ?: return null
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(sums.toByteArray(Charsets.UTF_8))
        if (!Schnorr.verify(Hashes.hexToBytes(RELEASE_PUBKEY), digest, sig)) return null
        return sums.lines().map { it.trim().split(Regex("\\s+"), limit = 2) }
            .firstOrNull { it.size == 2 && it[1].removePrefix("*") == name && it[0].matches(Regex("[0-9a-f]{64}")) }?.get(0)
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Kilowallet-desktop")
        try { check(c.responseCode == 200) { "HTTP ${c.responseCode}" }; return c.inputStream.bufferedReader().use { it.readText() } }
        finally { c.disconnect() }
    }
}
