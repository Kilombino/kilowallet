package com.kilombino.pyblockwatch.ui

import androidx.compose.foundation.clickable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.MaterialTheme
import com.kilombino.pyblockwatch.ui.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** A bordered panel, the app's one container shape. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    accent: Color = Purple,
    content: @Composable ColumnScope.() -> Unit,
) {
    // A card: rounded, a soft sheen, a thin light edge and a faint glow of the section's colour.
    Column(
        modifier
            .fillMaxWidth()
            .shadow(10.dp, RoundedCornerShape(20.dp), ambientColor = accent.copy(alpha = 0.25f), spotColor = accent.copy(alpha = 0.25f))
            .clip(RoundedCornerShape(20.dp))
            .background(CardBrush)
            .border(1.dp, accent.copy(alpha = 0.18f), RoundedCornerShape(20.dp))
            .padding(18.dp),
        content = content,
    )
}

/** A section's title: a short bar of its colour, then the title in plain case. */
@Composable
fun SectionLabel(text: String, color: Color = Purple) {
    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(Modifier.size(width = 3.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(color))
        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
        // Translated first, then capitalised: the tables hold these titles as the code writes them.
        androidx.compose.material3.Text(com.kilombino.pyblockwatch.ui.i18n.I18n.tr(text).replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.titleSmall, color = TextMain)
    }
}

/** [ItemCard]'s look on a row that already lays itself out: a small card of its own, tappable. */
fun Modifier.itemCard(onClick: (() -> Unit)? = null): Modifier = this
    .padding(vertical = 4.dp)
    .fillMaxWidth()
    .clip(RoundedCornerShape(14.dp))
    .background(PanelSoft)
    .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(14.dp))
    .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    .padding(horizontal = 12.dp, vertical = 10.dp)

/**
 * A movement's sign as a round badge: an arrow down-left in green for money in, up-right for money
 * out. 1.8.9: drawn (thick, filling most of the circle) instead of the "↙"/"↗" characters, which
 * were almost invisible at that size.
 */
@Composable
fun DirectionBadge(incoming: Boolean, accent: Color) {
    val c = if (incoming) Good else accent
    Box(Modifier.size(38.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.copy(alpha = 0.20f))
            .border(1.5.dp, c.copy(alpha = 0.55f), androidx.compose.foundation.shape.CircleShape),
        contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {
            val w = size.width; val stroke = w * 0.16f
            val (from, to) = if (incoming) Offset(w * 0.85f, w * 0.15f) to Offset(w * 0.18f, w * 0.82f)
                else Offset(w * 0.15f, w * 0.85f) to Offset(w * 0.82f, w * 0.18f)
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            drawLine(c, from, to, stroke, cap)
            // the head: two strokes along the axes from the tip
            val head = w * 0.48f
            val dx = if (incoming) head else -head
            val dy = if (incoming) -head else head
            drawLine(c, to, Offset(to.x + dx, to.y), stroke, cap)
            drawLine(c, to, Offset(to.x, to.y + dy), stroke, cap)
        }
    }
}

/**
 * 1.8.9: the tags of a movement ([MovementTags]): where it went or came from (JAM, WATCH, HOT, SELF,
 * EXTERNAL, LIGHTNING, ARK, POOL, MINING) and the way (CJ, JB), as small chips.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun MovementChips(tags: List<String>, accent: Color) {
    if (tags.isEmpty()) return
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        tags.forEach { t ->
            val c = when (t) {
                MovementTags.EXTERNAL -> TextSoft
                MovementTags.MINING -> Warn
                MovementTags.CJ, MovementTags.JB -> Good
                else -> accent
            }
            Text(MovementTags.label(t), style = MaterialTheme.typography.labelSmall, color = c,
                modifier = Modifier.clip(PillShape).background(c.copy(alpha = 0.14f))
                    .border(1.dp, c.copy(alpha = 0.40f), PillShape).padding(horizontal = 7.dp, vertical = 1.dp))
        }
    }
}

/**
 * 1.8.10: one movement as a card, as in the HOT wallet: the in/out arrow circle, the amount, the lines
 * under it, the chips ([MovementChips]) and, on the right, [trailing] (confirmations, a status). Used by
 * the wallets' movement lists and by the Lightning tab's FUND and PAY lists.
 */
