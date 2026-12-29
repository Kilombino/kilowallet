package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kilombino.pyblockwatch.ui.i18n.Text

/** "How to connect your own node": opened from Settings › Your node and from its address field. */
@Composable
fun NodeGuideDialog(accent: Color, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(ScreenBrush)) { NodeGuide(accent, onClose) }
    }
}

/**
 * The guide itself: Umbrel or StartOS, numbered steps with a drawn picture of the node's connection page and of
 * Kilowallet's field, how to check it worked, and the usual errors. What Kilowallet connects to: an Electrum
 * server (Fulcrum or Electrs) of the Bitcoin BLAKE2b node, by LAN or .onion, plain or SSL; or the node's RPC.
 */
@Composable
internal fun NodeGuide(accent: Color, onClose: () -> Unit, startOs: Boolean = false, errors: Boolean = false) {
    var os by remember { mutableStateOf(startOs) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("How to connect your own node", style = MaterialTheme.typography.titleLarge, color = TextMain, modifier = Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("✕", color = TextSoft, style = MaterialTheme.typography.titleLarge) }
        }
        Explain("One person, one node: with your own node, nobody else sees your addresses. Kilowallet talks to the Electrum " +
            "server of your Bitcoin BLAKE2b (BTC) node (simplest), or to the node itself by RPC.")
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(PanelSoft)) {
            listOf(false to "UMBREL", true to "STARTOS").forEach { (v, name) ->
                Box(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(if (os == v) accent else Color.Transparent)
                    .clickable { os = v }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(name, style = MaterialTheme.typography.labelLarge, color = if (os == v) Ink else TextSoft, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (!errors) {
            Panel(accent = accent) {
                SectionLabel("First: the node and its Electrum server", accent)
                Spacer(Modifier.height(6.dp))
                if (!os) {
                    Step(1, accent, "On your Umbrel, from Kilombino's app store, install Bitcoin Knots BLAKE2b (the node for Bitcoin BLAKE2b, BTC) and let it sync fully. A Spamcoin node won't do.")
                    Step(2, accent, "Install Fulcrum from the same store (kilombino-fulcrum), or Electrs Pruned if your node is pruned (it works with Kilowallet 1.8.5 and later), and wait until it has indexed the whole chain.")
                } else {
                    Step(1, accent, "On StartOS, from Kilombino's registry (registry.kilombino.com), install Bitcoin Knots BLAKE2b (the node for Bitcoin BLAKE2b, BTC) and let it sync fully. A Spamcoin node won't do.")
                    Step(2, accent, "Install Fulcrum for it and wait until it has indexed the whole chain.")
                }
            }
            Panel(accent = accent) {
                SectionLabel("At home (same Wi-Fi)", accent)
                Spacer(Modifier.height(6.dp))
                if (!os) {
                    Step(3, accent, "For the host, use your Umbrel's IP address (e.g. 192.168.1.20: your router's list of devices shows it); umbrel.local is the alternative, but Android often can't resolve it. " +
                        "For the port, open your Electrum server's app on the Umbrel and tap Connect: use the port your Electrum app on the Umbrel shows " +
                        "(50001 for Fulcrum and the official Electrs, 50201 for Paul's Electrs Pruned, 50601 for Kilombino's Electrs Pruned).")
                    NodeMockup(accent, "Connect", listOf("Host" to "192.168.1.20", "Port" to "50001"))
                } else {
                    Step(3, accent, "Open Fulcrum › Interfaces › Electrum: copy the .local address with its SSL port (or use the node's IP).")
                    NodeMockup(accent, "Interfaces › Electrum", listOf("LAN" to "ssl://adjective-noun.local:50002"))
                }
                Step(4, accent, "In Kilowallet: Settings › Your node. Paste it (host:port, or the whole ssl://… or tcp://… line) or scan the QR, then tap CONNECT.")
                KiloFieldMockup(accent, if (!os) "192.168.1.20:50001" else "ssl://adjective-noun.local:50002")
                Text("At home you need neither Orbot nor the \"Connect to the server through Tor\" switch: an address on your home network always connects directly. " +
                    "It only works while the phone is on the same Wi-Fi as the node.", style = MaterialTheme.typography.bodySmall, color = TextFaint)
            }
            Panel(accent = accent) {
                SectionLabel("Away from home (recommended: Tor)", accent)
                Spacer(Modifier.height(6.dp))
                Step(3, accent, if (!os) "On the same Connect page, copy the Tor address: the server's .onion and the port shown with it."
                    else "In Fulcrum › Interfaces › Electrum, copy the Tor address: the .onion with port 50001.")
                NodeMockup(accent, if (!os) "Connect" else "Interfaces › Electrum", listOf("Tor" to "f3t2…k9qd.onion:50001"))
                Step(4, accent, "In Kilowallet: Settings › Your node, paste the .onion address and tap CONNECT. A .onion always goes through Kilowallet's own Tor (arm64 phones), so no Orbot is needed. " +
                    "The \"Connect to the server through Tor\" switch is for away from home too: with it on, the other servers the app asks never see your address (an address on your home network still connects directly).")
                KiloFieldMockup(accent, "f3t2…k9qd.onion:50001")
                Text("Never open ports on your router for this: Tor reaches the node from anywhere without it.", style = MaterialTheme.typography.bodySmall, color = Warn)
            }
            Panel(accent = accent) {
                Step(5, accent, "It worked when it says ✓ Connected to your Electrum server: the wallet then looks at everything again from your node. The line \"Now:\" shows which server is in use.")
            }
            Panel(accent = accent) {
                SectionLabel("Without an Electrum server: the node's RPC", accent)
                Spacer(Modifier.height(6.dp))
                Explain(if (!os) "Bitcoin Knots app › Connect › RPC: host, port 8332, user and password. Paste the address in the same field and fill in the user and password below it, or use the node's RPC section of the settings. No extra app, but the node's wallet must be on."
                    else "Bitcoin Knots › Interfaces › RPC (https://….local:8332 at home, http://….onion:8332 from anywhere); user and password from Actions › Generate RPC User Credentials. The node's wallet must be on.")
            }
        }
        Panel(accent = Warn) {
            SectionLabel("If it doesn't connect", Warn)
            Spacer(Modifier.height(6.dp))
            Problem("\"not on BLAKE2b\" or the wrong chain", "That server follows Spamcoin. Use the Electrum server of your Bitcoin BLAKE2b node.")
            Problem("A .onion doesn't answer", "Kilowallet has its own Tor: Orbot isn't needed. Turn off Orbot's VPN (Tor inside Tor often fails) and give the first connection a minute.")
            Problem("SSL or not", "Use the port that matches: ssl:// with the SSL port, tcp:// with the plain one (the Umbrel's Electrum apps and most .onion addresses are plain: 50001, 50201, 50601). A mix-up shows as a closed or broken connection.")
            Problem("umbrel.local or .local doesn't open", "Android often can't resolve .local names: use the node's IP address instead (e.g. 192.168.1.20:50001). The phone must be on the same Wi-Fi as the node.")
            Problem("Nothing answers at home", "At home neither Orbot nor the Tor switch is needed. If Orbot's VPN (or another VPN) is on, turn it off: it blocks the way to your home network too. Check the port is the one your Electrum app on the node shows.")
            Problem("It connects but shows nothing", "The Electrum server is still indexing: it answers in full only once it has caught up with the chain.")
        }
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
private fun Step(n: Int, accent: Color, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
            androidx.compose.material3.Text("$n", style = MaterialTheme.typography.labelMedium, color = Ink, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = TextMain, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Problem(title: String, text: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = TextMain, fontWeight = FontWeight.Bold)
        Text(text, style = MaterialTheme.typography.bodySmall, color = TextSoft)
    }
}

/** A drawn picture of the node's connection page (made-up values), with what to copy marked. */
@Composable
private fun NodeMockup(accent: Color, title: String, rows: List<Pair<String, String>>) {
    Column(Modifier.fillMaxWidth().padding(start = 34.dp, top = 4.dp, bottom = 8.dp).clip(RoundedCornerShape(12.dp))
        .background(Color(0xFFF2F3F7)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFF5B5BD6)))
            Spacer(Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, color = Color(0xFF1B1D29), fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(k, style = MaterialTheme.typography.labelSmall, color = Color(0xFF6B6F80), modifier = Modifier.width(52.dp))
                Box(Modifier.weight(1f).clip(RoundedCornerShape(6.dp)).border(1.5.dp, accent, RoundedCornerShape(6.dp))
                    .background(Color.White).padding(horizontal = 8.dp, vertical = 5.dp)) {
                    androidx.compose.material3.Text(v, style = MaterialTheme.typography.labelSmall, color = Color(0xFF1B1D29), fontFamily = FontFamily.Monospace)
                }
                Spacer(Modifier.width(6.dp))
                Text("⧉", style = MaterialTheme.typography.labelMedium, color = accent)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("copy this", style = MaterialTheme.typography.labelSmall, color = accent)
    }
}

/** Kilowallet's own field, as Settings › Your node shows it, with the address pasted in. */
@Composable
private fun KiloFieldMockup(accent: Color, value: String) {
    Column(Modifier.fillMaxWidth().padding(start = 34.dp, top = 4.dp, bottom = 8.dp).clip(RoundedCornerShape(12.dp))
        .background(PanelBg).border(1.dp, TextFaint.copy(alpha = 0.4f), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text("Your node", style = MaterialTheme.typography.labelLarge, color = TextMain)
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).border(1.5.dp, accent, RoundedCornerShape(6.dp)).padding(8.dp)) {
            androidx.compose.material3.Text(value, style = MaterialTheme.typography.labelSmall, color = TextMain, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("📷 SCAN QR", style = MaterialTheme.typography.labelSmall, color = accent)
            Text("PASTE", style = MaterialTheme.typography.labelSmall, color = accent)
            Text("CONNECT", style = MaterialTheme.typography.labelSmall, color = Good, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Text("✓ Connected to your Electrum server", style = MaterialTheme.typography.labelSmall, color = Good)
    }
}
