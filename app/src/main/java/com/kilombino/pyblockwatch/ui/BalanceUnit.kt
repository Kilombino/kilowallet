package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * How the balance's big figure reads (Kilombino TG 16752): in sats (the default, an exact integer,
 * no decimals) or in BTC (8 decimals), with the other unit on the small line under it. Only the
 * balance cards follow it, and the on-chain amount lists next to them (the wallet's tabs ACTIVITY, COINS, MINED and
 * ADDRESSES, an address's coins, coin control: [amount]). Amounts typed to send, fees, sat/vB, the widget and coinjoin denominations stay in sats.
 */
object BalanceUnit {
    private const val KEY = "balance_in_btc"
    var inBtc by mutableStateOf(false)
        private set
    private var appCtx: android.content.Context? = null
    private fun prefs(ctx: android.content.Context) = ctx.getSharedPreferences("pyblockwatch", android.content.Context.MODE_PRIVATE)

    fun init(ctx: android.content.Context) {
        appCtx = ctx.applicationContext
        inBtc = prefs(ctx).getBoolean(KEY, false)
    }

    fun set(btc: Boolean) {
        inBtc = btc
        appCtx?.let { prefs(it).edit().putBoolean(KEY, btc).apply() }
    }

    /** The big figure and its unit: "12 345" + "sats", or "0.00012345" + "BTC" ([coin] for the other chain). */
    fun big(sats: Long, satsUnit: String, coin: String): Pair<String, String> =
        if (inBtc) btc(sats) to coin else groupSats(sats) to satsUnit

    /** The small line under it: the other unit. */
    fun small(sats: Long, satsUnit: String, coin: String): String =
        if (inBtc) "${groupSats(sats)} $satsUnit" else "${btc(sats)} $coin"

    fun btc(sats: Long): String = String.format(Locale.US, "%.8f", sats / 100_000_000.0)

    /** An amount in a list next to the balance, in the balance's unit: "12 345 sats" or "0.00012345 BTC". */
    fun amount(sats: Long, satsUnit: String = "sats", coin: String = "BTC"): String =
        if (inBtc) "${btc(sats)} $coin" else "${groupSats(sats)} $satsUnit"

    /** [amount] with the units of [chain], as its balance card names them. */
    fun amount(sats: Long, chain: com.kilombino.pyblockwatch.chain.Chain): String =
        if (chain == com.kilombino.pyblockwatch.chain.Chain.BLAKE2B) amount(sats) else amount(sats, "poolsats", "Spamcoin")
}

/** The sats ↔ BTC switch next to the balance. */
@Composable
internal fun BalanceUnitToggle(accent: Color, coin: String = "BTC") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FiatChip("sats", !BalanceUnit.inBtc, accent) { BalanceUnit.set(false) }
        Spacer(Modifier.width(4.dp))
        FiatChip(coin, BalanceUnit.inBtc, accent) { BalanceUnit.set(true) }
    }
}
