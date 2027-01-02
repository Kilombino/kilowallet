package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.ln.Lnd
import com.kilombino.pyblockwatch.ui.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1.8.13 (Kilombino TG 20427): sign a message with the Lightning node's key, as `lncli signmessage`
 * does (the zbase32 signature that logs into Blakfire, L2L and the node directory), and check a
 * signature someone else gave (valid or not, and which node signed it).
 */
@Composable
internal fun SignMessagePanel(accent: Color, myPubkey: String) {
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    var verify by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var signature by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    Panel(accent = accent) {
        SectionLabel("Sign or verify a message", accent)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, v) in listOf("SIGN" to false, "VERIFY" to true)) {
                val on = verify == v
                Button(onClick = { verify = v; result = null; if (!v) signature = "" },
                    colors = ButtonDefaults.buttonColors(containerColor = if (on) accent else PanelSoft, contentColor = if (on) Ink else accent),
                    shape = PillShape, modifier = Modifier.weight(1f)) { Text(label) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Explain(if (!verify) "Signs with this node's key, as lncli signmessage: paste the text a site asks you to sign " +
            "(a login challenge on Blakfire, L2L or the node directory) and give it the signature."
            else "Paste the message and the signature someone gave you: it says whether it is valid and which node signed it.")
        OutlinedTextField(message, { message = it; result = null }, label = { Text("Message") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        if (verify) OutlinedTextField(signature, { signature = it.trim(); result = null }, label = { Text("Signature") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(6.dp))
        Button(enabled = !busy && message.isNotEmpty() && (!verify || signature.isNotEmpty()), modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Ink), shape = PillShape, onClick = {
                busy = true; result = null
                scope.launch {
                    result = if (!verify) {
                        val r = runCatching { withContext(Dispatchers.IO) { Lnd.signMessage(message) } }
                        r.getOrNull()?.let { sig -> signature = sig; sig to true }
                            ?: ((r.exceptionOrNull()?.message ?: "The node did not sign it.") to false)
                    } else {
                        val r = runCatching { withContext(Dispatchers.IO) { Lnd.verifyMessage(message, signature) } }
                        val v = r.getOrNull()
                        if (v == null) (r.exceptionOrNull()?.message ?: "Could not check it.") to false
                        else {
                            val alias = if (v.valid) withContext(Dispatchers.IO) { Lnd.aliasOf(v.pubkey) } else null
                            LnSign.verdict(v.valid, v.pubkey, alias, myPubkey) to v.valid
                        }
                    }
                    busy = false
                }
            }) { Text(if (busy) "…" else if (verify) "VERIFY" else "SIGN") }
        result?.let { (text, ok) ->
            Spacer(Modifier.height(6.dp))
            if (!verify && ok) {
                Text("Signature", style = MaterialTheme.typography.bodySmall, color = TextFaint)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    androidx.compose.material3.Text(text, style = MaterialTheme.typography.bodyMedium, color = TextMain)
                }
                OutlinedButton(onClick = { clip.setText(AnnotatedString(text)) }, shape = PillShape, modifier = Modifier.fillMaxWidth()) {
                    Text("COPY SIGNATURE", color = accent)
                }
            } else Text(text, style = MaterialTheme.typography.bodyMedium, color = if (ok) Good else Bad)
        }
    }
}

/** 1.8.13: keysend, paid to the node's key with no invoice; only while the node is running. */
@Composable
internal fun KeysendPanel(accent: Color, pubkey: String) {
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    Panel(accent = accent) {
        SectionLabel("Keysend (no invoice)", accent)
        Spacer(Modifier.height(6.dp))
        Explain("Anyone can pay this node straight to its key, with no invoice, and add a message. " +
            "It arrives only while this app has Lightning running, and only up to what your channels can receive.")
        androidx.compose.foundation.text.selection.SelectionContainer {
            androidx.compose.material3.Text(pubkey, style = MaterialTheme.typography.bodySmall, color = TextSoft)
        }
        OutlinedButton(onClick = { clip.setText(AnnotatedString(pubkey)); copied = true }, shape = PillShape, modifier = Modifier.fillMaxWidth()) {
            Text(if (copied) "COPIED" else "COPY NODE KEY", color = accent)
        }
    }
}

/** The texts of [SignMessagePanel], apart so tests can read them. */
internal object LnSign {
    fun verdict(valid: Boolean, pubkey: String, alias: String?, mine: String): String = when {
        !valid -> "Not valid: this signature does not sign this message."
        pubkey.equals(mine, ignoreCase = true) -> "Valid: signed by this node ($pubkey)."
        alias != null -> "Valid: signed by $alias ($pubkey)."
        else -> "Valid: signed by the node $pubkey."
    }
}
