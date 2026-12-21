package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.coinjoin.KjRelays
import com.kilombino.pyblockwatch.ui.i18n.Text

/**
 * Settings → Kilojoin relays: the relays pools and their messages go through, in order (the first
 * is the preferred one). Add your own Kilojoin Relay, move it up, take any out, or go back to the
 * two defaults. Changes apply to pools joined or opened from now on.
 */
@Composable
internal fun KjRelaysSettings(accent: Color) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf(KjRelays.current()) }
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(l: List<String>) { KjRelays.save(ctx, l); list = KjRelays.current() }
    val scope = rememberCoroutineScope()
    val checks = remember { mutableStateMapOf<String, KjRelays.Check>() }
    fun check(url: String) {
        checks[url] = KjRelays.Check(null)
        scope.launch { checks[url] = withContext(Dispatchers.IO) { KjRelays.check(url) } }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Kilojoin relays", style = MaterialTheme.typography.bodyMedium, color = TextMain)
            Explain(if (list == KjRelays.DEFAULTS) "The two default relays: Kilowallet's and a community Kilojoin Relay by Tor."
                else "{0} relays, your own list.".replace("{0}", list.size.toString()))
        }
        TextButton(onClick = { open = !open }) {
            Text(if (open) "CLOSE" else "EDIT", color = accent, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (!open) return
    Explain("Pools and their messages go through every relay of the list, so anyone you can reach on one of them can join your pools. The first is the preferred one. Add your own Kilojoin Relay to help more people find each other. A .onion relay goes through Tor.")
    Spacer(Modifier.height(6.dp))
    list.forEachIndexed { i, url ->
        Text(url, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = TextMain,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val r = checks[url]
            Text(when {
                r == null -> ""
                r.ok == null -> "checking…"
                r.ok -> "answers ({0} s)".replace("{0}", "%.1f".format(r.seconds))
                else -> "not reached: {0}".replace("{0}", r.error ?: "")
            }, style = MaterialTheme.typography.bodySmall, color = when (r?.ok) { true -> Good; false -> Warn; null -> TextFaint },
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            TextButton(enabled = r?.ok != null || r == null, onClick = { check(url) }) {
                Text("CHECK", color = accent, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(enabled = i > 0, onClick = { save(list.toMutableList().apply { add(i - 1, removeAt(i)) }) }) {
                Text("▲", color = if (i > 0) accent else TextFaint)
            }
            TextButton(enabled = i < list.size - 1, onClick = { save(list.toMutableList().apply { add(i + 1, removeAt(i)) }) }) {
                Text("▼", color = if (i < list.size - 1) accent else TextFaint)
            }
            TextButton(enabled = list.size > 1, onClick = { save(list - url) }) {
                Text("✕", color = if (list.size > 1) Bad else TextFaint)
            }
        }
    }
    if (list.size < KjRelays.MAX_LIST) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(value = typed, onValueChange = { typed = it.trim(); error = null },
                label = { Text("wss://… or ….onion", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall, singleLine = true, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                val u = KjRelays.normalize(typed)
                when {
                    u == null -> error = "Not a relay address: wss://host or a .onion address."
                    u in list -> error = "Already in the list."
                    else -> { save(list + u); typed = ""; check(u) }
                }
            }) { Text("ADD", color = accent) }
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
    }
    if (list != KjRelays.DEFAULTS) TextButton(onClick = { KjRelays.reset(ctx); list = KjRelays.current() }, modifier = Modifier.fillMaxWidth()) {
        Text("BACK TO THE DEFAULT RELAYS", color = accent, style = MaterialTheme.typography.bodySmall)
    }
}
