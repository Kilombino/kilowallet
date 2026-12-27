package com.kilombino.pyblockwatch.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import com.kilombino.pyblockwatch.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.compose.foundation.border
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import com.kilombino.pyblockwatch.ark.Ark
import com.kilombino.pyblockwatch.data.Contacts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/*
 * Ark tab of Simple mode. The engine (Paperclip/bark, in Rust) runs in this process and
 * talks to the Paperclip Ark server; chain data comes from mempool.kilombino.com.
 */

private sealed interface ArkView {
    data object Starting : ArkView
    data class Failed(val message: String) : ArkView
    data object NoWallet : ArkView
    data object Ready : ArkView
    /** Brought back by a backup file, waiting to be turned on. */
    data object Paused : ArkView
}

/** The user's fiat choice and the latest price, for "≈ $" lines across the Ark tab. */
private data class FiatCtx(val market: com.kilombino.pyblockwatch.data.MarketData?, val code: String)
private val LocalFiat = androidx.compose.runtime.compositionLocalOf { FiatCtx(null, "USD") }

/** "≈ €1.23" for [sats] in the currency chosen in Settings, or null without a price. */
@Composable
private fun fiatOf(sats: Long): String? {
    val f = LocalFiat.current
    val v = f.market?.fiatValue(sats, f.code) ?: return null
    val c = com.kilombino.pyblockwatch.data.Fiat.of(f.code)
    // Ark amounts are often cents: keep a third decimal below one unit (of a currency that has cents).
    val abs = kotlin.math.abs(v)
    val n = String.format(Locale.US, if (abs < 1 && c.decimals > 0) "%.3f" else "%,.${c.decimals}f", abs)
    return (if (v < 0) "≈ −" else "≈ ") + (c.symbol?.let { it + n } ?: "$n ${c.code}")
}

@Composable
fun ArkScreen(vm: WalletViewModel, accent: Color, pull: Int = 0) {
    val ui by vm.state.collectAsState()
    androidx.compose.runtime.CompositionLocalProvider(LocalFiat provides FiatCtx(ui.market, ui.fiat)) {
        ArkScreenBody(vm, accent, pull)
    }
}

