package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kilombino.pyblockwatch.data.ChainAlerts
import com.kilombino.pyblockwatch.data.ChainAlerts.Config
import com.kilombino.pyblockwatch.data.Fiat
import com.kilombino.pyblockwatch.data.Store
import com.kilombino.pyblockwatch.data.WatchService
import com.kilombino.pyblockwatch.ui.i18n.Text
import java.util.Locale

/** Settings' row for the alerts; its screen is [AlertsScreen]. */
@Composable
internal fun AlertsSettingsRow(accent: Color) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val c = remember(open) { ChainAlerts.config(ctx) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Notifications", style = MaterialTheme.typography.bodyMedium, color = TextMain)
            Explain(alertsSummary(c))
        }
        TextButton(onClick = { open = true }) {
            Text("OPEN", color = accent, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (open) AlertsScreen(accent) { open = false }
}

private fun alertsSummary(c: Config): String {
    val n = c.prices.size + c.heights.size + c.txs.size + c.addresses.size + (if (c.difficulty) 1 else 0) +
        (if (c.everyBlock != ChainAlerts.BLOCKS_OFF) 1 else 0)
    return when (n) {
        0 -> "Price, block height, a transaction, any address, difficulty, every block: none set."
        1 -> "1 alert set."
        else -> "{0} alerts set.".replace("{0}", n.toString())
    }
}

/**
 * Settings → Notifications: each alert optional, kept in the app's settings ([ChainAlerts]),
 * followed by the background watcher (an Electrum connection kept open to the BTC server).
 */
@Composable
internal fun AlertsScreen(accent: Color, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    var c by remember { mutableStateOf(ChainAlerts.config(ctx)) }
    val askNotif = rememberNotificationPermission()
    fun save(n: Config) {
        ChainAlerts.save(ctx, n); c = ChainAlerts.config(ctx)
        if (n.any) askNotif()
        WatchService.poke(ctx)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(PanelBg).windowInsetsPadding(WindowInsets.safeDrawing)) {
            Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionLabel("Notifications", accent) }
                    TextButton(onClick = onClose) { Text("CLOSE", color = accent, style = MaterialTheme.typography.bodySmall) }
                }
                val watching = store.notificationsEnabled && store.refreshBackgroundMinutes > 0
                Explain(if (watching)
                    "Followed by the background watcher, over a connection kept open to your BTC server: blocks and payments arrive " +
                        "as the server sees them. While the phone sleeps (screen off and still), Android cuts the app off the " +
                        "network: then an alert can come minutes late, or when you next pick up the phone. Nothing is missed."
                    else "These alerts need the background watcher: turn on \"Tell me when the balance changes\" and a " +
                        "background refresh in Settings. Until then they only run while the app is open.")

                // ---- every block
                Spacer(Modifier.height(6.dp))
                Text("Every block", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(ChainAlerts.BLOCKS_OFF to "off", ChainAlerts.BLOCKS_QUIET to "notification",
                        ChainAlerts.BLOCKS_SOUND to "with sound").forEach { (v, l) ->
                        FiatChip(l, c.everyBlock == v, accent) { save(c.copy(everyBlock = v)) }
                    }
                }
                Explain("One notification, replaced at each block: its pool, how full it is and its sewage grade from cesspool.lol.")

                // ---- difficulty
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Difficulty change", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                        Explain("When the difficulty retargets: old → new and the change in percent.")
                    }
                    Switch(checked = c.difficulty, onCheckedChange = { save(c.copy(difficulty = it)) }, colors = switchColors(accent))
                }

                // ---- price
                Spacer(Modifier.height(6.dp))
                Text("Price", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                c.prices.forEach { p ->
                    ItemRow((if (p.above) "above " else "below ") + priceLabel(p.unit, p.value)) {
                        save(c.copy(prices = c.prices - p))
                    }
                }
                PriceAdder(accent, store.fiat) { p -> save(c.copy(prices = c.prices + p)) }
                Explain("From the price feed the widget uses ({0}), checked as often as it allows (every few minutes).".replace("{0}",
                    com.kilombino.pyblockwatch.data.MarketFeed.SOURCE))

                // ---- block height
                Spacer(Modifier.height(6.dp))
                Text("Block height", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                c.heights.sorted().forEach { h ->
                    ItemRow(String.format(Locale.US, "block %,d", h)) { save(c.copy(heights = c.heights - h)) }
                }
                OneField(accent, "Height, e.g. 990000", KeyboardType.Number) { s ->
                    val h = s.filter { it.isDigit() }.toLongOrNull()
                    when {
                        h == null || h <= 0 -> "Not a block height."
                        h in c.heights -> "Already in the list."
                        else -> { save(c.copy(heights = c.heights + h)); null }
                    }
                }

                // ---- transaction
                Spacer(Modifier.height(6.dp))
                Text("Transaction confirmed", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                c.txs.forEach { t ->
                    ItemRow(t.txid.take(10) + "…" + t.txid.takeLast(6) + " · " +
                        (if (t.confs == 1) "1 confirmation" else "{0} confirmations".replace("{0}", t.confs.toString())), mono = true) {
                        save(c.copy(txs = c.txs - t))
                    }
                }
                TxAdder(accent) { txid, confs ->
                    when {
                        !ChainAlerts.isTxid(txid) -> "Not a transaction id (64 hex characters)."
                        c.txs.any { it.txid == txid.lowercase() } -> "Already in the list."
                        else -> { save(c.copy(txs = c.txs + ChainAlerts.TxWatch(txid.lowercase(), confs))); null }
                    }
                }

                // ---- address
                Spacer(Modifier.height(6.dp))
                Text("Address sends or receives", style = MaterialTheme.typography.bodyMedium, color = TextMain)
                c.addresses.forEach { a -> ItemRow(a.address, mono = true) { save(c.copy(addresses = c.addresses - a)) } }
                OneField(accent, "Any BTC address", KeyboardType.Ascii) { s ->
                    val a = s.trim()
                    when {
                        ChainAlerts.scriptHash(a) == null -> "Not a valid address."
                        c.addresses.any { it.address == a } -> "Already in the list."
                        else -> { save(c.copy(addresses = c.addresses + ChainAlerts.AddressWatch(a))); null }
                    }
                }
                Explain("Any address, not only the wallet's: the watcher asks your BTC server about it, as it does for the wallet's own.")

                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { askNotif(); ChainAlerts.test(ctx) }, modifier = Modifier.fillMaxWidth()) {
                    Text("SEND A TEST NOTIFICATION", color = accent, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun priceLabel(unit: String, v: Double): String =
    if (unit == ChainAlerts.POOLSATS) String.format(Locale.US, "%,d Poolsats", Math.round(v)) else Fiat.format(v, unit)

@Composable
private fun ItemRow(text: String, mono: Boolean = false, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = TextMain, maxLines = 2, overflow = TextOverflow.Ellipsis,
            fontFamily = if (mono) FontFamily.Monospace else null, modifier = Modifier.weight(1f))
        TextButton(onClick = onRemove) { Text("✕", color = Bad) }
    }
}

/** A text field and ADD; [add] returns an error to show, or null when it took the value. */
@Composable
private fun OneField(accent: Color, hint: String, type: KeyboardType, add: (String) -> String?) {
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(value = typed, onValueChange = { typed = it; error = null },
            label = { Text(hint, style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.weight(1f))
        TextButton(onClick = { error = add(typed); if (error == null) typed = "" }) { Text("ADD", color = accent) }
    }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
}

@Composable
private fun PriceAdder(accent: Color, fiat: String, add: (ChainAlerts.PriceAlert) -> Unit) {
    var above by remember { mutableStateOf(true) }
    val units = listOf("USD") + (if (fiat != "USD") listOf(fiat) else emptyList()) + ChainAlerts.POOLSATS
    var unit by remember { mutableStateOf("USD") }
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FiatChip("above", above, accent) { above = true }
        FiatChip("below", !above, accent) { above = false }
        units.forEach { u -> FiatChip(if (u == ChainAlerts.POOLSATS) "Poolsats" else u, unit == u, accent) { unit = u } }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(value = typed, onValueChange = { typed = it; error = null },
            label = { Text(if (unit == ChainAlerts.POOLSATS) "Poolsats per BTC" else "Price of 1 BTC in {0}".replace("{0}", unit),
                style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
        TextButton(onClick = {
            val v = typed.replace(',', '.').filter { it.isDigit() || it == '.' }.toDoubleOrNull()
            if (v == null || v <= 0) error = "Not a price."
            else { add(ChainAlerts.PriceAlert("p" + System.currentTimeMillis(), unit, above, v)); typed = "" }
        }) { Text("ADD", color = accent) }
    }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
}

@Composable
private fun TxAdder(accent: Color, add: (String, Int) -> String?) {
    var typed by remember { mutableStateOf("") }
    var confs by remember { mutableStateOf("1") }
    var error by remember { mutableStateOf<String?>(null) }
    OutlinedTextField(value = typed, onValueChange = { typed = it.trim(); error = null },
        label = { Text("Transaction id (txid)", style = MaterialTheme.typography.bodySmall) },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), singleLine = true,
        modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(value = confs, onValueChange = { confs = it.filter { ch -> ch.isDigit() }.take(3); error = null },
            label = { Text("Confirmations", style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodySmall, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        TextButton(onClick = {
            error = add(typed, (confs.toIntOrNull() ?: 1).coerceIn(1, 100))
            if (error == null) { typed = ""; confs = "1" }
        }) { Text("ADD", color = accent) }
    }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
}

/**
 * Settings → Widget: whether the BTC widget is on the home screen, and a button that asks the
 * launcher to add it (AppWidgetManager.requestPinAppWidget); how to add it by hand when the
 * launcher doesn't let apps do that.
 */
@Composable
internal fun WidgetSettingsRow(accent: Color) {
    val ctx = LocalContext.current
    val mgr = remember { ctx.getSystemService(android.appwidget.AppWidgetManager::class.java) }
    val component = remember { android.content.ComponentName(ctx, com.kilombino.pyblockwatch.widget.XbtWidget::class.java) }
    var placed by remember { mutableStateOf(0) }
    // Looked at again every few seconds: the launcher adds it after the app asked, or the user removes it.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            placed = runCatching { mgr?.getAppWidgetIds(component)?.size ?: 0 }.getOrDefault(0)
            kotlinx.coroutines.delay(2_000)
        }
    }
    val canPin = runCatching { mgr?.isRequestPinAppWidgetSupported == true }.getOrDefault(false)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Widget", style = MaterialTheme.typography.bodyMedium, color = TextMain)
            Explain(when (placed) {
                0 -> "Not on your home screen."
                1 -> "On your home screen."
                else -> "On your home screen {0} times.".replace("{0}", placed.toString())
            })
        }
        if (canPin) TextButton(onClick = { runCatching { mgr?.requestPinAppWidget(component, null, null) } }) {
            Text(if (placed == 0) "ADD" else "ADD ANOTHER", color = accent, style = MaterialTheme.typography.bodySmall)
        }
    }
    Explain("Stretch it to its largest size (long-press it, then drag its edges) to see the last blocks and the clean fee.")
    if (!canPin) Explain("Your launcher does not let apps add widgets: long-press the home screen → Widgets → Kilowallet.")
}
