package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import com.kilombino.pyblockwatch.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.kilombino.pyblockwatch.crypto.Bip39
import com.kilombino.pyblockwatch.ln.Lightning
import com.kilombino.pyblockwatch.ln.Lnd
import com.kilombino.pyblockwatch.ln.LnMove
import com.kilombino.pyblockwatch.ln.LnSeed
import com.kilombino.pyblockwatch.ln.Inbound
import com.kilombino.pyblockwatch.ln.Liquidity
import com.kilombino.pyblockwatch.ln.PayReview
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The LN tab (advanced, hot wallet): a Lightning node on the phone, LND with the neutrino light
 * client, self-custodial. Off until the user turns it on; beta, and it says so.
 */
@Composable
fun LightningScreen(vm: WalletViewModel, accent: Color, settings: Boolean) {
    val activity = LocalContext.current as FragmentActivity
    val ctx = activity.applicationContext
    // Only the chain's height is wanted here: collecting the whole state redrew this tab on
    // every scan step and countdown of the wallet behind it.
    val height by androidx.compose.runtime.remember(vm) {
        vm.state.map { it.current.height }.distinctUntilChanged()
    }.collectAsState(vm.state.value.current.height)
    val status by Lightning.status.collectAsState()
    androidx.compose.runtime.SideEffect { Lightning.chainTip = height }

    LaunchedEffect(Unit) { Lightning.resume(ctx) }
    DisposableEffect(Unit) { Lightning.watch(true); onDispose { Lightning.watch(false) } }

    // Restore, migrate and backups are the tab's settings (the button by ⏻), shown in place of
    // the node; closed, the tab shows only the node.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val s = status) {
            is Lightning.Status.Off -> {
                if (!settings) LnIntro(accent) { onError -> turnOn(activity, vm, onError) }
                else {
                    Panel(accent = accent) {
                        SectionLabel("Restore", accent)
                        Spacer(Modifier.height(6.dp))
                        Explain("The node's keys come from this wallet's recovery words: to restore a node, restore its words as this wallet first (the usual wallet restore), then choose one of the two ways below before turning Lightning on.")
                    }
                    MoveIn(accent)
                    RestoreChannels(accent)
                    LnLog(accent)
                }
            }
            is Lightning.Status.Starting -> Panel(accent = accent) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PulseDot(accent); Spacer(Modifier.width(8.dp))
                    Text(s.step.replaceFirstChar { it.uppercase() } + "…", color = TextSoft)
                }
                val tip = height
                val h = s.height
                if (h != null && tip > 0) {
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { (h.toFloat() / tip).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(), color = accent, trackColor = accent.copy(alpha = 0.15f))
                    Spacer(Modifier.height(4.dp))
                    Text("block ${groupSats(minOf(h, tip).toLong())} of ${groupSats(tip.toLong())}",
                        style = MaterialTheme.typography.bodySmall, color = TextSoft)
                }
                Spacer(Modifier.height(6.dp))
                Explain("The first start downloads block headers and filters from the peers (a few hundred MB, a few minutes on Wi-Fi). Later starts only catch up. You can use the other tabs meanwhile: the node keeps going while the app is open.")
            }
            is Lightning.Status.Failed -> Panel(accent = Bad) {
                Text("Lightning did not start", color = Bad, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Text(s.message, style = MaterialTheme.typography.bodySmall, color = TextSoft)
                TextButton(onClick = { Lightning.resume(ctx) }) { Text("TRY AGAIN", color = accent) }
            }
            is Lightning.Status.Running -> LnNode(s, accent, settings, vm)
        }
    }
}

private fun turnOn(activity: FragmentActivity, vm: WalletViewModel, onError: (String) -> Unit) {
    val cipher = vm.seedCipherOrToast() ?: return
    Biometric.authenticate(activity, "Turn on Lightning", "The node's keys come from your recovery words", cipher,
        onSuccess = { authed ->
            activity.lifecycleScope.launch {
                runCatching {
                    val seed = withContext(Dispatchers.Default) {
                        val secret = vm.revealSecret(authed)
                        Bip39.toSeed(secret.words, secret.passphrase).also { LnSeed.rememberExpected(activity, it) }
                    }
                    withContext(Dispatchers.IO) { Lightning.enable(activity.applicationContext, seed) }
                }.onFailure { onError(it.message ?: "Lightning could not be turned on") }
            }
        },
        onError = onError)
}

/**
 * Coming from another phone: its channel backup file (channel.backup, or the one inside the
 * backup file, which a restore already brings) is handed to the new node, which asks each peer
 * to close the channels and gets the money back on-chain.
 */
