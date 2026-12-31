package com.kilombino.pyblockwatch.ark

import android.content.Context
import com.kilombino.pyblockwatch.data.Contacts
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.random.Random

/**
 * Ark for Kilombino wallet, through the Paperclip Ark server, with chain data from the
 * Esplora API of mempool.kilombino.com (a phone cannot run a Knots node).
 */
object Ark {
    const val SERVER = "https://ark.paperclippool.xyz"
    const val ESPLORA = "https://mempool.kilombino.com/api"

    // Limits advertised by the Paperclip Ark server (GetArkInfo, Oct 2026). Read live from
    // /wallet/ark-info when the engine is up; these are only for text shown before that.
    const val VTXO_LIFETIME_BLOCKS = 4320
    const val MIN_BOARD_SAT = 20_000L
    /** Confirmations the server needs on a move into Ark before the coin is spendable. */
    const val BOARD_CONFIRMATIONS = 3
    const val MAX_VTXO_SAT = 1_000_000L
    const val MAX_LIGHTNING_SAT = 250_000L
    // Reserve per recovery transaction of an ordinary transfer (Paperclip 0.9.0 economical
    // transfers: 330-sat anchor + 198-sat miner fee), and the smallest output (330 dust +
    // 1,000 claim allowance). See FUNDED-EXITS.md and docs/fees-0.9.0.md of the engine.
    const val RESERVE_SAT = 528L
    const val MIN_OUTPUT_SAT = 1_330L

    @Volatile private var port = 0
    @Volatile private var token: String? = null

    val available: Boolean get() = ArkNative.available

    private fun datadir(ctx: Context) = File(ctx.filesDir, "ark")

    /** Starts the engine once per process. Blocking: call off the main thread. */
    @Synchronized
    fun ensureStarted(ctx: Context) {
        Contacts.attach(ctx)
        if (token != null || !available) return
        val datadir = datadir(ctx)
        val seed = ArkSeed(ctx)
        seed.migrateFrom(datadir)
        val words = seed.load()?.joinToString(" ")
        val passphrase = seed.passphrase()
        val dir = datadir.absolutePath
        var lastErr = "no port"
        repeat(5) {
            // A random high port; the token, not the port, is what keeps other apps out.
            val p = Random.nextInt(20_000, 60_000)
            val r = ArkNative.start(dir, p, words, passphrase)
            if (!r.startsWith("ERR:")) { port = p; token = r; com.kilombino.pyblockwatch.data.DiagLog.i("ark", "engine started"); return }
            lastErr = r.removePrefix("ERR:")
            if (!lastErr.contains("bind", ignoreCase = true)) { com.kilombino.pyblockwatch.data.DiagLog.e("ark", "engine did not start: $lastErr"); throw IllegalStateException(lastErr) }
        }
        com.kilombino.pyblockwatch.data.DiagLog.e("ark", "engine did not start: $lastErr")
        throw IllegalStateException(lastErr)
    }

    @Synchronized
    fun stop() {
        if (token == null) return
        ArkNative.stop()
        token = null
    }

