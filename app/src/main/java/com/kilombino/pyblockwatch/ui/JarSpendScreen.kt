package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kilombino.pyblockwatch.data.JarSpend
import com.kilombino.pyblockwatch.data.JoinMarket
import com.kilombino.pyblockwatch.ui.i18n.Text

/** Shown when the coins picked come from more than one jar. */
const val JARS_LINKED = "Coins from several jars in one transaction link those jars: anyone looking at the chain sees they " +
    "belong together, which undoes the separation JoinMarket keeps between jars. Jam itself never does it."

/** Shown with the QR of a jar spend. */
const val JAR_XBT_MODE = "Turn on SeedSigner's BLAKE2b mode in its settings first: it then signs with the BTC replay protection (0x21). " +
    "With it off, SeedSigner refuses this transaction."

/**
 * A plain send (no coinjoin) from the JoinMarket wallet's jars, signed by SeedSigner with Jam's seed:
 * coins of one or several jars, change back to the jar they come from, the PSBT out and back by QR,
 * checked here before anything is sent. Only a SeedSigner that signs the BLAKE2b unified sighash (0x21)
 * can do it; any other signature is refused, never broadcast.
 */
@Composable
fun JarSpendDialog(jvm: JamViewModel, accent: Color) {
    val js by jvm.state.collectAsState()
    val spend = js.jarSpend ?: return
    Dialog(onDismissRequest = { if (spend !is JarSpendFlow.Broadcasting) jvm.cancelJarSpend() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(PanelBg).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Spacer(Modifier.height(16.dp))
                SectionLabel("Send from the jars · SeedSigner", accent)
                when (spend) {
                    is JarSpendFlow.Draft -> JarDraft(jvm, spend, accent)
                    is JarSpendFlow.AwaitingSignature -> {
                        PlanSummary(spend.plan)
                        // Bonds are signed 0x21 in either mode; a jar's coins only in XBT mode (SeedSigner refuses them otherwise).
                        Text(JAR_XBT_MODE, style = MaterialTheme.typography.bodySmall, color = Warn)
                        SignerQrStep(spend.plan.psbt, spend.destination, spend.plan.amount, spend.plan.fee, spend.error, accent,
                            onSigned = { jvm.jarSigned(it) }, onPasted = { jvm.jarSignedText(it) }, onCancel = { jvm.cancelJarSpend() },
                            what = "Check the amount, the destination and the change on its screen, and approve.", sends = true)
                        TextButton(onClick = { jvm.jarBackToDraft() }) { Text("BACK", color = TextSoft) }
                    }
                    is JarSpendFlow.Review -> JarReview(jvm, spend, accent)
                    JarSpendFlow.Broadcasting -> Text("Sending…", color = TextSoft)
                    is JarSpendFlow.Sent -> {
                        val copier = rememberCopier()
                        Text("Sent.", style = MaterialTheme.typography.bodyMedium, color = Good)
                        Text("Transaction ${spend.txid}", style = MaterialTheme.typography.bodySmall, color = TextSoft)
                        Row {
                            TextButton(onClick = { copier.copy(spend.txid) }) { Text(if (copier.copied) "COPIED ✓" else "COPY", color = accent) }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { jvm.cancelJarSpend() }) { Text("DONE", color = accent) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanSummary(p: JarSpend.Plan, warn: Boolean = true) {
    val small = MaterialTheme.typography.bodySmall
    Text("From: " + p.jars.joinToString(", ") { JoinMarket.jarName(it) } + " · ${p.coins.size} coins", style = small, color = TextSoft)
    if (p.changeJar != null) Text(street("Change: ${groupSats(p.changeValue)} sats back to ${JoinMarket.jarName(p.changeJar)} (its change addresses)"),
        style = small, color = TextSoft)
    else Text("No change: everything picked goes out (less the fee).", style = small, color = TextSoft)
    if (warn && p.linksJars) WarnBox(JARS_LINKED)
}

@Composable
private fun JarDraft(jvm: JamViewModel, d: JarSpendFlow.Draft, accent: Color) {
    val small = MaterialTheme.typography.bodySmall
    val coins = jvm.spendableJarCoins()
    Explain("A plain send, no coinjoin (Jam's direct send), signed by SeedSigner with your Jam wallet's seed. " +
        "Change goes back to the jar the coins come from, to its change addresses, as Jam does; with coins of " +
        "several jars, to the lowest of them. Bonds, unconfirmed coins and rewards not yet mature are not listed.")
    if (coins.isEmpty()) {
        Text("No confirmed jar coins to send.", color = Warn, style = small)
        TextButton(onClick = { jvm.cancelJarSpend() }) { Text("CLOSE", color = TextSoft) }
        return
    }
    // Each jar: tick it whole, or its coins one by one.
    coins.groupBy { it.jar }.toSortedMap().forEach { (jar, list) ->
        val ids = list.map { "${it.coin.txid}:${it.coin.vout}" }.toSet()
        val all = d.picked.containsAll(ids); val some = !all && ids.any { it in d.picked }
        Row(Modifier.fillMaxWidth().clickable { jvm.editJarDraft { if (all) it.copy(picked = it.picked - ids) else it.copy(picked = it.picked + ids) } },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = all, onCheckedChange = { jvm.editJarDraft { if (all) it.copy(picked = it.picked - ids) else it.copy(picked = it.picked + ids) } })
            Text(JoinMarket.jarName(jar) + (if (some) " (some)" else ""), color = TextMain, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f))
            Text(street(groupSats(list.sumOf { it.coin.value }) + " sats"), color = TextSoft, style = small)
        }
        list.forEach { c ->
            val id = "${c.coin.txid}:${c.coin.vout}"
            Row(Modifier.fillMaxWidth().padding(start = 28.dp).clickable { jvm.editJarDraft { if (id in it.picked) it.copy(picked = it.picked - id) else it.copy(picked = it.picked + id) } },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = id in d.picked, onCheckedChange = { on -> jvm.editJarDraft { if (on) it.copy(picked = it.picked + id) else it.copy(picked = it.picked - id) } })
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(shortAddress(c.coin.address), color = TextSoft, style = small)
                    CoinLabelLine(id)
                }
                Text(street(groupSats(c.coin.value)), color = TextSoft, style = small)
            }
        }
    }
    val jars = coins.filter { "${it.coin.txid}:${it.coin.vout}" in d.picked }.map { it.jar }.toSet()
    if (jars.size > 1) WarnBox(JARS_LINKED)
    OutlinedTextField(value = d.destination, onValueChange = { v -> jvm.editJarDraft { it.copy(destination = v.trim().removePrefix("bitcoin:").substringBefore("?")) } },
        label = { Text("Destination address", style = small) }, textStyle = small, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = if (d.max) "" else d.amount, onValueChange = { v -> jvm.editJarDraft { it.copy(amount = v.filter(Char::isDigit), max = false) } },
            enabled = !d.max, label = { Text(if (d.max) "Everything picked" else "Amount (sats)", style = small) }, textStyle = small, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { jvm.editJarDraft { it.copy(max = !it.max) } }) { Text(if (d.max) "✓ MAX" else "MAX", color = accent) }
    }
    OutlinedTextField(value = if (d.feeRate % 1.0 == 0.0) d.feeRate.toLong().toString() else d.feeRate.toString(),
        onValueChange = { v -> jvm.editJarDraft { it.copy(feeRate = v.toDoubleOrNull() ?: 0.0) } },
        label = { Text("Fee rate (sat/vB)", style = small) }, textStyle = small, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
    if (d.picked.isNotEmpty() && d.destination.isNotBlank() && (d.max || d.amount.isNotBlank()))
        jvm.jarPlan(d).onSuccess { p ->
            Text(street("Sends ${groupSats(p.amount)} sats · fee ${groupSats(p.fee)} sats"), color = TextMain, style = small)
            PlanSummary(p, warn = false)   // the warning is already above, by the jars
        }.onFailure { Text(it.message ?: "", color = Warn, style = small) }
    d.error?.let { Text(it, color = Bad, style = small) }
    Row {
        TextButton(onClick = { jvm.cancelJarSpend() }) { Text("CANCEL", color = TextSoft) }
        Spacer(Modifier.weight(1f))
        TextButton(enabled = d.picked.isNotEmpty() && !d.working, onClick = { jvm.makeJarPsbt() }) {
            Text(if (d.working) "MAKING THE PSBT…" else "MAKE THE PSBT", color = accent)
        }
    }
}

@Composable
private fun JarReview(jvm: JamViewModel, r: JarSpendFlow.Review, accent: Color) {
    val small = MaterialTheme.typography.bodySmall
    Text("Signed and checked. Nothing has been sent yet.", style = MaterialTheme.typography.bodyMedium, color = Good)
    Panel(accent = accent) {
        Text("To: ${r.destination}", style = small, color = TextMain)
        Text(street("Amount: ${groupSats(r.plan.amount)} sats"), style = small, color = TextMain)
        Text(street("Fee: ${groupSats(r.plan.fee)} sats (${r.signed.vbytes} vB)"), style = small, color = TextSoft)
        PlanSummary(r.plan)
        Text("Transaction ${r.signed.txid}", style = small, color = TextFaint)
        Text("Signed with the BTC replay protection (0x21): it cannot be replayed on the SHA-256 chain.", style = small, color = TextFaint)
    }
    r.error?.let { Text(it, color = Bad, style = small) }
    Row {
        TextButton(onClick = { jvm.jarBackToQr() }) { Text("BACK", color = TextSoft) }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { jvm.broadcastJar() }) { Text("SEND IT", color = accent) }
    }
}