@Composable
private fun RestoreChannels(accent: Color) {
    val ctx = LocalContext.current
    var loaded by remember { mutableStateOf(Lightning.hasStagedScb(ctx)) }
    var msg by remember { mutableStateOf<String?>(null) }
    val open = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            .onSuccess { b ->
                if (b.size < 32 || b.size > 5_000_000) msg = "That does not look like a channel backup."
                else { Lightning.stageScb(ctx, b); loaded = true; msg = null }
            }.onFailure { msg = it.message }
    }
    Panel(accent = accent) {
        SectionLabel("Restore from seed + SCB (channels close)", accent)
        Spacer(Modifier.height(6.dp))
        Explain("If your channels lived on a phone that is lost or wiped, load its channel backup (channel.backup, saved from the old LN tab) before turning on. A backup file (.kab) restored at setup already carries it. The node then asks each peer to close the channels and the money comes back on-chain, in your Lightning node, after their time lock.")
        Text("Only if the old phone no longer runs Lightning. If it is still alive, the peers may punish the old state and the money is lost.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        if (loaded) Text("✓ Channel backup loaded: it is used when you turn Lightning on.", style = MaterialTheme.typography.bodySmall, color = Good)
        Text("Every channel in the backup gets closed: the money comes back on-chain, but the channels are gone.", style = MaterialTheme.typography.bodySmall, color = Warn)
        TextButton(onClick = { open.launch(arrayOf("*/*")) }) { Text(if (loaded) "LOAD ANOTHER SCB" else "LOAD SCB", color = accent) }
        msg?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun LnIntro(accent: Color, onTurnOn: ((String) -> Unit) -> Unit) {
    var agreed by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var alias by remember { mutableStateOf(Lightning.alias(ctx)) }
    var error by remember { mutableStateOf<String?>(null) }
    Panel(accent = accent) {
        SectionLabel("Lightning · beta", accent)
        Spacer(Modifier.height(8.dp))
        Text("Your own Lightning node, on this phone", style = MaterialTheme.typography.titleMedium, color = TextMain)
        Spacer(Modifier.height(6.dp))
        Explain("It runs LND for the BLAKE2b chain with neutrino: it follows the chain itself from compact block filters, checks the proof of work, and keeps the channels and their keys here. Nobody holds your money. The keys come from your recovery words.")
    }
    Panel(accent = Warn) {
        SectionLabel("Before you turn it on", Warn)
        Spacer(Modifier.height(6.dp))
        listOf(
            "BETA. Put in only what you can afford to lose.",
            "NEVER run Lightning with these words on two phones or profiles at once. Two nodes with the same keys break the channels and can lose their money. (Ark can be copied back; Lightning cannot.)",
            "The recovery words bring back the node's on-chain coins, but not the channels on their own. The backup file (Settings) carries the channel backup: save a new one after you open or close a channel. With it, a new phone asks each peer to close the channels and gets the money back on-chain.",
            "To receive, the phone must be online with the app open. Paying needs a channel with enough balance.",
            "Opening and closing a channel are on-chain transactions with their fees.",
            "A watchtower (Kilombino's, through Tor) watches your channels while the phone is off.",
            "The first start downloads a few hundred MB.",
        ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = TextSoft) }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(checked = agreed, onCheckedChange = { agreed = it })
            Text("I understand, it is a beta", style = MaterialTheme.typography.bodySmall, color = TextMain)
        }
        if (Lnd.stoppedThisRun) Text("Close the app with the power button (top right) and open it again to turn Lightning on.", style = MaterialTheme.typography.bodySmall, color = Warn)
        OutlinedTextField(alias, { alias = it.take(32) }, label = { Text("Your node's name (peers see it)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        Button(onClick = { Lightning.setAlias(ctx, alias); error = null; onTurnOn { error = it } }, enabled = agreed && !Lnd.stoppedThisRun, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = accent)) { Text("TURN ON LIGHTNING") }
        error?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
    }

}

internal enum class LnSheet { None, Fund, Open, Receive, Pay }

/** FUND / CHANNEL / RECEIVE / PAY, styled as the HOT wallet's RECEIVE and SEND (1.8.13). */
@Composable
internal fun LnActions(sheet: LnSheet, accent: Color, onPick: (LnSheet) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, v) in listOf("RECEIVE" to LnSheet.Receive, "PAY" to LnSheet.Pay)) {
                val open = sheet == v
                // PAY is the main action (as SEND): filled; RECEIVE on the soft panel colour (as RECEIVE).
                val filled = open || (v == LnSheet.Pay && sheet == LnSheet.None)
                Button(onClick = { onPick(v) }, modifier = Modifier.weight(1f), shape = PillShape,
                    colors = ButtonDefaults.buttonColors(containerColor = if (filled) accent else PanelSoft, contentColor = if (filled) Ink else accent),
                    border = if (open) androidx.compose.foundation.BorderStroke(2.dp, TextMain.copy(alpha = 0.7f)) else null) {
                    Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, v) in listOf("FUND" to LnSheet.Fund, "CHANNEL" to LnSheet.Open)) {
                val open = sheet == v
                androidx.compose.material3.OutlinedButton(onClick = { onPick(v) }, modifier = Modifier.weight(1f), shape = PillShape,
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = if (open) accent.copy(alpha = 0.22f) else Color.Transparent, contentColor = accent),
                    border = androidx.compose.foundation.BorderStroke(if (open) 2.dp else 1.dp, accent.copy(alpha = if (open) 1f else 0.55f))) {
                    Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun LnNode(s: Lightning.Status.Running, accent: Color, settings: Boolean, vm: WalletViewModel) {
    var closing by remember { mutableStateOf<List<Lnd.Channel>?>(null) }
    // Several at once: tick the channels, then close them together.
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showTx by remember { mutableStateOf<Pair<String, String>?>(null) }
    var bumping by remember { mutableStateOf<Pair<String, Long?>?>(null) }
    bumping?.let { (txid, fee) -> SpeedUpTxDialog(txid, fee, accent) { bumping = null } }
    closing?.let { cs -> CloseChannelDialog(cs, accent, vm, onTx = { showTx = "Closing transaction" to it }) { closing = null; selecting = false; selected = emptySet() } }
    showTx?.let { (t, id) -> TxDialog(t, id, accent, vm, onSpeedUp = { bumping = id to null; showTx = null }) { showTx = null } }
    var speeding by remember { mutableStateOf<Lnd.Closing?>(null) }
    speeding?.let { c -> SpeedUpCloseDialog(c, accent) { speeding = null } }
    var resizing by remember { mutableStateOf<Lnd.Channel?>(null) }
    resizing?.let { c -> ResizeChannelDialog(c, accent, vm, onTx = { showTx = "Resize transaction" to it }) { resizing = null } }
    if (settings) {
        AliasPanel(accent, s.info.alias)
        FeeLimitPanel(accent)
        SignMessagePanel(accent, s.info.pubkey)
        ConnectPeer(accent)
        LnLog(accent)
        SaveChannelBackup(accent)
        RestoreChannelsLive(accent)
        MoveOut(accent)
        DeleteEmptyNode(accent, s)
        return
    }
    val book = remember(s) { ledger(s) }
    var sheet by remember { mutableStateOf(LnSheet.None) }
    val i = s.info
    val b = s.balances
    // A node moved in from a phone with other words, or a wallet changed after Lightning was
    // turned on: its coins are those words', and this wallet's words would never bring them back.
    val expected = LnSeed.expectedPubkey(LocalContext.current)
    if (expected != null && i.pubkey.isNotEmpty() && !expected.equals(i.pubkey, ignoreCase = true)) Panel(accent = Bad) {
        SectionLabel("This node is not from this wallet's words", Bad)
        Explain("Its keys come from other recovery words: it was moved in from a phone with another wallet, or the wallet was " +
            "changed after Lightning was turned on. Its on-chain coins and its channels come back only with THOSE words, not " +
            "with this wallet's, nor with the backup file. Move its coins to this wallet (close the channels, then PAY → " +
            "on-chain to an address of this wallet) and keep the other words until then. Node: ${i.pubkey.take(20)}…")
    }
    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PulseDot(if (i.syncedChain) Good else Warn); Spacer(Modifier.width(8.dp))
            // At the tip but not yet "synced": the wallet is still looking through the chain's
            // filters for its own coins (a restored or moved node does this once).
            val atTip = s.tip > 0 && i.height >= s.tip
            val sync = when { i.syncedChain -> "Synced"; atTip -> "Checking the wallet's coins"; else -> "Syncing" }
            val tip = maxOf(s.tip, i.height)
            val h = if (tip > 0 && !i.syncedChain && !atTip) "block ${groupSats(i.height.toLong())} of ${groupSats(tip.toLong())}" else "block ${groupSats(i.height.toLong())}"
            Text("$sync · $h · ${i.peers} peer" + (if (i.peers == 1) "" else "s"), style = MaterialTheme.typography.bodySmall,
                color = TextSoft, modifier = Modifier.weight(1f))
            StreetEye(TextSoft)
        }
        Spacer(Modifier.height(10.dp))
        // The node holds two kinds of money: what is in channels (Lightning, spent with an
        // invoice) and its own on-chain coins (spent with PAY → on-chain or used to open channels).
        val ln = b?.channels ?: 0
        val chain = (b?.onchainConfirmed ?: 0) + (b?.onchainUnconfirmed ?: 0)
        val closingSats = s.closing.sumOf { it.limbo }
        // Until the wallet has looked through the chain for its coins, its on-chain figure (and so
        // the total) may still grow: "–", not a 0 that reads as final.
        val known = i.syncedChain
        Text(if (known) street("${groupSats(ln + chain + closingSats + (b?.pendingOpen ?: 0))} sats") else "– sats",
            style = MaterialTheme.typography.headlineSmall, color = accent)
        Text("in the Lightning node", style = MaterialTheme.typography.bodySmall, color = TextFaint)
        Spacer(Modifier.height(8.dp))
        BalanceLine("⚡ Lightning (in channels)", ln, TextMain)
        BalanceLine("⛓ On-chain in the node", b?.onchainConfirmed ?: 0, TextSoft,
            (b?.onchainUnconfirmed ?: 0).takeIf { it > 0 && known }?.let { "+" + street(groupSats(it)) + " unconfirmed" }, known = known)
        if ((b?.pendingOpen ?: 0) > 0) BalanceLine("⏳ Opening channels", b!!.pendingOpen, Warn)
        if (closingSats > 0) BalanceLine("⏳ Closing channels", closingSats, Warn)
    }

    // 1.8.13 (Kilombino TG 20427): the HOT wallet's buttons. RECEIVE and PAY as its RECEIVE and SEND
    // (pills, PAY filled), FUND and CHANNEL under them as quieter outlined pills; the one open is filled.
    LnActions(sheet, accent) { v -> sheet = if (sheet == v) LnSheet.None else v }
    when (sheet) {
        LnSheet.Fund -> FundSheet(vm, accent) { showTx = "On-chain transaction" to it }
        LnSheet.Open -> OpenSheet(accent, b?.onchainConfirmed ?: 0, onTx = { showTx = "Funding transaction" to it }) { sheet = LnSheet.None }
        LnSheet.Receive -> {
            ReceiveLn(accent, i.syncedChain && s.channels.any { it.active }, s.channels)
            ReusableOffer(accent)
            KeysendPanel(accent, i.pubkey)
            Movements(accent, book.filter { it.delta > 0 }, "Invoices paid to you")
        }
        LnSheet.Pay -> { PaySheet(accent, s.channels, onTx = { showTx = "On-chain payment" to it }) { sheet = LnSheet.None }; Movements(accent, book.filter { it.delta < 0 }, "Payments you made") }
        LnSheet.None -> {}
    }

    if (s.pending.isNotEmpty() || s.channels.isNotEmpty() || s.closing.isNotEmpty()) Panel(accent = accent) {
        SectionLabel("Channels (${s.channels.size}" + (if (s.pending.isNotEmpty()) " · ${s.pending.size} opening" else "") +
            (if (s.closing.isNotEmpty()) " · ${s.closing.size} closing" else "") + ")", accent)
        if (s.channels.isNotEmpty()) LiquidityTotals(s.channels)
        s.pending.forEach { p ->
            Spacer(Modifier.height(6.dp))
            Text(p.peer.take(16) + "…  " + street(groupSats(p.capacity)) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain)
            Text("opening" + (if (p.confirmationsLeft > 0) " · ${p.confirmationsLeft} confirmations left" else " · waiting for the first confirmation"),
                style = MaterialTheme.typography.bodySmall, color = Warn)
            CardActions(accent, listOf("VIEW FUNDING TX" to { showTx = "Funding transaction" to p.point.substringBefore(':') },
                "SPEED UP" to { bumping = p.point.substringBefore(':') to null }))
        }
        s.channels.forEach { c ->
            Spacer(Modifier.height(6.dp))
            val name = c.peerAlias.ifBlank { c.peer.take(16) + "…" }
            if (selecting) Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(checked = c.point in selected, onCheckedChange = { on ->
                    selected = if (on) selected + c.point else selected - c.point
                })
                Text(name + "  " + street(groupSats(c.capacity)) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain)
            } else
            Text(name + "  " + street(groupSats(c.capacity)) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain)
            LiquidityBar(c, accent)
            Text((if (c.active) "active" else "offline") + " · can send " + street(groupSats(c.sendable)) + " · can receive " + street(groupSats(c.receivable)),
                style = MaterialTheme.typography.bodySmall, color = if (c.active) TextSoft else Warn)
            if (c.localReserve > 0 || c.remoteReserve > 0)
                Text("yours " + street(groupSats(c.local)) + " · reserve kept in the channel: " + street(groupSats(c.localReserve)) + " yours, " +
                    street(groupSats(c.remoteReserve)) + " theirs", style = MaterialTheme.typography.labelSmall, color = TextFaint)
            if (!c.active && c.peer == Lightning.KILOMBINO_NODE && c == s.channels.first { it.peer == Lightning.KILOMBINO_NODE })
                Lightning.linkError?.let { e ->
                    // While LND finishes starting every attempt fails the same way: that is a wait, not an error.
                    val starting = e.lines().all { "still in the process of starting" in it || "starting" in it }
                    Text(if (starting) "The node is still starting: it connects by itself in a minute or two."
                         else "Cannot reach it yet; it keeps trying. " + e.lines().first().substringAfter("desc = "),
                        style = MaterialTheme.typography.labelSmall, color = TextFaint)
                }
            // The resize's depth as the wallet's own server sees it: the phone's node (neutrino) can't look it up.
            val onChain = c.splice?.takeIf { !it.dead && it.txid.isNotEmpty() }?.let { sp ->
                androidx.compose.runtime.produceState<Int?>(null, sp.txid, s.channels) { value = vm.chainConfirmations(sp.txid, sp.newVout) }.value
            }
            c.splice?.let { sp -> SpliceStatus(sp, onChain) }
            CardActions(accent, buildList {
                add("VIEW FUNDING TX" to { showTx = "Funding transaction" to c.point.substringBefore(':') })
                if (c.splice == null) add("RESIZE" to { resizing = c })
                else if (c.splice.txid.isNotEmpty()) {
                    add("VIEW RESIZE TX" to { showTx = "Resize transaction" to c.splice.txid })
                    if (spliceUnconfirmed(c.splice, onChain)) add("SPEED UP" to { bumping = c.splice.txid to c.splice.fee.takeIf { it > 0 } })
                }
                add("CLOSE CHANNEL" to { closing = listOf(c) })
            })
        }
        if (s.channels.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
            if (!selecting) TextButton(onClick = { selecting = true }) { Text("CLOSE SEVERAL…", color = accent, style = MaterialTheme.typography.labelSmall) }
            else {
                TextButton(enabled = selected.isNotEmpty(), onClick = { closing = s.channels.filter { it.point in selected } }) {
                    Text("CLOSE ${selected.size} CHANNEL" + (if (selected.size == 1) "" else "S"), color = accent, style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = { selecting = false; selected = emptySet() }) { Text("CANCEL", color = TextFaint, style = MaterialTheme.typography.labelSmall) }
            }
        }
        s.closing.forEach { c ->
            Spacer(Modifier.height(6.dp))
            Text(c.peer.take(16) + "…  " + street(groupSats(c.capacity)) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain)
            Text(c.note + " · yours " + street(groupSats(c.limbo)), style = MaterialTheme.typography.bodySmall, color = Warn)
            if (c.txid.isNotEmpty()) CardActions(accent, buildList {
                add("VIEW CLOSING TX" to { showTx = "Closing transaction" to c.txid })
                if (c.waiting) add("SPEED UP" to { speeding = c })
            })
        }
    }

    InboundPanel(accent, s, onTx = { showTx = "Funding transaction" to it })
    // Lightning → on-chain through Kiloswap: room in the channels, coins on-chain.
    if (s.channels.isNotEmpty()) KiloswapPanel(vm, accent, s)


    Panel(accent = Warn) {
        Explain("Beta. Never run Lightning with these words on another phone or profile at the same time. Node: ${i.pubkey.take(20)}…")
    }
}

@Composable
private fun FundSheet(vm: WalletViewModel, accent: Color, onTx: (String) -> Unit) {
    var recover by remember { mutableStateOf(false) }
    val ctxF = LocalContext.current
    val clip = LocalClipboardManager.current
    var addr by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var coins by remember { mutableStateOf<List<Lnd.Utxo>>(emptyList()) }
    var txs by remember { mutableStateOf<List<Lnd.ChainTx>>(emptyList()) }
    // 1.8.10: the chips, from what this phone already knows (MovementTags); nothing asked to a server.
    val tagSources by androidx.compose.runtime.produceState(MovementTags.Sources(), txs.size) {
        value = withContext(Dispatchers.IO) { runCatching { MovementTags.gather(ctxF, com.kilombino.pyblockwatch.chain.Chain.BLAKE2B) }.getOrDefault(MovementTags.Sources()) }
    }
    LaunchedEffect(Unit) {
        runCatching { withContext(Dispatchers.IO) { Lnd.newAddress() } }
            .onSuccess { addr = it; Lightning.rememberFundAddress(ctxF, it) }.onFailure { err = it.message }
        while (true) {
            // In the background: no calls to the node or the explorer until the app is back.
            if (!com.kilombino.pyblockwatch.ui.AppVisible.value) { kotlinx.coroutines.delay(2_000); continue }
            coins = runCatching { withContext(Dispatchers.IO) { Lnd.utxos() } }.getOrDefault(coins)
            txs = runCatching {
                withContext(Dispatchers.IO) {
                    val list = Lnd.transactions()
                    com.kilombino.pyblockwatch.data.MovementRegistry.mark(MovementTags.LIGHTNING, list.map { it.txid })
                    // Those LND cannot follow (they pay elsewhere): ask the explorer.
                    val ext = Lnd.explorerConfirmations(ctxF, list.filter { it.confirmations == 0 }.map { it.txid })
                    // A close paid to another address moves nothing in the node's wallet: show
                    // what left the channel, as a payment out.
                    val settled = runCatching { Lnd.closedSettled() }.getOrDefault(emptyMap())
                    val known = list.map { it.txid }.toSet()
                    // Payments the explorer sees and the node not yet (it learns of them only in a block).
                    Lightning.incoming.filter { it.txid !in known } + list.map { t ->
                        var u = ext[t.txid]?.takeIf { it > 0 }?.let { t.copy(confirmations = it) } ?: t
                        if (u.sats == 0L) settled[u.txid]?.takeIf { it > 0 }?.let { u = u.copy(label = "external-close", fee = -it) }
                        u
                    }
                }
            }.getOrDefault(txs)
            kotlinx.coroutines.delay(15_000)
        }
    }
    val fmt = remember { java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()) }
    // Shown after the address panel below: the node's coins, then its on-chain movements.
    val lists: @Composable () -> Unit = {
        if (coins.isNotEmpty()) Panel(accent = accent) {
            SectionLabel("Coins in the node (${coins.size})", accent)
            coins.forEach { u ->
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(u.outpoint.take(14) + "…:" + u.outpoint.substringAfter(':'), style = MaterialTheme.typography.bodySmall, color = TextMain)
                        Text(if (u.confirmations > 0) "${u.confirmations} conf" else "unconfirmed",
                            style = MaterialTheme.typography.labelSmall, color = if (u.confirmations > 0) Good else Warn)
                        CoinLabelLine(u.outpoint)
                        CoinLabelButton(u.outpoint, accent)
                    }
                    Text(street(groupSats(u.sats)), style = MaterialTheme.typography.bodyMedium, color = TextMain)
                }
            }
        }
        if (txs.isNotEmpty()) Panel(accent = accent) {
            SectionLabel("On-chain movements", accent)
            // What was left on-chain in the node after each movement, worked back from now.
            var running = coins.sumOf { it.sats } + txs.filter { it.label == "incoming" }.sumOf { it.sats }
            val lefts = txs.map { t -> running.also { running -= t.sats } }
            LnChainRows(accent, txs.take(30), lefts, fmt, tagSources, onTx)
        }
    }
    Panel(accent = accent) {
        SectionLabel("Fund the node", accent)
        Spacer(Modifier.height(6.dp))
        Explain("Channels are opened from the node's own on-chain coins. Send to this address from the BTC tab (or anywhere), then open a channel once it confirms.")
        Spacer(Modifier.height(8.dp))
        // Kilombino TG 19397: only BTC reaches the node; coins from the other chain wait at the same address there.
        WarnBox(FUND_ONLY_BTC)
        Spacer(Modifier.height(8.dp))
        addr?.let { a ->
            val copier = rememberCopier()
            Column(Modifier.fillMaxWidth().clickable { copier.copy(a) }, horizontalAlignment = Alignment.CenterHorizontally) { QrImage("bitcoin:$a", 200) }
            Spacer(Modifier.height(6.dp))
            Text(a, style = MaterialTheme.typography.bodySmall, color = TextMain, modifier = Modifier.clickable { copier.copy(a) })
            TextButton(onClick = { copier.copy(a) }) { Text(if (copier.copied) "COPIED ✓" else "COPY", color = if (copier.copied) Good else accent) }
        }
        err?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
        TextButton(onClick = { recover = !recover }) {
            Text("↩ Recover coins sent from Spamcoin", color = accent, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (recover) LnRecoverSheet(vm, accent) { recover = false }
    lists()
}

@Composable
private fun OpenSheet(accent: Color, onchain: Long, onTx: (String) -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var coins by remember { mutableStateOf<List<Lnd.Utxo>>(emptyList()) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) { coins = runCatching { withContext(Dispatchers.IO) { Lnd.utxos() } }.getOrDefault(emptyList()) }
    val chosen = coins.filter { it.outpoint in picked }
    var custom by remember { mutableStateOf(true) }
    var node by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf("1") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    Panel(accent = accent) {
        SectionLabel("Open a channel", accent)
        Spacer(Modifier.height(6.dp))
        Explain("A channel locks some of the node's on-chain coins with one peer; what you pay goes out through it. Kilombino's node is suggested because it is well connected on this chain; any node works.")
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.RadioButton(selected = !custom, onClick = { custom = false }); Text("Kilombino", style = MaterialTheme.typography.bodySmall, color = TextMain)
            Spacer(Modifier.width(12.dp))
            androidx.compose.material3.RadioButton(selected = custom, onClick = { custom = true }); Text("Another node", style = MaterialTheme.typography.bodySmall, color = TextMain)
        }
        if (custom) {
            // Nodex lists this chain's Lightning nodes, with their channels and how to reach them.
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            Row(Modifier.clickable { runCatching { uri.openUri("https://nodex.kilombino.com") } }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.kilombino.pyblockwatch.R.drawable.nodex_logo),
                    contentDescription = "Nodex", modifier = Modifier.size(28.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)))
                Spacer(Modifier.width(8.dp))
                Text("Find a node on Nodex ↗", style = MaterialTheme.typography.bodySmall, color = accent)
            }
            OutlinedTextField(node, { node = it.trim() }, label = { Text("pubkey@host:port") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        if (coins.isNotEmpty()) {
            Text("Coins to use (none ticked: the node chooses). Every ticked coin is spent: with an amount, the channel gets it and the rest comes back to the node as one coin (they consolidate); with the amount blank, all of them go into the channel.",
                style = MaterialTheme.typography.bodySmall, color = TextSoft)
            coins.forEach { u ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = u.outpoint in picked, onCheckedChange = { on ->
                        picked = if (on) picked + u.outpoint else picked - u.outpoint
                    })
                    Column {
                        Text(street(groupSats(u.sats)) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain)
                        Text(u.outpoint.take(12) + "…:" + u.outpoint.substringAfter(':') + " · " +
                            (if (u.confirmations > 0) "${u.confirmations} conf" else "unconfirmed"),
                            style = MaterialTheme.typography.labelSmall, color = TextFaint)
                        CoinLabelLine(u.outpoint)
                    }
                }
            }
        }
        OutlinedTextField(amount, { amount = it.filter(Char::isDigit) },
            label = { Text(if (chosen.isNotEmpty()) "Sats (blank = all ticked: " + street(groupSats(chosen.sumOf { it.sats })) + ")"
                           else "Sats (available " + street(groupSats(onchain)) + ")") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(fee, { fee = it.filter(Char::isDigit) }, label = { Text("Fee rate (sat/vB)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        Explain("Minimum 20,000 sats. Leave some sats on-chain: closing and fee bumps need them. The channel is private: it is not announced and nobody routes other people's payments through your phone.")
        // A fee rate that looks like a slip needs a second yes, as in the wallet's own sends.
        val openRate = fee.toLongOrNull() ?: 1
        var openFeeOk by remember { mutableStateOf(false) }
        if (openRate > HIGH_FEE_RATE) FeeGate("This fee is high: $openRate sat/vB.", openFeeOk) { openFeeOk = !openFeeOk }
        Spacer(Modifier.height(6.dp))
        val useAll = chosen.isNotEmpty() && amount.isBlank()
        // 1.8.10 (Kilombino TG 20273): OPEN CHANNEL first shows what will happen; only ACCEPT opens it.
        var confirming by remember { mutableStateOf(false) }
        val doOpen: () -> Unit = {
                busy = true; msg = null
                com.kilombino.pyblockwatch.data.SpendGuard.launch(scope, "ln-open") {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val (pk, hosts) = if (custom) node.substringBefore('@') to listOf(node.substringAfter('@', "")).filter { it.isNotEmpty() }
                                              else Lightning.KILOMBINO_NODE to Lightning.KILOMBINO_HOSTS
                            require(pk.length == 66) { "The node must be pubkey@host:port" }
                            if (hosts.isNotEmpty()) {
                                var last: Throwable? = null; var ok = false
                                for (t in Lnd.resolved(hosts)) { val r = runCatching { Lnd.connect(pk, t) }; if (r.isSuccess) { ok = true; break }; last = r.exceptionOrNull() }
                                if (!ok) throw last ?: IllegalStateException("could not reach the node")
                            }
                            val rate = (fee.toLongOrNull() ?: 1).coerceAtLeast(1)
                            val amt = amount.toLongOrNull() ?: 0
                            // Several coins ticked with an amount: every one of them is spent,
                            // the channel gets the amount and the rest comes back as one coin.
                            if (amt > 0 && chosen.size > 1) Lnd.openChannelAllCoins(pk, amt, rate, chosen.map { it.outpoint })
                            else Lnd.openChannel(pk, amt, rate, coins = chosen.map { it.outpoint })
                        }
                    }.onSuccess {
                        msg = "Opening: usable once it confirms (the peer decides how many blocks, usually 1 to 3). Save a new backup file (Settings) so it includes this channel." to true
                        Lightning.refresh(); onTx(it)
                        // The coins it spent are gone and the change is new: show the list as it is now.
                        picked = emptySet(); amount = ""
                        coins = runCatching { withContext(Dispatchers.IO) { Lnd.utxos() } }.getOrDefault(coins)
                    }
                     .onFailure { msg = (it.message ?: "could not open the channel") to false }
                    busy = false
                }
            }
        Button(enabled = !busy && (openRate <= HIGH_FEE_RATE || openFeeOk) && ((amount.toLongOrNull() ?: 0) >= 20_000 || (useAll && chosen.sumOf { it.sats } > 20_000)), modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = accent), onClick = { confirming = true }) { Text(if (busy) "OPENING…" else "OPEN CHANNEL") }
        if (confirming) {
            val plan = remember(chosen, coins, amount, openRate) {
                com.kilombino.pyblockwatch.ln.OpenPlan.of(amount.toLongOrNull() ?: 0, chosen.map { it.sats to it.address },
                    coins.filter { it.confirmations > 0 }.map { it.sats to it.address }, openRate)
            }
            OpenConfirmDialog(accent, if (custom) node else "Kilombino (" + Lightning.KILOMBINO_NODE.take(12) + "…)", plan, openRate,
                coinsLine = if (chosen.isNotEmpty()) chosen.joinToString("\n") { street(groupSats(it.sats)) + " · " + it.outpoint.take(10) + "…:" + it.outpoint.substringAfter(':') +
                    (com.kilombino.pyblockwatch.data.CoinLabels.all.value[it.outpoint]?.let { l -> " · 🏷 $l" } ?: "") } else null,
                onAccept = { confirming = false; doOpen() }, onCancel = { confirming = false })
        }
        msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
    }
}

/** 1.8.10: the node's on-chain movements (FUND) as the HOT wallet's cards: arrow, amount, chips. */
@Composable
internal fun LnChainRows(accent: Color, txs: List<Lnd.ChainTx>, lefts: List<Long>, fmt: java.text.SimpleDateFormat,
                         tagSources: MovementTags.Sources, onTx: (String) -> Unit) {
            txs.forEachIndexed { idx, t ->
                // 1.8.10: the same card as the HOT wallet's movements: arrow, amount, chips.
                val out = t.label == "external-close" || t.sats < 0
                val shown = if (t.label == "external-close") t.fee else t.sats
                MovementRow(!out, accent, (if (out) "−" else "+") + street(groupSats(kotlin.math.abs(shown))) + " sats",
                    if (out) TextMain else Good,
                    listOf(txKind(t) to TextSoft,
                        ((if (t.time > 0) fmt.format(java.util.Date(t.time * 1000)) + " · " else "") + "left " + street(groupSats(lefts[idx]))) to TextFaint,
                        "${t.txid.take(8)}…${t.txid.takeLast(6)}" to TextFaint),
                    MovementTags.lightningChain(t.txid, t.sats, t.label, tagSources),
                    onClick = { onTx(t.txid) }) {
                    Text(if (t.confirmations > 0) "${t.confirmations} conf" + (if (t.confirmations >= 6) "  ✓" else "") else "in mempool · 0 conf",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (t.confirmations >= 6) Good else if (t.confirmations > 0) TextSoft else Warn)
                }
            }
}

/**
 * 1.8.10: what opening the channel will do, before it is opened: the peer, the channel's size, the coins
 * it spends and the change that comes back, the mining fee (estimated here; the node signs the real one),
 * public or private, and the total that leaves the node's on-chain wallet. ACCEPT opens it.
 */
@Composable
internal fun OpenConfirmDialog(accent: Color, peer: String, plan: com.kilombino.pyblockwatch.ln.OpenPlan, rate: Long, coinsLine: String?,
                              onAccept: () -> Unit, onCancel: () -> Unit) {
    KwAlertDialog(onDismissRequest = onCancel, accent = accent,
        title = { Text("Open this channel?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                ConfirmLine("Peer", peer)
                ConfirmLine("Channel", street(groupSats(plan.channel)) + " sats")
                ConfirmLine("Coins used", coinsLine ?: ("chosen by the node (about " + plan.inputs.size + ": " +
                    plan.inputs.joinToString(" + ") { street(groupSats(it)) } + " sats)"))
                if (plan.change > 0) ConfirmLine("Change", street(groupSats(plan.change)) + " sats back to the node as one coin (the coins consolidate)")
                ConfirmLine("Mining fee", "about " + street(groupSats(plan.fee)) + " sats · $rate sat/vB · ~${plan.vsize} vB")
                ConfirmLine("Visibility", "Private: not announced, nobody routes payments through it")
                Spacer(Modifier.height(4.dp))
                Text("Leaves the node's on-chain wallet: " + street(groupSats(plan.leaving)) + " sats",
                    style = MaterialTheme.typography.titleSmall, color = TextMain)
            }
        },
        stackedButtons = true,
        confirmButton = { TextButton(onClick = onAccept, modifier = Modifier.fillMaxWidth()) { Text("ACCEPT · OPEN CHANNEL", color = accent, maxLines = 1, softWrap = false) } },
        dismissButton = { StackedAction("CANCEL", TextSoft, onCancel) })
}

/** One fact of a confirmation: its name small, its value under it. */
@Composable
internal fun ConfirmLine(name: String, value: String) {
    Column {
        Text(name, style = MaterialTheme.typography.labelSmall, color = TextFaint)
        Text(value, style = MaterialTheme.typography.bodySmall, color = TextMain)
    }
}

/** A fixed BOLT 12 offer to share: paid many times, each payer choosing the amount. */
@Composable
private fun ReusableOffer(accent: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var offer by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Panel(accent = accent) {
        SectionLabel("Reusable offer (BOLT 12)", accent)
        Explain("One code you can share and be paid on many times; each payer chooses the amount. " +
            "It is paid only while this app has Lightning running, and only up to what your channels can receive.")
        if (offer == null) Button(enabled = !busy, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = accent), onClick = {
                err = null; busy = true
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { Lnd.reusableOffer(Lightning.alias(ctx)) } }
                        .onSuccess { offer = it }
                        .onFailure { err = "Could not create it: " + (it.message ?: "the node refused") }
                    busy = false
                }
            }) { Text(if (busy) "CREATING…" else "SHOW MY OFFER") }
        err?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
        offer?.let { o ->
            Spacer(Modifier.height(8.dp))
            // Offers have no checksum: upper case makes a denser QR code. Checked before it is shown or copied.
            PayCodeBlock(o, accent)
        }
    }
}

