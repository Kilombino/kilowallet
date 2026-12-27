package com.kilombino.kilowallet.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.data.DiagLog
import java.util.concurrent.TimeUnit

/**
 * How the app opens a web page on the desktop (every "open its page" link: READ, GITHUB, OPEN in
 * the update dialog, the password screen's release page). Compose's own handler asks Java's
 * Desktop.browse, which on many Linux systems is not supported or does nothing, and the shared
 * screens call it inside runCatching: the button then did nothing at all. Here xdg-open is tried
 * first (Desktop.browse after it), and when neither opens the page, a dialog shows the link with
 * COPY ([LinkFallbackDialog]), so a link button never fails in silence.
 */
object LinkOpener : UriHandler {
    /** The link that could not be opened, shown with COPY until closed. */
    val failed = mutableStateOf<String?>(null)

    /** For tests: what opens a link (true when it was handed to a browser). */
    internal var launcher: (String) -> Boolean = { launch(it) }

    override fun openUri(uri: String) {
        // Only web pages are opened (D7); anything else is just shown to copy.
        val scheme = runCatching { java.net.URI(uri).scheme?.lowercase() }.getOrNull()
        if (scheme != "https" && scheme != "http") { failed.value = uri; return }
        Thread({
            val ok = runCatching { launcher(uri) }.getOrDefault(false)
            if (!ok) {
                DiagLog.w("link", "could not open a browser for a link")
                failed.value = uri
            }
        }, "open-link").apply { isDaemon = true }.start()
    }

    private fun launch(uri: String): Boolean {
        if (Platform.os == Platform.Os.LINUX && command(listOf("xdg-open", uri))) return true
        if (browse(uri)) return true
        return when (Platform.os) {
            Platform.Os.MAC -> command(listOf("open", uri))
            Platform.Os.WINDOWS -> command(listOf("rundll32", "url.dll,FileProtocolHandler", uri))
            Platform.Os.LINUX -> false
        }
    }

    /**
     * Runs an opener: false when it can't start or ends with an error (xdg-open with no browser
     * set ends with 3 or 4); still running after a few seconds means a browser was started.
     */
    internal fun command(cmd: List<String>, waitSeconds: Long = 8): Boolean = runCatching {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        if (!p.waitFor(waitSeconds, TimeUnit.SECONDS)) true else p.exitValue() == 0
    }.getOrDefault(false)

    private fun browse(uri: String): Boolean = runCatching {
        if (!java.awt.Desktop.isDesktopSupported()) return false
        val d = java.awt.Desktop.getDesktop()
        if (!d.isSupported(java.awt.Desktop.Action.BROWSE)) return false
        d.browse(java.net.URI(uri)); true
    }.getOrDefault(false)
}

/** The link [LinkOpener] could not open, to copy into a browser. */
@Composable
fun LinkFallbackDialog() {
    val url = LinkOpener.failed.value ?: return
    val clip = LocalClipboardManager.current
    var copied by remember(url) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { LinkOpener.failed.value = null },
        title = { Text(Tr.t("Could not open the browser", "No se pudo abrir el navegador")) },
        text = {
            Column {
                Text(Tr.t("Copy this link and open it in your browser:", "Copia este enlace y ábrelo en tu navegador:"))
                Spacer(Modifier.height(8.dp))
                SelectionContainer { Text(url, fontFamily = FontFamily.Monospace) }
            }
        },
        confirmButton = {
            TextButton(onClick = { clip.setText(AnnotatedString(url)); copied = true }) {
                Text(if (copied) Tr.t("COPIED", "COPIADO") else Tr.t("COPY", "COPIAR"))
            }
        },
        dismissButton = { TextButton(onClick = { LinkOpener.failed.value = null }) { Text(Tr.t("CLOSE", "CERRAR")) } },
    )
}