    /**
     * Removes the Ark wallet from this phone (its wallet was forgotten or replaced): the engine
     * stops and its database, words and alerts go. The coins stay with the server and come back
     * from the words, or from a backup file.
     */
    fun wipe(ctx: Context) {
        val app = ctx.applicationContext
        stop()
        datadir(app).deleteRecursively()
        ArkSeed(app).clear()
        prefs(app).edit().clear().commit()
        app.getSharedPreferences("kilombino_ark_watch", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /**
     * Restarts the engine with a recovery-mailbox scan first: the server's record of every
     * coin these words were given. It brings in coins this phone never recorded (a round that
     * finished on the server after the app lost track of it, or a renewal made with the same
     * words on another phone) and marks as spent the ones the server says are gone. Blocking.
     */
    fun rescanRecovery(ctx: Context) {
        File(datadir(ctx), "recovery-rescan").writeText("1")
        stop()
        ensureStarted(ctx)
        setRejected(ctx, emptySet())
    }

    class ArkError(val status: Int, message: String) : Exception(message)

    /** The engine words amounts as "0.00009000 BTC"; the wallet speaks in sats. */
    private fun inSats(msg: String): String {
        val withSats = Regex("(\\d+\\.\\d{8}) BTC").replace(msg) { m ->
            val sats = m.groupValues[1].replace(".", "").trimStart('0').ifEmpty { "0" }.toLong()
            "%,d sats".format(java.util.Locale.US, sats).replace(',', ' ')
        }
        return withSats.trimEnd().let { if (it.endsWith(".")) it else "$it." }
    }

    private fun call(method: String, path: String, body: JSONObject? = null, timeoutMs: Int = 60_000): String {
        val t = token ?: throw IllegalStateException("Ark engine not started")
        val conn = (URL("http://127.0.0.1:$port/api/v1$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = timeoutMs
            setRequestProperty("Authorization", "Bearer $t")
            setRequestProperty("Accept", "application/json")
            if (body != null || method == "POST") {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (conn.doOutput) conn.outputStream.use { it.write((body ?: JSONObject()).toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).optString("message", text) }.getOrDefault(text)
                // 422 on /wallet/balance only means "no wallet yet" (hasWallet): not worth a line.
                if (code != 422) com.kilombino.pyblockwatch.data.DiagLog.w("ark", "$method $path: HTTP $code ${msg.take(300)}")
                throw ArkError(code, inSats(msg).ifBlank { "HTTP $code" })
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    // ---------------------------------------------------------------- wallet

    fun hasWallet(): Boolean = runCatching { call("GET", "/wallet/balance"); true }
        .getOrElse { e -> if (e is ArkError && e.status == 422) false else throw e }

    /**
     * Creates the Ark wallet from [words]: new ones, or the same words as the XBT spending
     * wallet. Words that already held Ark coins get them back from the server's recovery
     * mailbox. The words go to the Keystore first and to the engine in memory only.
     */
    fun createWallet(ctx: Context, words: List<String>, passphrase: String = "") {
        val seed = ArkSeed(ctx)
        seed.save(words, passphrase)
        val req = JSONObject()
            .put("ark_server", SERVER)
            .put("chain_source", JSONObject().put("esplora", JSONObject().put("url", ESPLORA)))
            .put("network", "mainnet")
            .put("mnemonic", words.joinToString(" "))
            .apply { if (passphrase.isNotEmpty()) put("passphrase", passphrase) }
        try {
            call("POST", "/wallet/create", req, timeoutMs = 300_000)
        } catch (e: Exception) {
            seed.clear()
            throw e
        }
    }

    /** The Ark wallet's words, or null when there is no Ark wallet. */
    fun words(ctx: Context): List<String>? = ArkSeed(ctx).load()

    fun hasWords(ctx: Context): Boolean = ArkSeed(ctx).has()

    /** The Ark wallet's BIP-39 passphrase, "" for none. */
    fun passphrase(ctx: Context): String = ArkSeed(ctx).passphrase()

    // ---------------------------------------------------------------- backup file

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kilombino_ark", Context.MODE_PRIVATE)

    /**
     * A digest of what a backup must capture: the wallet's coins and every movement with
     * its status. A board that confirms, a renewal or a payment all change it.
     */
    fun stateFingerprint(): String? = runCatching {
        val vtxos = JSONArray(call("GET", "/wallet/vtxos"))
        val ids = (0 until vtxos.length()).map { vtxos.getJSONObject(it).optString("id") }.sorted()
        val moves = history().map { "${it.id}:${it.status}" }.sorted()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        // Contacts count too, so adding one asks for a fresh backup file. Without any, the
        // fingerprint stays what it was before contacts existed.
        val contacts = Contacts.digest().let { if (it.isEmpty()) emptyList() else listOf("|contacts", it) }
        md.digest((ids + "|" + moves + contacts).joinToString(",").toByteArray())
            .joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** [stateFingerprint] when the last backup file was saved; null if never. */
    fun backupFingerprint(ctx: Context): String? = prefs(ctx).getString("backup_state", null)

    /**
     * Reads a consistent copy of the wallet: the engine stops so SQLite is closed cleanly,
     * the files are copied, and the engine starts again.
     */
    @Synchronized
    fun snapshot(ctx: Context): ArkBackup.Snapshot {
        val words = ArkSeed(ctx).load() ?: error("There is no Ark wallet to back up.")
        val passphrase = ArkSeed(ctx).passphrase()
        val movements = runCatching { history().size }.getOrDefault(0)
        lastSnapshotFingerprint = stateFingerprint()
        stop()
        try {
            val dir = datadir(ctx)
            return ArkBackup.Snapshot(
                words = words,
                passphrase = passphrase,
                config = File(dir, "config.toml").readText(),
                db = File(dir, "db.sqlite").readBytes(),
                dbWal = File(dir, "db.sqlite-wal").takeIf { it.exists() && it.length() > 0 }?.readBytes(),
                movements = movements,
                created = System.currentTimeMillis(),
                contacts = Contacts.export(ctx),
                app = com.kilombino.pyblockwatch.data.AppBackup.export(ctx),
            )
        } finally {
            ensureStarted(ctx)
        }
    }

    /** True when the Ark words (and passphrase) are also the XBT spending wallet's (Ark made before 1.1.4). */
    /**
     * An Ark wallet brought back by a whole-wallet backup file waits for the user to turn it on
     * in the Ark tab: until then the engine does not start, look up balances or send alerts.
     */
    fun paused(ctx: Context): Boolean = prefs(ctx).getBoolean("paused", false)
    fun setPaused(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("paused", on).apply() }

    /** Set when a restored Ark wallet starts: its first look tells what it found, once. */
    fun announceFound(ctx: Context) = prefs(ctx).getBoolean("announce_found", false)
    fun setAnnounceFound(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("announce_found", on).apply() }

    fun wordsShared(ctx: Context): Boolean = prefs(ctx).getBoolean("words_shared", false)

    fun setWordsShared(ctx: Context, shared: Boolean) {
        prefs(ctx).edit().putBoolean("words_shared", shared).apply()
    }

    /** True when the Ark words are [derivedWords] of the XBT spending wallet's (1.1.4 on). */
    fun wordsDerived(ctx: Context): Boolean = prefs(ctx).getBoolean("words_derived", false)

    fun setWordsDerived(ctx: Context, derived: Boolean) {
        prefs(ctx).edit().putBoolean("words_derived", derived).apply()
    }

    /**
     * The Ark wallet's own words, made from the XBT spending wallet's in one direction only:
     * the first 32 bytes of HMAC-SHA512("Kilowallet Ark v1", BIP-39 seed of [words] and
     * [passphrase]) as 24 new words, no passphrase. The written words still bring Ark back
     * (they make these again), but what Ark keeps without the fingerprint, to renew coins in
     * the background, only opens Ark: never the on-chain coins. As Lightning's root is made.
     */
    fun derivedWords(words: List<String>, passphrase: String): List<String> = ArkDerive.words(words, passphrase)

    /** The [stateFingerprint] captured by the latest [snapshot]. */
    @Volatile var lastSnapshotFingerprint: String? = null
        private set

    fun markBackedUp(ctx: Context, fingerprint: String?) {
        prefs(ctx).edit().putString("backup_state", fingerprint).apply()
    }

    internal fun withOurServers(config: String): String = config.lines()
        .filterNot { it.trimStart().startsWith("bitcoind") }   // no other chain source either
        .joinToString("\n") { l ->
        when {
            l.trimStart().startsWith("server_address") -> "server_address = \"$SERVER\""
            l.trimStart().startsWith("esplora_address") -> "esplora_address = \"$ESPLORA\""
            else -> l
        }
    }

    /** Replaces this phone's Ark wallet with the one in [s] and starts it. */
    @Synchronized
    fun restore(ctx: Context, s: ArkBackup.Snapshot) {
        require(s.hasArk) { "This backup has no Ark wallet in it." }
        stop()
        val dir = datadir(ctx)
        // Keep the engine's own lock files; everything else belongs to the old wallet.
        dir.listFiles()?.forEach { f ->
            if (f.name != "LOCK" && f.name != "barkd.lock") f.deleteRecursively()
        }
        dir.mkdirs()
        // The servers always come from the app, never from the file: a crafted backup must not
        // be able to point the engine at someone else's Ark server or chain source.
        File(dir, "config.toml").writeText(withOurServers(s.config!!))
        File(dir, "db.sqlite").writeBytes(s.db!!)
        s.dbWal?.let { File(dir, "db.sqlite-wal").writeBytes(it) }
        // A whole-wallet file of an Ark made from derived words carries the wallet's words: make
        // Ark's own from them again.
        if (s.arkDerived) ArkSeed(ctx).save(derivedWords(s.words, s.passphrase), "") else ArkSeed(ctx).save(s.words, s.passphrase)
        Contacts.merge(ctx, s.contacts)
        ensureStarted(ctx)
        // The restored wallet is exactly what the file holds.
        markBackedUp(ctx, stateFingerprint())
    }

    data class Balance(
        val spendable: Long,
        val pendingBoard: Long,
        val pendingRound: Long,
        val needsRefresh: Long,
        val pendingExit: Long,
        val onchainConfirmed: Long,
        val onchainPending: Long,
        /** Lightning payments received but not yet settled into Ark coins, and sends in flight. */
        val lightningPending: Long = 0,
        /** Coins the wallet still lists but the server says were spent already (stale state, e.g. an old backup). */
        val refused: Long = 0,
    ) {
        val arkTotal: Long get() = spendable + pendingBoard + pendingRound
    }

    /**
     * The balance without coins the server refused as already spent: those are leftovers of
     * an older wallet state (an old backup restored, say) and can never be spent again.
     */
    fun balance(ctx: Context): Balance {
        val b = balance()
        val bad = rejected(ctx)
        if (bad.isEmpty()) return b
        val sum = runCatching { arkCoins().filter { it.id in bad }.sumOf { it.amount } }.getOrDefault(0L)
        return b.copy(spendable = (b.spendable - sum).coerceAtLeast(0), refused = sum)
    }

    fun balance(): Balance {
        val a = JSONObject(call("GET", "/wallet/balance"))
        val o = runCatching { JSONObject(call("GET", "/onchain/balance")) }.getOrNull()
        return Balance(
            spendable = a.optLong("spendable_sat"),
            pendingBoard = a.optLong("pending_board_sat"),
            pendingRound = a.optLong("pending_in_round_sat"),
            needsRefresh = a.optLong("needs_refresh_sat"),
            pendingExit = a.optLong("pending_exit_sat"),
            onchainConfirmed = o?.optLong("confirmed_sat") ?: 0,
            onchainPending = (o?.optLong("trusted_pending_sat") ?: 0) + (o?.optLong("untrusted_pending_sat") ?: 0),
            lightningPending = a.optLong("claimable_lightning_receive_sat") + a.optLong("pending_lightning_send_sat"),
        )
    }

    fun arkAddress(): String = JSONObject(call("POST", "/wallet/addresses/next")).getString("address")

    /** On-chain XBT address to fund the wallet before moving the funds into Ark. */
    fun onchainAddress(): String = JSONObject(call("POST", "/onchain/addresses/next")).getString("address")

    /** Deposit addresses this wallet handed out, so a payment to one is not taken for someone else's. */
    fun rememberOwnAddress(ctx: Context, address: String) {
        val p = prefs(ctx)
        p.edit().putStringSet("own_onchain", (p.getStringSet("own_onchain", emptySet()) ?: emptySet()) + address).apply()
    }

    fun isOwnAddress(ctx: Context, address: String): Boolean =
        prefs(ctx).getStringSet("own_onchain", emptySet())?.contains(address) == true

    /**
     * Moves [sats] of on-chain XBT into Ark (needs [BOARD_CONFIRMATIONS] confirmations to become
     * spendable). [feeRate] in sat/vB pays the funding transaction at that rate; null uses the
     * wallet's regular estimate.
     */
    fun board(sats: Long, feeRate: Double? = null) {
        val req = JSONObject().put("amount_sat", sats)
        if (feeRate != null) req.put("fee_rate_sat_per_vb", feeRate)
        call("POST", "/boards/board-amount", req, 180_000)
    }

    /** Moves all the on-chain XBT into Ark, at [feeRate] sat/vB or the regular estimate. */
    fun boardAll(feeRate: Double? = null) {
        val req = JSONObject()
        if (feeRate != null) req.put("fee_rate_sat_per_vb", feeRate)
        call("POST", "/boards/board-all", req, 180_000)
    }

    /**
     * Network fee of a move into Ark funded by exactly [coins] (coin control), at [rate] sat/vB:
     * [sats] into Ark with change back to the deposit, or all of them when null. Exact: the
     * engine builds the funding transaction without signing it.
     */
    fun estimateBoardCoinsFee(coins: List<String>, sats: Long?, rate: Double): Long {
        val req = JSONObject().put("outpoints", ids(coins)).put("fee_rate_sat_per_vb", rate)
        if (sats != null) req.put("amount_sat", sats)
        return JSONObject(call("POST", "/boards/board-selected/estimate", req)).getLong("fee_sat")
    }

    /** Moves [sats] (null: all) of exactly [coins] into Ark, the funding transaction at [rate] sat/vB. */
    fun boardCoins(coins: List<String>, sats: Long?, rate: Double?) {
        val req = JSONObject().put("outpoints", ids(coins))
        if (sats != null) req.put("amount_sat", sats)
        if (rate != null) req.put("fee_rate_sat_per_vb", rate)
        call("POST", "/boards/board-selected", req, 180_000)
    }

    /** The chain source's current fee rates in sat/vB: fast (~1 block), regular (~3), slow (~6). */
    data class FeeRates(val fast: Long, val regular: Long, val slow: Long)

    fun onchainFeeRates(): FeeRates? = runCatching {
        val r = JSONObject(call("GET", "/fees/onchain"))
        FeeRates(r.optLong("fast_sat_per_vb"), r.optLong("regular_sat_per_vb"), r.optLong("slow_sat_per_vb"))
    }.getOrNull()

    /**
     * Network fee of a move into Ark at [rate] sat/vB: a taproot transaction spending every
     * deposit coin (the worst case of the wallet's coin selection) into the board output and
     * change, or no change when [all] of it moves. An estimate; the wallet computes the exact figure when it signs.
     */
    fun estimateBoardNetworkFee(rate: Double, all: Boolean): Long {
        val inputs = runCatching { JSONArray(call("GET", "/onchain/utxos")).length() }.getOrDefault(1).coerceAtLeast(1)
        // Moving everything has no change output.
        val vbytes = 10.5 + 57.5 * inputs + 43.0 * (if (all) 1 else 2)
        return kotlin.math.ceil(vbytes * rate).toLong()
    }

    /**
     * Pays an Ark address, a Lightning invoice / address / offer, a Bitcoin address or a
     * BIP-321 URI. [sats] may be null when the destination carries the amount.
     */
    /** [maxTotal] caps the debit at what the user approved (Ark addresses only). */
    fun send(destination: String, sats: Long?, maxTotal: Long? = null): String {
        val req = JSONObject().put("destination", destination.trim())
        if (sats != null) req.put("amount_sat", sats)
        if (maxTotal != null && destination.trim().startsWith("ark1", ignoreCase = true)) req.put("max_total_sat", maxTotal)
        val d = destination.trim()
        // The engine caps only Ark payments itself. For Lightning and withdrawals, ask for the
        // cost again right before paying and refuse if it grew past what the user approved.
        if (maxTotal != null && !d.startsWith("ark1", ignoreCase = true)) {
            val now = estimateSend(d, sats) ?: error("Could not confirm the cost right before paying; nothing was sent.")
            // A little slack for an on-chain fee rate that moved in the meantime.
            require(now.total <= maxTotal + maxOf(20L, maxTotal / 100)) {
                "The cost went up since you reviewed it (${now.total} sats instead of at most $maxTotal); nothing was sent."
            }
        }
        if (!d.startsWith("ark1", ignoreCase = true) && !d.startsWith("ln", ignoreCase = true)) {
            // An XBT address leaves Ark on-chain: an amount, or everything when there is none.
            return if (sats == null) {
                call("POST", "/wallet/offboard/all", JSONObject().put("address", d), 180_000)
                "Withdrawal requested: everything leaves Ark in the next round."
            } else {
                call("POST", "/wallet/send-onchain", JSONObject().put("destination", d).put("amount_sat", sats), 180_000)
                "Withdrawal requested: it leaves Ark in the next round."
            }
        }
        val r = JSONObject(call("POST", "/wallet/send", req, 180_000))
        val hash = r.optString("payment_hash").takeIf { it.length == 64 }
        // The engine answers "Payment sent successfully" as soon as a Lightning payment
        // STARTS. Wait for its real outcome instead of telling the user it worked.
        if (hash == null || !d.startsWith("ln", ignoreCase = true)) return r.optString("message")
        return lightningOutcome(hash)
    }

    /**
     * Follows a Lightning payment's movement until it settles or fails, for up to [waitMs].
     * A failed payment returns the coins, but the recovery reserve it funded is not refunded.
     */
    fun lightningOutcome(hash: String, waitMs: Long = 90_000): String {
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            val m = history().firstOrNull { it.paymentHash == hash }
            when (m?.status) {
                "successful" -> return "Lightning payment completed."
                "failed", "canceled", "cancelled" -> return "Error: the Lightning payment failed. The coins came back to " +
                    "Ark, but the recovery reserve it pre-paid (${kotlin.math.abs(m.amount)} sats) is not refunded."
            }
            Thread.sleep(3_000)
        }
        return "The Lightning payment is still in progress. Its result will show in Ark activity."
    }

    /**
     * What an operation will really cost, shown BEFORE the user confirms. Paperclip runs a
     * "funded recovery profile": each Ark transfer reserves sats to pre-pay its on-chain
     * emergency exit (about 1,584 with change, 1,056 without), and they are not refunded.
     * In fiat it is cents; in sats it can be most of a small payment, so it must be shown.
     */
    data class Estimate(
        val amount: Long, val fee: Long, val total: Long, val exact: Boolean, val note: String,
        /** Set when the engine would refuse this payment as it stands; the UI then offers no send. */
        val problem: String? = null,
    )

    /** Sats encoded in a BOLT11 invoice's human-readable part (lnbc2500u…), or null. */
    fun invoiceSats(invoice: String): Long? {
        val m = Regex("^ln(?:bc|tb|bcrt)(\\d+)([munp]?)1", RegexOption.IGNORE_CASE).find(invoice.trim()) ?: return null
        val n = m.groupValues[1].toLongOrNull() ?: return null
        // BTC amount × multiplier, in sats: m = 1e-3, u = 1e-6, n = 1e-9, p = 1e-12 BTC.
        return when (m.groupValues[2].lowercase()) {
            "" -> n * 100_000_000
            "m" -> n * 100_000
            "u" -> n * 100
            "n" -> n / 10
            "p" -> n / 10_000
            else -> null
        }
    }

    private fun feeQuery(path: String): Estimate? = runCatching {
        val r = JSONObject(call("GET", path))
        Estimate(r.optLong("net_amount_sat"), r.optLong("fee_sat"), r.optLong("gross_amount_sat"), true, "")
    }.getOrNull()

    fun estimateSend(destination: String, sats: Long?): Estimate? {
        val d = destination.trim()
        return when {
            d.startsWith("lno", ignoreCase = true) && sats == null ->
                Estimate(0, 0, 0, false, "", "This is a reusable BOLT12 offer: enter the amount to pay.")
            d.startsWith("ln", ignoreCase = true) -> {
                val amt = sats ?: invoiceSats(d) ?: return null
                feeQuery("/fees/lightning/pay?amount_sat=$amt")?.let {
                    it.copy(note = "Lightning: the server's fee plus the recovery reserve of the transfer. If the " +
                        "payment fails, the amount comes back but the recovery reserve is NOT refunded, so " +
                        "each failed attempt costs about ${kotlin.math.max(it.fee, 0)} sats.")
                }
            }
            d.startsWith("ark1", ignoreCase = true) -> estimateArkPayment(d, sats ?: return null, null)
            else -> {
                val addr = java.net.URLEncoder.encode(d, "UTF-8")
                if (sats == null) {
                    // Empty amount to an XBT address: everything in Ark leaves to it.
                    feeQuery("/fees/offboard-all?address=$addr")?.let {
                        Estimate(it.amount, it.fee, it.total, true,
                            "Everything in Ark leaves to this address in the next round, minus the on-chain fee.")
                    }
                } else feeQuery("/fees/send-onchain?amount_sat=$sats&address=$addr")
                    ?.copy(note = "Leaves Ark through the next round and pays the on-chain fee.")
            }
        }
    }

    /**
     * The engine's own planner (Paperclip 0.7.7): the coins it will use and their recovery
     * reserves. With [coins] (coin control) it spends exactly those. Refused payments come
     * back as an error, never a zero quote.
     */
    private fun estimateArkPayment(dest: String, amt: Long, coins: List<String>?): Estimate = try {
        val req = JSONObject().put("destination", dest).put("amount_sat", amt)
        if (coins != null) req.put("vtxos", ids(coins))
        val r = JSONObject(call("POST", "/fees/ark/send", req))
        val n = r.optInt("input_count", 1)
        Estimate(r.optLong("recipient_amount_sat"), r.optLong("recovery_reserve_sat") + r.optLong("service_fee_sat"),
            r.optLong("total_debit_sat"), true,
            "Recovery reserve pre-paid for the emergency exit of " +
                (if (n == 1) "the coin used" else "each of the $n coins used") + "; not refunded." +
                (if (n > 1) " RENEW first joins your coins into one and makes payments cheaper." else ""))
    } catch (e: ArkError) {
        Estimate(amt, 0, amt, false, "", (e.message ?: "The engine refused this payment.") +
            if (coins == null) arkPaymentHint() else "")
    }

    /** Ark payment spending exactly the chosen Ark [coins]: what it costs. */
    fun estimateArkCoins(dest: String, sats: Long, coins: List<String>): Estimate =
        estimateArkPayment(dest.trim(), sats, coins)

    /** Pays an Ark address spending exactly the chosen Ark [coins], capped at [maxTotal]. */
    fun sendArkCoins(dest: String, sats: Long, maxTotal: Long, coins: List<String>): String {
        val req = JSONObject().put("destination", dest.trim()).put("amount_sat", sats)
            .put("max_total_sat", maxTotal).put("vtxos", ids(coins))
        return JSONObject(call("POST", "/wallet/send", req, 180_000)).optString("message")
    }

    /**
     * What to try when an Ark payment is refused: an Ark payment must cover 3 recovery
     * reserves per coin and leave change of at least [MIN_OUTPUT_SAT].
     */
    private fun arkPaymentHint(): String = runCatching {
        val arr = JSONArray(call("GET", "/wallet/vtxos"))
        val biggest = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optJSONObject("state")?.optString("type") == "spendable" }
            .maxOfOrNull { it.optLong("amount_sat") } ?: 0L
        val maxOne = biggest - 3 * RESERVE_SAT - MIN_OUTPUT_SAT
        if (maxOne >= MIN_OUTPUT_SAT) " The most you can pay from one coin is $maxOne sats: tick " +
            "Choose coins and pick that coin, or RENEW to join your coins into one."
        else " To empty Ark, send to a BTC address (on-chain) instead."
    }.getOrDefault("")

    // ---------------------------------------------------------------- deposit (on-chain)

    /** A transaction of the on-chain deposit wallet; [height] is null while in the mempool. */
    data class DepositTx(val txid: String, val change: Long, val fee: Long?, val height: Int?)

    fun depositTxs(): List<DepositTx> = runCatching {
        val arr = JSONArray(call("GET", "/onchain/transactions"))
        (0 until arr.length()).map { arr.getJSONObject(it) }.map { t ->
            DepositTx(t.getString("txid"), t.optLong("balance_change_sat"),
                t.optLong("onchain_fee_sat", -1).takeIf { it >= 0 },
                t.optJSONObject("confirmation")?.optInt("height"))
        }.reversed().also { l -> com.kilombino.pyblockwatch.ui.MovementTags.Registry.mark(com.kilombino.pyblockwatch.ui.MovementTags.ARK, l.map { it.txid }) }
    }.getOrDefault(emptyList())

    /**
     * Sending straight from the deposit: plain on-chain XBT, no Ark reserves. The fee is an
     * estimate from the current rate and the size of a transaction spending every deposit
     * coin, which is what the wallet's coin selection does at worst.
     */
    fun estimateDepositSend(dest: String, sats: Long?, feeRate: Double? = null): Estimate? = runCatching {
        val d = dest.trim()
        if (d.startsWith("ark1", ignoreCase = true) || d.startsWith("ln", ignoreCase = true)) {
            return@runCatching Estimate(0, 0, 0, false, "",
                "From the deposit you can only send to a BTC address. Choose ARK to pay an Ark address or Lightning.")
        }
        val b = balance()
        val available = b.onchainConfirmed
        val rate = feeRate ?: JSONObject(call("GET", "/fees/onchain")).let { r ->
            listOf("regular_sat_per_vb", "slow_sat_per_vb", "fast_sat_per_vb").firstNotNullOfOrNull { k -> r.optDouble(k).takeIf { !it.isNaN() && it > 0 } } ?: 1.0
        }.coerceAtLeast(1.0)
        val inputs = runCatching { JSONArray(call("GET", "/onchain/utxos")).length() }.getOrDefault(1).coerceAtLeast(1)
        val outputs = if (sats == null) 1 else 2
        val fee = kotlin.math.ceil(rate * (11 + 58 * inputs + 43 * outputs)).toLong()
        val amount = sats ?: (available - fee)
        val problem = when {
            amount < 330 -> "Not enough confirmed in the deposit to send."
            sats != null && sats + fee > available ->
                "The deposit has $available sats confirmed; this needs ${sats + fee} with the fee."
            else -> null
        }
        Estimate(amount, fee, amount + fee, false,
            "Plain on-chain BTC from your deposit: only the network fee (about " +
                String.format(java.util.Locale.US, "%.1f", rate) + " sat/vB), no Ark reserves.", problem)
    }.getOrNull()

    /**
     * The engine carries no cap for these (only Ark payments have max_total_sat): ask for the
     * cost again right before acting and refuse if it grew past what the user approved, with a
     * little slack for an on-chain fee rate that moved meanwhile.
     */
    private fun recheck(maxTotal: Long?, now: () -> Estimate?) {
        if (maxTotal == null) return
        val e = now() ?: error("Could not confirm the cost right before sending; nothing was sent.")
        require(e.problem == null) { e.problem ?: "" }
        require(e.total <= maxTotal + maxOf(20L, maxTotal / 100)) {
            "The cost went up since you reviewed it (${e.total} sats instead of at most $maxTotal); nothing was sent."
        }
    }

    fun sendFromDeposit(dest: String, sats: Long?, maxTotal: Long? = null, feeRate: Double? = null): String {
        recheck(maxTotal) { estimateDepositSend(dest, sats, feeRate) }
        val d = dest.trim()
        val req = JSONObject().put("destination", d).apply { if (feeRate != null) put("fee_rate_sat_per_vb", feeRate) }
        val r = if (sats == null) JSONObject(call("POST", "/onchain/drain", req, 120_000))
        else JSONObject(call("POST", "/onchain/send", req.put("amount_sat", sats), 120_000))
        return "Sent from the deposit: " + r.optString("txid").take(16) + "…"
    }

    /**
     * Ark movements and the deposit's on-chain transactions in one list, newest first. A
     * deposit transaction that funded a move into Ark is left out: the move already shows.
     * On-chain entries have no clock time, only a block, so their time is estimated from it.
     */
    /** Confirmations of any transaction, from the chain source: 0 in the mempool, null if unknown. */
    private fun chainConfs(txid: String, tip: Int): Int? = runCatching {
        val c = (URL("$ESPLORA/tx/$txid/status").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 10_000
        }
        val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        if (!o.optBoolean("confirmed")) 0 else if (tip < 0) null else (tip - o.optInt("block_height") + 1).coerceAtLeast(1)
    }.getOrNull()

    /** Blocks deep a withdrawal must be before the engine calls it done (bark's mainnet default). */
    const val OFFBOARD_CONFIRMATIONS = 2

    fun activity(): List<Movement> {
        val txs = depositTxs()
        val tip = runCatching { JSONObject(call("GET", "/bitcoin/tip")).optInt("tip_height", -1) }.getOrDefault(-1)
        // How many blocks deep an on-chain transaction is: 0 in the mempool, null if unknown.
        fun confs(txid: String?): Int? {
            val t = txs.firstOrNull { it.txid == txid } ?: return null
            return if (t.height == null) 0 else if (tip < 0) null else (tip - t.height + 1).coerceAtLeast(1)
        }
        val lost = lostExits()
        val moves = history().map { m ->
            when {
                m.kind == "move into Ark" && m.status != "successful" -> m.copy(confirmations = confs(m.onchainTxid))
                // The engine calls a withdrawal done after OFFBOARD_CONFIRMATIONS; until then its
                // transaction pays an address outside the deposit, so it is asked about by id.
                m.kind == "withdrawal" && m.status == "pending" && m.onchainTxid != null ->
                    m.copy(confirmations = chainConfs(m.onchainTxid, tip))
                m.kind == "emergency exit" && m.status == "pending" && m.vtxos.any { it in lost } -> m.copy(status = "lost")
                else -> m
            }
        }
        val anchored = moves.mapNotNull { it.onchainTxid }.toSet()
        val now = System.currentTimeMillis()
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val deposits = txs.filter { it.txid !in anchored && it.change != 0L }.map { t ->
            val ms = if (t.height == null || tip < 0) now else now - (tip - t.height).coerceAtLeast(0) * 600_000L
            Movement(
                id = "tx:" + t.txid,
                status = if (t.height == null) "unconfirmed" else "confirmed",
                kind = if (t.change > 0) "deposit received" else "sent from deposit",
                amount = t.change, time = iso.format(java.util.Date(ms)),
                fee = t.fee ?: 0, onchainTxid = t.txid,
                confirmations = if (t.height == null) 0 else null,
            )
        }
        return (moves + deposits).sortedByDescending { it.time }
    }

    /**
     * Coins in an emergency exit that can no longer finish: the coin expired more than
     * [Protocol]-style 144 blocks ago and the exit never became claimable, so the server has
     * swept that branch of its tree (what Ark does with expired coins). The engine keeps
     * retrying them; the app shows them as lost instead of pending forever.
     */
    fun lostExits(): Set<String> = runCatching {
        val tip = JSONObject(call("GET", "/bitcoin/tip")).optInt("tip_height", -1)
        if (tip < 0) return@runCatching emptySet<String>()
        val open = exits().filter { it.type != "claimable" && it.type != "claimed" && it.type != "claim-in-progress" }.map { it.vtxo }.toSet()
        val arr = JSONArray(call("GET", "/wallet/vtxos"))
        (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("id") in open && it.optInt("expiry_height", Int.MAX_VALUE) + 144 < tip }
            .map { it.getString("id") }.toSet()
    }.getOrDefault(emptySet())

    // ---------------------------------------------------------------- renewal with rejections

    /** Coins the server refused in a renewal ("input vtxo(s) not spendable"), remembered. */
    fun rejected(ctx: Context): Set<String> = prefs(ctx).getStringSet("server_rejected", emptySet()) ?: emptySet()
    private fun setRejected(ctx: Context, ids: Set<String>) = prefs(ctx).edit().putStringSet("server_rejected", ids).apply()

    /**
     * The coins the last failed round says the server refused. The engine only reports it in
     * its log ("unusable inputs: [id, id]"), from rounds that finished after [sinceMs].
     */
    private fun rejectedSince(ctx: Context, sinceMs: Long): Set<String> {
        val log = engineLogTail(ctx, 200_000) ?: return emptySet()
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val out = HashSet<String>()
        for (line in log.lines()) {
            val i = line.indexOf("unusable inputs: [")
            if (i < 0) continue
            val at = runCatching { iso.parse(line.substring(1, 20))!!.time }.getOrNull() ?: continue
            if (at + 1000 < sinceMs) continue
            line.substring(i + 18).substringBefore(']').split(',').map { it.trim() }.filter { it.contains(':') }.forEach { out += it }
        }
        return out
    }

    /** Waits for the renewal that started after [known] movements to finish: its status, or null on time out. */
    private fun awaitRenewal(known: Set<String>, timeoutMs: Long = 240_000): String? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            Thread.sleep(5_000)
            val m = history().firstOrNull { it.kind == "renewal" && it.id !in known } ?: continue
            if (m.status != "pending") return m.status
        }
        return null
    }

    /**
     * Renew [coins], and if the server refuses some of them, set those aside (remembered) and
     * renew the rest: one bad coin must not sink the round for all the others. Blocking.
     */
    fun renewSkippingRejected(ctx: Context, coins: List<String>): String {
        // A coin set aside by an earlier failed round gets another chance on every RENEW: the
        // server's "unusable inputs" can come from a round that failed for other reasons, and a
        // coin wrongly set aside would stay out of the balance for good. If it really was spent,
        // this round refuses it again and it is set aside again.
        setRejected(ctx, emptySet())
        var todo = coins
        val refused = LinkedHashSet<String>()
        repeat(3) {
            val known = history().filter { it.kind == "renewal" }.map { it.id }.toSet()
            val start = System.currentTimeMillis()
            renewCoins(todo)
            when (awaitRenewal(known)) {
                "successful" -> {
                    // Renewed coins are new coins: whatever is still remembered as rejected stays.
                    return "Renewed ${todo.size} coin(s)." +
                        (if (refused.isNotEmpty()) " The server says ${refused.size} other coin(s) were already spent earlier (an older wallet state); they no longer count in your balance." else "")
                }
                null -> return "Renewal requested; it completes in a coming round."
                else -> {
                    val bad = rejectedSince(ctx, start).filter { it in todo }
                    if (bad.isEmpty()) error("The renewal round failed. SHARE ENGINE LOG (below) says why.")
                    refused += bad; setRejected(ctx, rejected(ctx) + bad)
                    todo = todo - bad.toSet()
                    if (todo.isEmpty()) {
                        // Spent coins this wallet still holds mean it missed what replaced them:
                        // the server's recovery mailbox has those.
                        rescanRecovery(ctx)
                        error("The server says the chosen coins were already spent: they were renewed in an " +
                            "earlier round that this phone did not record. The wallet has now looked for what " +
                            "replaced them in the server's records; check your balance.")
                    }
                }
            }
        }
        error("The renewal kept failing. SHARE ENGINE LOG (below) says why.")
    }

    // ---------------------------------------------------------------- coin control

    /** One coin: an on-chain deposit output ("txid:vout") or an Ark coin (VTXO id). */
    data class Coin(val id: String, val amount: Long, val note: String)

    fun depositCoins(): List<Coin> = runCatching {
        val arr = JSONArray(call("GET", "/onchain/utxos"))
        (0 until arr.length()).map { arr.getJSONObject(it) }.map { u ->
            val h = u.optInt("confirmation_height", -1)
            Coin(u.getString("outpoint"), u.optLong("amount_sat"), if (h > 0) "block $h" else "unconfirmed")
        }.sortedByDescending { it.amount }
    }.getOrDefault(emptyList())

    fun arkCoins(): List<Coin> = runCatching {
        val tip = JSONObject(call("GET", "/bitcoin/tip")).optInt("tip_height", -1)
        val arr = JSONArray(call("GET", "/wallet/vtxos"))
        (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optJSONObject("state")?.optString("type") == "spendable" }
            .map { v ->
                val left = v.optInt("expiry_height") - tip
                Coin(v.getString("id"), v.optLong("amount_sat"),
                    if (tip > 0) "expires in $left blocks (≈ ${String.format(java.util.Locale.US, "%.1f", left * 10 / 1440.0)} d)" else "")
            }.sortedByDescending { it.amount }
    }.getOrDefault(emptyList())

    private fun ids(a: List<String>) = JSONArray().apply { a.forEach { put(it) } }

    /** Deposit send from exactly [coins]: [sats] to [dest], or all of them with no amount. */
    fun estimateDepositCoins(dest: String, sats: Long?, coins: List<String>, feeRate: Double? = null): Estimate? = runCatching {
        val req = JSONObject().put("destination", dest.trim()).put("outpoints", ids(coins))
        if (sats != null) req.put("amount_sat", sats)
        if (feeRate != null) req.put("fee_rate_sat_per_vb", feeRate)
        val r = JSONObject(call("POST", "/onchain/send-selected/estimate", req))
        val amount = r.optLong("amount_sat"); val fee = r.optLong("fee_sat"); val change = r.optLong("change_sat")
        Estimate(amount, fee, amount + fee, true,
            (if (coins.size == 1) "From 1 chosen coin; network fee only" else "From ${coins.size} chosen coins; network fee only") +
                (if (change > 0) "; ${change} sats of change back to the deposit." else "."))
    }.getOrElse { e -> if (e is ArkError) Estimate(0, 0, 0, false, "", e.message) else null }

    fun sendDepositCoins(dest: String, sats: Long?, coins: List<String>, maxTotal: Long? = null, feeRate: Double? = null): String {
        recheck(maxTotal) { estimateDepositCoins(dest, sats, coins, feeRate) }
        val req = JSONObject().put("destination", dest.trim()).put("outpoints", ids(coins))
        if (sats != null) req.put("amount_sat", sats)
        if (feeRate != null) req.put("fee_rate_sat_per_vb", feeRate)
        val r = JSONObject(call("POST", "/onchain/send-selected", req, 120_000))
        return "Sent from the chosen coins: " + r.optString("txid").take(16) + "…"
    }

    /** Withdrawing chosen Ark coins whole to an XBT address. */
    fun estimateWithdrawCoins(dest: String, coins: List<String>): Estimate? = runCatching {
        val r = JSONObject(call("POST", "/fees/offboard", JSONObject().put("address", dest.trim()).put("vtxos", ids(coins))))
        Estimate(r.optLong("net_amount_sat"), r.optLong("fee_sat"), r.optLong("gross_amount_sat"), true,
            "${coins.size} chosen Ark coin" + (if (coins.size == 1) "" else "s") + " leave Ark whole in the next round.")
    }.getOrElse { e -> if (e is ArkError) Estimate(0, 0, 0, false, "", e.message) else null }

    fun withdrawCoins(dest: String, coins: List<String>, maxTotal: Long? = null): String {
        recheck(maxTotal) { estimateWithdrawCoins(dest, coins) }
        call("POST", "/wallet/offboard/vtxos", JSONObject().put("address", dest.trim()).put("vtxos", ids(coins)), 180_000)
        return "Withdrawal requested: the chosen coins leave Ark in the next round."
    }

    fun estimateRenewCoins(coins: List<String>): Estimate? = runCatching {
        val r = JSONObject(call("POST", "/fees/refresh", JSONObject().put("vtxos", ids(coins))))
        Estimate(r.optLong("net_amount_sat"), r.optLong("fee_sat"), r.optLong("gross_amount_sat"), true,
            "${coins.size} coin" + (if (coins.size == 1) "" else "s") + " renewed into one")
    }.getOrElse { e -> if (e is ArkError) Estimate(0, 0, 0, false, "", e.message) else null }

    fun renewCoins(coins: List<String>) { call("POST", "/wallet/refresh/vtxos", JSONObject().put("vtxos", ids(coins)), 180_000) }

    // ---------------------------------------------------------------- emergency exit

    data class ExitState(val vtxo: String, val type: String, val claimableHeight: Int?, val tip: Int?)

    fun exits(): List<ExitState> = runCatching {
        val arr = JSONArray(call("GET", "/exits/status/all"))
        (0 until arr.length()).map { arr.getJSONObject(it) }.map { e ->
            val st = e.optJSONObject("state") ?: JSONObject()
            ExitState(e.optString("vtxo_id"), st.optString("type"),
                st.optInt("claimable_height").takeIf { it > 0 }, st.optInt("tip_height").takeIf { it > 0 })
        }
    }.getOrDefault(emptyList())

    private fun sats(o: JSONObject, k: String): Long =
        o.opt(k).let { v -> if (v is Number && v.toString().contains('.')) Math.round(v.toDouble() * 1e8) else (v as? Number)?.toLong() ?: 0L }

    /** What leaving Ark without the server costs: broadcasting the exit chain, then the claim. */
    fun estimateExit(): Estimate? = runCatching {
        val b = balance()
        if (b.spendable == 0L) return@runCatching Estimate(0, 0, 0, false, "", "You have no Ark coins to exit.")
        val r = JSONObject(call("GET", "/exits/fee"))
        val total = sats(r, "total_fee")
        val broadcast = sats(r, "exit_broadcast_fee")
        val deposit = b.onchainConfirmed
        Estimate(b.spendable - total, total, b.spendable, false,
            "broadcast $broadcast sats for " + r.optInt("txs_to_broadcast") + " transactions + claim " +
                sats(r, "claim_fee") + " sats",
            if (broadcast > deposit) "Broadcasting needs $broadcast sats confirmed in your on-chain deposit and " +
                "it has $deposit. Send that much to your DEPOSIT address first." else null)
    }.getOrElse { e -> if (e is ArkError) Estimate(0, 0, 0, false, "", e.message) else null }

    fun startExitAll(): String = JSONObject(call("POST", "/exits/start/all", JSONObject(), 120_000)).optString("message", "Exit started.")

    fun claimExits(dest: String): String {
        call("POST", "/exits/claim/all", JSONObject().put("destination", dest.trim()), 120_000)
        return "Claimed: the recovered BTC is on its way to the address."
    }

    /** What arrives from a Lightning invoice of [sats] (receive fee + reserve deducted). */
    fun estimateLightningReceive(sats: Long): Estimate? =
        feeQuery("/fees/lightning/receive?amount_sat=$sats")?.copy(
            note = "The server's receive fee plus the recovery reserve are taken from what arrives.")

    /**
     * Moving [sats] into Ark. The server quote leaves out what Paperclip documents: boarding
     * costs the greater of the quote or 1,000 sats (the anchor) plus a separate 1,000-sat
     * miner fee. Measured: 40,000 in → 38,000 spendable.
     */
    fun estimateBoard(sats: Long): Estimate? = feeQuery("/fees/board?amount_sat=$sats")?.let {
        val fee = maxOf(it.fee, 1_000L) + 1_000L
        Estimate(sats - fee, fee, sats, false, "Anchor and miner fee of the recovery transaction.")
    }

    /**
     * This wallet's reusable BOLT12 offer (lno1…), creating one if there is none. Payers
     * ask the wallet for a fresh invoice through the Ark server, so it is only paid while
     * the engine is running. [sats] fixes the amount; null lets each payer choose.
     */
    fun reusableOffer(description: String, sats: Long?): String {
        runCatching { JSONObject(call("GET", "/lightning/offers")) }.getOrNull()
            ?.takeIf { it.optBoolean("active") && it.optString("offer").isNotEmpty() }
            ?.let { if (sats == null || it.optLong("amount_sat") == sats) return it.getString("offer") }
        val req = JSONObject().put("description", description)
        if (sats != null) req.put("amount_sat", sats)
        return JSONObject(call("POST", "/lightning/offers", req, 60_000)).getString("offer")
    }

    fun disableOffer() { call("DELETE", "/lightning/offers") }

    /** A Lightning invoice paid into this Ark wallet. */
    fun lightningInvoice(sats: Long, description: String?): String {
        val req = JSONObject().put("amount_sat", sats)
        if (!description.isNullOrBlank()) req.put("description", description)
        val r = JSONObject(call("POST", "/lightning/receives/invoice", req, 120_000))
        return r.optString("invoice", r.toString())
    }

    /** Where a Lightning invoice made by this wallet stands: awaiting-payment, htlcs-ready,
     *  preimage-revealed, delivering or settled; null if the engine does not know it. */
    fun lightningReceiveState(invoice: String): String? = runCatching {
        JSONObject(call("GET", "/lightning/receives/$invoice")).optString("state").ifBlank { null }
    }.getOrNull()

    /** What renewing every coin costs now: the round fee, and what the new coin holds. */
    fun estimateRenew(): Estimate? = runCatching {
        val r = JSONObject(call("GET", "/fees/refresh-all"))
        val coins = r.optJSONArray("vtxos_spent")?.length() ?: 0
        Estimate(r.optLong("net_amount_sat"), r.optLong("fee_sat"), r.optLong("gross_amount_sat"), true,
            "$coins coin" + (if (coins == 1) "" else "s") + " renewed into one")
    }.getOrElse { e ->
        if (e !is ArkError) null
        else Estimate(0, 0, 0, false, "",
            if (e.message.orEmpty().contains("No VTXOs")) "You have no Ark coins to renew." else e.message)
    }

    /** Ask the engine to look at the chain now instead of at its next minute or block. */
    fun syncOnchain() { runCatching { call("POST", "/onchain/sync", JSONObject(), 60_000) } }

    /** Renews every coin close to expiry. The engine also does this by itself while running. */
    fun refreshAll() { call("POST", "/wallet/refresh/all", JSONObject(), 180_000) }

    data class Movement(
        val id: String, val status: String, val kind: String, val amount: Long, val time: String,
        val fee: Long = 0,
        val destinations: List<String> = emptyList(),
        /** The on-chain transaction behind this movement, when there is one. */
        val onchainTxid: String? = null,
        /** Ark coins (virtual outputs) this movement created, or spent when it created none. */
        val vtxos: List<String> = emptyList(),
        val paymentHash: String? = null,
        val preimage: String? = null,
        /** For a move into Ark still waiting, or a deposit in the mempool: blocks deep so far. */
        val confirmations: Int? = null,
    )

    /**
     * Speeds up an unconfirmed transaction of the deposit (a move into Ark, a send from it, or a
     * payment to it whose output the deposit holds): a child that spends the deposit's outputs of
     * it, paying for both to reach [rate] sat/vB. Returns the child's fee in sats.
     */
    fun speedUp(txid: String, rate: Double): Long {
        val r = JSONObject(call("POST", "/onchain/cpfp", JSONObject().put("txid", txid).put("fee_rate_sat_per_vb", rate), 120_000))
        syncOnchain()
        return r.optLong("fee_sat")
    }

    /** Plain names for the engine's movement subsystems. */
    private fun kindLabel(subsystem: String): String = when (subsystem) {
        "bark.board" -> "move into Ark"
        "bark.arkoor" -> "Ark payment"
        "bark.round" -> "renewal"
        "bark.offboard" -> "withdrawal"
        "bark.lightning_send" -> "Lightning payment"
        "bark.lightning_receive" -> "Lightning received"
        "bark.exit" -> "emergency exit"
        else -> subsystem.removePrefix("bark.")
    }

    fun history(): List<Movement> {
        val arr = runCatching { JSONArray(call("GET", "/history")) }.getOrElse { JSONArray() }
        return (0 until arr.length()).map { i ->
            val m = arr.getJSONObject(i)
            Movement(
                id = m.optString("id"),
                status = m.optString("status"),
                kind = kindLabel(m.optJSONObject("subsystem")?.optString("name").orEmpty()).let { k ->
                    if (k == "Ark payment" && m.optLong("effective_balance_sat") > 0) "Ark received" else k
                },
                amount = m.optLong("effective_balance_sat", m.optLong("intended_balance_sat")),
                time = m.optJSONObject("time")?.optString("created_at") ?: "",
                fee = m.optLong("offchain_fee_sat") + (m.optJSONObject("metadata")?.optLong("onchain_fee_sat") ?: 0),
                destinations = m.optJSONArray("sent_to")?.let { a ->
                    (0 until a.length()).mapNotNull { a.getJSONObject(it).optJSONObject("destination")?.optString("value") }
                }.orEmpty(),
                onchainTxid = onchainTxid(m),
                vtxos = (strings(m.optJSONArray("output_vtxos")).ifEmpty { strings(m.optJSONArray("input_vtxos")) }),
                paymentHash = m.optJSONObject("metadata")?.optString("payment_hash")?.takeIf { it.isNotEmpty() },
                preimage = m.optJSONObject("metadata")?.optString("payment_preimage")?.takeIf { it.isNotEmpty() },
            )
        }
    }

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }

    /**
     * The blockchain transaction behind a movement: the deposit moved into Ark, the round of
     * a renewal or withdrawal, or the coin's own transaction for an emergency exit. Ark and
     * Lightning payments have none: they stay off-chain until the coin is renewed or withdrawn.
     */
    private fun onchainTxid(m: JSONObject): String? {
        val meta = m.optJSONObject("metadata")
        meta?.optString("chain_anchor")?.takeIf { it.isNotEmpty() }?.let { return it.substringBefore(':') }
        for (k in listOf("funding_txid", "offboard_txid", "txid")) {
            meta?.optString(k)?.takeIf { it.length == 64 }?.let { return it }
        }
        if (m.optJSONObject("subsystem")?.optString("name") == "bark.exit") {
            return strings(m.optJSONArray("input_vtxos")).firstOrNull()?.substringBefore(':')
        }
        return null
    }

    /**
     * The end of the Ark engine's own log (debug.log in its folder), to share when something
     * fails: rounds, renewals and payments say why only there. It names coins and amounts,
     * never the words; any line that mentions them is dropped anyway, to be safe.
     */
    fun engineLogTail(ctx: Context, maxBytes: Int = 48_000): String? = runCatching {
        val f = File(datadir(ctx), "debug.log")
        if (!f.exists()) return@runCatching null
        java.io.RandomAccessFile(f, "r").use { raf ->
            val start = maxOf(0L, raf.length() - maxBytes)
            raf.seek(start)
            val bytes = ByteArray((raf.length() - start).toInt()); raf.readFully(bytes)
            String(bytes, Charsets.UTF_8).lines().drop(if (start > 0) 1 else 0)
                .filterNot { it.contains("mnemonic", true) || it.contains("seed", true) || it.contains("passphrase", true) }
                .joinToString("\n")
        }
    }.getOrNull()

    /** The chain tip the engine sees (through its Esplora server), or null. */
    fun tip(): Int? = runCatching { JSONObject(call("GET", "/bitcoin/tip")).optInt("tip_height", -1) }
        .getOrNull()?.takeIf { it > 0 }

    /** Blocks until the next Ark coin expires, from the server's tip; null if unknown. */
    fun blocksToNearestExpiry(): Int? = runCatching {
        val vtxos = JSONArray(call("GET", "/wallet/vtxos"))
        val tip = JSONObject(call("GET", "/bitcoin/tip")).optInt("tip_height", -1)
        if (tip < 0 || vtxos.length() == 0) return@runCatching null
        // Only coins that can still be spent or renewed: one on its way out (emergency exit)
        // keeps its old expiry and would show as "expired" for nothing.
        (0 until vtxos.length()).map { vtxos.getJSONObject(it) }
            .filter { it.optJSONObject("state")?.optString("type") == "spendable" }
            .mapNotNull { it.optInt("expiry_height", -1).takeIf { h -> h > 0 } }
            .minOrNull()?.let { it - tip }
    }.getOrNull()
}
