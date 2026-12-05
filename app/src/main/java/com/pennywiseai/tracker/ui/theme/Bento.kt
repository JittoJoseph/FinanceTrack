package com.pennywiseai.tracker.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color

/**
 * The Bento look: a warm paper canvas, ink for anything you can act on, and a small
 * set of pastel blocks that each answer one question on a screen. Every block carries
 * its own dark ink from the same colour family, so text on colour stays above 7:1 in
 * both themes — no grey on pastel, no tinted text on tinted fills.
 */
@Immutable
data class BentoBlock(
    /** The block's fill. */
    val container: Color,
    /** Headline figures and titles on the block. */
    val content: Color,
    /** Labels and supporting lines on the block: still well above 4.5:1. */
    val muted: Color,
    /** A track or ring drawn on the block (progress, sparkline). */
    val track: Color,
)

@Immutable
data class BentoPalette(
    val lilac: BentoBlock,
    val butter: BentoBlock,
    val mint: BentoBlock,
    val peach: BentoBlock,
    val sky: BentoBlock,
    /** The one inverted block: ink in light mode, paper in dark. */
    val ink: BentoBlock,
) {
    /** Blocks for identity (categories, people) in a stable order. */
    val cycle: List<BentoBlock> get() = listOf(lilac, butter, mint, peach, sky)
}

private val LightBento = BentoPalette(
    lilac = BentoBlock(Color(0xFFCFC8FF), Color(0xFF1C1460), Color(0xFF3B3290), Color(0xFFB0A6F5)),
    butter = BentoBlock(Color(0xFFFFE4A8), Color(0xFF3F2A00), Color(0xFF6A4B08), Color(0xFFF2C969)),
    mint = BentoBlock(Color(0xFFC2EBD5), Color(0xFF0A3A23), Color(0xFF1D5A3B), Color(0xFF8FD3B0)),
    peach = BentoBlock(Color(0xFFFFD3C4), Color(0xFF55190A), Color(0xFF7D3722), Color(0xFFF2A88F)),
    sky = BentoBlock(Color(0xFFCBE3F8), Color(0xFF0A3757), Color(0xFF2A5679), Color(0xFF94C2E8)),
    ink = BentoBlock(Color(0xFF17171C), Color(0xFFF7F6F2), Color(0xFFC9C7BF), Color(0xFF3A3A42)),
)

// Dark keeps the blocks light enough to read as colour on a near-black canvas, a step
// deeper than light mode so they don't glare; their inks stay dark.
private val DarkBento = BentoPalette(
    lilac = BentoBlock(Color(0xFFB9AFF7), Color(0xFF170F55), Color(0xFF2E2580), Color(0xFF968BE6)),
    butter = BentoBlock(Color(0xFFEFD38F), Color(0xFF332200), Color(0xFF5A3F05), Color(0xFFD9B55C)),
    mint = BentoBlock(Color(0xFFA9DDC1), Color(0xFF07301C), Color(0xFF184D33), Color(0xFF7CC4A0)),
    peach = BentoBlock(Color(0xFFF2BAA7), Color(0xFF4A1508), Color(0xFF6E2F1C), Color(0xFFDC9179)),
    sky = BentoBlock(Color(0xFFB2D3EF), Color(0xFF082F4C), Color(0xFF214B6C), Color(0xFF82B1DA)),
    ink = BentoBlock(Color(0xFFF2F1EC), Color(0xFF15151A), Color(0xFF4B4A45), Color(0xFFD5D3CB)),
)

val ColorScheme.bento: BentoPalette
    get() = if (isDark) DarkBento else LightBento

/** The Bento palette for the current theme. */
@Composable
@ReadOnlyComposable
fun bento(): BentoPalette = MaterialTheme.colorScheme.bento

internal val BentoLightColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF17171C),
    onPrimary = Color(0xFFF7F6F2),
    primaryContainer = Color(0xFFCFC8FF),
    onPrimaryContainer = Color(0xFF1C1460),
    inversePrimary = Color(0xFFCFC8FF),
    secondary = Color(0xFF3F33B0),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE6E3DA),
    onSecondaryContainer = Color(0xFF17171C),
    tertiary = Color(0xFF1D5A3B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC2EBD5),
    onTertiaryContainer = Color(0xFF0A3A23),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD4),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF7F6F2),
    onBackground = Color(0xFF17171C),
    surface = Color(0xFFF7F6F2),
    onSurface = Color(0xFF17171C),
    surfaceVariant = Color(0xFFE9E7E0),
    onSurfaceVariant = Color(0xFF4F4D46),
    surfaceTint = Color(0x00000000),
    inverseSurface = Color(0xFF17171C),
    inverseOnSurface = Color(0xFFF7F6F2),
    outline = Color(0xFF75736A),
    outlineVariant = Color(0xFFD3D1C8),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE2E0D8),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFEEE8),
    surfaceContainer = Color(0xFFEAE8E1),
    surfaceContainerHigh = Color(0xFFE3E1D9),
    surfaceContainerHighest = Color(0xFFDAD8CF),
)

internal val BentoDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFF2F1EC),
    onPrimary = Color(0xFF15151A),
    primaryContainer = Color(0xFF3A3374),
    onPrimaryContainer = Color(0xFFE6E1FF),
    inversePrimary = Color(0xFF3F33B0),
    secondary = Color(0xFFBDB3FF),
    onSecondary = Color(0xFF1C1460),
    secondaryContainer = Color(0xFF2C2C33),
    onSecondaryContainer = Color(0xFFF2F1EC),
    tertiary = Color(0xFF94D8B4),
    onTertiary = Color(0xFF07301C),
    tertiaryContainer = Color(0xFF1B4431),
    onTertiaryContainer = Color(0xFFC9F0DB),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111114),
    onBackground = Color(0xFFF2F1EC),
    surface = Color(0xFF111114),
    onSurface = Color(0xFFF2F1EC),
    surfaceVariant = Color(0xFF26262C),
    onSurfaceVariant = Color(0xFFBDBBB3),
    surfaceTint = Color(0x00000000),
    inverseSurface = Color(0xFFF2F1EC),
    inverseOnSurface = Color(0xFF15151A),
    outline = Color(0xFF8C8A83),
    outlineVariant = Color(0xFF3A3A41),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2E2E35),
    surfaceDim = Color(0xFF111114),
    surfaceContainerLowest = Color(0xFF0B0B0D),
    surfaceContainerLow = Color(0xFF1B1B20),
    surfaceContainer = Color(0xFF212127),
    surfaceContainerHigh = Color(0xFF29292F),
    surfaceContainerHighest = Color(0xFF33333A),
)