@Composable
private fun ReceiveLn(accent: Color, ready: Boolean, channels: List<Lnd.Channel> = emptyList()) {
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var amount by remember { mutableStateOf("") }
    var memo by remember { mutableStateOf("") }
    var invoice by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var hash by remember { mutableStateOf<String?>(null) }
    var paid by remember { mutableStateOf<Long?>(null) }
    // Follow the invoice until it is paid, then celebrate and clear it.
    LaunchedEffect(hash) {
        val h = hash ?: return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(2_000)
            val st = runCatching { withContext(Dispatchers.IO) { Lnd.invoiceState(h) } }.getOrNull()
            if (st == 1) { paid = amount.toLongOrNull(); invoice = null; hash = null; Lightning.refresh(); break }
            if (st == 2) { invoice = null; hash = null; break }
        }
    }
    LaunchedEffect(paid) { if (paid != null) { kotlinx.coroutines.delay(4_000); paid = null; amount = ""; memo = "" } }
    Panel(accent = accent) {
        SectionLabel("Invoice", accent)
        androidx.compose.animation.AnimatedVisibility(visible = paid != null,
            enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("⚡✅", style = MaterialTheme.typography.displayLarge)
                Text("Paid! " + street(groupSats(paid ?: 0)) + " sats", style = MaterialTheme.typography.titleLarge, color = Good)
            }
        }
        Spacer(Modifier.height(6.dp))
        if (!ready) Explain("You need an active channel, and can receive only up to what the other side holds in it (\"can receive\" under Channels). A new channel you opened starts with everything on your side.")
        val t = Liquidity.totals(channels)
        if (ready) Text("You can receive up to ${groupSats(t.canReceive)} sats; at most ${groupSats(t.maxReceivePerPayment)} in one payment.",
            style = MaterialTheme.typography.bodySmall, color = TextSoft)
        OutlinedTextField(amount, { amount = it.filter(Char::isDigit) }, label = { Text("Sats") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        val want = amount.toLongOrNull() ?: 0L
        if (ready && want > 0) when {
            want > t.canReceive -> Text("More than your channels can receive (${groupSats(t.canReceive)} sats): the payment would fail.",
                style = MaterialTheme.typography.bodySmall, color = Warn)
            want > t.maxReceivePerPayment -> Text("More than one channel can take (${groupSats(t.maxReceivePerPayment)} sats): it arrives only if the payer splits it over several channels.",
                style = MaterialTheme.typography.bodySmall, color = Warn)
        }
        FiatAmountField(amount, { amount = it })
        OutlinedTextField(memo, { memo = it }, label = { Text("Note (optional, the payer sees it)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(enabled = !busy && (amount.toLongOrNull() ?: 0) > 0, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = accent), onClick = {
                err = null; invoice = null; busy = true
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { Lnd.addInvoiceWithHash(amount.toLong(), memo) } }
                        .onSuccess { invoice = it.first; hash = it.second; paid = null }
                        .onFailure { err = "Could not create it: " + (it.message ?: "the node refused") }
                    busy = false
                }
            }) { Text(if (busy) "CREATING…" else "CREATE INVOICE") }
        err?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
        invoice?.let { inv ->
            Spacer(Modifier.height(8.dp))
            PayCodeBlock(inv, accent)
            Explain("Keep the app open until it is paid. Valid for one hour.")
        }
    }
}

