package com.kilombino.kilowallet.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kilombino.pyblockwatch.data.UpdateCheck

/**
 * "Check for updates" on the password screen: works while the wallet is locked (nothing of the wallet is read),
 * and on Linux shows the commands that download the new version, check it against the signed SHA256SUMS and
 * install it, each with COPY. The release's signature was already checked by [UpdateCheck] before the
 * commands are offered; without a valid one only the release page is offered.
 */
@Composable
fun LockUpdateCheck() {
    var state by remember { mutableStateOf<UpdateCheck.Outcome?>(null) }
    var busy by remember { mutableStateOf(false) }
    var go by remember { mutableStateOf(0) }
    LaunchedEffect(go) {
        if (go == 0) return@LaunchedEffect
        busy = true
        state = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            UpdateCheck.outcome(BuildInfo.VERSION, fresh = true)
        }
        busy = false
    }
    TextButton(enabled = !busy, onClick = { go++ }) {
        Text(if (busy) Tr.t("Checking for updates…", "Buscando actualizaciones…") else Tr.t("Check for updates", "Buscar actualizaciones"),
            color = Color(0xFF8AB4F8))
    }
    when (val s = state) {
        null -> {}
        UpdateCheck.Outcome.UpToDate -> Text(Tr.t("You have the latest version:", "Tienes la última versión:") + " ${BuildInfo.VERSION}",
            color = Color(0xFFAAAAAA), fontSize = 12.sp)
        UpdateCheck.Outcome.Unreachable -> Text(Tr.t("Could not reach GitHub to check. Try again later.", "No se pudo consultar GitHub. Prueba más tarde."),
            color = Color(0xFFE0A100), fontSize = 12.sp)
        is UpdateCheck.Outcome.Newer -> NewerRelease(s.release)
    }
}

@Composable
private fun NewerRelease(r: UpdateCheck.Release) {
    val uri = LocalUriHandler.current
    Text(Tr.t("A new version is out:", "Ha salido una versión nueva:") + " ${r.version} (" + Tr.t("this one:", "esta:") + " ${BuildInfo.VERSION})",
        color = Color.White, fontSize = 13.sp)
    val file = r.apkUrl?.substringAfterLast('/')
    val cmds = remember(r) { if (r.apkUrl != null && file != null && r.sha256 != null) commands(r.apkUrl, file, Downloads.dir().path) else null }
    if (cmds == null) {
        TextButton(onClick = { runCatching { uri.openUri(r.url) } }) { Text(Tr.t("OPEN THE RELEASE PAGE", "ABRIR LA PÁGINA DE LA VERSIÓN"), color = Color(0xFF8AB4F8)) }
        return
    }
    Text(Tr.t("Its signature was checked with the release key. In a terminal:", "Su firma se comprobó con la clave de las versiones. En un terminal:"),
        color = Color(0xFFAAAAAA), fontSize = 12.sp)
    cmds.forEach { (what, cmd) -> CommandBox(what, cmd) }
    Text(Tr.t("SHA-256 of the file (signed):", "SHA-256 del archivo (firmado):") + " $file ${r.sha256}",
        color = Color(0xFF888888), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
}

/**
 * The steps for this copy's kind of install, (what it does, the command), downloading into [dir]
 * (the system's downloads folder: ~/Descargas on a Spanish system, where `cd ~/Downloads` failed).
 * Null where a terminal does not apply.
 */
internal fun commands(fileUrl: String, file: String, dir: String): List<Pair<String, String>>? {
    val base = fileUrl.substringBeforeLast('/')
    val d = Downloads.shellQuote(dir)
    val download = Tr.t("Download it and the signed sums", "Descarga el archivo y las sumas firmadas") to
        "mkdir -p $d && cd $d && wget -N $fileUrl $base/SHA256SUMS"
    val check = Tr.t("Check it (must say OK)", "Compruébalo (debe decir OK)") to "sha256sum -c --ignore-missing SHA256SUMS"
    return when {
        file.endsWith("_amd64.deb") -> listOf(download, check,
            Tr.t("Install it (close Kilowallet first)", "Instálalo (cierra Kilowallet antes)") to "sudo apt install ./$file")
        file.endsWith(".AppImage") -> listOf(download, check,
            Tr.t("Make it runnable and start it (close this one first)", "Hazlo ejecutable y ábrelo (cierra este antes)") to
                "chmod +x $file && ./$file")
        else -> null
    }
}

@Composable
private fun CommandBox(what: String, cmd: String) {
    val clip = LocalClipboardManager.current
    var copied by remember(cmd) { mutableStateOf(false) }
    Spacer(Modifier.height(6.dp))
    Text(what, color = Color(0xFFCCCCCC), fontSize = 12.sp, modifier = Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth().background(Color(0xFF1A1A24), RoundedCornerShape(6.dp)).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(cmd, color = Color(0xFFE6E6E6), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        TextButton(onClick = { clip.setText(AnnotatedString(cmd)); copied = true }) {
            Text(if (copied) Tr.t("COPIED", "COPIADO") else Tr.t("COPY", "COPIAR"), color = Color(0xFF8AB4F8), fontSize = 12.sp)
        }
    }
}
