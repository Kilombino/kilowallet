package com.kilombino.pyblockwatch.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The app's colours: dark blue panels and text, and one colour per part of the wallet — BTC
 * orange, Lightning gold, coinjoin blue, Ark red. Fixed: there is no choice in settings.
 */
object Palette {
    class Set(val accent: Color, val line: Color, val panel: Color, val panelSoft: Color,
              val text: Color, val textSoft: Color, val textFaint: Color)
    // 1.7.7 (Kilombino's mock-ups, TG 18446): navy cards that stand out from a deep blue
    // background, instead of near-black panels on black.
    val BLUE = Set(Color(0xFF278BF5), Color(0x2E278BF5), Color(0xFF151F31), Color(0xFF1B2740),
        Color(0xFFE4EAF4), Color(0xFFA7B4C8), Color(0xFF6B7A92))
    /** The blue panels with BTC's orange as the general accent. */
    val current: Set = Set(Color(0xFFF7931A), BLUE.line, BLUE.panel, BLUE.panelSoft, BLUE.text, BLUE.textSoft, BLUE.textFaint)
}

val Ink = Color(0xFF000000)
/** The screen behind the cards: deep blue, a little lighter at the top. */
val ScreenTop = Color(0xFF111A2B)
val ScreenBottom = Color(0xFF080D17)
val ScreenBrush: androidx.compose.ui.graphics.Brush
    get() = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(ScreenTop, ScreenBottom))
/** A card's fill: a soft vertical sheen over [PanelBg]. */
val CardBrush: androidx.compose.ui.graphics.Brush
    get() = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF1A2539), Color(0xFF131C2D)))
/** Pill buttons. */
val PillShape = androidx.compose.foundation.shape.RoundedCornerShape(50)
val PanelBg: Color get() = Palette.current.panel
val PanelSoft: Color get() = Palette.current.panelSoft
val Line: Color get() = Palette.current.line
val TextMain: Color get() = Palette.current.text
val TextSoft: Color get() = Palette.current.textSoft
val TextFaint: Color get() = Palette.current.textFaint
/** The general accent, BTC's orange (named for the app's first colour). */
val Purple: Color get() = Palette.current.accent
val Orange = Color(0xFFF7931A)
val Good = Color(0xFF34D399)
/** Lightning (the LN tab). */
val LnGold = Color(0xFFF5B83D)
/** Coinjoin (its tab). */
val CoinjoinBlue = Color(0xFF278BF5)
/** Ark (its tab): a crimson apart from the error red. */
val ArkRed = Color(0xFFE5484D)
val Warn = Color(0xFFFFC53D)
val Bad = Color(0xFFFF5D5D)

/**
 * The phone's sans-serif for the app's text (1.7.7: it was monospace throughout). Hashes, txids,
 * paths and addresses still ask for [FontFamily.Monospace] where they are shown.
 */
private val mono = FontFamily.SansSerif

private val typo = Typography(
    displayLarge = TextStyle(fontFamily = mono, fontSize = 40.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontFamily = mono, fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontFamily = mono, fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontFamily = mono, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontFamily = mono, fontSize = 15.sp),
    bodyMedium = TextStyle(fontFamily = mono, fontSize = 14.sp),
    bodySmall = TextStyle(fontFamily = mono, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = mono, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
)

@Composable
fun PyBlockWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Purple, background = ScreenBottom, surface = PanelBg,
            onPrimary = Ink, onBackground = TextMain, onSurface = TextMain,
            error = Bad,
        ),
        typography = typo,
        content = content,
    )
}