@Composable
private fun PayLn(accent: Color, scanned: String?, channels: List<Lnd.Channel>, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    // What the dialog shows, frozen when it was read: the payment is made from it, never from the field.
    var req by remember { mutableStateOf<PayReview?>(null) }
    // A READ whose answer comes back after the field changed (or after a newer READ) is dropped.
    val reads = remember { com.kilombino.pyblockwatch.ln.ReadGate() }
    // A SHA-256 invoice the bridge offered to pay (the exact code read), with its price, until accepted or cancelled.
    var viaBridge by remember { mutableStateOf<Triple<String, Lnd.PayReq, com.kilombino.pyblockwatch.ln.Bridge.Estimate>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    fun setText(t: String) { text = t; req = null; msg = null; reads.invalidate() }
    LaunchedEffect(scanned) { if (scanned != null) setText(scanned) }
    var paidSats by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(paidSats) { if (paidSats != null) { kotlinx.coroutines.delay(4_000); paidSats = null } }
    val ctx = LocalContext.current
    // Payments run in Lightning, not here: the dialog can be hidden, the app left, and the result
    // still comes back (and as a notification).
    val paying by Lightning.paying.collectAsState()
    val payResult by Lightning.payResult.collectAsState()
    LaunchedEffect(payResult) {
        payResult?.let { (why, sats, ok) ->
            if (ok) { paidSats = sats; msg = null; text = ""; reads.invalidate() } else msg = why to false
            req = null
            Lightning.clearPayResult()
        }
    }
    Panel(accent = accent) {
        SectionLabel("Pay a Lightning invoice or offer", accent)
        androidx.compose.animation.AnimatedVisibility(visible = paidSats != null,
            enter = androidx.compose.animation.scaleIn() + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("⚡📤", style = MaterialTheme.typography.displayLarge)
                Text("Paid! " + street(groupSats(paidSats ?: 0)) + " sats", style = MaterialTheme.typography.titleLarge, color = Good)
            }
        }
        val clip = LocalClipboardManager.current
        paying.forEach { p ->
            Text("⏳ Paying ${street(groupSats(p.sats))} sats: on its way. If it fails, the sats come back to your channel.",
                color = TextSoft, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(text, { setText(it.trim()) }, label = { Text("Invoice (lnbc…) or offer (lno1…)") },
            modifier = Modifier.fillMaxWidth(), maxLines = 4)
        TextButton(onClick = { clip.getText()?.text?.trim()?.let { setText(it) } }) { Text("PASTE", color = accent) }
        Button(enabled = text.length > 20 && !busy, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = accent), onClick = {
                // The code is taken once, here: everything below reads this copy, not the field.
                val inv = text.removePrefix("lightning:")
                val ticket = reads.next()
                scope.launch {
                    // A BOLT 12 offer, alone or in a bitcoin: link (lno=…), whole: a long one can come
                    // split in parts joined by '+', and is never read by its first part alone.
                    val offer = PayReview.offerIn(inv)
                    // A damaged code says so here: LND's decode lets a broken offer through, and
                    // only the payment then fails ("invalid incomplete group").
                    val code = offer ?: inv
                    com.kilombino.pyblockwatch.ln.PayCode.problem(code)?.let {
                        msg = com.kilombino.pyblockwatch.ln.PayCode.payMessage(it, com.kilombino.pyblockwatch.ln.PayCode.kind(code)) to false
                        return@launch
                    }
                    val node = (Lightning.status.value as? Lightning.Status.Running)?.info?.pubkey ?: ""
                    busy = true
                    try {
                        if (offer != null) {
                            runCatching { withContext(Dispatchers.IO) { Lnd.decodeOffer(offer) } }
                                .onSuccess {
                                    if (!reads.current(ticket)) return@onSuccess
                                    val late = PayReview.expired(it, System.currentTimeMillis() / 1000)
                                    if (late != null) msg = late to false else { req = PayReview(offer, it, node); msg = null }
                                }
                                .onFailure { if (reads.current(ticket)) msg = (it.message ?: "not a valid offer") to false }
                            return@launch
                        }
                        runCatching { withContext(Dispatchers.IO) { Lnd.decode(inv) } }
                            .onSuccess { r ->
                                if (!reads.current(ticket)) return@onSuccess
                                // An invoice already expired is not offered for paying.
                                PayReview.expired(r, System.currentTimeMillis() / 1000)?.let { msg = it to false; return@onSuccess }
                                // Nor one whose amount would show rounded (a fraction of a sat).
                                PayReview.amountProblem(r)?.let { msg = it to false; return@onSuccess }
                                if (r.blake2b) { req = PayReview(inv, r, node); return@onSuccess }
                                // A SHA-256 invoice: offer Kilombino's bridge, with its price first.
                                if (r.sats <= 0L) { msg = com.kilombino.pyblockwatch.ln.Bridge.text("no_amount") to false; return@onSuccess }
                                msg = "Asking Kilombino's bridge for the price…" to true
                                runCatching { withContext(Dispatchers.IO) { com.kilombino.pyblockwatch.ln.Bridge.check(ctx, inv) } }
                                    .onSuccess { e ->
                                        if (!reads.current(ticket)) return@onSuccess
                                        // The bridge's price must be for this invoice's amount.
                                        if (e.sat != r.sats) { msg = PayReview.NOT_SHOWN_AMOUNT to false; return@onSuccess }
                                        msg = null; viaBridge = Triple(inv, r, e)
                                    }
                                    .onFailure { e -> if (reads.current(ticket)) msg = (e.message ?: "the bridge did not answer") to false }
                            }
                            .onFailure { if (reads.current(ticket)) msg = (it.message ?: "not a valid invoice") to false }
                    } finally { busy = false }
                }
            }) { Text(if (busy && req == null && viaBridge == null) "READING…" else "READ INVOICE") }
        msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
    }
    viaBridge?.let { (code, sha, est) ->
        BridgePay(accent, code, sha, est,
            onPaid = { s -> viaBridge = null; paidSats = s; text = ""; reads.invalidate(); scope.launch { Lightning.refresh() }
                // 1.8.13 (Kilombino TG 20427): the bridge's own celebration, drawing and fanfare.
                Celebrate.fire(ctx, Celebrate.Kind.BRIDGE, com.kilombino.pyblockwatch.ui.i18n.I18n.tr(
                    groupSats(sha.sats) + " sats on SHA-256 · " + groupSats(s) + " sats paid")) },
            onFailed = { m -> viaBridge = null; msg = m to false },
            onCancel = { viaBridge = null })
    }
    req?.let { review ->
        val r = review.req
        // Which channel the payment leaves through; null lets the node choose. Chosen anew for each invoice.
        var via by remember(review) { mutableStateOf<Long?>(null) }
        // An invoice without an amount: the payer says how much (in sats or in their currency).
        var askedText by remember(review) { mutableStateOf("") }
        val asked = askedText.toLongOrNull()?.takeIf { it > 0 }
        val payAmount = if (r.sats > 0) r.sats else asked ?: 0L
        val feeLimit = Lightning.feeLimit(ctx, payAmount)
        val key = review.key
        val inFlight = paying.any { it.key == key }
        // Single use: once PAY is pressed this review never pays again (a new READ makes a new one).
        var sent by remember(review) { mutableStateOf(false) }
        val usable = channels.filter { it.active && it.sendable >= payAmount }
        // Only a channel offered (and so shown) for this payment: never one picked for another.
        val chosen = via?.takeIf { id -> usable.size > 1 && usable.any { it.chanId == id } }
        KwAlertDialog(onDismissRequest = { req = null },
            title = { Text(if (r.sats > 0) "Pay ${groupSats(r.sats)} sats?" else if (r.offer != null) "Pay this offer?" else "Pay this invoice?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (r.description.isNotBlank()) Text("“${r.description}”", style = MaterialTheme.typography.bodySmall)
                    if (r.offer != null) Text("To ${r.destination} · BOLT 12 offer", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                    else Text("To ${r.destination.take(20)}…", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                    Text("Routing fee at most ${groupSats(feeLimit)} sats (change it in settings).", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                    if (usable.size > 1) {
                        Text("Pay through:", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(selected = chosen == null, onClick = { via = null })
                            Text("any channel (the node picks)", style = MaterialTheme.typography.bodySmall)
                        }
                        usable.forEach { c ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.RadioButton(selected = chosen == c.chanId, onClick = { via = c.chanId })
                                Text(c.peerAlias.ifBlank { c.peer.take(12) + "…" } + " · can send " + groupSats(c.sendable),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (inFlight) Text("On its way… You can hide this: the payment goes on and you'll get a notification when it ends.",
                        style = MaterialTheme.typography.bodySmall, color = TextSoft)
                    if (r.sats == 0L) {
                        Text(if (r.offer != null) "This offer has no amount: say how much to pay." else "This invoice has no amount: say how much to pay.",
                            style = MaterialTheme.typography.bodySmall, color = TextSoft)
                        OutlinedTextField(askedText, { askedText = it.filter(Char::isDigit) }, label = { Text("Sats") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                        FiatAmountField(askedText, { askedText = it })
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !inFlight && !sent && payAmount > 0, onClick = {
                    if (!review.claim()) return@TextButton
                    sent = true
                    // Everything the payment uses, as shown now: the review read with the dialog, the
                    // amount, the fee limit and the channel on screen.
                    val amount = if (r.sats > 0) null else payAmount
                    val expect = PayReview.expectedMsat(r, amount)
                    val chan = chosen
                    Lightning.startPayment(ctx, key, payAmount) {
                        review.recheck()
                        if (r.offer != null) Lnd.payOffer(review.code, feeLimit, amountSats = amount, expectMsat = expect,
                            approved = { review.owned() })
                        else Lnd.pay(review.code, feeLimit, outgoingChanId = chan, amountSats = amount)
                    }
                }) { Text(if (inFlight || sent) "PAYING…" else "PAY", color = accent) }
            },
            // Hiding doesn't stop a payment already sent: LND can't take back what is on its way.
            dismissButton = { TextButton(onClick = { req = null }) { Text(if (inFlight) "HIDE" else "CANCEL") } })
    }
}

/**
 * Pays a SHA-256 invoice with BTC through Kilombino's bridge, once the user has accepted its
 * price. The hold invoice the bridge hands back is checked on this phone's own node before a
 * sat leaves (same payment hash, Kilombino's node, option_blake2b, no more than accepted,
 * time left), and the preimage that comes back is checked against the invoice's hash.
 */
@Composable
private fun BridgePay(accent: Color, invoice: String, sha: Lnd.PayReq, est: com.kilombino.pyblockwatch.ln.Bridge.Estimate,
                      onPaid: (Long) -> Unit, onFailed: (String) -> Unit, onCancel: () -> Unit) {
    val B = com.kilombino.pyblockwatch.ln.Bridge
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf("") }
    // The bridge asks to wait before re-quoting this invoice (see its web page): count it down.
    var wait by remember { mutableStateOf(est.waitSeconds) }
    LaunchedEffect(Unit) { while (wait > 0) { kotlinx.coroutines.delay(1_000); wait-- } }
    val feeLimit = Lightning.feeLimit(ctx, est.maxPaySat)
    KwAlertDialog(onDismissRequest = { if (!busy) onCancel() },
        title = { Text("Pay this SHA-256 invoice with BTC?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("This invoice is for Lightning on the SHA-256 chain. Kilombino's bridge can pay it for you: " +
                    "you pay in BTC, and it pays the invoice.", style = MaterialTheme.typography.bodySmall)
                if (sha.description.isNotBlank()) Text("“${sha.description}”", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                Text("Invoice: ${groupSats(sha.sats)} sats SHA-256", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                Text("You pay about ${groupSats(est.paySat)} sats BTC", style = MaterialTheme.typography.titleMedium, color = accent)
                Text("Bridge fee ${"%.2f".format(est.spread * 100)} %, at the market price (NonKYC, checked against its USDT market). " +
                    "If the price moves before paying, at most ${groupSats(est.maxPaySat)} sats; above that nothing is paid. " +
                    "Plus the routing fee to the bridge, at most ${groupSats(feeLimit)} sats.",
                    style = MaterialTheme.typography.bodySmall, color = TextSoft)
                Text("Nobody holds your money: your payment is held and the bridge can only collect it by paying this invoice. " +
                    "If it can't, your BTC comes back by itself.",
                    style = MaterialTheme.typography.bodySmall, color = TextSoft)
                if (wait > 0) Text(B.text("wait", org.json.JSONObject().put("wait_s", wait)), color = Bad, style = MaterialTheme.typography.bodySmall)
                if (step.isNotBlank()) Text(step, style = MaterialTheme.typography.bodySmall, color = accent)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && wait == 0, onClick = {
                busy = true
                com.kilombino.pyblockwatch.data.SpendGuard.launch(scope, "ln-bridge") {
                    val result = runCatching {
                        withContext(Dispatchers.IO) {
                            // The invoice the bridge would pay must still be payable (its own expiry).
                            PayReview.expired(sha, System.currentTimeMillis() / 1000, marginSec = 60)?.let { throw IllegalStateException(it) }
                            step = "Getting the final price (with a small anti-spam check, a few seconds)…"
                            val q = B.quote(ctx, invoice, sha.hash)
                            // The final price must be for this invoice's amount, as the estimate was.
                            if (q.sat != sha.sats) throw IllegalStateException(PayReview.NOT_SHOWN_AMOUNT)
                            // The payer API's checks, on this phone's own node, before a sat leaves.
                            val hold = Lnd.decode(q.holdInvoice)
                            B.mismatch(hold, hold.msat, sha, q, est.maxPaySat, System.currentTimeMillis() / 1000)
                                ?.let { throw IllegalStateException("Not paid: $it.") }
                            step = "Paying ${groupSats(B.ceilSat(hold.msat))} sats BTC… the bridge pays the invoice and then collects."
                            val preimage = try {
                                Lnd.pay(q.holdInvoice, Lightning.feeLimit(ctx, B.ceilSat(hold.msat)), timeoutSeconds = 60)
                            } catch (e: Exception) {
                                // What the bridge says about it, when it has something to say.
                                throw IllegalStateException(when (B.state(ctx, q.hash)) {
                                    "aborted" -> "Not paid: the price moved against the bridge before it paid, so it gave your BTC back. Nothing was charged."
                                    "failed" -> "Not paid: the bridge could not pay the SHA-256 invoice (no route there, or the invoice was refused). Your BTC came back."
                                    "expired" -> "Not paid: the price expired before your payment reached the bridge. Nothing was charged."
                                    // The bridge has the payment (or already paid with it): the app only lost sight of it.
                                    "funded", "paying", "paid" -> "Your payment reached the bridge and is still being settled: it completes, or comes back, by itself. Don't pay again; see Payments."
                                    "settled" -> "The bridge paid the invoice. This phone lost track of the end of it: see Payments."
                                    // Never funded on the bridge's side: nothing left this node for it.
                                    "quoted", "offered" -> Lnd.payError(e) + " Nothing was charged."
                                    // The bridge can't say: the payment may still be on its way.
                                    else -> Lnd.payError(e) + " If it is still on its way it completes or comes back by itself: check Payments before paying again."
                                })
                            }
                            if (!B.proves(preimage, sha.hash)) throw IllegalStateException(
                                "Paid, but the proof does not match the invoice: tell Kilombino, with the payment hash ${sha.hash}.")
                            B.ceilSat(hold.msat)
                        }
                    }
                    busy = false
                    result.onSuccess { onPaid(it) }.onFailure { onFailed(it.message ?: "Not paid.") }
                }
            }) { Text(if (busy) "PAYING…" else "PAY ${groupSats(est.paySat)} SATS", color = accent) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onCancel) { Text("CANCEL") } })
}

/** Saves LND's channel backup on its own, for a restore without the full backup file. */
@Composable
private fun SaveChannelBackup(accent: Color) {
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf<String?>(null) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val b = Lightning.channelBackupFile(ctx).readBytes()
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(b) }
        }.onSuccess { msg = "Channel backup saved. Save a new one after each channel you open or close." }
         .onFailure { msg = "Error: ${it.message}" }
    }
    Panel(accent = accent) {
        SectionLabel("Export channel backup (SCB)", accent)
        Spacer(Modifier.height(6.dp))
        Explain("The static channel backup: a small file, encrypted with the node's keys, that lists your channels and their peers. It does NOT keep the channels open. If this phone is lost and you have no up-to-date move file, your recovery words plus this file get the money back: the new node asks each peer to close the channel and the funds come back on-chain after their time lock. Save a new one after each channel you open or close; the backup file in Settings carries the latest one too.")
        TextButton(onClick = { save.launch("kilowallet-channel.backup") }) { Text("EXPORT SCB", color = accent) }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("Error")) Bad else Good) }
    }
}

/**
 * Pays from the node's on-chain coins, with coin control: to empty the node once done with
 * Lightning (after closing the channels), or to move a coin out. Every coin is ticked to
 * start; with no amount, everything ticked goes (minus the fee).
 */
@Composable
private fun PayOnchain(accent: Color, scanned: String?, onTx: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var coins by remember { mutableStateOf<List<Lnd.Utxo>?>(null) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var address by remember { mutableStateOf("") }
    var amountFromQr by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(scanned) {
        if (scanned != null) {
            address = scanned.substringBefore('?')
            // bitcoin:addr?amount=0.0001 (BTC) → sats
            scanned.substringAfter('?', "").split('&').firstOrNull { it.startsWith("amount=") }
                ?.substringAfter('=')?.toBigDecimalOrNull()?.let { amountFromQr = it.movePointRight(8).toLong().toString() }
        }
    }
    var amount by remember { mutableStateOf("") }
    LaunchedEffect(amountFromQr) { amountFromQr?.let { amount = it } }
    var fee by remember { mutableStateOf("1") }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(Unit) {
        coins = runCatching { withContext(Dispatchers.IO) { Lnd.utxos() } }.getOrDefault(emptyList())
        picked = coins.orEmpty().map { it.outpoint }.toSet()
    }
    val chosen = coins.orEmpty().filter { it.outpoint in picked }
    val total = chosen.sumOf { it.sats }
    val all = amount.isBlank()
    Panel(accent = accent) {
        SectionLabel("Pay on-chain from the node", accent)
        Spacer(Modifier.height(6.dp))
        Explain("To empty the node when you are done with Lightning (close the channels first), or to move a coin out. Tick the coins to spend; with no amount, all of them go.")
        when {
            coins == null -> Text("Loading the node's coins…", style = MaterialTheme.typography.bodySmall, color = TextFaint)
            coins!!.isEmpty() -> Text("The node has no on-chain coins.", style = MaterialTheme.typography.bodySmall, color = TextFaint)
            else -> coins!!.forEach { u ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = u.outpoint in picked, onCheckedChange = { on ->
                        picked = if (on) picked + u.outpoint else picked - u.outpoint
                    })
                    Column {
                        Text(street(groupSats(u.sats)) + " sats", style = MaterialTheme.typography.bodySmall, color = TextMain)
                        Text(u.outpoint.take(12) + "…:" + u.outpoint.substringAfter(':') + " · " +
                            (if (u.confirmations > 0) "${u.confirmations} conf" else "unconfirmed"),
                            style = MaterialTheme.typography.labelSmall, color = TextFaint)
                        CoinLabelLine(u.outpoint)
                    }
                }
            }
        }
        OutlinedTextField(address, { address = it.trim() }, label = { Text("Address (bc1…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = { clip.getText()?.text?.trim()?.removePrefix("bitcoin:")?.substringBefore('?')?.let { address = it } }) { Text("PASTE", color = accent) }
        OutlinedTextField(amount, { amount = it.filter(Char::isDigit) }, label = { Text("Sats (blank = all ticked: " + street(groupSats(total)) + ")") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        FiatAmountField(amount, { amount = it })
        OutlinedTextField(fee, { fee = it.filter(Char::isDigit) }, label = { Text("Fee rate (sat/vB)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        Explain("With open anchor channels, LND keeps a reserve on-chain for fee bumping, so it may not let you send everything.")
        Button(enabled = !busy && chosen.isNotEmpty() && address.length > 20 && (all || (amount.toLongOrNull() ?: 0) > 0),
            modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = accent),
            onClick = { confirm = true }) { Text(if (busy) "SENDING…" else "SEND") }
        msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
    }
    val sendRate = fee.toLongOrNull() ?: 1
    var sendFeeOk by remember { mutableStateOf(false) }
    if (confirm) KwAlertDialog(onDismissRequest = { confirm = false; sendFeeOk = false },
        title = { Text(if (all) "Send everything ticked?" else "Send ${groupSats(amount.toLongOrNull() ?: 0)} sats?") },
        text = {
            Text("From ${chosen.size} coin(s) (${groupSats(total)} sats) of the Lightning node to ${address.take(14)}…${address.takeLast(6)} at " +
                "${fee.ifBlank { "1" }} sat/vB." + (if (all) " The fee comes out of the amount." else ""),
                style = MaterialTheme.typography.bodySmall)
            if (sendRate > HIGH_FEE_RATE) Column { FeeGate("This fee is high: $sendRate sat/vB.", sendFeeOk) { sendFeeOk = !sendFeeOk } }
        },
        confirmButton = {
            TextButton(enabled = sendRate <= HIGH_FEE_RATE || sendFeeOk, onClick = {
                confirm = false; busy = true; msg = null
                com.kilombino.pyblockwatch.data.SpendGuard.launch(scope, "ln-sendcoins") {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            Lnd.sendCoins(address.removePrefix("bitcoin:"), amount.toLongOrNull() ?: 0,
                                (fee.toLongOrNull() ?: 1).coerceAtLeast(1), all, chosen.map { it.outpoint })
                        }
                    }.onSuccess { msg = "Sent." to true; onTx(it); Lightning.refresh()
                        coins = runCatching { withContext(Dispatchers.IO) { Lnd.utxos() } }.getOrNull() }
                     .onFailure { msg = (it.message ?: "could not send") to false }
                    busy = false
                }
            }) { Text("SEND", color = accent) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("CANCEL") } })
}

@Composable
private fun PasswordFields(pw1: String, pw2: String?, on1: (String) -> Unit, on2: ((String) -> Unit)?) {
    OutlinedTextField(pw1, on1, label = { Text("password") }, singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
    if (pw2 != null && on2 != null) OutlinedTextField(pw2, on2, label = { Text("repeat password") }, singleLine = true,
        isError = pw2.isNotEmpty() && pw1 != pw2,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
}

/**
 * Moves the node, channels open, to another phone: a password-protected file with its whole
 * state. Once the file is saved the node is deleted here, so it can never run twice.
 */
@Composable
private fun MoveOut(accent: Color) {
    val activity = LocalContext.current as FragmentActivity
    val ctx = activity.applicationContext
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var pw1 by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var pack by remember { mutableStateOf<ByteArray?>(null) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val b = pack ?: return@rememberLauncherForActivityResult
        if (uri == null) {
            // Not saved: the node stays here, stopped; it starts again with the app.
            pack = null; LnMove.cancelMove(ctx); msg = "Not saved. Lightning stays on this phone (it starts again when you reopen the app)." to false
            return@rememberLauncherForActivityResult
        }
        runCatching {
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(b) }
            val back = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            check(back.contentEquals(b)) { "the saved file does not match" }
        }.onSuccess { pack = null; LnMove.forgetHere(ctx) }
         .onFailure { LnMove.cancelMove(ctx); msg = "Error saving: ${it.message}. Lightning stays on this phone." to false }
    }
    Panel(accent = accent) {
        SectionLabel("Move Lightning to another phone", accent)
        Spacer(Modifier.height(6.dp))
        Explain("Takes the node with its channels OPEN to a new phone: a file protected by a password, with the whole node. Once it is saved, Lightning is deleted from this phone. On the new phone, before turning Lightning on, choose MOVE IN FROM ANOTHER PHONE.")
        Text("Never use a copy of this file twice, and never turn Lightning on again here with these words while the other phone runs it: an old channel state is punished by losing the whole channel.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        TextButton(onClick = { ask = true; msg = null }) { Text("MOVE TO ANOTHER PHONE", color = accent) }
        msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
    }
    if (ask) KwAlertDialog(onDismissRequest = { ask = false },
        title = { Text("Move Lightning out of this phone?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The node stops, its whole state goes into a file protected by this password, and Lightning is deleted here once the file is saved. Keep the file and the password: they are the only copy of the open channels until the other phone takes it in." +
                    "\n\nAt least ${LnMove.MIN_PASSWORD} characters: the file holds the node's keys.",
                    style = MaterialTheme.typography.bodySmall)
                PasswordFields(pw1, pw2, { pw1 = it }, { pw2 = it })
            }
        },
        confirmButton = {
            TextButton(enabled = pw1.length >= LnMove.MIN_PASSWORD && pw1 == pw2, onClick = {
                val pw = pw1; ask = false; pw1 = ""; pw2 = ""
                Biometric.confirm(activity, "Move Lightning out", "Confirm it is you",
                    onSuccess = {
                        msg = "Stopping the node and packing it…" to true
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { LnMove.export(ctx, pw) } }
                                .onSuccess { pack = it; msg = null; save.launch("kilowallet-lightning.move") }
                                .onFailure { LnMove.cancelMove(ctx); msg = "Error: ${it.message}" to false }
                        }
                    },
                    onError = { msg = it to false })
            }) { Text("STOP AND PACK", color = Warn) }
        },
        dismissButton = { TextButton(onClick = { ask = false; pw1 = ""; pw2 = "" }) { Text("CANCEL") } })
}

/** Takes in a node moved from another phone ([MoveOut]), before Lightning is turned on here. */
@Composable
private fun MoveIn(accent: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<ByteArray?>(null) }
    var pw by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    val open = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            .onSuccess { file = it; msg = null }.onFailure { msg = it.message }
    }
    Panel(accent = accent) {
        SectionLabel("Migrate to this phone (channels stay open)", accent)
        Spacer(Modifier.height(6.dp))
        Explain("If the old phone saved its node with MOVE TO ANOTHER PHONE, load that file here: the node starts with its channels open, as they were.")
        if (Lightning.movedAway(ctx)) Text("This phone's own node was moved out. Turn Lightning on here again only if the other phone no longer runs it.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        if (Lnd.stoppedThisRun) Text("Close the app with the power button (top right) and open it again first: the old node has to let go of its files.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        else if (file == null) TextButton(onClick = { open.launch(arrayOf("*/*")) }) { Text("MOVE IN FROM ANOTHER PHONE", color = accent) }
        else {
            PasswordFields(pw, null, { pw = it }, null)
            TextButton(enabled = pw.isNotEmpty(), onClick = {
                val b = file!!; val p = pw
                msg = "Unpacking…"
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { LnMove.import(ctx, b, p) } }
                        .onSuccess { file = null; pw = ""; msg = null; Lightning.resume(ctx) }
                        .onFailure { msg = it.message }
                }
            }) { Text("OPEN AND START", color = accent) }
        }
        msg?.let { Text(it, color = if (it == "Unpacking…") TextSoft else Bad, style = MaterialTheme.typography.bodySmall) }
    }
}

/** With the node running: hand it a channel backup, so the channels in it get closed and paid back. */
@Composable
private fun RestoreChannelsLive(accent: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<ByteArray?>(null) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val open = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            .onSuccess { file = it }.onFailure { msg = (it.message ?: "could not read the file") to false }
    }
    Panel(accent = accent) {
        SectionLabel("Restore channels from an SCB", accent)
        Spacer(Modifier.height(6.dp))
        Explain("For channels of an old phone that is gone (same recovery words): this node asks each of their peers to close them, and the money comes back on-chain after the time lock.")
        Text("Every channel in that file gets closed. Only if the old phone no longer runs Lightning.", style = MaterialTheme.typography.bodySmall, color = Warn)
        TextButton(onClick = { msg = null; open.launch(arrayOf("*/*")) }) { Text("LOAD SCB AND CLOSE ITS CHANNELS", color = accent) }
        msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
    }
    file?.let { b ->
        KwAlertDialog(onDismissRequest = { file = null },
            title = { Text("Close the channels in this backup?") },
            text = { Text("The node asks each peer to close them and the money comes back on-chain. This cannot be undone.", style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                TextButton(onClick = {
                    file = null
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { Lnd.restoreChannelBackups(b) } }
                            .onSuccess { msg = "Done: the peers are being asked to close. The money shows on-chain in the node after their time lock." to true; Lightning.refresh() }
                            .onFailure { msg = (it.message ?: "the node refused the backup") to false }
                    }
                }) { Text("CLOSE THEM", color = Warn) }
            },
            dismissButton = { TextButton(onClick = { file = null }) { Text("CANCEL") } })
    }
}

/**
 * An empty node (no channels, nothing on-chain) can be deleted, so another phone's node can
 * be moved in here. One that holds money cannot: close the channels and send the coins out first.
 */
@Composable
private fun DeleteEmptyNode(accent: Color, s: Lightning.Status.Running) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var closeNow by remember { mutableStateOf(false) }
    val activity = LocalContext.current as FragmentActivity
    val b = s.balances
    // A channel still closing (waiting or force closed) holds sats only this node can sweep:
    // a node made again from the words would not know it.
    val empty = s.channels.isEmpty() && s.pending.isEmpty() && s.closing.isEmpty() && b != null &&
        b.onchainConfirmed == 0L && b.onchainUnconfirmed == 0L && b.channels == 0L && b.pendingOpen == 0L
    Panel(accent = accent) {
        SectionLabel("Delete this node", accent)
        Spacer(Modifier.height(6.dp))
        Explain(if (empty) "This node holds nothing. Delete it to move another phone's node in here (MIGRATE TO THIS PHONE, then shown with Lightning off)."
                else if (s.closing.isNotEmpty()) "A channel is still closing: its sats can only be swept by this node. Wait until it is done (Closing channels above)."
                else "Only an empty node can be deleted: close its channels and send its on-chain coins out (PAY → on-chain) first.")
        TextButton(enabled = empty, onClick = { ask = true }) { Text("DELETE THIS NODE", color = if (empty) Warn else TextFaint) }
    }
    // The engine cannot start again in the same session: the app closes, and the next open
    // can turn Lightning on or move another node in.
    if (closeNow) KwAlertDialog(onDismissRequest = {},
        title = { Text("Node deleted") },
        text = { Text("The app closes now. Open it again to turn Lightning on or to move another phone's node in.", style = MaterialTheme.typography.bodySmall) },
        confirmButton = { TextButton(onClick = { quitApp(activity) }) { Text("CLOSE THE APP", color = accent) } })
    if (ask) KwAlertDialog(onDismissRequest = { ask = false },
        title = { Text("Delete this Lightning node?") },
        text = { Text("It holds no money. Turning Lightning on again later makes a new node from your words.", style = MaterialTheme.typography.bodySmall) },
        confirmButton = {
            TextButton(onClick = {
                ask = false
                scope.launch {
                    // Asked again now, not from the last refresh.
                    val stillClosing = withContext(Dispatchers.IO) { runCatching { Lnd.pendingClose().isNotEmpty() }.getOrDefault(true) }
                    if (stillClosing) return@launch
                    // A failure here (the node not stopping, a file it holds) is said, never a crash.
                    withContext(Dispatchers.IO) { runCatching { Lightning.deleteNode(ctx) } }
                        .onSuccess { closeNow = true }
                        .onFailure { e -> android.widget.Toast.makeText(ctx, com.kilombino.pyblockwatch.ui.i18n.I18n.tr(
                            "Could not delete the node: ${e.message ?: "unknown error"}"), android.widget.Toast.LENGTH_LONG).show() }
                }
            }) { Text("DELETE", color = Warn) }
        },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("CANCEL") } })
}