@Composable
private fun ArkScreenBody(vm: WalletViewModel, accent: Color, pull: Int) {
    val activity = LocalContext.current as FragmentActivity
    val ctx = activity.applicationContext
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<ArkView>(ArkView.Starting) }
    var balance by remember { mutableStateOf<Ark.Balance?>(null) }
    var expiry by remember { mutableStateOf<Int?>(null) }
    var history by remember { mutableStateOf<List<Ark.Movement>>(emptyList()) }
    var fingerprint by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<String?>(null) }   // "receive" | "send" | "board"
    var askSave by remember { mutableStateOf<String?>(null) }  // a destination just paid, to offer saving
    // The renewal quote, shown in a confirmation dialog before anything happens.
    var renew by remember { mutableStateOf<Ark.Estimate?>(null) }
    // New Ark words, shown once right after activation so they get written down.
    var newWords by remember { mutableStateOf<List<String>?>(null) }
    // The engine reads the chain through mempool.kilombino.com; the wallet through its Electrum
    // server. If the two disagree, one of them is behind or hiding blocks.
    var tipMismatch by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        val b = withContext(Dispatchers.IO) { runCatching { Ark.balance(ctx) }.getOrNull() }
        balance = b
        expiry = withContext(Dispatchers.IO) { Ark.blocksToNearestExpiry() }
        history = withContext(Dispatchers.IO) { runCatching { Ark.activity() }.getOrDefault(emptyList()) }
        fingerprint = withContext(Dispatchers.IO) { Ark.stateFingerprint() }
        // The engine's chain source against the BTC server and the verified headers: the tip,
        // and every on-chain transaction the engine calls confirmed (ArkCrossCheck).
        tipMismatch = withContext(Dispatchers.IO) { com.kilombino.pyblockwatch.ark.ArkCrossCheck.check(ctx) }
        // The same alerts as the background watcher, so a movement pops up while the app is open.
        withContext(Dispatchers.IO) {
            if (com.kilombino.pyblockwatch.data.Store(ctx).notificationsEnabled)
                runCatching { com.kilombino.pyblockwatch.data.ArkWatch.evaluate(ctx, com.kilombino.pyblockwatch.data.Notifier(ctx)) }
        }
    }

    fun run(label: String, guard: String? = null, block: suspend () -> String?) {
        // A spend runs once at a time (a second tap while it signs does nothing); other actions as before.
        val launch: (suspend kotlinx.coroutines.CoroutineScope.() -> Unit) -> Unit = { body ->
            if (guard != null) com.kilombino.pyblockwatch.data.SpendGuard.launch(scope, guard, body) else scope.launch(block = body)
        }
        launch {
            busy = label; message = null
            message = try { block() } catch (e: Exception) { "Error: " + (e.message ?: e.toString()) }
            busy = null
            runCatching { reload() }
        }
    }

    // Anything that moves funds asks for the fingerprint (or screen lock) first, as on the
    // XBT side. A phone without any screen lock has nothing to ask and goes straight on.
    fun secured(what: String, label: String, block: suspend () -> String?) =
        Biometric.confirm(activity, what, "Confirm it is you",
            onSuccess = { run(label, "ark-spend", block) },
            onError = { message = "Error: $it" })

    var turnOn by remember { mutableIntStateOf(0) }
    LaunchedEffect(turnOn) {
        if (Ark.paused(ctx)) { view = ArkView.Paused; return@LaunchedEffect }
        view = ArkView.Starting
        view = try {
            withContext(Dispatchers.IO) {
                Ark.ensureStarted(ctx)
                if (Ark.hasWallet()) { Ark.syncOnchain(); ArkView.Ready } else ArkView.NoWallet
            }
        } catch (e: Exception) { ArkView.Failed(e.message ?: e.toString()) }
        if (view == ArkView.Ready) reload()
        // Keep the figures live while the tab is open; boards and rounds settle on their own.
        var tick = 0
        while (true) {
            delay(30_000)
            if (view != ArkView.Ready || !AppVisible.value) continue
            // A deposit should show up within a couple of minutes even between blocks.
            if (++tick % 4 == 0) withContext(Dispatchers.IO) { Ark.syncOnchain() }
            runCatching { reload() }
        }
    }

    // Pulled down in Simple mode: look at the chain now and reload the figures.
    LaunchedEffect(pull) {
        if (pull > 0 && view == ArkView.Ready) {
            withContext(Dispatchers.IO) { Ark.syncOnchain() }
            runCatching { reload() }
        }
    }

    val fresh = newWords
    if (fresh != null) ArkNewWords(fresh, accent) { newWords = null }
    else when (val v = view) {
        ArkView.Starting -> Panel(accent = accent) {
            SectionLabel("Ark", accent); Spacer(Modifier.height(8.dp))
            Text("Starting the Ark engine…", style = MaterialTheme.typography.bodyMedium, color = TextSoft)
        }
        is ArkView.Failed -> Panel(accent = Bad) {
            SectionLabel("Ark could not start", Bad); Spacer(Modifier.height(8.dp))
            Explain(v.message)
        }
        ArkView.Paused -> Panel(accent = accent) {
            SectionLabel("Ark wallet in your backup", accent); Spacer(Modifier.height(8.dp))
            Explain("The backup file brought back an Ark wallet. It stays off, without looking up balances or sending alerts, until you turn it on.")
            Spacer(Modifier.height(10.dp))
            Button(onClick = { Ark.setPaused(ctx, false); Ark.setAnnounceFound(ctx, true); turnOn++ },
                colors = ButtonDefaults.buttonColors(containerColor = accent), modifier = Modifier.fillMaxWidth()) {
                Text("TURN ON ARK", color = Ink, style = MaterialTheme.typography.titleMedium)
            }
        }
        ArkView.NoWallet -> {
            ArkWarnings()
            ArkActivate(vm, accent) { words ->
                newWords = words
                view = ArkView.Ready
                scope.launch { reload() }
            }
        }
        ArkView.Ready -> {
            ArkBalancePanel(balance, expiry, history.firstOrNull { it.kind == "move into Ark" && it.confirmations != null }?.confirmations,
                            accent, onFiat = vm::setFiat,
                            onRescan = { run("Looking for missing coins in the server's records…") {
                                withContext(Dispatchers.IO) { Ark.rescanRecovery(ctx) }
                                "Looked through the server's records of your coins: the balance above is up to date."
                            } })
            tipMismatch?.let { Text("⚠ $it", style = MaterialTheme.typography.bodySmall, color = Warn) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ArkButton("RECEIVE", sheet == "receive", accent, Modifier.weight(1f)) { sheet = if (sheet == "receive") null else "receive" }
                ArkButton("SEND", sheet == "send", accent, Modifier.weight(1f)) { sheet = if (sheet == "send") null else "send" }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ArkButton("MOVE INTO ARK", sheet == "board", accent, Modifier.weight(1f)) { sheet = if (sheet == "board") null else "board" }
                ArkButton("RENEW", renew != null, accent, Modifier.weight(1f)) {
                    scope.launch {
                        busy = "Calculating the renewal cost…"
                        renew = withContext(Dispatchers.IO) { Ark.estimateRenew() }
                            ?: Ark.Estimate(0, 0, 0, false, "", "Could not calculate the cost. Try again in a moment.")
                        busy = null
                    }
                }
            }
            renew?.let { e ->
                ArkRenewDialog(e, accent,
                    onConfirm = { chosen ->
                        renew = null
                        secured("Renew Ark coins", "Renewing coins…") {
                            withContext(Dispatchers.IO) {
                                Ark.renewSkippingRejected(ctx, chosen ?: Ark.arkCoins().map { it.id })
                            }
                        }
                    },
                    onDismiss = { renew = null })
            }
            when (sheet) {
                "receive" -> ArkReceiveSheet(accent, busy) { action, done ->
                    run(action.first) { val r = withContext(Dispatchers.IO) { action.second() }; done(r); null }
                }
                "send" -> ArkSendSheet(accent, (balance?.onchainConfirmed ?: 0)) { dest, sats, approved, fromDeposit, coins, rate ->
                    secured("Send from Ark", "Sending…") {
                        // Offer to keep the destination as soon as the payment is confirmed:
                        // a Lightning payment can take a minute to report its outcome, and the
                        // cost was already reviewed, so the destination is known to be valid.
                        askSave = dest
                        val result = withContext(Dispatchers.IO) {
                            when {
                                coins.isNotEmpty() && fromDeposit -> Ark.sendDepositCoins(dest, sats, coins, approved, rate)
                                coins.isNotEmpty() && dest.startsWith("ark1", true) && sats != null && approved != null ->
                                    Ark.sendArkCoins(dest, sats, approved, coins)
                                coins.isNotEmpty() -> Ark.withdrawCoins(dest, coins, approved)
                                fromDeposit -> Ark.sendFromDeposit(dest, sats, approved, rate)
                                else -> Ark.send(dest, sats, approved)
                            }
                        }.ifBlank { "Sent." }
                        result
                    }
                    sheet = null
                }
                "board" -> ArkBoardSheet(balance, accent) { sats, rate, coins ->
                    secured("Move into Ark", "Moving funds into Ark…") {
                        withContext(Dispatchers.IO) {
                            when {
                                coins != null -> Ark.boardCoins(coins, sats, rate)
                                sats == null -> Ark.boardAll(rate)
                                else -> Ark.board(sats, rate)
                            }
                        }
                        "Moving into Ark. It becomes spendable after ${Ark.BOARD_CONFIRMATIONS} confirmations."
                    }
                    sheet = null
                }
                else -> {}
            }
            if (history.isNotEmpty()) ArkHistory(history, accent, vm.explorerFor(com.kilombino.pyblockwatch.chain.Chain.BLAKE2B), balance?.spendable)
            ArkBackupPanel(fingerprint, accent) { message = it }
            ArkEmergencyPanel(accent, activity) { message = it }
            ArkEngineLog(accent) { message = it }
            ArkWarnings()
        }
    }
    askSave?.let { d -> SaveContactPrompt(d, accent) { saved -> askSave = null; if (saved) scope.launch { runCatching { reload() } } } }
    busy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("Error")) Bad else Good) }
}

@Composable
private fun ArkButton(label: String, selected: Boolean, accent: Color, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = if (selected) accent else PanelSoft,
                                             contentColor = if (selected) Ink else accent),
        shape = PillShape, modifier = modifier.height(52.dp),
    ) { Text(label, style = MaterialTheme.typography.titleSmall) }
}

