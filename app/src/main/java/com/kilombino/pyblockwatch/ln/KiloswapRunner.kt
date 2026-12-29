package com.kilombino.pyblockwatch.ln

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.chain.ElectrumClient
import com.kilombino.pyblockwatch.chain.NodeRpcBackend
import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Kiloswap swaps on the phone: saved (the preimage and the claim key encrypted with a Keystore key
 * of this app, never exportable), followed while the app runs, every step through [Kiloswap.step]
 * with the wallet's own server or node. A swap left open by a restart is picked up again when the
 * Lightning tab opens.
 */
object KiloswapRunner {
    private const val PREFS = "kiloswap"
    private const val ALIAS = "kilowallet_kiloswap"

    private val _swaps = MutableStateFlow<List<Kiloswap.Swap>>(emptyList())
    val swaps: StateFlow<List<Kiloswap.Swap>> = _swaps.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null

    // ------------------------------------------------------------------ storage

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    private fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return (c.iv + c.doFinal(plain.toByteArray())).joinToString("") { "%02x".format(it) }
    }

    private fun open(hex: String): String {
        val raw = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        return String(c.doFinal(raw.copyOfRange(12, raw.size)))
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Saves [s] with its secrets, and reads them back: it throws when they aren't on disk as they are
     * in memory (a full disk, a Keystore that won't encrypt or decrypt). The swap is only shown, and
     * only paid, once this has passed: a claim after a restart needs the preimage and the claim key.
     */
    fun save(ctx: Context, s: Kiloswap.Swap) {
        val o = s.toJson().put("secret", seal(s.preimage + ":" + s.claimKey))
        check(prefs(ctx).edit().putString(s.id, o.toString()).commit()) { "Could not save the swap on this device. Nothing was paid." }
        check(secretsKept(ctx, s)) { "The swap's secrets could not be read back from this device's keystore. Nothing was paid." }
        _swaps.value = (_swaps.value.filter { it.id != s.id } + s).sortedByDescending { it.created }
    }

    /** True when [s]'s saved record opens to the very secrets it holds in memory. */
    fun secretsKept(ctx: Context, s: Kiloswap.Swap): Boolean = runCatching {
        val o = JSONObject(prefs(ctx).getString(s.id, null) ?: return false)
        open(o.getString("secret")) == s.preimage + ":" + s.claimKey
    }.getOrDefault(false)

    /**
     * Swaps saved on this phone whose secrets can't be opened now (the keystore refused): kept as they
     * are, never deleted, and named on the Lightning tab so the user knows one is waiting.
     */
    private val _unreadable = MutableStateFlow<List<String>>(emptyList())
    val unreadable: StateFlow<List<String>> = _unreadable.asStateFlow()

    fun load(ctx: Context): List<Kiloswap.Swap> {
        val bad = ArrayList<String>()
        val list = prefs(ctx).all.entries.mapNotNull { (id, v) ->
            runCatching {
                val o = JSONObject(v as String)
                val (pre, key) = open(o.getString("secret")).split(':', limit = 2)
                Kiloswap.Swap.fromJson(o, pre, key)
            }.onFailure { bad += id }.getOrNull()
        }.sortedByDescending { it.created }
        _swaps.value = list
        _unreadable.value = bad
        return list
    }

    /** A finished swap is forgotten (its secrets with it) a week after it was made. */
    private fun prune(ctx: Context) {
        val now = System.currentTimeMillis() / 1000
        _swaps.value.filter { !it.open && now - it.created > 7 * 86400 }.forEach { prefs(ctx).edit().remove(it.id).apply() }
    }

    // ------------------------------------------------------------------ the wallet's own server or node

    fun wallet(ctx: Context): Kiloswap.Wallet = object : Kiloswap.Wallet {
        private val store = Store(ctx)
        private fun <T> electrum(f: (ElectrumClient) -> T): T {
            val ep = store.endpoint(Chain.BLAKE2B)
            val c = ElectrumClient(ep, store.pinnedFingerprint(ep))
            return try { c.connect(); f(c) } finally { runCatching { c.close() } }
        }
        override fun tip(): Int = electrum { it.blockHeight() }
        override fun confirmations(txid: String, script: ByteArray): Int {
            val ep = store.endpoint(Chain.BLAKE2B)
            val rpc = ep.rpc
            if (rpc != null) {
                // The node's watch-only wallet doesn't know the lockup's address: ask the UTXO set.
                val b = NodeRpcBackend(rpc).also { it.connectChain() }
                val hex = script.joinToString("") { "%02x".format(it) }
                for (v in 0..3) {
                    val o = runCatching { b.rpc("gettxout", listOf(txid, v, true)) as? JSONObject }.getOrNull() ?: continue
                    if (o.optJSONObject("scriptPubKey")?.optString("hex") == hex) return o.optInt("confirmations")
                }
                return 0
            }
            return electrum { c ->
                val tip = c.blockHeight()
                val h = c.history(Address.electrumScriptHash(script)).firstOrNull { it.txid == txid }?.height ?: return@electrum 0
                if (h <= 0) 0 else tip - h + 1
            }
        }
        override fun broadcast(hex: String): String = electrum { it.broadcast(hex) }
    }

    // ------------------------------------------------------------------ following

    /** Follows the open swaps every 20 s while any is open (started by the Lightning tab and after paying). */
    fun follow(ctx: Context) {
        if (loop?.isActive == true) return
        val app = ctx.applicationContext
        loop = scope.launch {
            if (_swaps.value.isEmpty()) load(app)
            prune(app)
            while (isActive && _swaps.value.any { it.open }) {
                val w = wallet(app)
                for (s in _swaps.value.filter { it.open }) {
                    val next = runCatching { Kiloswap.step(s, Kiloswap.Http, w) }.getOrElse { s.copy(note = it.message) }
                    // A save that fails keeps the previous record (and its secrets) on disk: tried again next round.
                    if (next != s) runCatching { save(app, next) }.onFailure { _swaps.value = _swaps.value.map { if (it.id == s.id) next else it } }
                }
                delay(20_000)
            }
        }
    }

    /**
     * Pays [s]'s hold invoice from the app's own node, in the background: it stays held until the
     * claim reveals the preimage, so the call only returns then (or fails, and the money stays).
     */
    fun pay(ctx: Context, s: Kiloswap.Swap) {
        val app = ctx.applicationContext
        // The secrets must be on disk, as they are here, before a single sat goes out: without them
        // a restart could not claim the coins the payment makes Kiloswap lock.
        check(secretsKept(app, s)) { "The swap's secrets are not safely saved on this device: not paid." }
        val paid = s.copy(phase = Kiloswap.Phase.PAID, note = null)
        save(app, paid)
        scope.launch {
            runCatching { Lnd.pay(s.invoice, Lightning.feeLimit(app, s.amount), 120) }
                .onFailure { e ->
                    // Not paid at all (no route, no balance): nothing is locked for us, nothing to claim.
                    val cur = _swaps.value.firstOrNull { it.id == s.id } ?: return@onFailure
                    if (cur.phase == Kiloswap.Phase.PAID && cur.lockupTxid == null)
                        runCatching { save(app, cur.copy(phase = Kiloswap.Phase.FAILED, note = "the payment failed: ${e.message}")) }
                }
        }
        follow(app)
    }
}