@Composable
fun MovementRow(incoming: Boolean?, accent: Color, amount: String?, amountColor: Color, lines: List<Pair<String, Color>>,
                tags: List<String>, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.itemCard(onClick), verticalAlignment = Alignment.CenterVertically) {
        incoming?.let { DirectionBadge(it, accent); androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f)) {
            amount?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = amountColor) }
            lines.forEach { (l, c) -> Text(l, style = MaterialTheme.typography.bodySmall, color = c) }
            MovementChips(tags, accent)
        }
        trailing()
    }
}

/**
 * One item of a list (a movement, a coin, an address) as its own small card, so the items stand
 * apart from each other instead of running together as lines.
 */
@Composable
fun ItemCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PanelSoft)
            .border(1.dp, Color.White.copy(alpha = 0.05f), RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        content = content,
    )
}

/** A slowly breathing dot — "this is live", without a spinner's false urgency. */
@Composable
fun PulseDot(color: Color, size: Int = 8) {
    val t = rememberInfiniteTransition(label = "pulse")
    val a = t.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
        label = "alpha",
    )
    // The alpha is read while drawing, not while composing: each frame of the pulse only redraws
    // the dot, instead of composing it again (it is on screen the whole time the wallet is open).
    Box(Modifier.size(size.dp).drawBehind { drawCircle(color.copy(alpha = a.value)) })
}

/**
 * The same dot, still: "all is well" with nothing going on (a finished scan, a coin waiting for
 * its block). An idle screen must not animate: a dot breathing forever keeps the GPU drawing a
 * frame every 16 ms for as long as the wallet is open.
 */
@Composable
fun StillDot(color: Color, size: Int = 8) {
    Box(Modifier.size(size.dp).drawBehind { drawCircle(color) })
}

/**
 * Something being prepared: the breathing dot, what is being done and, under it, what it waits
 * for now ([step], when known). Shown the moment a button is pressed, so the wait happens here
 * and not on the button.
 */
