package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.ui.i18n.Text

/** What ticking a held coin in coin control means, said before it is freed (whole sentences, as translated). */
const val HELD_COIN_WARNING = "This coin is held by a Kilojoin round you signed whose time is over without every signature. " +
    "Spending it here spends the coin the round signed, so the round's transaction can never go out: nobody else's coins " +
    "are touched, and theirs are freed too once your transaction is 6 blocks deep. If the last signatures still arrive " +
    "before your transaction confirms, either one may go out, never both."

/** The same for a round that was a payment through a pool. */
const val HELD_COIN_PAY_WARNING = "This coin is held by a Kilojoin payment round you signed whose time is over without every " +
    "signature. Spending it here spends the coin the round signed, so that payment can never go out: pay it again another " +
    "way if you still want to. Nobody else's coins are touched. If the last signatures still arrive before your transaction " +
    "confirms, either one may go out, never both."

/** "HH:MM", or the day too when it is not today. */
internal fun heldTime(at: Long): String {
    val d = java.util.Date(at * 1000)
    val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).let { it.format(d) == it.format(java.util.Date()) }
    return java.text.SimpleDateFormat(if (today) "HH:mm" else "yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(d)
}

/**
 * Coin control's list of the coins a signed Kilojoin round still holds past its time: never picked on their own,
 * each one with what it is and from when it can be taken back. Tapping one (once it can) asks first ([onPick]).
 */
@Composable
internal fun HeldCoinsList(held: List<HeldUtxo>, chain: Chain, onPick: (HeldUtxo) -> Unit) {
    if (held.isEmpty()) return
    val now = System.currentTimeMillis() / 1000
    Spacer(Modifier.height(6.dp))
    Text("Held by a Kilojoin round", color = Warn, style = MaterialTheme.typography.labelMedium)
    held.forEach { h ->
        val ready = now >= h.from
        Row(
            Modifier.fillMaxWidth().then(if (ready) Modifier.clickable { onPick(h) } else Modifier).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("⛓", color = Warn, modifier = Modifier.width(26.dp))
            Column(Modifier.weight(1f)) {
                Text(BalanceUnit.amount(h.utxo.value, chain), color = if (ready) TextMain else TextFaint,
                    style = MaterialTheme.typography.bodyMedium)
                Text("${h.utxo.txid.take(8)}…:${h.utxo.vout}", color = TextFaint, style = MaterialTheme.typography.bodySmall)
                Text(if (ready) "held by a round you signed whose time is over: tap to free it and use it"
                    else "held by a round you signed: it can be released from ${heldTime(h.from)}",
                    color = Warn, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
