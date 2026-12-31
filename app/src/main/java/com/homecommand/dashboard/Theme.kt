package com.homecommand.dashboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

data class Accent(
    val id: String,
    val label: String,
    val short: String,
    val color: Color,
    val secondary: Color,
    val onAccent: Color,
) {
    /** Accent used for text on matte black; deep greens are lifted toward white (never toward lime). */
    val text: Color get() = if (id == "celtics" || id == "doom") lerp(color, Color.White, 0.38f) else color
    val soft: Color get() = color.copy(alpha = 0.16f)
}

val ACCENTS = listOf(
    Accent("ice", "Ice Blue", "Ice", Color(0xFF38BDF8), Color(0xFF7DD3FC), Color(0xFF06131C)),
    Accent("celtics", "Celtics Green", "Celtics", Color(0xFF007A33), Color(0xFFBA9653), Color.White),
    Accent("doom", "Doom Green", "Doom", Color(0xFF1B6B4A), Color(0xFF9AA5AE), Color.White),
    Accent("ironman", "Iron Man Red", "Iron Man", Color(0xFFC8102E), Color(0xFFD4AF37), Color.White),
    Accent("thor", "Thor Lightning", "Thor", Color(0xFFFACC15), Color(0xFFEAB308), Color(0xFF1A1400)),
)

fun accentFor(id: String): Accent = ACCENTS.firstOrNull { it.id == id } ?: ACCENTS[0]

object HC {
    val Bg = Color(0xFF090A0D)
    val Card = Color(0xFF111318)
    val Card2 = Color(0xFF15181F)
    val Line = Color(0xFF1F242E)
    val Text = Color(0xFFF3F4F6)
    val Dim = Color(0xFF9CA3AF)
    val Faint = Color(0xFF6B7280)
    val Warn = Color(0xFFF59E0B)
    val Bad = Color(0xFFF87171)
    val Video = Color(0xFF050608)
}

val LocalAccent = staticCompositionLocalOf { ACCENTS[0] }

@Composable
fun HomeCommandTheme(accent: Accent, content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = accent.color,
        onPrimary = accent.onAccent,
        secondary = accent.secondary,
        tertiary = accent.secondary,
        background = HC.Bg,
        onBackground = HC.Text,
        surface = HC.Card,
        onSurface = HC.Text,
        surfaceVariant = HC.Card2,
        onSurfaceVariant = HC.Dim,
        outline = HC.Line,
        outlineVariant = HC.Line,
        surfaceContainer = HC.Card,
        surfaceContainerHigh = HC.Card2,
        surfaceContainerHighest = HC.Card2,
        error = HC.Bad,
    )
    CompositionLocalProvider(LocalAccent provides accent) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