@Composable
fun WorkingLine(accent: Color, title: String, step: String? = null, detail: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        PulseDot(accent); androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
        Column {
            Text(title, color = accent, style = MaterialTheme.typography.bodyMedium)
            detail?.let { Text(it, color = TextSoft, style = MaterialTheme.typography.bodySmall) }
            step?.let { Text(it, color = TextFaint, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/**
 * The gap-limit ring.
 *
 * This is the one piece of wallet machinery most people never see, so it gets to be
 * the visual centrepiece of a scan: the ring fills as consecutive empty addresses
 * accumulate, and the scan stops when it closes. Watching it fill and reset explains
 * the gap limit better than a paragraph could.
 */
@Composable
fun GapRing(used: Int, limit: Int, color: Color, modifier: Modifier = Modifier) {
    val frac = (used.toFloat() / limit.coerceAtLeast(1)).coerceIn(0f, 1f)
    Box(modifier.size(46.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(46.dp)
                .drawBehind {
                    val stroke = 3.dp.toPx()
                    val inset = stroke / 2
                    drawArc(
                        color = color.copy(alpha = 0.18f), startAngle = 0f, sweepAngle = 360f,
                        useCenter = false, topLeft = Offset(inset, inset),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(width = stroke),
                    )
                    drawArc(
                        color = color, startAngle = -90f, sweepAngle = 360f * frac,
                        useCenter = false, topLeft = Offset(inset, inset),
                        size = Size(size.width - stroke, size.height - stroke),
                        style = Stroke(width = stroke),
                    )
                },
        )
        Text("$used", style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/** A derivation path sliding in — the scan's heartbeat made visible. */
@Composable
fun DerivationTicker(path: String, color: Color) {
    AnimatedVisibility(
        visible = path.isNotEmpty(),
        enter = fadeIn(tween(150)) + slideInHorizontally(tween(150)) { it / 3 },
        exit = fadeOut(tween(100)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PulseDot(color, 6)
            Text(path, style = MaterialTheme.typography.bodyMedium, color = color)
        }
    }
}

/** An explanatory aside. The app is meant to teach, so these are first-class. */
@Composable
fun Explain(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = TextFaint,
        textAlign = TextAlign.Start,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun Reveal(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(220)) + expandVertically(tween(220)),
        exit = fadeOut(tween(120)),
    ) { content() }
}

/** Format satoshis the way a person reads them, with the whole-coin part emphasised. */
fun formatSats(sats: Long): Pair<String, String> {
    val coins = sats / 100_000_000L
    val rest = (sats % 100_000_000L).toString().padStart(8, '0')
    return "$coins" to rest
}

/**
 * Group a sats amount with thin spaces (12 345 678) so the primary figure reads as an
 * exact integer count of sats, never rounded to whole bitcoin. A narrow no-break space
 * keeps the digits from wrapping mid-number.
 */
fun groupSats(sats: Long): String {
    val digits = kotlin.math.abs(sats).toString()
    val sb = StringBuilder()
    for ((i, c) in digits.withIndex()) {
        if (i > 0 && (digits.length - i) % 3 == 0) sb.append('\u202F')
        sb.append(c)
    }
    return (if (sats < 0) "-" else "") + sb
}

fun shortAddress(a: String): String =
    if (a.length <= 20) a else "${a.take(10)}…${a.takeLast(8)}"

/** The app's own icon, round, for the top of the screen. */
@Composable
fun AppLogo(size: Int = 40) {
    // Tapping the logo shows who makes the wallet.
    var about by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.foundation.Image(
        painter = androidx.compose.ui.res.painterResource(com.kilombino.pyblockwatch.R.mipmap.ic_launcher_full),
        contentDescription = "Kilowallet",
        modifier = Modifier.size(size.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .clickable { about = true },
    )
    if (about) AboutDialog { about = false }
}

const val KILOMBINO_WEB = "https://kilombino.com"

@Composable
fun AboutDialog(onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    KwAlertDialog(
        onDismissRequest = onClose,
        title = { Text("Kilowallet $version") },
        text = {
            Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                Text("A wallet for Bitcoin BLAKE2b, made by Kilombino.", style = MaterialTheme.typography.bodySmall)
                Text("Open source and reproducible: anyone can rebuild this app from its code and check it " +
                    "is byte for byte the one published. No account, no tracking.", style = MaterialTheme.typography.bodySmall)
                Text("kilombino.com", style = MaterialTheme.typography.bodyMedium, color = Purple,
                    modifier = Modifier.clickable { runCatching { uri.openUri(KILOMBINO_WEB) } })
                Text("github.com/Kilombino/kilowallet", style = MaterialTheme.typography.bodySmall, color = TextSoft,
                    modifier = Modifier.clickable { runCatching { uri.openUri("https://github.com/Kilombino/kilowallet") } })
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("CLOSE", color = TextSoft) } },
        containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
    )
}

/** The power symbol, drawn: the fonts on many phones have no ⏻. */
@Composable
private fun PowerGlyph(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
        val w = size.width; val stroke = w * 0.13f
        drawArc(color, startAngle = -60f, sweepAngle = 300f, useCenter = false,
            topLeft = Offset(stroke / 2, stroke / 2 + w * 0.06f), size = Size(w - stroke, w - stroke),
            style = Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        drawLine(color, Offset(w / 2, 0f), Offset(w / 2, w * 0.45f), stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** The balance card's countdown: "↻ 4:59", or a hint to pull down when automatic refresh is off. */
fun refreshCountdown(nextRefreshAt: Long, seconds: Int): String =
    if (nextRefreshAt <= 0L) "↓ pull to refresh"
    else if (seconds >= 60) "↻ %d:%02d".format(seconds / 60, seconds % 60) else "↻ ${seconds}s"

/**
 * Next to the logo: the power button quits the app for real. The balance watcher and any
 * coinjoin round stop, the Ark engine goes with the process, and nothing runs until the app
 * is opened again (then the background checks come back as set in settings).
 */
@Composable
fun QuitButton(accent: Color) {
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity ?: return
    var ask by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(Modifier.size(30.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable { ask = true },
        contentAlignment = Alignment.Center) { PowerGlyph(TextSoft) }
    if (ask) {
        val rounds = com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.hasActive(activity)
        KwAlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("Close Kilowallet?") },
            text = {
                Text((if (rounds) "A coinjoin round is still running: it waits on this phone until you open the app " +
                    "again, and if it ends without you your coins stay where they are. " else "") +
                    "Everything stops until you open the app again: no balance checks, no alerts for incoming " +
                    "payments, no persistent notification and no battery used. If you use Ark, open the app at " +
                    "least once a month so your Ark coins are renewed.", style = MaterialTheme.typography.bodySmall)
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { ask = false; quitApp(activity) }) { Text("CLOSE", color = accent) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { ask = false }) { Text("CANCEL", color = TextSoft) } },
            containerColor = PanelBg, titleContentColor = TextMain, textContentColor = TextSoft,
        )
    }
}

/** Stop every service, leave the task list, and end the process. */
fun quitApp(activity: android.app.Activity) {
    runCatching { com.kilombino.pyblockwatch.coinjoin.CoinjoinHub.stopAll() }
    activity.stopService(android.content.Intent(activity, com.kilombino.pyblockwatch.coinjoin.CoinjoinService::class.java))
    activity.stopService(android.content.Intent(activity, com.kilombino.pyblockwatch.data.WatchService::class.java))
    activity.finishAndRemoveTask()
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 400)
}

/** Fiat per whole coin: BTC from the market feed, Spamcoin through its XBT/Poolsats rate. */
fun fiatPerCoin(chain: com.kilombino.pyblockwatch.chain.Chain, market: com.kilombino.pyblockwatch.data.MarketData?, fiat: String): Double? {
    val xbtPx = market?.xbtIn(fiat)
    return if (chain == com.kilombino.pyblockwatch.chain.Chain.BLAKE2B) xbtPx
    else market?.xbtPoolsats?.takeIf { it > 0 }?.let { ps -> xbtPx?.let { it * 1e8 / ps } }
}


private var secureHolders = 0

/**
 * While on screen, the window is FLAG_SECURE: no screenshots, no screen recording, and a blank
 * thumbnail in recent apps. Used wherever recovery words are shown or typed; the rest of the app
 * stays recordable.
 */
@Composable
fun SecureWhileShown() {
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity ?: return
    androidx.compose.runtime.DisposableEffect(Unit) {
        if (secureHolders++ == 0) activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (--secureHolders == 0) activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** How many money flows (send, speed-up, Ark send…) are on screen; prompts wait while any is. */
val openFlows = androidx.compose.runtime.mutableIntStateOf(0)

/** Marks a send-like flow as open while it is on screen, so the update prompt does not cover it. */
@Composable
fun FlowOpenWhileShown() {
    androidx.compose.runtime.DisposableEffect(Unit) {
        openFlows.intValue++
        onDispose { openFlows.intValue-- }
    }
}

/**
 * Switch colours that tell on from off at a glance: on, a white knob on the accent; off, a
 * grey knob on a dark track with a grey edge. (A knob in the accent on an accent track, as
 * before, hid whether it was on.)
 */
@Composable
fun switchColors(accent: Color) = androidx.compose.material3.SwitchDefaults.colors(
    checkedThumbColor = Color.White, checkedTrackColor = accent, checkedBorderColor = accent,
    uncheckedThumbColor = TextFaint, uncheckedTrackColor = PanelSoft, uncheckedBorderColor = TextFaint,
)

/**
 * Copying with a word back: [copy] puts the text on the clipboard and [copied] stays true for
 * two seconds, so a COPY button (or a tapped address) can say "COPIED ✓". A Lightning invoice or
 * offer that doesn't hold together ([com.kilombino.pyblockwatch.ln.PayCode]) is not copied:
 * [refused] says why instead.
 */
class Copier(val copied: Boolean, val refused: String? = null, val copy: (String) -> Unit)

@Composable
fun rememberCopier(): Copier {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0L) }
    var refused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(copied) { if (copied > 0) { kotlinx.coroutines.delay(2_000); copied = 0 } }
    return Copier(copied > 0, refused) { t ->
        val exact = com.kilombino.pyblockwatch.ln.PayCode.forClipboard(t)
        if (exact == null) {
            val code = com.kilombino.pyblockwatch.ln.PayCode
            refused = code.problem(t)?.let { code.copyMessage(it, code.kind(t)) }
        } else {
            // The string itself, as plain text: no spans, nothing added or taken away.
            clip.setText(androidx.compose.ui.text.AnnotatedString(exact)); copied = System.currentTimeMillis(); refused = null
        }
    }
}

/**
 * A Lightning invoice or offer of this wallet's to hand over: its QR (upper case: a denser code;
 * scanners read it back in lower case), its start, and COPY. A tap on any of them copies [code]
 * exactly. A damaged one is shown as such, without its QR, and never copied.
 */
@Composable
fun PayCodeBlock(code: String, accent: Color, qrSize: Int = 240) {
    val problem = androidx.compose.runtime.remember(code) { com.kilombino.pyblockwatch.ln.PayCode.problem(code) }
    if (problem != null) {
        Text(com.kilombino.pyblockwatch.ln.PayCode.copyMessage(problem, com.kilombino.pyblockwatch.ln.PayCode.kind(code)),
            style = MaterialTheme.typography.bodySmall, color = Bad)
        return
    }
    val copier = rememberCopier()
    Column(Modifier.fillMaxWidth().clickable { copier.copy(code) }, horizontalAlignment = Alignment.CenterHorizontally) { QrImage(code.uppercase(), qrSize) }
    Text(code.take(40) + "…", style = MaterialTheme.typography.bodySmall, color = TextSoft, modifier = Modifier.clickable { copier.copy(code) })
    androidx.compose.material3.TextButton(onClick = { copier.copy(code) }) { Text(if (copier.copied) "COPIED ✓" else "COPY", color = if (copier.copied) Good else accent) }
    copier.refused?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Bad) }
}

/**
 * The moment a payment is done: a big round check in [accent] with a soft halo that grows in,
 * the [title] and a line under it.
 */
@Composable
fun PaymentDone(title: String, line: String, accent: Color) {
    val grow = remember { androidx.compose.animation.core.Animatable(0.6f) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        grow.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.45f, stiffness = 300f))
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).graphicsLayer { scaleX = grow.value; scaleY = grow.value }
                .clip(androidx.compose.foundation.shape.CircleShape).background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(62.dp).clip(androidx.compose.foundation.shape.CircleShape).background(accent),
                contentAlignment = Alignment.Center) {
                androidx.compose.material3.Text("✓", color = Color.White, style = MaterialTheme.typography.displayLarge.copy(fontSize = androidx.compose.ui.unit.TextUnit(34f, androidx.compose.ui.unit.TextUnitType.Sp)))
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = TextMain)
        androidx.compose.foundation.layout.Spacer(Modifier.size(4.dp))
        Text(line, style = MaterialTheme.typography.bodySmall, color = TextSoft, textAlign = TextAlign.Center)
    }
}

