package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.crypto.Address
import com.kilombino.pyblockwatch.crypto.Hashes.toHex
import com.kilombino.pyblockwatch.crypto.Secp256k1
import com.kilombino.pyblockwatch.ln.Kiloswap
import com.kilombino.pyblockwatch.ln.KiloswapRunner
import com.kilombino.pyblockwatch.ln.Lightning
import com.kilombino.pyblockwatch.ln.Lnd
import com.kilombino.pyblockwatch.ui.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Move sats from your channels to on-chain" (Kiloswap, Lightning → on-chain): frees room in the
 * user's own channels and pays the amount, less the fees, to a fresh address of their on-chain
 * wallet. Everything that is checked and why lives in [Kiloswap]; this is the form, the
 * confirmation with every figure, and the swaps under way with their timeout block.
 */
@Composable
internal fun KiloswapPanel(vm: WalletViewModel, accent: Color, s: Lightning.Status.Running) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var pair by remember { mutableStateOf<Kiloswap.Pair?>(null) }
    var amountText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Kiloswap.Swap?>(null) }
    val swaps by KiloswapRunner.swaps.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { KiloswapRunner.load(ctx) }; KiloswapRunner.follow(ctx) }
    val canSend = s.channels.sumOf { it.sendable }

    Panel(accent = accent) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text("Move sats from your channels to on-chain (Kiloswap)", style = MaterialTheme.typography.bodySmall,
                color = TextSoft, modifier = Modifier.weight(1f))
            Text(if (open) "▲" else "▼", color = TextFaint)
        }
        // Swaps under way are always shown, folded or not.
        swaps.filter { it.open || System.currentTimeMillis() / 1000 - it.created < 86400 }.forEach { w -> SwapRow(w, accent) }
        val unreadable by KiloswapRunner.unreadable.collectAsState()
        if (unreadable.isNotEmpty()) Text("${unreadable.size} saved swap(s) can't be read now: this device's keystore refused their secrets. " +
            "They are kept as they are; open the app again later. If it lasts, don't reset the app or its data.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        if (!open) return@Panel
        LaunchedEffect(Unit) {
            pair = runCatching { withContext(Dispatchers.IO) { Kiloswap.pair(Kiloswap.Http) } }
                .onFailure { err = "Kiloswap does not answer: " + it.message }.getOrNull()
        }
        Spacer(Modifier.height(6.dp))
        Explain("Frees room in your own channels so you can receive more over Lightning, and pays it to a new address of your " +
            "on-chain wallet. Your Lightning node pays a held invoice; Kiloswap locks the amount on-chain; only once that is " +
            "confirmed and checked here does the phone claim it with a secret only it knows. If anything goes wrong, the " +
            "Lightning payment comes back by itself.")
        val p = pair
        if (p == null) { if (err == null) Text("Asking Kiloswap…", style = MaterialTheme.typography.bodySmall, color = TextFaint) }
        else {
            val amount = amountText.toLongOrNull() ?: 0
            Text("From ${groupSats(p.minimal)} to ${groupSats(minOf(p.maximal, canSend))} sats · fee ${p.percentage}% + network fees",
                style = MaterialTheme.typography.bodySmall, color = TextSoft)
            OutlinedTextField(value = amountText, onValueChange = { amountText = it.filter(Char::isDigit).take(9); err = null },
                label = { Text("sats to move", style = MaterialTheme.typography.bodySmall) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            if (amount > 0) Text("You receive about ${groupSats(p.receive(amount))} sats on-chain (Kiloswap ${groupSats(p.serviceFee(amount))}, " +
                "lockup ${groupSats(p.lockupFee)}, claim ~${groupSats(p.claimFee)})", style = MaterialTheme.typography.labelSmall, color = TextFaint)
            val ok = amount in p.minimal..p.maximal && amount <= canSend
            if (amount > canSend) Text("Your channels can send ${groupSats(canSend)} sats now.", style = MaterialTheme.typography.bodySmall, color = Warn)
            Button(enabled = ok && !busy, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = accent), onClick = {
                busy = true; err = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { prepare(vm, p, amount) } }
                        .onSuccess { confirm = it }.onFailure { err = it.message }
                    busy = false
                }
            }) { Text(if (busy) "CHECKING…" else "MOVE TO ON-CHAIN") }
        }
        err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Bad) }
    }

    confirm?.let { w ->
        KwAlertDialog(onDismissRequest = { confirm = null },
            title = { Text("Move ${groupSats(w.amount)} sats to on-chain?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Your node pays ${groupSats(w.amount)} sats over Lightning. Kiloswap locks ${groupSats(w.onchainAmount)} sats " +
                        "on-chain; after the claim's network fee they arrive at ${shortAddress(w.toAddress)} (a new address of this wallet).",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Checked here: the lockup address, the invoice (amount and our secret's hash) and the fees.",
                        style = MaterialTheme.typography.bodySmall, color = Good)
                    Text("Timeout: block ${w.timeout}. If the coins are not claimed by then, Kiloswap takes them back and your " +
                        "Lightning payment, never settled, comes back. Keep the app open from time to time until it says done.",
                        style = MaterialTheme.typography.bodySmall, color = Warn)
                }
            },
            confirmButton = { TextButton(onClick = { confirm = null
                runCatching { KiloswapRunner.pay(ctx, w) }.onFailure { err = it.message } }) { Text("PAY AND MOVE", color = accent) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("CANCEL") } })
    }
}

