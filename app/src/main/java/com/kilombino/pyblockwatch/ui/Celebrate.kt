package com.kilombino.pyblockwatch.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kilombino.pyblockwatch.ui.i18n.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * The moment a payment of ours goes out, wherever it went (on-chain from the spending or the
 * watch-only wallet, Lightning, JoinBlaket, Ark): a short celebration over the whole screen in
 * that part's colour, with the send chime ([PaymentSound]). [fire] from anywhere; the root of the
 * app shows it ([CelebrationOverlay]) and it goes by itself after a couple of seconds, or on a tap.
 */
object Celebrate {
    enum class Kind(val symbol: String, val color: Long, val title: String) {
        ONCHAIN("✓", 0xFFF7931A, "Payment sent"),
        LIGHTNING("⚡", 0xFFF5B83D, "Lightning payment sent"),
        JOINBLAKET("🔀", 0xFF34D399, "CoinJoin sent"),
        ARK("⛵", 0xFFE5484D, "Ark payment sent"),
    }
    data class Event(val kind: Kind, val line: String, val at: Long = System.nanoTime())

    private val _event = MutableStateFlow<Event?>(null)
    val event: StateFlow<Event?> = _event

    /** Celebrate a payment of [kind]; [line] is the amount or a short detail ("5 147 385 sats"). */
    fun fire(ctx: Context, kind: Kind, line: String) {
        _event.value = Event(kind, line)
        PaymentSound.play(ctx, PaymentSound.Kind.SENT, PaymentSound.Stream.APP)
    }

    fun dismiss() { _event.value = null }
}

/** Shown at the root of the app, over everything, while a [Celebrate.Event] is on. */
@Composable
fun CelebrationOverlay() {
    val ev by Celebrate.event.collectAsState()
    val e = ev ?: return
    val color = Color(e.kind.color)
    val pop = remember(e.at) { Animatable(0.3f) }
    val ring = remember(e.at) { Animatable(0f) }
    val sparks = remember(e.at) { Animatable(0f) }
    val fade = remember(e.at) { Animatable(0f) }
    LaunchedEffect(e.at) {
        launch { fade.animateTo(1f, tween(180)) }
        launch { pop.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 260f)) }
        launch { ring.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
        launch { sparks.animateTo(1f, tween(1300, easing = LinearEasing)) }
        delay(2600)
        fade.animateTo(0f, tween(300))
        Celebrate.dismiss()
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }
            .background(Color(0xE6080D17))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { Celebrate.dismiss() },
        contentAlignment = Alignment.Center,
    ) {
        // Expanding rings and a burst of sparks in the payment's colour.
        Canvas(Modifier.size(320.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            val r0 = size.minDimension * 0.2f
            for (k in 0..2) {
                val t = (ring.value - k * 0.18f).coerceIn(0f, 1f)
                if (t > 0f) drawCircle(color.copy(alpha = (1f - t) * 0.6f), radius = r0 + t * size.minDimension * 0.32f, center = c,
                    style = Stroke(width = (6f - k * 1.5f) * density))
            }
            val n = 18
            for (i in 0 until n) {
                val a = (i * 2 * Math.PI / n + (i % 3) * 0.2).toFloat()
                val dist = r0 + sparks.value * size.minDimension * (0.34f + (i % 4) * 0.04f)
                val alpha = (1f - sparks.value).coerceIn(0f, 1f)
                val p = Offset(c.x + cos(a) * dist, c.y + sin(a) * dist)
                drawCircle((if (i % 2 == 0) color else Color.White).copy(alpha = alpha), radius = (3.5f - (i % 3)) * density, center = p)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(120.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                    .clip(CircleShape).background(color.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center) {
                // A dark disc ringed in the colour: the symbol (an emoji for most) stands out on it.
                Box(Modifier.size(84.dp).clip(CircleShape).background(Color(0xFF131C2D))
                        .border(3.dp, color, CircleShape), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Text(e.kind.symbol, color = color, fontSize = 40.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(e.kind.title, style = MaterialTheme.typography.titleLarge, color = TextMain)
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.Text(street(e.line), style = MaterialTheme.typography.titleMedium, color = color,
                textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        }
    }
}
