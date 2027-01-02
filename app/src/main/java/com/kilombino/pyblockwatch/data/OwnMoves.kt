package com.kilombino.pyblockwatch.data

import android.content.Context
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.ui.MovementTags

/**
 * 1.8.13 (Kilombino TG 20427): money moved from one wallet of this phone to another (WATCH → HOT,
 * HOT → WATCH, either → the Lightning node's on-chain wallet) is ONE notification, "WATCH → HOT",
 * not a send to somewhere else from one wallet and a payment in from the other.
 *
 * The sending wallet knows where it went from its outputs ([outgoing]: every one that is not its own
 * change belongs to another wallet of the phone). The receiving wallet knows where it came from by
 * its inputs ([sourceOf]: the coins it spent, looked up in the transactions already on the phone).
 * Whichever looks first tells it; the txid is noted ([mark]) and the other wallet then stays quiet.
 * The notification has one id per transaction, not per wallet, so a second telling replaces it.
 */
object OwnMoves {
    private const val PREFS = "pyblockwatch"
    private const val KEY = "own_moves"
    private const val KEEP = 300

    /** The wallets a move can be between (the JoinMarket wallet is JoinBlaket's, outside: 1.8.12). */
    val WALLETS = setOf(MovementTags.HOT, MovementTags.WATCH, MovementTags.LIGHTNING)

    /**
     * Where a send of [self] went, when all of it stayed on the phone: the other wallets its
     * [chips] name (as the movement's card shows them). Null when any of it went outside
     * (EXTERNAL) or through a pool or JoinBlaket (their own notifications tell those), or when it
     * only moved within [self] (SELF: "Moved between your addresses").
     */
    fun outgoing(chips: List<String>, self: String): List<String>? {
        if (chips.isEmpty()) return null
        if (chips.any { it == MovementTags.EXTERNAL || it == MovementTags.CJ || it == MovementTags.JB || it == MovementTags.POOL || it == MovementTags.ARK || it == MovementTags.MINING }) return null
        val to = chips.filter { it in WALLETS && it != self }
        return to.ifEmpty { null }
    }

    /** The wallet of the phone (not [self]) a script hash is, when it is one. */
    fun owner(scriptHash: String, self: String, src: MovementTags.Sources): String? = when {
        scriptHash in src.lightningScripts && self != MovementTags.LIGHTNING -> MovementTags.LIGHTNING
        else -> src.ownScripts.entries.firstOrNull { (w, s) -> w != self && w in WALLETS && scriptHash in s }?.key
    }

    /**
     * Which other wallet of the phone paid an incoming transaction, from the script hashes of the
     * coins it spent ([inputScripts], null for an input not known on the phone). All of the inputs
     * must be that one wallet's: a payment mixing other people's coins (a coinjoin, a payjoin) is a
     * payment from outside.
     */
    fun sourceOf(inputScripts: List<String?>, self: String, src: MovementTags.Sources): String? {
        if (inputScripts.isEmpty() || inputScripts.any { it == null }) return null
        val owners = inputScripts.map { owner(it!!, self, src) }
        val first = owners.first() ?: return null
        return first.takeIf { owners.all { it == first } }
    }

    /** The input script hashes of [txid] from the transactions already on the phone (no server asked). */
    fun inputScripts(txid: String): List<String?>? {
        val tx = Scanner.cachedTx(txid) ?: return null
        return tx.inputs.map { i ->
            Scanner.cachedTx(i.txid)?.outputs?.getOrNull(i.vout)?.scriptPubKey
                ?.let { com.kilombino.pyblockwatch.crypto.Address.electrumScriptHash(it) }
        }
    }

    /** A move told already: (from, to), as noted by [mark]. */
    fun told(ctx: Context, txid: String): Pair<String, List<String>>? =
        list(ctx).firstOrNull { it.startsWith("$txid|") }?.split('|')?.takeIf { it.size == 3 }
            ?.let { it[1] to it[2].split('+').filter { w -> w.isNotEmpty() } }

    fun mark(ctx: Context, txid: String, from: String, to: List<String>) = synchronized(this) {
        val l = list(ctx).filterNot { it.startsWith("$txid|") }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, (l + "$txid|$from|${to.joinToString("+")}").takeLast(KEEP).joinToString(",")).apply()
    }

    private fun list(ctx: Context): List<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty().split(',').filter { it.isNotEmpty() }

    /** What the notification's title says: "WATCH → HOT" (the chips' words, translated as the chips are). */
    fun title(from: String, to: List<String>): String =
        com.kilombino.pyblockwatch.ui.i18n.I18n.tr(MovementTags.label(from)) + " → " +
            to.joinToString(" + ") { com.kilombino.pyblockwatch.ui.i18n.I18n.tr(MovementTags.label(it)) }

    /** The tab a tap opens: the wallet the money reached. */
    fun tab(chain: Chain, to: List<String>): String = when {
        chain != Chain.BLAKE2B -> OpenTab.SPAMCOIN
        to.firstOrNull() == MovementTags.HOT -> OpenTab.BTC_HOT
        to.firstOrNull() == MovementTags.WATCH -> OpenTab.BTC_WATCH
        to.firstOrNull() == MovementTags.LIGHTNING -> OpenTab.LIGHTNING
        else -> OpenTab.BTC
    }
}