@Composable
private fun ArkBalancePanel(b: Ark.Balance?, expiry: Int?, boardConfs: Int?, accent: Color, onFiat: (String) -> Unit, onRescan: () -> Unit) {
    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Your Ark wallet", accent)
            Spacer(Modifier.weight(1f))
            StreetEye(TextSoft)
        }
        val deposit = (b?.onchainConfirmed ?: 0) + (b?.onchainPending ?: 0)
        val total = (b?.arkTotal ?: 0) + deposit + (b?.lightningPending ?: 0)
        if (StreetMode.hidden) Text(StreetMode.MASK, style = MaterialTheme.typography.headlineMedium, color = accent)
        else Row(verticalAlignment = Alignment.Bottom) {
            Text(groupSats(total), style = MaterialTheme.typography.displayLarge, color = accent)
            Spacer(Modifier.width(8.dp))
            Text("sats", style = MaterialTheme.typography.titleLarge, color = accent.copy(alpha = 0.7f))
        }
        // The same currency choice as the XBT tab and the widget.
        val code = LocalFiat.current.code
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(street(fiatOf(total) ?: "≈ –"), style = MaterialTheme.typography.headlineSmall, color = TextMain,
                 modifier = Modifier.weight(1f))
            FiatPicker(code, LocalFiat.current.market, accent, onFiat)
        }
        if (b == null) { Text("Loading…", style = MaterialTheme.typography.bodySmall, color = TextFaint); return@Panel }
        if (b.pendingBoard > 0) Text("entering Ark: ${street(groupSats(b.pendingBoard) + " sats")} · " +
                                     (boardConfs?.let { "$it of ${Ark.BOARD_CONFIRMATIONS} confirmations" }
                                         ?: "needs ${Ark.BOARD_CONFIRMATIONS} confirmations"),
                                     style = MaterialTheme.typography.bodySmall, color = Warn)
        if (b.pendingRound > 0) Text("in the next round: " + street("${groupSats(b.pendingRound)} sats"),
                                     style = MaterialTheme.typography.bodySmall, color = Warn)
        // Where it is: Ark coins, the on-chain deposit, and Lightning still settling.
        Spacer(Modifier.height(6.dp))
        PocketRow("In Ark", b.spendable, "spendable", Good)
        if (b.refused > 0) Text("Not counted: " + street("${groupSats(b.refused)} sats") + " in coins the server refused in the " +
            "last renewal as already spent: an earlier round renewed them and this phone did not record the new coins. " +
            "LOOK FOR MISSING COINS fetches them from the server's records of your coins.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        if (b.refused > 0) TextButton(onClick = onRescan) { Text("LOOK FOR MISSING COINS", color = accent) }
        PocketRow("On-chain deposit", deposit,
            if (b.onchainPending > 0) street(groupSats(b.onchainPending)) + " unconfirmed · not in Ark yet" else "not in Ark yet", TextSoft)
        if (b.lightningPending > 0) PocketRow("Lightning", b.lightningPending, "settling", Warn)
        if (b.pendingExit > 0) Text("leaving Ark (emergency exit): " + street("${groupSats(b.pendingExit)} sats"),
                                    style = MaterialTheme.typography.bodySmall, color = Bad)
        expiry?.let {
            Spacer(Modifier.height(6.dp))
            val days = it * 10 / 1440.0
            Text(
                "Next coin expires in $it blocks (≈ " + String.format(Locale.US, "%.1f", days) + " days). " +
                    "The wallet renews it while it is open; tap RENEW to do it now.",
                style = MaterialTheme.typography.bodySmall,
                color = if (it < 1008) Bad else TextFaint,   // under ~7 days: red
            )
        }
    }
}

