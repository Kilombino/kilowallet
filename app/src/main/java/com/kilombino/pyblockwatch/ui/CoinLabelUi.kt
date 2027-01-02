package com.kilombino.pyblockwatch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.data.CoinLabels
import com.kilombino.pyblockwatch.ui.i18n.Text

/** The colour of a coin's label: the label chip's lilac, readable on the dark cards. */
internal val LabelColor = Color(0xFFCDB8FF)

/** The labels, read once and then followed (a label typed anywhere shows everywhere at once). */
@Composable
internal fun coinLabels(): Map<String, String> {
    val ctx = LocalContext.current
    remember { CoinLabels.load(ctx) }
    val all by CoinLabels.all.collectAsState()
    return all
}

/** "🏷 label" under a coin, when it has one ([outpoint]: "txid:vout"). */
@Composable
internal fun CoinLabelLine(outpoint: String, labels: Map<String, String> = coinLabels()) {
    val l = labels[outpoint] ?: return
    androidx.compose.material3.Text("🏷 $l", style = MaterialTheme.typography.bodySmall, color = LabelColor,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** A button to add or change [outpoint]'s label, and its dialog. */
@Composable
internal fun CoinLabelButton(outpoint: String, accent: Color) {
    val labels = coinLabels()
    var editing by remember { mutableStateOf(false) }
    TextButton(onClick = { editing = true }) {
        Text(if (labels[outpoint] == null) "🏷 ADD LABEL" else "🏷 EDIT LABEL", color = accent)
    }
    if (editing) CoinLabelDialog(outpoint, accent) { editing = false }
}

@Composable
internal fun CoinLabelDialog(outpoint: String, accent: Color, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val had = remember { CoinLabels.get(ctx, outpoint) }
    var text by remember { mutableStateOf(had ?: "") }
    KwAlertDialog(
        onDismissRequest = onClose, accent = accent,
        title = { Text("Coin label") },
        text = {
            androidx.compose.foundation.layout.Column {
                Text("A note only for you, kept on this device and in the backup file. It shows wherever you pick coins.",
                    style = MaterialTheme.typography.bodySmall, color = TextSoft)
                androidx.compose.material3.Text("${outpoint.take(12)}…:${outpoint.substringAfter(':')}",
                    style = MaterialTheme.typography.bodySmall, color = TextFaint)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(text, { text = it.take(CoinLabels.MAX) }, label = { Text("Label") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { CoinLabels.set(ctx, outpoint, text); onClose() }) { Text("SAVE", color = accent) } },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (had != null) TextButton(onClick = { CoinLabels.set(ctx, outpoint, ""); onClose() }) { Text("REMOVE", color = Warn) }
                TextButton(onClick = onClose) { Text("CANCEL") }
            }
        },
    )
}

/** Settings: the labels out to a BIP-329 file and back in (Sparrow and other wallets read the format). */
@Composable
internal fun CoinLabelsPanel(accent: Color) {
    val ctx = LocalContext.current
    val labels = coinLabels()
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/jsonl")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        msg = runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(CoinLabels.exportBip329(ctx).toByteArray(Charsets.UTF_8)) }
        }.fold({ "Saved: ${labels.size} labels." to true }, { ("Not saved: " + (it.message ?: "")) to false })
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        msg = runCatching {
            val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            CoinLabels.importBip329(ctx, text)
        }.fold({ n -> (if (n == 0) "No coin labels in that file." else "Imported: $n labels.") to (n > 0) },
            { ("Not imported: " + (it.message ?: "")) to false })
    }
    Panel(accent = accent) {
        SectionLabel("Coin labels (${labels.size})", accent)
        Spacer(Modifier.height(6.dp))
        Explain("Label a coin in COINS (tap it). Labels go in the backup file; here they can also go to a BIP-329 file, " +
            "which Sparrow and other wallets read, and come back from one.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = labels.isNotEmpty(), onClick = { save.launch("kilowallet-labels.jsonl") }, shape = PillShape,
                modifier = Modifier.weight(1f)) { Text("EXPORT", color = accent) }
            OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }, shape = PillShape, modifier = Modifier.weight(1f)) {
                Text("IMPORT", color = accent)
            }
        }
        msg?.let { (t, ok) -> Text(t, style = MaterialTheme.typography.bodySmall, color = if (ok) Good else Bad) }
    }
}