/**
 * Every dialog of the app in the cards' style (1.7.7): a rounded navy card with the soft sheen,
 * the title after a short orange bar, the details, and the buttons at the bottom, the one that
 * goes ahead in an orange pill. Takes [androidx.compose.material3.AlertDialog]'s parameters, so
 * a call only changes its name; the colours passed in are left for the card's own.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun KwAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") containerColor: Color = PanelBg,
    @Suppress("UNUSED_PARAMETER") titleContentColor: Color = TextMain,
    textContentColor: Color = TextSoft,
    accent: Color = Purple,
    /**
     * 1.8.10: the buttons one under another, full width ([confirmButton] first, in the accent; then
     * [dismissButton], which lays out its own column): for dialogs with more actions than fit in a row.
     */
    stackedButtons: Boolean = false,
) {
    androidx.compose.material3.BasicAlertDialog(onDismissRequest = onDismissRequest, modifier = modifier) {
        Column(
            Modifier.fillMaxWidth()
                .shadow(18.dp, RoundedCornerShape(26.dp), ambientColor = accent.copy(alpha = 0.3f), spotColor = accent.copy(alpha = 0.3f))
                .clip(RoundedCornerShape(26.dp))
                .background(CardBrush)
                .border(1.dp, accent.copy(alpha = 0.22f), RoundedCornerShape(26.dp))
                .padding(horizontal = 22.dp, vertical = 20.dp),
        ) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 4.dp, height = 20.dp).clip(RoundedCornerShape(2.dp)).background(accent))
                    androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.material3.LocalContentColor provides TextMain,
                        androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.titleLarge,
                    ) { Box(Modifier.weight(1f)) { title() } }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.size(14.dp))
            }
            if (text != null) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides textContentColor,
                    androidx.compose.material3.LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                ) {
                    // As Material's AlertDialog: the details take the room left, the buttons stay in sight
                    // (a dialog with long details scrolls them itself).
                    Box(Modifier.weight(1f, fill = false)) { text() }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.size(18.dp))
            }
            if (stackedButtons) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().clip(PillShape).background(accent.copy(alpha = 0.16f)).border(1.dp, accent.copy(alpha = 0.55f), PillShape),
                    contentAlignment = Alignment.Center) { confirmButton() }
                dismissButton?.invoke()
            } else
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (dismissButton != null) {
                    Box(Modifier.clip(PillShape)) { dismissButton() }
                    androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                }
                // The button that goes ahead, in a pill of the accent.
                Box(Modifier.clip(PillShape).background(accent.copy(alpha = 0.16f)).border(1.dp, accent.copy(alpha = 0.55f), PillShape)) {
                    confirmButton()
                }
            }
        }
    }
}

/** A small action in a dialog or card: an outlined pill of [color]. */
@Composable
fun PillAction(text: String, color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = if (enabled) color else TextFaint,
        modifier = Modifier.clip(PillShape).border(1.dp, (if (enabled) color else TextFaint).copy(alpha = 0.5f), PillShape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
}