@Composable
private fun PocketRow(label: String, sats: Long, note: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.width(130.dp))
        // The amount never wraps; a long note does, on the right, instead of squeezing it.
        Text(street(groupSats(sats) + " sats"), style = MaterialTheme.typography.bodyMedium, color = color, maxLines = 1, softWrap = false)
        Spacer(Modifier.width(8.dp))
        Text(note, style = MaterialTheme.typography.bodySmall, color = TextFaint, modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun ArkReceiveSheet(
    accent: Color, busy: String?,
    run: (Pair<String, () -> String>, (String) -> Unit) -> Unit,
) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var shown by remember { mutableStateOf<Pair<String, String>?>(null) }  // label, text
    var amount by remember { mutableStateOf("") }
    // The invoice is made here rather than through run(): its progress and any error belong
    // next to the button. Through run() they went to the foot of the screen, out of sight,
    // while the previous invoice stayed up and looked like the "new" one.
    val scope = rememberCoroutineScope()
    var invoicing by remember { mutableStateOf(false) }
    var invoiceError by remember { mutableStateOf<String?>(null) }
    var lnState by remember { mutableStateOf<String?>(null) }
    Panel(accent = accent) {
        SectionLabel("Receive", accent)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ArkButton("ARK", false, accent, Modifier.weight(1f)) {
                run("Getting an Ark address…" to { Ark.arkAddress() }) { shown = "Ark address" to it }
            }
            ArkButton("DEPOSIT", false, accent, Modifier.weight(1f)) {
                run("Getting a deposit address…" to { Ark.onchainAddress().also { Ark.rememberOwnAddress(ctx, it) } }) { shown = "On-chain deposit address" to it }
            }
            ArkButton("⚡ OFFER", false, accent, Modifier.weight(1f)) {
                val sats = amount.toLongOrNull()
                run("Getting your reusable offer…" to { Ark.reusableOffer("Kilombino wallet", sats) }) {
                    shown = "Reusable Lightning offer (BOLT12)" + (sats?.let { " for $it sats" } ?: ", any amount") to it
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = amount, onValueChange = { amount = it.filter(Char::isDigit) },
                label = { Text("sats for Lightning") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            ArkButton(if (invoicing) "…" else "⚡ INVOICE", false, accent, Modifier.width(130.dp)) {
                if (invoicing) return@ArkButton
                val sats = amount.toLongOrNull()
                if (sats == null || sats <= 0) { invoiceError = "Type the amount in sats first."; return@ArkButton }
                // Each press is a new invoice: the old one goes away at once, so it can't be
                // taken for the new one (or paid twice) while the engine is still working.
                shown = null; invoiceError = null; invoicing = true
                scope.launch {
                    try {
                        val inv = withContext(Dispatchers.IO) {
                            // The engine would make an invoice whose payment can never be claimed: the
                            // payer's HTLC is refused and the payment fails. Refuse it here instead.
                            val net = Ark.estimateLightningReceive(sats)?.amount
                            require(net == null || net >= Ark.MIN_OUTPUT_SAT) {
                                "An invoice of $sats sats leaves you ${net ?: 0} after the receive cost, below the " +
                                    "${Ark.MIN_OUTPUT_SAT}-sat minimum, so the payment would fail. Ask for at least about 5 500 sats."
                            }
                            Ark.lightningInvoice(sats, null)
                        }
                        lnState = null
                        shown = "Lightning invoice ($sats sats)" to inv
                    } catch (e: Exception) {
                        invoiceError = "Could not create the invoice: " + (e.message ?: e.toString())
                    } finally { invoicing = false }
                }
            }
        }
        FiatAmountField(amount, { amount = it }, market = LocalFiat.current.market, fiat = LocalFiat.current.code)
        if (invoicing) Text("Creating a new Lightning invoice… It can take a minute while the wallet " +
            "finishes other work, such as claiming an earlier payment.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        invoiceError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Bad) }
        Text("Lightning: up to ${groupSats(Ark.MAX_LIGHTNING_SAT)} sats per payment. Deposits become Ark funds with MOVE INTO ARK (minimum ${groupSats(Ark.MIN_BOARD_SAT)} sats).",
             style = MaterialTheme.typography.bodySmall, color = TextFaint)
        // Before creating a Lightning invoice, show what will actually arrive.
        val lnSats = amount.toLongOrNull()
        var lnEst by remember { mutableStateOf<Ark.Estimate?>(null) }
        LaunchedEffect(lnSats) {
            lnEst = if (lnSats != null && lnSats > 0) withContext(Dispatchers.IO) { runCatching { Ark.estimateLightningReceive(lnSats) }.getOrNull() } else null
        }
        lnEst?.let { e ->
            Spacer(Modifier.height(6.dp))
            CostBreakdown(Ark.Estimate(e.amount, e.fee, e.total, e.exact, e.note), "You receive", "Invoice amount", accent)
            if (e.amount < Ark.MIN_OUTPUT_SAT) Text("Too small: after the receive cost you would get ${groupSats(e.amount)} " +
                "sats, below the ${groupSats(Ark.MIN_OUTPUT_SAT)}-sat minimum, so the payer's payment would fail.",
                style = MaterialTheme.typography.bodySmall, color = Bad)
        }
        // Follow the invoice on screen until it is paid, so nobody pays it a second time:
        // a paid invoice can't be paid again and the payer only sees a failure.
        val isInvoice = shown?.first?.startsWith("Lightning invoice") == true
        LaunchedEffect(shown) {
            val inv = shown?.second
            if (!isInvoice || inv == null) return@LaunchedEffect
            while (lnState != "settled") {
                if (AppVisible.value) lnState = withContext(Dispatchers.IO) { Ark.lightningReceiveState(inv) } ?: lnState
                delay(4_000)
            }
        }
        shown?.let { (label, text) ->
            val paid = isInvoice && lnState == "settled"
            Spacer(Modifier.height(10.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = accent)
            if (isInvoice) {
                val (st, col) = when (lnState) {
                    "settled" -> "✅ Paid: this invoice is done, it can't be paid again. Create a new one for another payment." to Good
                    "htlcs-ready", "preimage-revealed", "delivering" -> "⏳ Payment arriving…" to Warn
                    else -> "Waiting for payment. Valid for one payment only." to TextFaint
                }
                Text(st, style = MaterialTheme.typography.bodySmall, color = col)
            }
            Spacer(Modifier.height(6.dp))
            val copier = rememberCopier()
            // A Lightning invoice or offer that doesn't hold together is neither shown nor copied.
            val broken = remember(text) { com.kilombino.pyblockwatch.ln.PayCode.problem(text) }
            if (broken != null) Text(com.kilombino.pyblockwatch.ln.PayCode.copyMessage(broken, com.kilombino.pyblockwatch.ln.PayCode.kind(text)),
                style = MaterialTheme.typography.bodySmall, color = Bad)
            if (!paid && broken == null) androidx.compose.foundation.layout.Box(Modifier.clickable { copier.copy(text) }) { QrImage(if (label.contains("Lightning")) text.uppercase() else text, 230) }
            Spacer(Modifier.height(6.dp))
            if (broken == null) Text(text, style = MaterialTheme.typography.bodySmall, color = TextMain, modifier = Modifier.clickable { copier.copy(text) })
            copier.refused?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Bad) }
            Row {
                if (broken == null) TextButton(onClick = { copier.copy(text) }) { Text(if (copier.copied) "COPIED ✓" else "COPY", color = if (copier.copied) Good else accent) }
                if (label.contains("BOLT12")) TextButton(onClick = {
                    run("Disabling the offer…" to { Ark.disableOffer(); "" }) { shown = null }
                }) { Text("DISABLE", color = TextSoft) }
            }
            if (label.contains("BOLT12")) Text(
                "One code you can share and be paid on many times; each payment lands in Ark. " +
                    "It only works while this wallet is running: keep notifications on so it stays up " +
                    "in the background. If the phone is off, the payer sees the payment fail and " +
                    "nothing is lost. Each payment pays the Lightning receive cost (about 4 100 sats: " +
                    "recovery reserve plus the server's fee). " +
                    "Payments under about 5 500 sats fail: after the receive cost too little would be left. " +
                    "Save a backup file after creating it: the file brings this same offer back on a new " +
                    "phone; the words alone give you a new one. " +
                    "Type an amount first to fix it, or leave it empty so payers choose.",
                style = MaterialTheme.typography.bodySmall, color = TextFaint)
        }
    }
}

/** What an Ark send's cost was worked out for: CONFIRM AND SEND sends exactly this. */
internal data class ArkSendInputs(val dest: String, val sats: Long?, val fromDeposit: Boolean, val choose: Boolean,
                                  val coins: List<String>, val rate: Double?)

@Composable
private fun ArkSendSheet(accent: Color, deposit: Long, onSend: (String, Long?, Long?, Boolean, List<String>, Double?) -> Unit) {
    FlowOpenWhileShown()
    var dest by remember { mutableStateOf("") }
    // Coin control: spend exactly the coins ticked here (deposit coins, or Ark coins to withdraw).
    var choose by remember { mutableStateOf(false) }
    var coins by remember { mutableStateOf<List<Ark.Coin>>(emptyList()) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    // Two pockets: Ark coins (Ark, Lightning or a withdrawal) or the plain on-chain deposit.
    var fromDeposit by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf("") }
    var rateText by remember { mutableStateOf("") }
    // The cost shown, with exactly what it was worked out for: CONFIRM sends that, not the fields.
    var review by remember { mutableStateOf<Pair<ArkSendInputs, Ark.Estimate>?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    // Read from the state itself (not this composition's values), so a late answer compares with what is on screen now.
    fun inputsNow() = ArkSendInputs(dest, amount.toLongOrNull(), fromDeposit, choose, if (choose) picked.toList() else emptyList(),
        if (fromDeposit) rateText.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.1..10_000.0 } else null)
    var reviewError by remember { mutableStateOf<String?>(null) }
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) scanning = true }
    if (scanning) QrScannerDialog(
        onResult = { raw -> dest = scannedDestination(raw); review = null; scanning = false },
        onDismiss = { scanning = false },
    )
    Panel(accent = accent) {
        SectionLabel(if (fromDeposit) "Send from the on-chain deposit" else "Send from Ark", accent)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("From", style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.weight(1f))
            FiatChip("ARK", !fromDeposit, accent) { fromDeposit = false; review = null; picked = emptySet(); choose = false }
            Spacer(Modifier.width(6.dp))
            FiatChip("DEPOSIT · " + street(groupSats(deposit)), fromDeposit, accent) { fromDeposit = true; review = null; picked = emptySet(); choose = false }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable {
            choose = !choose; review = null; picked = emptySet()
            if (choose) scope.launch { coins = withContext(Dispatchers.IO) { if (fromDeposit) Ark.depositCoins() else Ark.arkCoins() } }
        }) {
            Text(if (choose) "☑" else "☐", color = accent, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            Text("Choose coins" + if (!fromDeposit) " (Ark payments and withdrawals to a BTC address)" else "",
                 style = MaterialTheme.typography.bodySmall, color = TextSoft)
        }
        if (choose) CoinPicker(coins, picked, accent) { id -> picked = if (id in picked) picked - id else picked + id; review = null }
        if (fromDeposit) Text("Plain on-chain BTC to a BTC address. Only the network fee; no Ark reserves.",
                              style = MaterialTheme.typography.bodySmall, color = TextFaint)
        // The deposit pays its own network fee, at the rate chosen here. From Ark, a withdrawal to an
        // XBT address leaves in the server's next round, at the round's own fee.
        if (fromDeposit) FeeRatePicker(rateText, accent) { rateText = it; review = null }
        else if (dest.startsWith("bc1", true) || dest.startsWith("1") || dest.startsWith("3")) Text("A withdrawal from Ark leaves in the server's next round: its network fee is the round's, shown in the cost.",
                              style = MaterialTheme.typography.bodySmall, color = TextFaint)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value = dest, onValueChange = { dest = it.trim(); review = null },
            label = { Text("Ark address, Lightning invoice or BTC address") }, modifier = Modifier.fillMaxWidth())
        ContactName(dest, accent)
        Row {
            TextButton(onClick = { clip.getText()?.text?.let { dest = scannedDestination(it); review = null } }) { Text("PASTE", color = accent) }
            TextButton(onClick = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                else cameraPermission.launch(Manifest.permission.CAMERA)
            }) { Text("📷", color = accent, style = MaterialTheme.typography.titleMedium) }
            // From the deposit only XBT addresses; from Ark also Ark addresses and reusable offers.
            ContactsButton(accent, fits = { k -> k == Contacts.Kind.XBT || (!fromDeposit && k != Contacts.Kind.HANDLE) }) {
                dest = it; review = null
            }
        }
        OutlinedTextField(value = amount, onValueChange = { amount = it.filter(Char::isDigit); review = null },
            label = { Text("sats (empty: the invoice's amount, or everything to a BTC address)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        FiatAmountField(amount, { amount = it; review = null },
            market = LocalFiat.current.market, fiat = LocalFiat.current.code)
        Spacer(Modifier.height(8.dp))
        val rv = review
        val r = rv?.second
        if (rv == null || r == null) {
            // Step 1: always show the real cost before anything is signed.
            Button(
                enabled = dest.isNotBlank() && !reviewing,
                onClick = {
                    reviewing = true; reviewError = null
                    // What is estimated, taken once: the estimate is for these, and kept only if they are still on screen.
                    val inp = inputsNow()
                    scope.launch {
                        val e = withContext(Dispatchers.IO) {
                            runCatching {
                                val sats = inp.sats
                                val dest = inp.dest
                                val choose = inp.choose
                                val fromDeposit = inp.fromDeposit
                                val rate = inp.rate
                                when {
                                    choose && inp.coins.isEmpty() -> Ark.Estimate(0, 0, 0, false, "", "Tick the coins to spend.")
                                    fromDeposit && rate == null -> Ark.Estimate(0, 0, 0, false, "", "Choose a network fee (sat/vB, at least 0.1).")
                                    choose && fromDeposit -> Ark.estimateDepositCoins(dest, sats, inp.coins, rate)
                                    choose && dest.startsWith("ark1", true) ->
                                        if (sats == null) Ark.Estimate(0, 0, 0, false, "", "Enter the amount to pay.")
                                        else Ark.estimateArkCoins(dest, sats, inp.coins)
                                    choose && dest.startsWith("ln", true) ->
                                        Ark.Estimate(0, 0, 0, false, "", "Choosing coins works for Ark payments and " +
                                            "withdrawals to a BTC address. Lightning payments pick their coins themselves.")
                                    choose && sats != null -> Ark.Estimate(0, 0, 0, false, "",
                                        "Chosen Ark coins leave whole: leave the amount empty.")
                                    choose -> Ark.estimateWithdrawCoins(dest, inp.coins)
                                    fromDeposit -> Ark.estimateDepositSend(dest, sats, rate)
                                    else -> Ark.estimateSend(dest, sats)
                                }
                            }.getOrNull()
                        }
                        reviewing = false
                        // The fields changed while it was worked out: this cost is not theirs.
                        if (inp != inputsNow()) return@launch
                        if (e == null) reviewError = "Could not estimate the cost. Check the destination and the amount."
                        review = e?.let { inp to it }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                shape = PillShape, modifier = Modifier.fillMaxWidth(),
            ) { Text(if (reviewing) "CALCULATING…" else "REVIEW COST", style = MaterialTheme.typography.titleMedium) }
            reviewError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Bad) }
        } else {
            if (r.problem == null) CostBreakdown(r, "They receive", "You pay in total", accent)
            Spacer(Modifier.height(8.dp))
            r.problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
            // A cost that looks like a slip needs a second yes, as the wallet's own sends do.
            val fee = (r.total - r.amount).coerceAtLeast(0)
            val concern = if (r.problem == null && (fee > 100_000 || (r.amount > 0 && fee * 100 > r.amount * 5)))
                "This fee is high: ${groupSats(fee)} sats." else null
            var feeOk by remember(r) { mutableStateOf(false) }
            concern?.let { FeeGate(it, feeOk) { feeOk = !feeOk } }
            if (r.problem == null) Button(
                enabled = concern == null || feeOk,
                onClick = { val i = rv.first; onSend(i.dest, i.sats, r.total, i.fromDeposit, i.coins, i.rate) },
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
                shape = PillShape, modifier = Modifier.fillMaxWidth(),
            ) { Text("CONFIRM AND SEND", style = MaterialTheme.typography.titleMedium) }
            TextButton(onClick = { review = null }) { Text("change", color = TextSoft) }
        }
    }
}

