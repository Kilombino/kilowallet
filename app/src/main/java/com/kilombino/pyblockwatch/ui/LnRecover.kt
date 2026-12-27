package com.kilombino.pyblockwatch.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.kilombino.pyblockwatch.ln.LnOtherChain
import com.kilombino.pyblockwatch.ui.i18n.Text

/** The FUND sheet's warning: this address takes Bitcoin BLAKE2b (BTC) only. */
const val FUND_ONLY_BTC = "Send only Bitcoin BLAKE2b (BTC) here. Coins sent from Spamcoin don't reach the node; " +
    "if it happened, use Recover coins sent from Spamcoin."

/** The wallet's receive sheet on BTC: which chain the address takes. */
const val RECEIVE_ONLY_BTC = "Send only Bitcoin BLAKE2b (BTC) here. Coins sent from Spamcoin don't show in this tab: " +
    "they stay at this same address on that chain, and the same keys can still spend them there."

/** A boxed warning, in the warning colour. */
@Composable
internal fun WarnBox(text: String) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Warn.copy(alpha = 0.14f)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("⚠", color = Warn, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(10.dp))
        Text(text, color = TextMain, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * "Recover coins sent from the other chain" (Lightning, under FUND): coins sent on the SHA-256 chain to the node's
 * own addresses, found with the keys from the wallet's words and moved, on that chain only, to the user's wallet
 * there or to an address they give. The node's BTC coins are never touched.
 */
@Composable
fun LnRecoverSheet(vm: WalletViewModel, accent: Color, onClose: () -> Unit) {
    val activity = LocalContext.current as FragmentActivity
    val phase by vm.lnRecover.collectAsState()
    // Leaving the panel ends a recovery under way (a scan's late result or an approval never comes back to it).
    androidx.compose.runtime.DisposableEffect(vm) { onDispose { vm.resetLnRecover() } }
    var consent by remember { mutableStateOf(vm.spamchainConsent) }
    LnRecoverContent(phase, accent, consent, vm.lnRecoverDefaultAddress(),
        fee = { to, rate -> vm.lnRecoverFee(to, rate) },
        onAllow = { vm.allowOtherChainLookups(); consent = true },
        onScan = {
            val cipher = vm.seedCipherOrToast() ?: return@LnRecoverContent
            Biometric.authenticate(activity, "Recover coins sent from Spamcoin", "The node's keys come from your recovery words", cipher,
                onSuccess = { vm.lnRecoverScan(it) }, onError = { vm.toast(it) })
        },
        onSign = { to, rate ->
            // The approval is for this exact review: claimed before the unlock (a second tap, or a review
            // replaced meanwhile, then does nothing), and released as a new review if the unlock fails.
            val shown = phase as? LnRecoverPhase.Review ?: return@LnRecoverContent
            val cipher = vm.seedCipherOrToast() ?: return@LnRecoverContent
            val pending = vm.lnRecoverClaim(shown) ?: return@LnRecoverContent
            // The keys are derived again to sign, from the words this unlock opens (the review held none).
            Biometric.authenticate(activity, "Move the coins on Spamcoin", "The node's keys come from your recovery words", cipher,
                onSuccess = { vm.lnRecoverConfirm(pending, shown.found, it, to, rate) },
                onError = { vm.lnRecoverUnclaim(pending, shown.found); vm.toast(it) })
        },
        onClose = { vm.resetLnRecover(); onClose() })
}

/** Drawn from the phase alone, so a debug build can show each step with made-up coins. */
@Composable
internal fun LnRecoverContent(
    phase: LnRecoverPhase, accent: Color, consent: Boolean, ownAddress: String?,
    fee: (String, Double) -> Long?, onAllow: () -> Unit, onScan: () -> Unit, onSign: (String, Double) -> Unit, onClose: () -> Unit,
    startOther: Boolean = false, startAddress: String = "", startReview: Boolean = false,
) {
    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("Recover coins sent from Spamcoin", accent)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("✕", color = TextSoft, style = MaterialTheme.typography.titleLarge) }
        }
        Spacer(Modifier.height(6.dp))
        when (phase) {
            LnRecoverPhase.Idle, is LnRecoverPhase.Failed -> {
                Explain("Coins sent from Spamcoin to the node's FUND address never reach the node, but they are " +
                    "not lost: they sit at the same address on that chain, and the keys come from your recovery words. This looks " +
                    "for them at every address the node uses and moves them, on Spamcoin only, to an address you choose. " +
                    "The node's Bitcoin BLAKE2b (BTC) coins are not touched.")
                (phase as? LnRecoverPhase.Failed)?.let { Text(it.message, color = Bad, style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.height(8.dp))
                if (!consent) {
                    WarnBox("Looking means asking Spamcoin servers about the node's addresses: they learn them.")
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = onAllow, modifier = Modifier.fillMaxWidth(), shape = PillShape,
                        colors = ButtonDefaults.buttonColors(containerColor = PanelSoft, contentColor = Warn)) { Text("ALLOW LOOKING AT SPAMCOIN") }
                } else Button(onClick = onScan, modifier = Modifier.fillMaxWidth(), shape = PillShape,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink)) { Text("LOOK FOR COINS") }
            }
            is LnRecoverPhase.Busy -> Text(phase.step, color = TextSoft, style = MaterialTheme.typography.bodySmall)
            is LnRecoverPhase.Sent -> {
                PaymentDone("Sent on Spamcoin", "The coins arrive at the address you chose once the transaction confirms on that chain.", accent)
                Spacer(Modifier.height(6.dp))
                SelectionContainer { Text(phase.txid, color = TextSoft, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                Spacer(Modifier.height(8.dp))
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth(), shape = PillShape,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink)) { Text("DONE") }
            }
            is LnRecoverPhase.Review -> Found(phase.found, accent, ownAddress, fee, onSign, onScan, startOther, startAddress, startReview)
        }
    }
}