/**
 * PAY: one camera button for both. A Lightning invoice or BOLT 12 offer (lnbc…, lno1…,
 * lightning:) goes to the invoice field; a Bitcoin address or bitcoin: URI to the on-chain payment.
 */
@Composable
private fun PaySheet(accent: Color, channels: List<Lnd.Channel>, onTx: (String) -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    var invoice by remember { mutableStateOf<String?>(null) }
    var onchain by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok -> if (ok) scanning = true }
    if (scanning) QrScannerDialog(onResult = { raw ->
        scanning = false
        val t = raw.trim()
        val low = t.lowercase()
        when {
            low.startsWith("lightning:") -> { invoice = t.substring(10); msg = null }
            low.startsWith("lnbc") || low.startsWith("lno1") -> { invoice = t; msg = null }
            low.startsWith("bitcoin:") -> {
                // A unified QR carries both: pay over Lightning when it has an invoice or an offer.
                val params = t.substringAfter('?', "").split('&')
                val ln = params.firstOrNull { it.lowercase().startsWith("lightning=") }?.substringAfter('=')
                    ?: params.firstOrNull { it.lowercase().startsWith("lno=") }?.substringAfter('=')
                if (ln != null) invoice = ln else onchain = t.substring(8)
                msg = null
            }
            low.startsWith("bc1") || low.startsWith("1") || low.startsWith("3") -> { onchain = t; msg = null }
            else -> msg = "That QR is neither a Lightning invoice or offer nor a Bitcoin address."
        }
    }, onDismiss = { scanning = false })
    Button(onClick = {
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) scanning = true
        else camera.launch(android.Manifest.permission.CAMERA)
    }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = accent.copy(alpha = 0.25f)),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)) {
        Text("📷 SCAN A QR (INVOICE, OFFER OR ADDRESS)", color = TextMain, style = MaterialTheme.typography.labelSmall)
    }
    msg?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
    PayLn(accent, invoice, channels, onDone)
    PayOnchain(accent, onchain, onTx)
}