/** The network fee of an on-chain send: slow / normal / fast from the chain, or typed in sat/vB. */
@Composable
private fun FeeRatePicker(rateText: String, accent: Color, onRate: (String) -> Unit) {
    var rates by remember { mutableStateOf<Ark.FeeRates?>(null) }
    LaunchedEffect(Unit) {
        rates = withContext(Dispatchers.IO) { Ark.onchainFeeRates() }
        if (rateText.isEmpty()) rates?.let { onRate(it.regular.coerceAtLeast(1).toString()) }
    }
    val rate = rateText.replace(',', '.').toDoubleOrNull()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Network fee", style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.weight(1f))
        rates?.let { r ->
            listOf("slow" to r.slow, "normal" to r.regular, "fast" to r.fast).forEach { (name, v) ->
                val value = v.coerceAtLeast(1).toString()
                FiatChip(name, rateText == value, accent) { onRate(value) }
                Spacer(Modifier.width(4.dp))
            }
        }
    }
    OutlinedTextField(value = rateText, onValueChange = { t -> onRate(t.filter { it.isDigit() || it == '.' || it == ',' }) },
        label = { Text("sat/vB (decimals allowed, at least 0.1)") }, singleLine = true,
        isError = rateText.isNotEmpty() && (rate == null || rate < 0.1 || rate > 10_000),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
}

/** Tick boxes over coins, biggest first, with what each holds. */
@Composable
private fun CoinPicker(coins: List<Ark.Coin>, picked: Set<String>, accent: Color, onToggle: (String) -> Unit) {
    if (coins.isEmpty()) { Text("No coins here.", style = MaterialTheme.typography.bodySmall, color = TextFaint); return }
    Column(Modifier.fillMaxWidth().border(1.dp, Line, RoundedCornerShape(10.dp)).padding(8.dp)) {
        coins.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable { onToggle(c.id) }.padding(vertical = 4.dp)) {
                Text(if (c.id in picked) "☑" else "☐", color = accent, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(groupSats(c.amount) + " sats", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                    Text(c.id.take(10) + "…" + c.id.takeLast(6) + "  " + c.note, style = MaterialTheme.typography.bodySmall, color = TextFaint)
                }
            }
        }
        Text("Chosen: " + groupSats(coins.filter { it.id in picked }.sumOf { it.amount }) + " sats in " + picked.size + " coin" +
             (if (picked.size == 1) "" else "s"), style = MaterialTheme.typography.bodySmall, color = TextSoft)
    }
}

