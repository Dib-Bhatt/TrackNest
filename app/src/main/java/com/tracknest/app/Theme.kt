package com.tracknest.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Surfaces step up in lightness: Bg < Panel < Raised < Hi. One vivid accent (electric violet). */
object Ink {
    val Bg = Color(0xFF0A0B0F)
    val Panel = Color(0xFF12141B)
    val Raised = Color(0xFF1A1D27)
    val Hi = Color(0xFF242836)
    val Line = Color(0xFF2B3040)
    val Text = Color(0xFFE9EBF2)
    val Dim = Color(0xFF8E95A8)
    val Accent = Color(0xFF8C6BFF)
    val OnAccent = Color(0xFF12082E)
    val Rec = Color(0xFFFF4D5A)
    val Warn = Color(0xFFFFB02E)
}

/** The 4/8/12/16 dp spacing scale. */
object Sp {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
}

/** Card radii: 12 for inner cards, 16 for sheets and hero cards. */
object Radius {
    val card = RoundedCornerShape(12.dp)
    val hero = RoundedCornerShape(16.dp)
}

/** Eight track colours, none close to the accent hue; cycled by Track.color. */
val TrackPalette = listOf(
    Color(0xFFFF7A59), Color(0xFFFFC24B), Color(0xFFB5DE5A), Color(0xFF3FD9A0),
    Color(0xFF4CC9F0), Color(0xFF5B8CFF), Color(0xFFFF6FB5), Color(0xFFE6D3A3),
)

fun trackColor(i: Int) = TrackPalette[Math.floorMod(i, TrackPalette.size)]

private val Scheme = darkColorScheme(
    primary = Ink.Accent,
    onPrimary = Ink.OnAccent,
    secondary = Ink.Warn,
    background = Ink.Bg,
    onBackground = Ink.Text,
    surface = Ink.Panel,
    onSurface = Ink.Text,
    surfaceVariant = Ink.Raised,
    onSurfaceVariant = Ink.Dim,
    surfaceContainerHigh = Ink.Raised,
    surfaceContainer = Ink.Panel,
    outline = Ink.Line,
    outlineVariant = Ink.Line,
    secondaryContainer = Color(0xFF33290F),
    onSecondaryContainer = Color(0xFFFFE0B2),
    error = Ink.Rec,
    errorContainer = Color(0xFF45181D),
    onErrorContainer = Color(0xFFFFD9DA),
)

/** Type scale: Title 20, Heading 16, Body 14, Label 12, Micro 10. */
private val Type = Typography(
    headlineMedium = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium),
)

private val Rounded = Shapes(
    small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun TrackNestTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Type, shapes = Rounded) {
        Box(Modifier.fillMaxSize().background(Ink.Bg)) { content() }
    }
}