/** Connects to a node by hand (pubkey@host:port): for a peer the wallet does not reach by itself. */
@Composable
private fun ConnectPeer(accent: Color) {
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    Panel(accent = accent) {
        SectionLabel("Connect to a node", accent)
        Spacer(Modifier.height(6.dp))
        Explain("pubkey@host:port. A channel's peer is reconnected by itself; this is for when it is not, or to reach a new node.")
        OutlinedTextField(uri, { uri = it.trim() }, label = { Text("pubkey@host:port") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        TextButton(enabled = uri.length > 70 && '@' in uri, onClick = {
            msg = null
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        val pk = uri.substringBefore('@'); val host = uri.substringAfter('@')
                        val tries = Lnd.resolved(listOf(host))
                        var last: Throwable? = null
                        for (t in tries) { val r = runCatching { Lnd.connect(pk, t) }; if (r.isSuccess) return@withContext t; last = r.exceptionOrNull() }
                        throw last ?: IllegalStateException("no address")
                    }
                }.onSuccess { msg = "Connected through $it." to true; Lightning.refresh() }
                 .onFailure { msg = (it.message ?: "could not connect") to false }
            }
        }) { Text("CONNECT", color = accent) }
        msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
    }
}

/** Shares the end of LND's log: when something fails, it says why. */
@Composable
private fun LnLog(accent: Color) {
    val ctx = LocalContext.current
    var msg by remember { mutableStateOf<String?>(null) }
    Panel(accent = accent) {
        SectionLabel("Node log", accent)
        Spacer(Modifier.height(6.dp))
        Explain("If something fails, share this with whoever helps you. It shows peers, channels and amounts, never your words or keys.")
        TextButton(onClick = {
            val log = Lnd.logTail(ctx)
            if (log.isNullOrBlank()) { msg = "The node has not written a log yet."; return@TextButton }
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_SUBJECT, "Kilowallet Lightning log")
                putExtra(android.content.Intent.EXTRA_TEXT, log)
            }
            runCatching { ctx.startActivity(android.content.Intent.createChooser(send, "Share the Lightning log")) }
                .onFailure { msg = "Could not open the share menu." }
        }) { Text("SHARE NODE LOG", color = accent) }
        msg?.let { Text(it, color = Bad, style = MaterialTheme.typography.bodySmall) }
    }
}

/** One movement in the channels: [delta] in sats (+ received, − paid with its fee), [left] after it. */
@Composable
private fun BalanceLine(label: String, sats: Long, color: Color, note: String? = null, known: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.weight(1f))
        Text((if (known) street(groupSats(sats)) else "–") + " sats", style = MaterialTheme.typography.bodySmall, color = color)
    }
    note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = TextFaint) }
}

/** [delta] is what the channels lost or gained, routing fee included; [fee] is that fee, shown apart. */
internal data class LnEntry(val time: Long, val delta: Long, val label: String, val left: Long, val fee: Long = 0, val hash: String? = null)

/**
 * Received invoices and sent payments, newest first, each with what was left in the channels
 * after it: worked back from the balance now (channel opens and closes are not in it).
 */
private fun ledger(s: Lightning.Status.Running): List<LnEntry> {
    data class E(val time: Long, val delta: Long, val label: String, val fee: Long = 0, val hash: String? = null)
    // A payment over a blinded path to this phone pays the path's fee to us on top of the
    // invoice: shown apart, like a payment's routing fee, so the line says what was asked.
    val events = s.invoices.filter { it.state == 1 && it.paid > 0 }
        .map { E(it.settled, it.paid, lnLabel(it), if (it.sats in 1 until it.paid) it.paid - it.sats else 0) } +
        s.payments.filter { it.status == 2 }.map { E(it.timeSec, -(it.sats + it.fee), "payment", it.fee, it.hash) }
    var running = s.balances?.channels ?: 0L
    return events.sortedByDescending { it.time }.map { e ->
        LnEntry(e.time, e.delta, e.label, running, e.fee, e.hash).also { running -= e.delta }
    }
}

/** What a received payment's line says: its memo, or (1.8.13) a keysend and the message it came with. */
internal fun lnLabel(i: Lnd.Invoice): String = when {
    i.keysend -> "keysend" + (i.message?.let { " · “$it”" } ?: "")
    else -> i.memo.ifBlank { "invoice" }
}

@Composable
internal fun Movements(accent: Color, moves: List<LnEntry>, title: String, sources: MovementTags.Sources? = null) {
    if (moves.isEmpty()) return
    val fmt = remember { java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()) }
    val ctx = LocalContext.current.applicationContext
    // 1.8.10: chips from this phone's own records (Kiloswap swaps, the wallets' addresses); no lookups.
    val tagSources by androidx.compose.runtime.produceState(MovementTags.Sources(), moves.size) {
        value = sources ?: withContext(Dispatchers.IO) { runCatching { MovementTags.gather(ctx, com.kilombino.pyblockwatch.chain.Chain.BLAKE2B) }.getOrDefault(MovementTags.Sources()) }
    }
    val swapTo = remember(moves.size) {
        runCatching {
            com.kilombino.pyblockwatch.ln.KiloswapRunner.swaps.value.associate { sw ->
                sw.paymentHash.joinToString("") { "%02x".format(it) } to
                    com.kilombino.pyblockwatch.crypto.Address.let { it.electrumScriptHash(it.decodeToScriptPubKey(sw.toAddress)) }
            }
        }.getOrDefault(emptyMap())
    }
    Panel(accent = accent) {
        SectionLabel(title, accent)
        moves.take(20).forEach { m ->
            // The same card as the HOT wallet's movements: arrow, amount (what was paid; the routing fee apart), chips.
            MovementRow(m.delta > 0, accent,
                (if (m.delta > 0) "+" else "−") + street(groupSats(kotlin.math.abs(m.delta) - m.fee)) + " sats" +
                    (if (m.fee > 0) " · fee " + street(groupSats(m.fee)) else ""),
                if (m.delta > 0) Good else TextMain,
                listOf(m.label to TextSoft, (fmt.format(java.util.Date(m.time * 1000)) + " · left " + street(groupSats(m.left))) to TextFaint),
                MovementTags.lightningPayment(m.hash, tagSources, swapTo))
        }
    }
}

/**
 * Whether a resize can still be sped up: nothing has confirmed it yet, as the node or the wallet's own
 * server ([onChain]) sees it. The phone's node (neutrino) never counts a resize's confirmations itself
 * (LND looks the output up in the backend's UTXO set, which neutrino doesn't have): before it locks the
 * resize in, it says "broadcast" with 0 confirmations even when the transaction is in a block.
 */
internal fun spliceUnconfirmed(sp: Lnd.Splice, onChain: Int?): Boolean =
    !sp.dead && sp.state == "broadcast" && sp.confirmations == 0 && (onChain ?: 0) == 0

/** A resize in progress, in two short lines: what it does, then how far it is. */
internal fun spliceLines(sp: Lnd.Splice, onChain: Int?): Pair<String, String> {
    if (sp.dead) return "Resize failed: one of its coins was spent elsewhere." to
        "The channel keeps its old size. To resize it again, close it and open a new one."
    val head = "Resizing " + (if (sp.localDelta >= 0) "+" else "−") + groupSats(kotlin.math.abs(sp.localDelta)) + " → " + groupSats(sp.newCapacity) + " sats"
    val confs = maxOf(sp.confirmations, onChain ?: 0)
    val how = when {
        sp.weLocked && !sp.peerLocked -> "Confirmed. Waiting for the other node to lock it in (it may wait for more confirmations)."
        sp.state == "negotiating" -> "Being agreed with the other node…"
        sp.state == "signed" -> "Signed, about to go out…"
        confs == 0 -> "Waiting for its first confirmation. The channel works meanwhile."
        // Deep enough, not locked in yet (the other node may want more for coins added): no "17/6".
        sp.lockDepth in 1..confs -> "$confs confirmations. Waiting for both nodes to lock it in; the channel works meanwhile."
        sp.lockDepth > 0 -> "$confs/${sp.lockDepth} confirmations. The channel works meanwhile."
        else -> "$confs confirmations. The channel works meanwhile."
    }
    return head to how
}

@Composable
internal fun SpliceStatus(sp: Lnd.Splice, onChain: Int?) {
    val (head, how) = spliceLines(sp, onChain)
    Text(head, style = MaterialTheme.typography.bodySmall, color = if (sp.dead) Bad else Warn)
    Text(how, style = MaterialTheme.typography.labelSmall, color = TextSoft)
}

/**
 * The actions under a channel: they flow onto a second line on a narrow phone (or in a longer language),
 * each one whole on one line, instead of squeezing the last one into a column of letters.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CardActions(accent: Color, actions: List<Pair<String, () -> Unit>>) {
    // 1.8.10: outlined pills with room between them (they ran together as plain words); closing in red, last.
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.forEach { (label, onClick) ->
            val c = if (label.startsWith("CLOSE")) Bad else accent
            Text(label, color = c, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false,
                modifier = Modifier.clip(PillShape).border(1.dp, c.copy(alpha = 0.5f), PillShape)
                    .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

/** Why a channel can't be resized now (lnrpc Channel.splice_status), in words. */
private fun spliceRefusal(code: String): String = when (code) {
    "peer_offline" -> "The other node is offline: it has to be online to resize."
    "peer_unsupported" -> "The other node doesn't support resizing channels."
    "no_unified_sigs", "taproot", "zero_conf" -> "This channel can't be resized (it was opened without the signatures resizing needs). Close it and open a new one."
    "pending" -> "A resize of this channel is already under way."
    "closing" -> "The channel is closing."
    "disabled" -> "Resizing is off on this node."
    "peer_not_locked" -> "The other node hasn't finished the last resize yet."
    "peer_misbehaved" -> "The other node broke an earlier resize: try again after restarting the app."
    "insufficient_funds" -> "Not enough on-chain coins in the node for that (FUND first)."
    "immature_inputs" -> "The node's on-chain coins need more confirmations first."
    "below_min" -> "That amount is too small."
    "above_max_out" -> "That's more than your side of the channel can give."
    "fee_below_floor" -> "That fee rate is below what the network relays now."
    "reserve_on_change" -> "The node must keep a reserve on-chain for its channels: try a little less."
    "close_address_set" -> "This channel only pays out to the address it was opened with."
    "node_cap" -> "Too many resizes at once on this node: try later."
    else -> "Not possible now ($code)."
}

/**
 * RESIZE: more of the node's on-chain coins into the channel, or part of our side out of it,
 * without closing it (splicing). The channel keeps working while the new transaction confirms.
 */