/** Amount / cost / total, with the cost in warning colour when it is a big share. */
@Composable
private fun CostBreakdown(e: Ark.Estimate, amountLabel: String, totalLabel: String, accent: Color) {
    // Share of the whole: "4 120 sats (41% of the total)" on a 10 000-sat invoice. As a share of
    // what arrives (70%) it read as if 70% of the invoice went to fees.
    val share = if (e.total > 0) e.fee * 100 / e.total else 0
    Column(Modifier.fillMaxWidth().border(1.dp, Line, RoundedCornerShape(10.dp)).padding(10.dp)) {
        Row { Text(amountLabel, style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.weight(1f))
              Text(groupSats(e.amount) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain) }
        Row { Text((if (e.exact) "Cost" else "Cost (approx.)"), style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.weight(1f))
              Text(groupSats(e.fee) + " sats" + (if (share > 0) "  ($share% of the total)" else ""), style = MaterialTheme.typography.bodySmall,
                   color = if (share >= 15) Warn else TextMain) }
        Row { Text(totalLabel, style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.weight(1f))
              Text(groupSats(e.total) + " sats", style = MaterialTheme.typography.titleSmall, color = accent) }
        fiatOf(e.total)?.let { f ->
            Row { Spacer(Modifier.weight(1f))
                  Text("$f  (cost ${fiatOf(e.fee) ?: ""})", style = MaterialTheme.typography.bodySmall, color = TextFaint) }
        }
        if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodySmall, color = TextFaint)
    }
}