@Composable
private fun Found(
    f: LnOtherChain.Found, accent: Color, ownAddress: String?, fee: (String, Double) -> Long?,
    onSign: (String, Double) -> Unit, onScan: () -> Unit, startOther: Boolean, startAddress: String, startReview: Boolean,
) {
    val small = MaterialTheme.typography.bodySmall
    // BTC use only widens the search (the gap); what matters here is the Spamcoin column.
    Text(if (f.usedOnSha == 0) "Checked ${f.scanned} addresses of the node: ${f.usedOnBtc} used on BTC; on Spamcoin: nothing."
         else "Checked ${f.scanned} addresses of the node: ${f.usedOnBtc} used on BTC, ${f.usedOnSha} on Spamcoin.", color = TextFaint, style = small)
    if (f.unconfirmed.isNotEmpty()) Text("${f.unconfirmed.size} coins still unconfirmed on Spamcoin: look again once they confirm.", color = Warn, style = small)
    if (f.alsoOnBtc.isNotEmpty()) Text("${f.alsoOnBtc.size} coins also exist on Bitcoin BLAKE2b (BTC): they are the node's and are left alone.", color = TextSoft, style = small)
    if (f.coins.isEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text("Nothing to recover: no confirmed coins on Spamcoin at the node's addresses.", color = TextMain, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onScan) { Text("LOOK AGAIN", color = accent) }
        return
    }
    Spacer(Modifier.height(6.dp))
    Text(street(groupSats(f.total) + " sats") + " · " + "${f.coins.size} coins on Spamcoin", color = Good,
        style = MaterialTheme.typography.titleMedium)
    f.coins.forEach { c ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(shortAddress(c.key.address), color = TextMain, style = MaterialTheme.typography.bodyMedium)
                Text("${c.key.path} · ${c.txid.take(8)}…:${c.vout}", color = TextFaint, style = small)
            }
            Text(street(groupSats(c.value) + " sats"), color = accent, style = MaterialTheme.typography.bodyMedium)
        }
    }
    Spacer(Modifier.height(10.dp))
    var other by remember { mutableStateOf(startOther || ownAddress == null) }
    var typed by remember { mutableStateOf(startAddress) }
    var rate by remember { mutableStateOf("2") }
    var review by remember { mutableStateOf(startReview) }
    var scanQr by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) scanQr = true }
    if (scanQr) QrScannerDialog(onResult = { raw ->
        var v = raw.trim(); val sc = v.indexOf(':')
        if (sc in 1..10 && v.substring(0, sc).lowercase() == "bitcoin") v = v.substring(sc + 1)
        typed = v.substringBefore("?").trim(); scanQr = false
    }, onDismiss = { scanQr = false })
    val to = if (other) typed.trim() else ownAddress.orEmpty()
    val problem = if (to.isEmpty()) "Enter an address." else runCatching {
        com.kilombino.pyblockwatch.crypto.Address.decodeToScriptPubKey(to); null }.getOrElse { "Not a valid mainnet address (bc1…, 1… or 3…)." }
    val r = rate.toDoubleOrNull() ?: 0.0
    val feeSats = if (problem == null && r > 0) fee(to, r) else null

    if (review && problem == null && feeSats != null) {
        SectionLabel("Check before signing", accent)
        Spacer(Modifier.height(6.dp))
        @Composable fun line(k: String, v: String, mono: Boolean = false) {
            Text(k, color = TextFaint, style = small)
            if (mono) SelectionContainer { androidx.compose.material3.Text(v, color = TextMain, style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace) }
            else Text(v, color = TextMain, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
        }
        line("Chain", "Spamcoin")
        line("To", to, mono = true)
        line("Amount", street(groupSats(f.total - feeSats) + " sats"))
        line("Fee", street(groupSats(feeSats) + " sats") + " · ${rate} sat/vB · replaceable")
        line("From", "${f.coins.size} coins at the Lightning node's addresses")
        Text("Signed for Spamcoin only. The node's Bitcoin BLAKE2b (BTC) coins are not touched.", color = TextSoft, style = small)
        Spacer(Modifier.height(8.dp))
        Row {
            TextButton(onClick = { review = false }) { Text("BACK", color = TextSoft) }
            Spacer(Modifier.weight(1f))
            Button(onClick = { onSign(to, r) }, shape = PillShape,
                colors = ButtonDefaults.buttonColors(containerColor = Warn, contentColor = Ink)) { Text("SIGN AND SEND") }
        }
        return
    }

    SectionLabel("Where to", accent)
    Spacer(Modifier.height(4.dp))
    if (ownAddress != null) Row(Modifier.fillMaxWidth().clickable { other = false }, verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = !other, onClick = { other = false })
        Column(Modifier.weight(1f)) {
            Text("My Spamcoin wallet in Kilowallet", color = TextMain, style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Text(ownAddress, color = TextSoft, style = small, fontFamily = FontFamily.Monospace)
        }
    }
    Row(Modifier.fillMaxWidth().clickable { other = true }, verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = other, onClick = { other = true })
        Text("Another address (paste or scan)", color = TextMain, style = MaterialTheme.typography.bodyMedium)
    }
    if (other) {
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        OutlinedTextField(typed, { typed = it.trim() }, label = { Text("address on Spamcoin", style = small) },
            textStyle = small, singleLine = true, isError = typed.isNotEmpty() && problem != null, modifier = Modifier.fillMaxWidth())
        Row {
            TextButton(onClick = { clip.getText()?.text?.trim()?.let { typed = it.removePrefix("bitcoin:").substringBefore("?") } }) { Text("PASTE", color = accent) }
            TextButton(onClick = {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanQr = true
                else camera.launch(Manifest.permission.CAMERA)
            }) { Text("📷 SCAN", color = accent) }
        }
        if (typed.isNotEmpty() && problem != null) Text(problem, color = Bad, style = small)
    }
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(rate, { rate = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("sat/vB", style = small) },
            textStyle = small, singleLine = true, modifier = Modifier.width(110.dp))
        Spacer(Modifier.width(10.dp))
        feeSats?.let { Text("fee " + street(groupSats(it) + " sats"), color = TextSoft, style = small) }
    }
    Spacer(Modifier.height(8.dp))
    Button(onClick = { review = true }, enabled = problem == null && feeSats != null && f.total - feeSats > 546,
        modifier = Modifier.fillMaxWidth(), shape = PillShape,
        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink)) { Text("REVIEW") }
}