/**
 * Creates the swap and checks it (nothing paid yet): fresh secrets, a fresh address of the
 * on-chain wallet, the service's answer against what is rebuilt here. Saved before it is shown,
 * so a restart can still claim once it has been paid.
 */
private suspend fun prepare(vm: WalletViewModel, p: Kiloswap.Pair, amount: Long): Kiloswap.Swap {
    val ctx = vm.getApplication<android.app.Application>()
    val toAddress = vm.receiveAddress(vm.nextReceiveIndex())?.first ?: throw IllegalStateException("no on-chain address to pay to")
    val toScript = Address.decodeToScriptPubKey(toAddress)
    val (pre, key) = Kiloswap.newSecrets()
    val claimPub = Secp256k1.compress(Secp256k1.publicPoint(key))
    val hash = com.kilombino.pyblockwatch.crypto.Hashes.sha256(pre)
    val c = Kiloswap.create(Kiloswap.Http, amount, hash, claimPub, p.hash)
    val d = Lnd.decode(c.invoice)
    val tip = KiloswapRunner.wallet(ctx).tip()
    Kiloswap.mismatch(c, amount, hash, claimPub, p, Kiloswap.Invoice(d.hash, d.sats, d.blake2b), tip)?.let {
        throw IllegalStateException("Not paid: $it.")
    }
    val w = Kiloswap.Swap(c.id, amount, pre.toHex(), key.toString(16), c.invoice, c.refundPublicKey, c.lockupAddress,
        c.timeoutBlockHeight, c.onchainAmount, toScript.toHex(), toAddress, System.currentTimeMillis() / 1000,
        claimFeeRate = Kiloswap.claimFeeRate(p, toScript.size))
    KiloswapRunner.save(ctx, w)
    return w
}

@Composable
private fun SwapRow(w: Kiloswap.Swap, accent: Color) {
    val (text, color) = when (w.phase) {
        Kiloswap.Phase.CREATED -> "Not paid (nothing sent)" to TextFaint
        Kiloswap.Phase.PAID -> (if (w.lockupTxid == null) "Paid and held · waiting for Kiloswap's lockup" else "Lockup seen · waiting for it to confirm") to Warn
        Kiloswap.Phase.CLAIMED -> "Claimed · waiting for the claim to confirm" to Warn
        Kiloswap.Phase.DONE -> "✅ Done: ${groupSats(w.onchainAmount)} sats on their way to your wallet" to Good
        Kiloswap.Phase.FAILED -> "Not done: ${w.note ?: "failed"}. The Lightning payment comes back by itself." to Bad
    }
    Column(Modifier.fillMaxWidth()) {
        Text("⇄ ${groupSats(w.amount)} sats · $text", style = MaterialTheme.typography.bodySmall, color = color)
        if (w.open) Text("timeout block ${w.timeout}" + (w.note?.let { " · $it" } ?: ""), style = MaterialTheme.typography.labelSmall, color = TextFaint)
    }
}