@Composable
private fun ArkBoardSheet(b: Ark.Balance?, accent: Color, onBoard: (Long?, Double?, List<String>?) -> Unit) {
    var amount by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    // Coin control: the deposit's coins to fund the move with, ticked by hand.
    var choose by remember { mutableStateOf(false) }
    var coins by remember { mutableStateOf<List<Ark.Coin>>(emptyList()) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    val chosen = if (choose) picked.toList() else null
    val available = if (chosen != null) coins.filter { it.id in picked }.sumOf { it.amount } else (b?.onchainConfirmed ?: 0)
    // Network fee of the funding transaction: the wallet's estimate, or one chosen here.
    var rates by remember { mutableStateOf<Ark.FeeRates?>(null) }
    var rateText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        rates = withContext(Dispatchers.IO) { Ark.onchainFeeRates() }
        if (rateText.isEmpty()) rates?.let { rateText = it.regular.coerceAtLeast(1).toString() }
    }
    val rate = rateText.replace(',', '.').toDoubleOrNull()
    val rateOk = rate != null && rate >= 0.1 && rate <= 10_000
    Panel(accent = accent) {
        SectionLabel("Move into Ark", accent)
        Spacer(Modifier.height(6.dp))
        Explain("Moves confirmed BTC from this wallet's deposit address into Ark. Minimum " +
            "${groupSats(Ark.MIN_BOARD_SAT)} sats; spendable after ${Ark.BOARD_CONFIRMATIONS} confirmations. Available: ${groupSats(available)} sats.")
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable {
            choose = !choose; picked = emptySet()
            if (choose) scope.launch { coins = withContext(Dispatchers.IO) { Ark.depositCoins() } }
        }) {
            Text(if (choose) "☑" else "☐", color = accent, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            Text("Choose coins", style = MaterialTheme.typography.bodySmall, color = TextSoft)
        }
        if (choose) CoinPicker(coins, picked, accent) { id -> picked = if (id in picked) picked - id else picked + id }
        OutlinedTextField(value = amount, onValueChange = { amount = it.filter(Char::isDigit) },
            label = { Text("sats (empty = everything)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Network fee", style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.weight(1f))
            rates?.let { r ->
                listOf("slow" to r.slow, "normal" to r.regular, "fast" to r.fast).forEach { (name, v) ->
                    val value = v.coerceAtLeast(1).toString()
                    FiatChip(name, rateText == value, accent) { rateText = value }
                    Spacer(Modifier.width(4.dp))
                }
            }
        }
        OutlinedTextField(value = rateText, onValueChange = { t -> rateText = t.filter { it.isDigit() || it == '.' || it == ',' } },
            label = { Text("sat/vB (decimals allowed, at least 0.1)") }, singleLine = true,
            isError = rateText.isNotEmpty() && !rateOk,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
        if (rate != null && rate < 1.0 && rateOk) Text(
            "Below 1 sat/vB most BTC pools do not mine it yet, so it can take a long time to confirm. " +
                "The move only counts from its ${Ark.BOARD_CONFIRMATIONS}rd confirmation, and the new coin's " +
                "30 days start when you send it: a long wait shortens them.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        Spacer(Modifier.height(8.dp))
        val sats = amount.toLongOrNull()
        var est by remember { mutableStateOf<Ark.Estimate?>(null) }
        var netFee by remember { mutableStateOf<Long?>(null) }
        LaunchedEffect(sats, available, rate, picked, choose) {
            netFee = if (!rateOk) null
                else if (chosen != null) { if (chosen.isEmpty()) null else withContext(Dispatchers.IO) { runCatching { Ark.estimateBoardCoinsFee(chosen, sats, rate!!) }.getOrNull() } }
                else withContext(Dispatchers.IO) { runCatching { Ark.estimateBoardNetworkFee(rate!!, sats == null) }.getOrNull() }
            // Moving everything: the network fee comes out of the deposit first.
            val target = sats ?: (available - (netFee ?: 0))
            est = if (target >= Ark.MIN_BOARD_SAT) withContext(Dispatchers.IO) { runCatching { Ark.estimateBoard(target) }.getOrNull() } else null
        }
        est?.let {
            CostBreakdown(it, "Added to Ark", "From your deposit", accent)
            netFee?.let { f ->
                Text("Plus the network fee of the move: about ${groupSats(f)} sats at $rateText sat/vB" +
                    (fiatOf(f)?.let { " ($it)" } ?: "") + ", paid from the deposit" + (if (sats == null) " before the rest moves in." else "."),
                    style = MaterialTheme.typography.bodySmall, color = TextSoft)
            }
            Text("Your Ark balance after: " + groupSats((b?.spendable ?: 0) + it.amount) + " sats " +
                "(now ${groupSats(b?.spendable ?: 0)} + ${groupSats(it.amount)}).",
                style = MaterialTheme.typography.bodySmall, color = TextSoft)
            Spacer(Modifier.height(8.dp))
        }
        val highRate = (rate ?: 0.0) > 100
        var boardFeeOk by remember(rate) { mutableStateOf(false) }
        if (highRate) FeeGate("This fee is high: $rateText sat/vB.", boardFeeOk) { boardFeeOk = !boardFeeOk }
        Button(
            enabled = available >= Ark.MIN_BOARD_SAT && (sats == null || sats >= Ark.MIN_BOARD_SAT) && rateOk && (!highRate || boardFeeOk) &&
                (chosen == null || (chosen.isNotEmpty() && netFee != null)),
            onClick = { onBoard(sats, rate, chosen) },
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink),
            shape = PillShape, modifier = Modifier.fillMaxWidth(),
        ) { Text("MOVE INTO ARK", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun ArkHistory(items: List<Ark.Movement>, accent: Color, explorer: String, spendable: Long?) {
    // What was left in Ark after each movement: today's spendable balance, walking back. A
    // failed or cancelled one changed nothing; a pending one counts only if it already took
    // its coins out of the spendable balance (a send or an exit), not money still on its way in.
    val after = HashMap<String, Long>()
    if (spendable != null) {
        var run = spendable
        for (m in items) {
            // The deposit's own on-chain transactions don't touch the Ark balance.
            if (m.kind == "deposit received" || m.kind == "sent from deposit") continue
            after[m.id] = run
            val st = m.status.lowercase()
            val effect = when {
                st == "failed" || st == "canceled" || st == "cancelled" -> 0L
                st == "pending" && m.amount > 0 -> 0L
                else -> m.amount
            }
            run -= effect
        }
    }
    var open by remember { mutableStateOf<Ark.Movement?>(null) }
    open?.let { m -> ArkMovementDialog(m, accent, explorer) { open = null } }
    Panel(accent = accent) {
        SectionLabel("Ark activity", accent)
        Spacer(Modifier.height(4.dp))
        Text("tap a movement for its details", style = MaterialTheme.typography.bodySmall, color = TextFaint)
        Spacer(Modifier.height(6.dp))
        items.take(20).forEach { m ->
            Row(Modifier.fillMaxWidth().clickable { open = m }.padding(vertical = 2.dp)) {
                Text(street((if (m.amount >= 0) "+" else "") + groupSats(m.amount) + " sats"),
                     style = MaterialTheme.typography.bodySmall,
                     color = if (m.amount >= 0) Good else TextMain, modifier = Modifier.weight(1f))
                Text("${m.kind} · ${statusOf(m)}", style = MaterialTheme.typography.bodySmall, color = TextFaint)
            }
            after[m.id]?.let { left ->
                val st = m.status.lowercase()
                Text(street(if (st == "failed" || st == "canceled" || st == "cancelled") "(nothing changed: ${groupSats(left)} sats left)"
                            else "(left: ${groupSats(left)} sats)"),
                     style = MaterialTheme.typography.bodySmall, color = TextSoft)
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

/** The status, with the confirmations so far while a move into Ark or a deposit waits. */
private fun statusOf(m: Ark.Movement): String {
    val c = m.confirmations ?: return m.status
    return when (m.kind) {
        "move into Ark" -> "${m.status} · $c/${Ark.BOARD_CONFIRMATIONS} conf"
        "withdrawal" -> (if (c == 0) "sent, in the mempool" else "sent") + " · $c/${Ark.OFFBOARD_CONFIRMATIONS} conf"
        else -> "${m.status} · $c conf"
    }
}

/** One movement in full, and its blockchain transaction when it has one. */
@Composable
private fun ArkMovementDialog(m: Ark.Movement, accent: Color, explorer: String, onClose: () -> Unit) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val site = explorer.removePrefix("https://").removePrefix("http://")
    val clip = LocalClipboardManager.current
    KwAlertDialog(
        onDismissRequest = onClose,
        title = { Text(m.kind.replaceFirstChar { it.uppercase() }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                fun line(k: String, v: String) = "$k: $v"
                Text(line("Amount", street((if (m.amount >= 0) "+" else "") + groupSats(m.amount) + " sats" +
                    (fiatOf(m.amount)?.let { "  $it" } ?: ""))))
                if (m.fee > 0) Text(line("Cost", groupSats(m.fee) + " sats") + (fiatOf(m.fee)?.let { "  $it" } ?: ""))
                Text(line("Status", statusOf(m)))
                if (m.time.isNotEmpty()) Text(line("Date", m.time.substringBefore('.').replace('T', ' ') + " UTC"))
                m.destinations.forEach { d ->
                    Text(line("To", d.take(24) + "…" + d.takeLast(8)), style = MaterialTheme.typography.bodySmall)
                }
                if (m.onchainTxid != null) {
                    Text("On the blockchain: ${m.onchainTxid.take(12)}…${m.onchainTxid.takeLast(8)}",
                         style = MaterialTheme.typography.bodySmall)
                    Text("Opening it shows $site which transaction you look up.",
                         style = MaterialTheme.typography.bodySmall, color = TextFaint)
                } else {
                    Text("This movement is off-chain: an Ark coin signed with the server, with no " +
                        "blockchain transaction until the coin is renewed or withdrawn.",
                        style = MaterialTheme.typography.bodySmall, color = TextFaint)
                }
                m.vtxos.take(3).forEach { v ->
                    Text("Ark coin: ${v.take(12)}…${v.takeLast(10)}", style = MaterialTheme.typography.bodySmall,
                         color = TextSoft, modifier = Modifier.clickable { clip.setText(AnnotatedString(v)) })
                }
                m.paymentHash?.let { h ->
                    Text("Payment hash: ${h.take(16)}…", style = MaterialTheme.typography.bodySmall, color = TextSoft,
                         modifier = Modifier.clickable { clip.setText(AnnotatedString(h)) })
                }
                m.preimage?.let { p ->
                    Text("Preimage (proof of payment): ${p.take(16)}…", style = MaterialTheme.typography.bodySmall,
                         color = TextSoft, modifier = Modifier.clickable { clip.setText(AnnotatedString(p)) })
                }
                if (m.vtxos.isNotEmpty() || m.paymentHash != null)
                    Text("Tap an identifier to copy it.", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                // Still in the mempool: the deposit can pay for it with a child (CPFP).
                if (m.onchainTxid != null && m.confirmations == 0) ArkSpeedUp(m.onchainTxid, accent)
            }
        },
        confirmButton = {
            if (m.onchainTxid != null) TextButton(onClick = { onClose(); runCatching { uri.openUri("$explorer/tx/${m.onchainTxid}") } }) {
                Text("OPEN ON ${site.uppercase()}", color = accent)
            } else TextButton(onClick = onClose) { Text("CLOSE", color = accent) }
        },
        dismissButton = { if (m.onchainTxid != null) TextButton(onClick = onClose) { Text("CLOSE", color = TextSoft) } },
        containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
    )
}

/** SPEED UP for a deposit transaction still in the mempool: a child from the deposit's outputs of it pays for both. */
@Composable
private fun ArkSpeedUp(txid: String, accent: Color) {
    val scope = rememberCoroutineScope()
    var rateText by remember { mutableStateOf("3") }
    val rate = rateText.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.1..10_000.0 }
    var feeOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    Spacer(Modifier.height(6.dp))
    Text("Waiting in the mempool. To speed it up, the deposit spends its own output of it with a second transaction " +
        "whose fee pays for both, so miners take the two together.", style = MaterialTheme.typography.bodySmall, color = TextSoft)
    OutlinedTextField(value = rateText, onValueChange = { t -> rateText = t.filter { it.isDigit() || it == '.' || it == ',' } },
        label = { Text("Fee rate for both together (sat/vB)") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
    val high = (rate ?: 0.0) > 100
    if (high) FeeGate("This fee is high: $rateText sat/vB.", feeOk) { feeOk = !feeOk }
    TextButton(enabled = !busy && rate != null && (!high || feeOk) && msg?.second != true, onClick = {
        busy = true; msg = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Ark.speedUp(txid, rate!!) } }
                .onSuccess { msg = "Sent: the second transaction pays ${groupSats(it)} sats for both." to true }
                .onFailure { msg = (it.message ?: "could not speed it up") to false }
            busy = false
        }
    }) { Text(if (busy) "SENDING…" else "SPEED UP", color = accent) }
    msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
}

/**
 * RENEW asks first: what a renewal does, what it costs now, and what is left. Every coin is
 * ticked by default; untick some to renew only the others (coin control), and the cost follows.
 */
@Composable
private fun ArkRenewDialog(e: Ark.Estimate, accent: Color, onConfirm: (List<String>?) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var coins by remember { mutableStateOf<List<Ark.Coin>>(emptyList()) }
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    var quote by remember { mutableStateOf(e) }
    LaunchedEffect(Unit) {
        val refused = Ark.rejected(ctx)
        coins = withContext(Dispatchers.IO) { Ark.arkCoins() }
            .map { if (it.id in refused) it.copy(note = it.note + " · ALREADY SPENT (says the server)") else it }
        picked = coins.map { it.id }.filter { it !in refused }.toSet()
    }
    val sel = picked
    LaunchedEffect(sel) {
        if (sel != null && coins.isNotEmpty() && sel.size != coins.size) {
            quote = withContext(Dispatchers.IO) {
                if (sel.isEmpty()) Ark.Estimate(0, 0, 0, false, "", "Tick at least one coin.")
                else Ark.estimateRenewCoins(sel.toList()) ?: Ark.Estimate(0, 0, 0, false, "", "Could not calculate the cost.")
            }
        } else if (sel != null && sel.size == coins.size) quote = e
    }
    KwAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Renew your Ark coins?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Renewing takes your coins into the next round: they get a new expiry, about " +
                    "30 days from now, and are joined into one coin, which makes later payments " +
                    "cheaper. The wallet also renews by itself before coins expire, so you only " +
                    "need this to join coins or to renew early.", style = MaterialTheme.typography.bodySmall)
                if (coins.size > 1 && sel != null) CoinPicker(coins, sel, accent) { id ->
                    picked = if (id in sel) sel - id else sel + id
                }
                if (quote.problem != null) Text(quote.problem!!, style = MaterialTheme.typography.bodySmall, color = Warn)
                else CostBreakdown(Ark.Estimate(quote.amount, quote.fee, quote.total, true, quote.note),
                    "Your coins after", "Renewed now", accent)
            }
        },
        confirmButton = {
            if (quote.problem == null) TextButton(onClick = {
                val all = sel == null || sel.size == coins.size
                onConfirm(if (all) null else sel.toList())
            }) { Text("RENEW", color = accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL", color = TextSoft) } },
        containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
    )
}

@Composable
fun ArkWarnings() {
    Panel(accent = Warn) {
        SectionLabel("Before you use Ark", Warn)
        Spacer(Modifier.height(8.dp))
        listOf(
            "Ark funds expire after ${Ark.VTXO_LIFETIME_BLOCKS} blocks (about 30 days). The wallet must go online before then to renew them, or they have to be withdrawn on-chain with fees and waiting times.",
            "Minimum to move funds into Ark: ${groupSats(Ark.MIN_BOARD_SAT)} sats.",
            "Maximum per Ark coin: ${groupSats(Ark.MAX_VTXO_SAT)} sats.",
            "Lightning: up to ${groupSats(Ark.MAX_LIGHTNING_SAT)} sats per payment, no channels needed.",
            "Every Ark payment pre-pays recovery reserves for each coin it uses: about 1 056 sats for a coin spent whole and 1 584 for one with change (4 000 and 6 000 where the server has not enabled its smaller anchors); change must be at least 1 330 sats. Small balances can only leave Ark on-chain. The wallet shows the exact cost before you confirm.",
            "Rounds every 60 seconds; moving funds in needs 3 confirmations.",
            "Back up Ark twice: write down its words, and save a backup file after each movement (BACKUP panel). With neither, uninstalling the app or losing the phone loses the funds.",
            "Ark is beta software, through the Paperclip Ark server (ark.paperclippool.xyz).",
        ).forEach {
            Text("•  $it", style = MaterialTheme.typography.bodySmall, color = TextSoft)
            Spacer(Modifier.height(6.dp))
        }
    }
}

/**
 * What to pay from a scanned or pasted code: an Ark address, Lightning invoice or offer,
 * or XBT address, also inside a `lightning:`/`bitcoin:` link. A BIP-21 link carrying an
 * Ark address or a Lightning code pays that (cheaper and instant) before its on-chain one.
 */
internal fun scannedDestination(raw: String): String {
    var v = raw.trim()
    val scheme = v.substringBefore(':', "").lowercase()
    if (scheme == "lightning") return v.substringAfter(':').trim()
    if (scheme == "bitcoin") {
        val params = v.substringAfter('?', "").split('&').mapNotNull {
            val kv = it.split('=', limit = 2); if (kv.size == 2) kv[0].lowercase() to kv[1] else null
        }.toMap()
        params["ark"]?.let { return it }
        params["lno"]?.let { return it }
        params["lightning"]?.let { return it }
        v = v.substringAfter(':').substringBefore('?')
    }
    return v.trim()
}


/** Share the end of the Ark engine's log, for when a renewal or payment fails without saying why. */
@Composable
private fun ArkEngineLog(accent: Color, onMessage: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Panel(accent = accent) {
        SectionLabel("Engine log", accent)
        Spacer(Modifier.height(4.dp))
        Text("If a renewal or payment fails, share this with whoever helps you: it says why. It shows " +
            "coin ids and amounts, never your words.", style = MaterialTheme.typography.bodySmall, color = TextFaint)
        TextButton(onClick = {
            scope.launch {
                val log = withContext(Dispatchers.IO) { Ark.engineLogTail(ctx) }
                if (log.isNullOrBlank()) { onMessage("The Ark engine has not written a log yet."); return@launch }
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Kilowallet Ark engine log")
                    putExtra(android.content.Intent.EXTRA_TEXT, log)
                }
                runCatching { ctx.startActivity(android.content.Intent.createChooser(send, "Share the Ark engine log")) }
                    .onFailure { onMessage("Could not open the share menu.") }
            }
        }) { Text("SHARE ENGINE LOG", color = accent) }
    }
}
