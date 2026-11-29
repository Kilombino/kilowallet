package com.kilombino.pyblockwatch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kilombino.pyblockwatch.chain.Chain
import com.kilombino.pyblockwatch.chain.NodeAddress
import com.kilombino.pyblockwatch.chain.RpcConn
import com.kilombino.pyblockwatch.ui.i18n.Text
import kotlinx.coroutines.launch

/** True while a VPN (Orbot in VPN mode, or any other) carries this phone's traffic. */
internal fun vpnActive(ctx: android.content.Context): Boolean = runCatching {
    val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
    val n = cm.activeNetwork ?: return false
    cm.getNetworkCapabilities(n)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
}.getOrDefault(false)

/**
 * "Your node", the first thing in settings: one field for whatever the node shows (ssl:// or
 * tcp:// for Fulcrum, http(s):// for the node's RPC, host:port, or its QR). The kind is worked
 * out from the address ([NodeAddress]); a bare host:port on an unusual port is tried as Electrum
 * first and then as RPC. Failures come back in plain words with the likely cause. The detailed
 * settings (several RPC connections, Tor for every server, the explorer) stay further down.
 */
@Composable
fun YourNodePanel(vm: WalletViewModel, accent: Color, onChanged: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var changes by remember { mutableStateOf(0) }
    val now = remember(changes) { vm.endpointFor(Chain.BLAKE2B) }
    val byRpc = remember(changes) { vm.useRpc() && vm.rpcConns().isNotEmpty() }
    var address by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    var toTrust by remember { mutableStateOf<Pair<RpcConn, String>?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { g -> if (g) scanning = true }

    val parsed = remember(address) { if (address.isBlank()) null else runCatching { NodeAddress.parse(address) } }
    val p = parsed?.getOrNull()
    // Credentials that came inside the address (user:pass@host) fill the boxes once.
    fun fill(text: String) {
        address = text.trim(); msg = null; ok = false
        runCatching { NodeAddress.parse(text) }.getOrNull()?.let { if (it.user.isNotEmpty()) user = it.user; if (it.pass.isNotEmpty()) pass = it.pass }
    }
    if (scanning) QrScannerDialog(onResult = { scanning = false; fill(it) }, onDismiss = { scanning = false })

    fun fail(kind: NodeAddress.Kind, pa: NodeAddress.Parsed, raw: String?) {
        busy = false; ok = false
        msg = NodeAddress.explain(kind, pa, raw)
    }
    fun done(text: String) { busy = false; ok = true; msg = text; address = ""; user = ""; pass = ""; changes++; onChanged() }

    suspend fun tryRpc(pa: NodeAddress.Parsed): Boolean {
        val c = runCatching { RpcConn.parse(pa.rpcUrl).copy(user = user, pass = pass) }
            .getOrElse { busy = false; ok = false; msg = it.message; return false }
        if (c.isTls) {
            // First the certificate alone, for the user to compare; the password only after.
            vm.probeRpcCertificate(c).onSuccess { busy = false; msg = null; toTrust = c to it; return true }
                .onFailure { fail(NodeAddress.Kind.RPC, pa, it.message); return false }
        }
        val (t, _) = vm.testRpc(c)
        if (t.startsWith("✗")) { fail(NodeAddress.Kind.RPC, pa, t.removePrefix("✗ ")); return false }
        if (t.contains("NOT on BLAKE2b")) { fail(NodeAddress.Kind.RPC, pa, "not on blake2b"); return false }
        vm.useRpcNode(c); done("✓ Connected to your node by RPC: $t"); return true
    }
    suspend fun tryElectrum(pa: NodeAddress.Parsed, quiet: Boolean): Boolean {
        vm.testElectrum(pa.host, pa.port).onSuccess { vm.useElectrumNode(pa.host, pa.port); done("✓ Connected to your Electrum server: $it"); return true }
            .onFailure { if (!quiet) fail(NodeAddress.Kind.ELECTRUM, pa, it.message); return false }
        return false
    }
    fun connect() {
        val pa = parsed?.getOrElse { msg = it.message; ok = false; return } ?: run { msg = "Paste or scan your node's address first."; return }
        if (pa.kind == NodeAddress.Kind.RPC && (user.isBlank() || pass.isBlank())) {
            msg = "The node's RPC needs its user and password too."; ok = false; return
        }
        busy = true; ok = false; msg = if (pa.isOnion) "connecting through the app's Tor… (a .onion can take a minute)" else "connecting…"
        scope.launch {
            when (pa.kind) {
                NodeAddress.Kind.ELECTRUM -> tryElectrum(pa, quiet = false)
                NodeAddress.Kind.RPC -> tryRpc(pa)
                // A port that says nothing: Electrum first; then RPC if there is a login to try.
                NodeAddress.Kind.UNKNOWN -> if (!tryElectrum(pa, quiet = user.isNotBlank())) {
                    if (user.isNotBlank()) tryRpc(pa.copy(kind = NodeAddress.Kind.RPC))
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Your node", style = MaterialTheme.typography.bodyMedium, color = TextMain)
        Text(when {
            byRpc -> "Now: your node by RPC (${vm.rpcConns().first().url})"
            now.isCustom -> "Now: your Electrum server ${now.host}:${now.port}"
            else -> "Now: Kilombino's server ${now.host}:${now.port}, meant for emergencies. One person, one node: put yours here."
        }, style = MaterialTheme.typography.bodySmall, color = if (byRpc || now.isCustom) Good else Warn)
        Explain("Paste or scan the address your node shows: Fulcrum's (ssl://… or tcp://…) or the node's RPC (http(s)://…, with " +
            "its user and password). The app works out which one it is. A .onion works too: Kilowallet has its own Tor.")
        OutlinedTextField(value = address, onValueChange = { address = it; msg = null; ok = false },
            label = { Text("node address (ssl://, tcp://, http(s)://, host:port)", style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodySmall, singleLine = true, modifier = Modifier.fillMaxWidth())
        when {
            parsed == null -> {}
            p == null -> Text(parsed.exceptionOrNull()?.message ?: "", style = MaterialTheme.typography.bodySmall, color = Warn)
            else -> {
                Text(when (p.kind) {
                    NodeAddress.Kind.ELECTRUM -> "Looks like: an Electrum server (Fulcrum, Electrs…)"
                    NodeAddress.Kind.RPC -> "Looks like: the node's RPC (Bitcoin Knots)"
                    NodeAddress.Kind.UNKNOWN -> "Port ${p.port} says nothing: it is tried as an Electrum server, then as RPC if you give a user."
                }, style = MaterialTheme.typography.bodySmall, color = TextSoft)
                p.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warn) }
            }
        }
        if (p != null && p.kind != NodeAddress.Kind.ELECTRUM) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = user, onValueChange = { user = it.trim() },
                label = { Text("RPC user", style = MaterialTheme.typography.bodySmall) },
                textStyle = MaterialTheme.typography.bodySmall, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = pass, onValueChange = { pass = it },
                label = { Text("password", style = MaterialTheme.typography.bodySmall) }, visualTransformation = PasswordVisualTransformation(),
                textStyle = MaterialTheme.typography.bodySmall, singleLine = true, modifier = Modifier.weight(1f))
        }
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow {
            TextButton(onClick = {
                if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) scanning = true
                else camera.launch(android.Manifest.permission.CAMERA)
            }) { Text("📷 SCAN QR", color = accent, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = {
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                cm.primaryClip?.getItemAt(0)?.text?.toString()?.let { fill(it) }
            }) { Text("PASTE", color = accent, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { connect() }, enabled = !busy && p != null) {
                Text(if (busy) "CONNECTING…" else "CONNECT", color = Good, style = MaterialTheme.typography.bodySmall)
            }
            if (byRpc || now.isCustom) TextButton(onClick = { vm.removeOwnNode(); changes++; msg = null; onChanged() }, enabled = !busy) {
                Text("REMOVE MY NODE", color = Bad, style = MaterialTheme.typography.bodySmall)
            }
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = when { ok -> Good; busy -> TextFaint; else -> Bad }) }
        // Orbot (VPN mode) or another VPN: not needed, and Tor inside Tor is what usually fails.
        if (vpnActive(ctx)) Text("A VPN is on (Orbot or another). Kilowallet doesn't need it: it has its own Tor for .onion addresses, " +
            "and Tor inside Tor (Orbot's VPN with a .onion) often fails. If the node doesn't answer, try with it off.",
            style = MaterialTheme.typography.bodySmall, color = Warn)
        Text((if (guide) "▾" else "▸") + " Where do I copy the address?", color = accent, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.clickable { guide = !guide }.padding(vertical = 4.dp))
        if (guide) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("StartOS", style = MaterialTheme.typography.bodySmall, color = TextMain)
            Explain("• Fulcrum: open it › Interfaces › Electrum. At home, the .local address with its SSL port; from anywhere, the .onion " +
                "address (port 50001). Copy it as it is, or scan its QR.")
            Explain("• Bitcoin Knots by RPC: open it › Interfaces › RPC (https://….local:8332 at home, http://….onion:8332 from anywhere). " +
                "User and password: the Actions tab › Generate RPC User Credentials. The node's wallet must be on (its Config).")
            Text("Umbrel", style = MaterialTheme.typography.bodySmall, color = TextMain)
            Explain("• Fulcrum or Electrs: open the app › Connect. Copy the address and port shown (umbrel.local:50001 at home, " +
                "the .onion with port 50001 from anywhere), or scan its QR.")
            Explain("• Bitcoin Knots by RPC: open the app › Connect › RPC: host, port 8332, user and password (also as a QR).")
            Explain("Tip: Fulcrum is simpler (no password) and quicker to start; RPC needs no extra app.")
        }
        Spacer(Modifier.height(4.dp))
    }
    toTrust?.let { (c, fp) ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { toTrust = null },
            title = { Text("Is this your node's certificate?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${c.url} shows this certificate (SHA-256):", style = MaterialTheme.typography.bodySmall)
                    Text(com.kilombino.pyblockwatch.chain.NodeRpcBackend.spaced(fp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = TextMain)
                    Text("Compare it with the one your node shows (on StartOS, the RPC interface's certificate). Only if it is the same, " +
                        "trust it: the password is then sent to this certificate only. Someone on your network could show another one.",
                        style = MaterialTheme.typography.bodySmall, color = Warn)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    toTrust = null
                    val pinned = c.copy(pin = fp)
                    busy = true; msg = "connecting…"
                    val pa = p
                    scope.launch {
                        val (t, _) = vm.testRpc(pinned)
                        when {
                            t.startsWith("✗") -> pa?.let { fail(NodeAddress.Kind.RPC, it, t.removePrefix("✗ ")) } ?: run { busy = false; msg = t }
                            t.contains("NOT on BLAKE2b") -> pa?.let { fail(NodeAddress.Kind.RPC, it, "not on blake2b") }
                            else -> { vm.useRpcNode(pinned); done("✓ Connected to your node by RPC: $t") }
                        }
                    }
                }) { Text("IT MATCHES: TRUST IT", color = Good) }
            },
            dismissButton = { TextButton(onClick = { toTrust = null; msg = "not trusted: nothing was sent" }) { Text("CANCEL") } })
    }
}
