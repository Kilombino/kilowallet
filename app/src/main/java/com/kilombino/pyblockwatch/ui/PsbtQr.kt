package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kilombino.pyblockwatch.crypto.Ur

/**
 * A PSBT as SeedSigner reads it: an animated QR of `ur:crypto-psbt` fountain parts (one about every
 * quarter second, 100-byte fragments), as the bond spend shows it; a PSBT small enough is one still
 * frame. [paused] stops the animation (while the camera is open). FULL SCREEN shows it over the whole
 * screen at full brightness.
 */
@Composable
fun AnimatedPsbtQr(psbt: ByteArray, sizeDp: Int = 300, paused: Boolean = false, accent: Color = Color.Unspecified,
                   /** The PSBT a COLDCARD signs (plain SIGHASH_ALL), once made; null until then. */
                   coldcard: ByteArray? = null,
                   /** Asked for when the COLDCARD QR is picked and [coldcard] is not there yet. */
                   onColdcard: (() -> Unit)? = null,
                   /** Told which QR is picked (true: COLDCARD's BBQr), so the steps around it can say what that signer does. */
                   onFormat: ((Boolean) -> Unit)? = null) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // UR for SeedSigner, Keystone, Passport…; BBQr for COLDCARD Q. Remembered for next time.
    var bbqr by remember { mutableStateOf(PsbtQrFormat.bbqr(ctx) && onColdcard != null) }
    LaunchedEffect(bbqr, coldcard == null) { if (bbqr && coldcard == null) onColdcard?.invoke() }
    LaunchedEffect(bbqr) { onFormat?.invoke(bbqr) }
    val bbSource = coldcard ?: psbt
    val encoder = remember(psbt.contentHashCode()) { Ur.psbtEncoder(psbt, 100) }
    val bbFrames = remember(bbSource.contentHashCode()) { com.kilombino.pyblockwatch.crypto.Bbqr.encode(bbSource) }
    var part by remember(psbt.contentHashCode(), bbSource.contentHashCode(), bbqr) { mutableStateOf(if (bbqr) bbFrames[0] else encoder.nextPart()) }
    LaunchedEffect(encoder, bbFrames, paused, bbqr) {
        if (paused) return@LaunchedEffect
        if (bbqr) {
            if (bbFrames.size == 1) return@LaunchedEffect
            var i = 0
            while (true) { kotlinx.coroutines.delay(300); i = (i + 1) % bbFrames.size; part = bbFrames[i] }
        }
        if (encoder.isSinglePart) return@LaunchedEffect
        while (true) { kotlinx.coroutines.delay(250); part = encoder.nextPart() }
    }
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        com.kilombino.pyblockwatch.ui.i18n.Text("QR for:", color = TextFaint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        androidx.compose.material3.TextButton(onClick = { bbqr = false; PsbtQrFormat.set(ctx, false) }) {
            com.kilombino.pyblockwatch.ui.i18n.Text("SEEDSIGNER & OTHERS (UR)", color = if (!bbqr) accent else TextFaint,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
        if (onColdcard != null) androidx.compose.material3.TextButton(onClick = { bbqr = true; PsbtQrFormat.set(ctx, true) }) {
            com.kilombino.pyblockwatch.ui.i18n.Text("COLDCARD (BBQR)", color = if (bbqr) accent else TextFaint,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
    }
    var full by remember { mutableStateOf(false) }
    if (bbqr && coldcard == null) {
        // The coins are being checked on the spamchain first (see WalletViewModel.prepareLegacyPsbt).
        com.kilombino.pyblockwatch.ui.i18n.Text("Checking that these coins are not on the spamchain…", color = TextFaint,
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        return
    }
    Box(Modifier.fillMaxWidth().background(Color.White).padding(10.dp), contentAlignment = Alignment.Center) {
        QrImage(part, sizeDp)
    }
    if (bbqr) com.kilombino.pyblockwatch.ui.i18n.Text("For a stock COLDCARD: none of these coins exists on the spamchain, so its ordinary signature can't be replayed there.",
        color = TextFaint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    androidx.compose.material3.TextButton(onClick = { full = true }) {
        com.kilombino.pyblockwatch.ui.i18n.Text("⛶ FULL SCREEN", color = accent)
    }
    // The whole screen, white, at full brightness: a signer's camera reads it far better than a small QR on a dim phone.
    if (full) androidx.compose.ui.window.Dialog(onDismissRequest = { full = false },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        androidx.compose.runtime.DisposableEffect(window) {
            window?.let { w ->
                w.attributes = w.attributes.apply { screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onDispose {}
        }
        val side = androidx.compose.ui.platform.LocalConfiguration.current.let { minOf(it.screenWidthDp, it.screenHeightDp) } - 16
        Box(Modifier.fillMaxSize().background(Color.White).clickable { full = false }.windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
            QrImage(part, side)
            com.kilombino.pyblockwatch.ui.i18n.Text("tap to close", color = Color.Gray, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp))
        }
    }
}

/**
 * Scans a signed PSBT back: an animated UR (SeedSigner and other UR signers), put together frame by
 * frame, or a single plain QR of base64 or hex. [onPsbt] gets the bytes of a UR; [onText] the text of
 * a plain QR.
 */
@Composable
fun SignedPsbtScanner(onPsbt: (ByteArray) -> Unit, onText: (String) -> Unit, onError: (String) -> Unit, onDismiss: () -> Unit) {
    val decoder = remember { Ur.Decoder() }
    val bb = remember { com.kilombino.pyblockwatch.crypto.Bbqr.Decoder() }
    var frames by remember { mutableStateOf(0) }
    var plain by remember { mutableStateOf<String?>(null) }
    var isBbqr by remember { mutableStateOf(false) }
    QrScannerDialog(
        onResult = {
            val p = plain
            if (p != null) onText(p)
            else if (isBbqr) runCatching {
                val data = bb.data()
                // A COLDCARD can hand back the PSBT, or the finished transaction: only a PSBT is checked here.
                require(bb.type == com.kilombino.pyblockwatch.crypto.Bbqr.PSBT) { "That QR is a finished transaction, not a PSBT: on the COLDCARD export the signed PSBT." }
                data
            }.onSuccess(onPsbt).onFailure { onError(it.message ?: "could not read the PSBT") }
            else runCatching { decoder.psbt() }.onSuccess(onPsbt).onFailure { onError(it.message ?: "could not read the PSBT") }
        },
        onDismiss = onDismiss,
        onFrame = { text ->
            frames++
            val t = text.trim()
            when {
                t.startsWith("ur:", ignoreCase = true) -> runCatching { decoder.receive(t) }.getOrDefault(false)
                com.kilombino.pyblockwatch.crypto.Bbqr.isFrame(t) -> { isBbqr = true; runCatching { bb.receive(t) }.getOrDefault(false) }
                else -> { plain = text; true }
            }
        },
        progress = if (frames == 0) "Point the camera at the signed PSBT's QR" else
            "Reading the signed PSBT: ${((if (isBbqr) bb.progress else decoder.progress.toDouble()) * 100).toInt()}%",
    )
}

/** Which animated QR the PSBT is shown as: UR (default) or BBQr (COLDCARD Q). */
object PsbtQrFormat {
    private fun prefs(ctx: android.content.Context) = ctx.getSharedPreferences("pyblockwatch", android.content.Context.MODE_PRIVATE)
    fun bbqr(ctx: android.content.Context): Boolean = prefs(ctx).getBoolean("psbt_qr_bbqr", false)
    fun set(ctx: android.content.Context, on: Boolean) { prefs(ctx).edit().putBoolean("psbt_qr_bbqr", on).apply() }
}
