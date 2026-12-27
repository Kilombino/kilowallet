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

/**
 * A coin stuck in a pool (1.8.1, TG 19608): what spending it means, said before it is ticked (whole sentences, as
 * translated). Spending it is what unlocks it; until that spend is out, the round could still take it.
 */
const val HELD_COIN_WARNING = "This coin is stuck in a Kilojoin round you signed whose time is over without every signature. " +
    "Spending it unlocks it: once your spend is out, the round's transaction can never go out, and nobody else's coins are " +
    "touched (theirs are freed once your spend is 6 blocks deep). Until your spend is sent, the round could still take the " +
    "coin if the last signatures arrive: you lose nothing (you get your mixed output), but this payment would then fail and " +
    "have to be made again."

/** The same for a round that was a payment through a pool. */
const val HELD_COIN_PAY_WARNING = "This coin is stuck in a Kilojoin payment round you signed whose time is over without every " +
    "signature. Spending it unlocks it: once your spend is out, that payment through the pool can never go out (pay it again " +
    "another way if you still want to), and nobody else's coins are touched. Until your spend is sent, the round could still " +
    "take the coin if the last signatures arrive: the payment through the pool is then made, and this one would fail and have " +
    "to be made again."

/** The line under a coin stuck in a pool: spendable now, or from when (the hour of grace after the time to sign). */
internal fun stuckLine(from: Long, now: Long = System.currentTimeMillis() / 1000): String =
    if (now >= from) "Coin stuck in a pool — spend it to unlock it" else "Coin stuck in a pool — available after ${heldTime(from)}"

/** Asked before a stuck coin is freed and used ([onConfirm]); never for anything else. */
@Composable
internal fun StuckCoinDialog(pay: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) = KwAlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Spend a coin stuck in a pool?") },
    text = { Text(if (pay) HELD_COIN_PAY_WARNING else HELD_COIN_WARNING, style = MaterialTheme.typography.bodySmall) },
    confirmButton = { androidx.compose.material3.TextButton(onClick = onConfirm) { Text("SPEND IT", color = Warn) } },
    dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("KEEP IT HELD", color = TextSoft) } },
    containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
)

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
    Text("Stuck in a pool", color = Warn, style = MaterialTheme.typography.labelMedium)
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
                Text(stuckLine(h.from, now), color = Warn, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