@Composable
private fun ResizeChannelDialog(c: Lnd.Channel, accent: Color, vm: WalletViewModel, onTx: (String) -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var out by remember { mutableStateOf(false) }
    var amount by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf("2") }
    val rate = (fee.toLongOrNull() ?: 0).coerceAtLeast(0)
    var feeOk by remember { mutableStateOf(false) }
    // Funds moved out: to the BTC wallet (a fresh address), the node's own coins, or another address.
    val btc = remember { runCatching { vm.receiveAddress(vm.nextReceiveIndex())?.first }.getOrNull() }
    var dest by remember { mutableStateOf(if (btc != null) 0 else 1) }
    var pasted by remember { mutableStateOf("") }
    val to = when { !out -> null; dest == 0 -> btc; dest == 2 -> pasted.ifBlank { null }; else -> null }
    val sats = amount.toLongOrNull()
    var est by remember { mutableStateOf<Lnd.SpliceEstimate?>(null) }
    var estError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // 1.8.10 (Kilombino TG 20273): ADD / TAKE OUT first shows what will happen; only ACCEPT sends the resize.
    var reviewing by remember { mutableStateOf(false) }
    val doSplice: () -> Unit = {
        busy = true; msg = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Lnd.splice(c.point, out, sats, rate, to) } }
                .onSuccess { txid -> msg = "Resize sent. It locks after its confirmations; the channel keeps working." to true; onTx(txid) }
                .onFailure { msg = (it.message ?: "The resize failed") to false }
            busy = false
        }
    }
    if (reviewing) est?.let { e ->
        KwAlertDialog(onDismissRequest = { reviewing = false }, accent = accent,
            title = { Text(if (out) "Take this out of the channel?" else "Add this to the channel?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ConfirmLine("Channel", c.peerAlias.ifBlank { c.peer.take(16) + "…" } + " · now " + street(groupSats(c.capacity)) + " sats")
                    ConfirmLine(if (out) "Out" else "In", street(groupSats(e.amount)) + " sats" +
                        if (out) " to " + when (dest) { 0 -> "your BTC wallet"; 2 -> pasted.take(14) + "…"; else -> "the node's on-chain coins" }
                        else " from the node's on-chain coins")
                    ConfirmLine("Mining fee", street(groupSats(e.fee)) + " sats · " + e.satPerVbyte + " sat/vB")
                    ConfirmLine("Channel after", street(groupSats(e.newCapacity)) + " sats · yours " + street(groupSats(e.newLocal)))
                    ConfirmLine("Visibility", "unchanged")
                    Spacer(Modifier.height(4.dp))
                    Text((if (out) "Leaves the channel: " + street(groupSats(e.amount + e.fee))
                          else "Leaves the node's on-chain wallet: " + street(groupSats(e.amount + e.fee))) + " sats",
                        style = MaterialTheme.typography.titleSmall, color = TextMain)
                }
            },
            stackedButtons = true,
            confirmButton = { TextButton(onClick = { reviewing = false; doSplice() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (out) "ACCEPT · TAKE OUT" else "ACCEPT · ADD", color = accent, maxLines = 1, softWrap = false) } },
            dismissButton = { StackedAction("CANCEL", TextSoft) { reviewing = false } })
    }
    LaunchedEffect(out, sats, rate, to) {
        est = null; estError = null
        if (c.spliceStatus != "ok" && c.spliceStatus != "peer_not_announcing") return@LaunchedEffect
        if (rate < 1) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        runCatching { withContext(Dispatchers.IO) { Lnd.estimateSplice(c.point, out, sats, rate, to) } }
            .onSuccess { est = it }.onFailure { estError = it.message }
    }
    KwAlertDialog(onDismissRequest = { if (!busy) onDone() },
        title = { Text("Resize the channel with ${c.peerAlias.ifBlank { c.peer.take(12) + "…" }}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                if (c.spliceStatus != "ok" && c.spliceStatus != "peer_not_announcing") {
                    Text(spliceRefusal(c.spliceStatus.ifEmpty { "disabled" }), style = MaterialTheme.typography.bodySmall, color = Warn)
                    return@Column
                }
                Text("Now ${groupSats(c.capacity)} sats · yours ${groupSats(c.local)}", style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = !out, onClick = { out = false })
                    Text("Add from the node's on-chain coins", style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.RadioButton(selected = out, onClick = { out = true })
                    Text("Take out part of your side", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(amount, { amount = it.filter(Char::isDigit) }, label = { Text("sats (empty = as much as possible)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (out) {
                    Text("Send them to:", style = MaterialTheme.typography.bodySmall)
                    if (btc != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = dest == 0, onClick = { dest = 0 })
                        Text("My BTC wallet (" + btc.take(10) + "…)", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = dest == 1, onClick = { dest = 1 })
                        Text("The Lightning node's on-chain coins", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = dest == 2, onClick = { dest = 2 })
                        Text("Another address", style = MaterialTheme.typography.bodySmall)
                    }
                    if (dest == 2) OutlinedTextField(pasted, { pasted = it.trim().removePrefix("bitcoin:").substringBefore('?') },
                        label = { Text("bc1…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(fee, { fee = it.filter(Char::isDigit) }, label = { Text("Fee rate (sat/vB)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (rate > HIGH_FEE_RATE) FeeGate("This fee is high: $rate sat/vB.", feeOk) { feeOk = !feeOk }
                est?.let { e ->
                    if (e.refusal.isNotEmpty()) Text(spliceRefusal(e.refusal), style = MaterialTheme.typography.bodySmall, color = Warn)
                    else {
                        Text((if (out) "Out: " else "In: ") + groupSats(e.amount) + " sats · fee " + groupSats(e.fee) + " sats (" + e.satPerVbyte + " sat/vB)",
                            style = MaterialTheme.typography.bodySmall, color = TextMain)
                        Text("Channel after: ${groupSats(e.newCapacity)} sats · yours ${groupSats(e.newLocal)}", style = MaterialTheme.typography.bodySmall, color = TextMain)
                        if (e.minSatPerVbyte > 0 && rate < e.minSatPerVbyte)
                            Text("The network wants at least ${e.minSatPerVbyte} sat/vB now.", style = MaterialTheme.typography.bodySmall, color = Warn)
                    }
                }
                estError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Bad) }
                Text("The channel keeps working while the new transaction confirms. It takes the new size after " +
                    "${est?.lockDepth?.takeIf { it > 0 } ?: 6} confirmations." +
                    (if (!out) " The coins you add can pay through this peer only after 36 confirmations (about 6 hours): " +
                        "it waits that long so nobody can undo them with a chain reorganisation." else ""),
                    style = MaterialTheme.typography.bodySmall, color = TextSoft)
                msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            val ok = c.spliceStatus == "ok" || c.spliceStatus == "peer_not_announcing"
            if (msg?.second == true) TextButton(onClick = onDone) { Text("OK", color = accent) }
            else if (ok) TextButton(enabled = !busy && est != null && est!!.refusal.isEmpty() && rate >= 1 &&
                (!out || dest != 2 || pasted.length > 20) && (rate <= HIGH_FEE_RATE || feeOk), onClick = { reviewing = true }) { Text(if (busy) "RESIZING…" else if (out) "TAKE OUT" else "ADD", color = accent) }
        },
        dismissButton = { if (!busy && msg?.second != true) TextButton(onClick = onDone) { Text("CANCEL", color = TextSoft) } },
        containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
    )
}

/**
 * Closing a channel: cooperatively to this wallet's BTC account, the node's on-chain coins or a
 * pasted address; or forced, for a peer that is gone (the money then waits the channel's delay).
 */
@Composable
private fun CloseChannelDialog(cs: List<Lnd.Channel>, accent: Color, vm: WalletViewModel, onTx: (String) -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val c = cs.first()
    // One fresh address of the BTC wallet per channel, so the closes do not share one.
    val btcAll = remember { runCatching { val i = vm.nextReceiveIndex(); cs.indices.mapNotNull { k -> vm.receiveAddress(i + k)?.first } }.getOrDefault(emptyList()) }
    val btc = btcAll.firstOrNull()
    var dest by remember { mutableStateOf(if (btc != null) 0 else 1) }   // 0 BTC wallet, 1 node, 2 pasted
    var pasted by remember { mutableStateOf("") }
    var fee by remember { mutableStateOf("1") }
    val closeRate = fee.toLongOrNull() ?: 1
    var closeFeeOk by remember { mutableStateOf(false) }
    var force by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    KwAlertDialog(onDismissRequest = { if (!busy) onDone() },
        title = { Text(if (cs.size > 1) "Close ${cs.size} channels?" else "Close the channel with ${c.peerAlias.ifBlank { c.peer.take(12) + "…" }}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(if (cs.size > 1) "Your ${groupSats(cs.sumOf { it.local })} sats come back on-chain, minus the closing fees (one transaction per channel)."
                    else "Your ${groupSats(cs.sumOf { it.local })} sats come back on-chain, minus the closing fee.",
                    style = MaterialTheme.typography.bodySmall)
                if (!force) {
                    Text("Send them to:", style = MaterialTheme.typography.bodySmall)
                    if (btc != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = dest == 0, onClick = { dest = 0 })
                        Text("My BTC wallet (" + btc.take(10) + "…)", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = dest == 1, onClick = { dest = 1 })
                        Text("The Lightning node's on-chain coins", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = dest == 2, onClick = { dest = 2 })
                        Text("Another address", style = MaterialTheme.typography.bodySmall)
                    }
                    if (dest == 2) OutlinedTextField(pasted, { pasted = it.trim().removePrefix("bitcoin:").substringBefore('?') },
                        label = { Text("bc1…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(fee, { fee = it.filter(Char::isDigit) }, label = { Text("Fee rate (sat/vB)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    if (closeRate > HIGH_FEE_RATE) FeeGate("This fee is high: $closeRate sat/vB.", closeFeeOk) { closeFeeOk = !closeFeeOk }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = force, onCheckedChange = { force = it })
                    Text("Force close (only if the other node is gone for good)", style = MaterialTheme.typography.bodySmall)
                }
                if (force) Text("A forced close needs no answer from the peer, but your sats stay locked for the channel's delay (often 1–2 weeks) and the fee is set by the channel, not by you. It goes to the node's on-chain coins.",
                    style = MaterialTheme.typography.bodySmall, color = Warn)
                msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (msg?.second == true) TextButton(onClick = onDone) { Text("OK", color = accent) }
            else TextButton(enabled = !busy && (force || dest != 2 || pasted.length > 20) && (force || closeRate <= HIGH_FEE_RATE || closeFeeOk), onClick = {
                busy = true; msg = null
                val to = when { force -> null; dest == 0 -> btc; dest == 2 -> pasted; else -> null }
                com.kilombino.pyblockwatch.data.SpendGuard.launch(scope, "ln-close") {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val rate = (fee.toLongOrNull() ?: 1).coerceAtLeast(1)
                            var last = ""
                            val failed = ArrayList<String>()
                            cs.forEachIndexed { k, ch ->
                                val addr = if (!force && dest == 0) btcAll.getOrNull(k) ?: to else to
                                runCatching { Lnd.closeChannel(ch.point, force, addr, rate) }
                                    .onSuccess { last = it }.onFailure { failed += (ch.peerAlias.ifBlank { ch.peer.take(10) }) + ": " + it.message }
                            }
                            if (last.isEmpty()) throw IllegalStateException(failed.joinToString("; "))
                            if (failed.isNotEmpty()) msg = ("Closed some; not: " + failed.joinToString("; ")) to false
                            last
                        }
                    }
                        .onSuccess { Lightning.refresh(); onDone(); onTx(it) }
                        .onFailure { msg = (it.message ?: "could not close") to false }
                    busy = false
                }
            }) { Text(if (busy) "CLOSING…" else if (force) "FORCE CLOSE" else "CLOSE", color = if (force) Bad else accent) }
        },
        dismissButton = { if (msg?.second != true) TextButton(enabled = !busy, onClick = onDone) { Text("CANCEL") } })
}

/**
 * Speeding up a cooperative close stuck on a low fee. It can't be replaced (both nodes signed
 * it, and it doesn't signal RBF), so the node spends its own output of it with a child that
 * pays for both (CPFP). A close paid to the BTC wallet is sped up from the BTC tab instead.
 */
@Composable
private fun SpeedUpCloseDialog(c: Lnd.Closing, accent: Color, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var coin by remember { mutableStateOf<Lnd.CloseCoin?>(null) }
    var looked by remember { mutableStateOf(false) }
    LaunchedEffect(c.txid) {
        coin = withContext(Dispatchers.IO) { runCatching { Lnd.unconfirmedCoinOf(c.txid) }.getOrNull() }
        looked = true
    }
    var fee by remember { mutableStateOf("3") }
    val rate = fee.toLongOrNull() ?: 0
    var feeOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    KwAlertDialog(onDismissRequest = { if (!busy) onDone() },
        title = { Text("Speed up the close") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    !looked -> Text("Looking for the node's coin in it…", style = MaterialTheme.typography.bodySmall)
                    coin == null -> Text("This close doesn't pay the node's on-chain coins. If it pays your BTC wallet, speed it up there: " +
                        "BTC tab, the incoming transaction, SPEED UP (CPFP).", style = MaterialTheme.typography.bodySmall)
                    else -> {
                        Text("A cooperative close can't be replaced: both nodes signed it. Instead the node spends its " +
                            groupSats(coin!!.sats) + " sats from it with a second transaction whose fee pays for both, " +
                            "so miners take the two together.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(fee, { fee = it.filter(Char::isDigit) }, label = { Text("Fee rate for both together (sat/vB)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                        if (rate > HIGH_FEE_RATE) FeeGate("This fee is high: $rate sat/vB.", feeOk) { feeOk = !feeOk }
                    }
                }
                msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (msg?.second == true || coin == null) TextButton(onClick = onDone) { Text("OK", color = accent) }
            else TextButton(enabled = !busy && rate >= 1 && (rate <= HIGH_FEE_RATE || feeOk), onClick = {
                busy = true; msg = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { Lnd.speedUpClose(c.txid, c.capacity, rate) } }
                        .onSuccess { child -> msg = "Sent: the second transaction pays $child sat/vB, both together about $rate." to true; Lightning.refresh() }
                        .onFailure { msg = (it.message ?: "could not speed it up") to false }
                    busy = false
                }
            }) { Text(if (busy) "SENDING…" else "SPEED UP", color = accent) }
        },
        dismissButton = { if (msg?.second != true && coin != null) TextButton(enabled = !busy, onClick = onDone) { Text("CANCEL") } })
}

/**
 * SPEED UP for a transaction of the node that pays it change (opening, on-chain payment, resize):
 * a child (CPFP) from the node's output of it, so the two confirm together at the rate chosen.
 */
@Composable
private fun SpeedUpTxDialog(txid: String, knownFee: Long?, accent: Color, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var coin by remember { mutableStateOf<Lnd.CloseCoin?>(null) }
    var looked by remember { mutableStateOf(false) }
    LaunchedEffect(txid) {
        coin = withContext(Dispatchers.IO) { runCatching { Lnd.unconfirmedCoinOf(txid) }.getOrNull() }
        looked = true
    }
    var fee by remember { mutableStateOf("3") }
    val rate = fee.toLongOrNull() ?: 0
    var feeOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    KwAlertDialog(onDismissRequest = { if (!busy) onDone() },
        title = { Text("Speed up the transaction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    !looked -> Text("Looking for the node's coin in it…", style = MaterialTheme.typography.bodySmall)
                    coin == null -> Text("The node has no unconfirmed coin from this transaction to speed it up with: it gave no change " +
                        "back to the node, or it already confirmed.", style = MaterialTheme.typography.bodySmall)
                    else -> {
                        Text("The node spends its " + groupSats(coin!!.sats) + " sats of change from it with a second transaction " +
                            "whose fee pays for both, so miners take the two together.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(fee, { fee = it.filter(Char::isDigit) }, label = { Text("Fee rate for both together (sat/vB)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                        if (rate > HIGH_FEE_RATE) FeeGate("This fee is high: $rate sat/vB.", feeOk) { feeOk = !feeOk }
                    }
                }
                msg?.let { (t, ok) -> Text(t, color = if (ok) Good else Bad, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            if (msg?.second == true || (looked && coin == null)) TextButton(onClick = onDone) { Text("OK", color = accent) }
            else TextButton(enabled = !busy && coin != null && rate >= 1 && (rate <= HIGH_FEE_RATE || feeOk), onClick = {
                busy = true; msg = null
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { Lnd.speedUpTx(txid, rate, knownFee) } }
                        .onSuccess { child -> msg = "Sent: the second transaction pays $child sat/vB, both together about $rate." to true; Lightning.refresh() }
                        .onFailure { msg = (it.message ?: "could not speed it up") to false }
                    busy = false
                }
            }) { Text(if (busy) "SENDING…" else "SPEED UP", color = accent) }
        },
        dismissButton = { if (msg?.second != true && coin != null) TextButton(enabled = !busy, onClick = onDone) { Text("CANCEL") } })
}

/** A transaction of the node: its id to copy, the explorer to look at it, and SPEED UP while it waits. */
@Composable
internal fun TxDialog(title: String, txid: String, accent: Color, vm: WalletViewModel?, onSpeedUp: (() -> Unit)? = null, onDone: () -> Unit) {
    val clip = LocalClipboardManager.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val explorer = vm?.explorerFor(com.kilombino.pyblockwatch.chain.Chain.BLAKE2B) ?: ""
    KwAlertDialog(onDismissRequest = onDone,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(txid, style = MaterialTheme.typography.bodySmall)
                }
                Text("It shows on the explorer while it waits for its confirmations.", style = MaterialTheme.typography.bodySmall, color = TextSoft)
            }
        },
        // 1.8.10 (Kilombino TG 20273): four buttons did not fit in a row ("OPEN IN EXPLORER" broke
        // into a column of letters): one under another, full width, the explorer first, CLOSE last.
        stackedButtons = true,
        confirmButton = {
            TextButton(onClick = { runCatching { uri.openUri("$explorer/tx/$txid") } }, modifier = Modifier.fillMaxWidth()) {
                Text("OPEN IN EXPLORER", color = accent, maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StackedAction("COPY TXID", accent) { clip.setText(AnnotatedString(txid)) }
                // A closing transaction has its own SPEED UP (it knows the channel's capacity).
                if (onSpeedUp != null && title != "Closing transaction") StackedAction("SPEED UP", accent, onSpeedUp)
                StackedAction("CLOSE", TextSoft, onDone)
            }
        })
}

/** 1.8.10: a full-width outlined button of a dialog with its buttons stacked ([KwAlertDialog] stackedButtons). */
@Composable
internal fun StackedAction(label: String, color: Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().clip(PillShape).border(1.dp, color.copy(alpha = 0.45f), PillShape)) {
        Text(label, color = color, maxLines = 1, softWrap = false)
    }
}

/** An on-chain fee rate above this (sat/vB) looks like a slip: it needs a second yes (see FeeGate). */
private const val HIGH_FEE_RATE = 100L

/** How much a Lightning payment may cost in routing fees, at most. */
@Composable
private fun FeeLimitPanel(accent: Color) {
    val ctx = LocalContext.current
    var pct by remember { mutableStateOf(Lightning.feePercent(ctx)) }
    var min by remember { mutableStateOf(Lightning.feeMinSats(ctx).toString()) }
    Panel(accent = accent) {
        SectionLabel("Routing fee limit", accent)
        Spacer(Modifier.height(6.dp))
        Explain("The most a payment may cost in routing fees: a share of what you pay, never less than the minimum. A payment that would cost more is not sent. Example: " +
            groupSats(Lightning.feeLimit(ctx, 10_000)) + " sats on 10,000.")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0.5f, 1f, 2f, 3f, 5f).forEach { v ->
                val on = kotlin.math.abs(pct - v) < 0.01f
                TextButton(onClick = { pct = v; Lightning.setFeeLimit(ctx, v, min.toLongOrNull() ?: 10L) }) {
                    Text((if (v % 1f == 0f) v.toInt().toString() else v.toString()) + "%", color = if (on) accent else TextFaint)
                }
            }
        }
        OutlinedTextField(min, { v -> min = v.filter(Char::isDigit).take(5); Lightning.setFeeLimit(ctx, pct, min.toLongOrNull() ?: 0L) },
            label = { Text("Minimum (sats, up to ${Lightning.MAX_FEE_MIN})") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
    }
}

/**
 * Renames the node: saved for the next start (LND reads it from its configuration) and applied
 * to the running node at once, so the change doesn't wait for the app's process to end.
 */
@Composable
private fun AliasPanel(accent: Color, current: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var alias by remember { mutableStateOf(Lightning.alias(ctx)) }
    var saved by remember { mutableStateOf<Boolean?>(null) }
    Panel(accent = accent) {
        SectionLabel("Node name", accent)
        Spacer(Modifier.height(6.dp))
        Explain("What peers see your node as. Now: " + current.ifBlank { "—" } + ".")
        OutlinedTextField(alias, { alias = it.take(32); saved = null }, label = { Text("name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        TextButton(enabled = alias.isNotBlank(), onClick = {
            Lightning.setAlias(ctx, alias)
            scope.launch { saved = Lnd.running && runCatching { Lnd.rename(Lightning.alias(ctx)) }.isSuccess }
        }) { Text("SAVE", color = accent) }
        when (saved) {
            true -> Text("Saved and in use.", style = MaterialTheme.typography.bodySmall, color = Good)
            false -> Text("Saved: it takes effect when the node next starts.", style = MaterialTheme.typography.bodySmall, color = Good)
            null -> {}
        }
    }
}

/** What an on-chain movement of the node was, from LND's label and its amount. */
private fun txKind(t: Lnd.ChainTx): String {
    val l = t.label.lowercase()
    return when {
        "openchannel" in l -> "channel opened"
        l == "external-close" -> "channel closed · sent to another address (from the channel)"
        l == "incoming" -> "incoming · in the mempool"
        ("closechannel" in l || "close" in l) && t.sats == 0L -> "channel closed · sent to another address"
        "closechannel" in l || "close" in l -> "channel closed"
        "sweep" in l -> "swept back"
        t.sats >= 0 -> "received"
        else -> "sent"
    }
}

/**
 * Asking Kilombino's node for a channel towards this one (inbound liquidity), kept low-key at
 * the bottom: a private channel of whole millions, for 5,000 sats per million, kept open at
 * least the service's minimum days. The fee goes as a hold invoice, settled only once the
 * channel is out; if it cannot be opened the payment comes back by itself.
 */
@Composable
private fun InboundPanel(accent: Color, s: Lightning.Status.Running, onTx: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<Inbound.Info?>(null) }
    var millions by remember { mutableStateOf(1) }
    var quote by remember { mutableStateOf<Inbound.Quote?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var orderId by remember { mutableStateOf<String?>(null) }
    // An order the service stopped for the operator to check (needs_operator): its id and reason.
    var review by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val canPay = s.channels.any { it.active && it.local > 0 }

    // Follow the request until the channel is out (or it fails and the fee comes back).
    LaunchedEffect(orderId) {
        val id = orderId ?: return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(4_000)
            val o = runCatching { withContext(Dispatchers.IO) { Inbound.order(id) } }.getOrNull() ?: continue
            when (Inbound.phase(o.status)) {
                Inbound.Phase.OPENED -> { status = "✅ Channel on its way: usable once it confirms."; o.fundingTxid?.let(onTx); Lightning.refresh(); orderId = null; break }
                Inbound.Phase.FAILED -> { status = null; err = "Not opened: " + (o.reason ?: "unknown") + ". The fee comes back by itself."; orderId = null; break }
                Inbound.Phase.EXPIRED -> { status = null; err = "The request expired without being paid."; orderId = null; break }
                // Stopped for a check by hand: not in progress any more, nothing for the app to wait for.
                Inbound.Phase.OPERATOR -> { status = null; review = id to o.reason; orderId = null; break }
                Inbound.Phase.IN_PROGRESS -> {}
            }
        }
    }

    Panel(accent = accent) {
        Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Text("Need to receive more? Inbound channel from Kilombino's node", style = MaterialTheme.typography.bodySmall,
                color = TextSoft, modifier = Modifier.weight(1f))
            Text(if (open) "▲" else "▼", color = TextFaint)
        }
        if (!open) return@Panel
        LaunchedEffect(Unit) {
            info = runCatching { withContext(Dispatchers.IO) { Inbound.info() } }
                .onFailure { err = "The service does not answer: " + it.message }.getOrNull()
        }
        Spacer(Modifier.height(6.dp))
        Explain("You can only receive up to what the other side holds in your channels. Kilombino's node can open a private channel towards yours, with the sats on its side, so you can receive that much. It is not a deposit: those sats are not yours until someone pays you.")
        val i = info
        if (i == null) { if (err == null) Text("Asking the service…", style = MaterialTheme.typography.bodySmall, color = TextFaint) }
        else {
            val maxM = (minOf(i.maxSats, i.availableSats) / 1_000_000).toInt()
            Text("Fee: " + groupSats(i.feePerMillion) + " sats per million · kept open at least ${i.minDays} days, longer while it is used · private",
                style = MaterialTheme.typography.bodySmall, color = TextSoft)
            if (maxM < 1) Text("No liquidity free right now: try again later.", style = MaterialTheme.typography.bodySmall, color = Warn)
            else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = millions > 1, onClick = { millions-- }) { Text("−", color = accent) }
                    Text("$millions million sats", style = MaterialTheme.typography.titleSmall, color = TextMain)
                    TextButton(enabled = millions < maxM, onClick = { millions++ }) { Text("+", color = accent) }
                }
                Text("Fee " + groupSats(i.feePerMillion * millions) + " sats · up to $maxM million now", style = MaterialTheme.typography.labelSmall, color = TextFaint)
                if (!canPay) Text("The fee is paid over Lightning: you need an active channel with some sats on your side first.",
                    style = MaterialTheme.typography.bodySmall, color = Warn)
                Button(enabled = !busy && orderId == null && canPay, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = accent), onClick = {
                        busy = true; err = null; status = null; review = null
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { Inbound.quote(s.info.pubkey, millions * 1_000_000L) } }
                                .onSuccess { quote = it }.onFailure { err = it.message }
                            busy = false
                        }
                    }) { Text(if (busy) "ASKING…" else "ASK FOR $millions MILLION") }
            }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Good) }
        review?.let { (id, reason) ->
            Text("⏸ Being reviewed by the operator", style = MaterialTheme.typography.bodyMedium, color = Warn)
            Text("Something unusual stopped this request and Kilombino checks it by hand. Your fee is held, not lost: " +
                "it either becomes the channel or comes back. Nothing to do here; if you write to Kilombino, give this " +
                "request's number: $id.", style = MaterialTheme.typography.bodySmall, color = TextSoft)
            reason?.let { Text("The service says: $it", style = MaterialTheme.typography.bodySmall, color = TextFaint) }
        }
        err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Bad) }
    }

    quote?.let { q ->
        val ctx = LocalContext.current
        KwAlertDialog(onDismissRequest = { quote = null },
            title = { Text("Pay ${groupSats(q.fee)} sats for an inbound channel of ${groupSats(q.sats)}?") },
            text = {
                Text("Kilombino's node opens a private channel of ${groupSats(q.sats)} sats towards yours, kept open at least ${info?.minDays ?: 90} days. " +
                    "The fee is held, not taken, until the channel's transaction is out; if it cannot be opened, it comes back by itself. " +
                    "This offer lasts 10 minutes.", style = MaterialTheme.typography.bodySmall)
            },
            confirmButton = {
                TextButton(onClick = {
                    quote = null; orderId = q.id; status = "Paying the fee and waiting for the channel…"
                    com.kilombino.pyblockwatch.data.SpendGuard.launch(scope, "ln-inbound") {
                        // The payment only completes once the channel is out (hold invoice).
                        runCatching { withContext(Dispatchers.IO) {
                            // Checked on this phone's node before a sat leaves: Kilombino's node, the fee shown, the size asked.
                            Inbound.mismatch(q, millions * 1_000_000L, info?.feePerMillion ?: -1)?.let { throw IllegalStateException(it) }
                            Lnd.pay(q.invoice, Lightning.feeLimit(ctx, q.fee), 120)
                        } }
                            .onFailure { e -> if (orderId != null) { err = "The fee was not paid: " + (e.message ?: "failed"); status = null } }
                    }
                }) { Text("PAY AND OPEN", color = accent) }
            },
            dismissButton = { TextButton(onClick = { quote = null }) { Text("CANCEL") } })
    }
}

/**
 * One channel's liquidity: what this side can send (accent), the two reserves nobody can pay out
 * (faint, each on its own side) and what it can receive (green). Offline channels draw greyed.
 */
@Composable
internal fun LiquidityBar(c: Lnd.Channel, accent: Color) {
    // Offline, the bar still shows how the channel stands (greyed): what it could send and receive once back.
    val live = if (c.active) c else c.copy(active = true)
    val send = live.sendable.coerceAtLeast(0); val recv = live.receivable.coerceAtLeast(0)
    val mine = (c.local - send).coerceAtLeast(0)          // reserve, fee room and HTLCs in flight on this side
    val theirs = (c.remote - recv).coerceAtLeast(0)
    val parts = listOf(send to accent, mine to TextFaint.copy(alpha = 0.45f), theirs to TextFaint.copy(alpha = 0.3f), recv to Good)
        .filter { it.first > 0 }
    val dim = if (c.active) 1f else 0.4f
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(8.dp)
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
        .background(TextFaint.copy(alpha = 0.15f))) {
        parts.forEach { (v, col) ->
            Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(col.copy(alpha = col.alpha * dim)))
        }
    }
}

/** Over every channel: how much can come in (and the most in one payment) and how much can go out. */
@Composable
internal fun LiquidityTotals(channels: List<Lnd.Channel>) {
    val t = Liquidity.totals(channels)
    Text("Can send " + street(groupSats(t.canSend)) + " · can receive " + street(groupSats(t.canReceive)) + " sats",
        style = MaterialTheme.typography.bodySmall, color = TextMain)
    Text("Max per payment: send " + street(groupSats(t.maxSendPerPayment)) + " · receive " + street(groupSats(t.maxReceivePerPayment)),
        style = MaterialTheme.typography.labelSmall, color = TextFaint)
}
