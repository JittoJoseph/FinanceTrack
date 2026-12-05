package com.pennywiseai.tracker.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pennywiseai.tracker.ui.icons.BrandIcons
import com.pennywiseai.tracker.ui.icons.CategoryMapping
import com.pennywiseai.tracker.ui.icons.IconProvider
import com.pennywiseai.tracker.ui.icons.IconResource
import com.pennywiseai.tracker.ui.icons.isValidCategoryOverride
import com.pennywiseai.tracker.ui.icons.categoryLabel

/**
 * Displays a brand icon with intelligent fallback
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BrandIcon(
    merchantName: String,
    category: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    showBackground: Boolean = true
) {
    val iconResource = IconProvider.getTransactionIcon(merchantName, category)

    val backgroundColor = if (category.isValidCategoryOverride()
        && iconResource !is IconResource.DrawableResource
    ) {
        when (iconResource) {
            is IconResource.VectorIcon -> iconResource.tint
            is IconResource.Emoji -> iconResource.tint
            is IconResource.DrawableResource -> MaterialTheme.colorScheme.surfaceVariant
        }
    } else {
        val brandColor = BrandIcons.getBrandColor(merchantName)
        brandColor?.let { Color(it.toColorInt()) }
            ?: MaterialTheme.colorScheme.surfaceVariant
    }
    
    // Bento badge: a soft tint of the identity colour with the glyph in a deep (or, in
    // dark mode, light) tone of it, rather than white on a saturated fill.
    val tone = badgeTone(backgroundColor)
    val isBrandLogo = iconResource is IconResource.DrawableResource
    Box(
        modifier = modifier
            .size(size)
            .then(
                if (showBackground) {
                    Modifier
                        .clip(RoundedCornerShape(size * 0.34f))
                        .background(if (isBrandLogo) backgroundColor else tone.container)
                        .padding(size * 0.22f)
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        when (iconResource) {
            is IconResource.DrawableResource -> {
                // Brand logo from drawable
                Image(
                    painter = painterResource(id = iconResource.resId),
                    contentDescription = merchantName,
                    modifier = Modifier.fillMaxSize()
                )
            }
            is IconResource.VectorIcon -> {
                // Category icon fallback
                Icon(
                    imageVector = iconResource.icon,
                    contentDescription = merchantName,
                    tint = if (showBackground) tone.content else iconResource.tint,
                    modifier = Modifier.fillMaxSize()
                )
            }
            is IconResource.Emoji -> EmojiGlyph(iconResource.emoji, size * 0.5f)
        }
    }
}

/**
 * Letter avatar for merchants without icons
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LetterAvatar(
    merchantName: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp
) {
    val letter = merchantName.firstOrNull()?.uppercase() ?: "?"
    val backgroundColor = BrandIcons.getBrandColor(merchantName)?.let { 
        Color(it.toColorInt()) 
    } ?: generateColorFromString(merchantName)
    
    val tone = badgeTone(backgroundColor)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.34f))
            .background(tone.container),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = letter,
            color = tone.content,
            fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

/** A badge's fill and glyph colour, derived from one identity colour. */
internal data class BadgeTone(val container: Color, val content: Color)

/**
 * The Bento badge: [identity] mixed into the surface for the fill, and pushed toward
 * ink (light mode) or paper (dark mode) for the glyph, so the glyph clears 4.5:1 on
 * its own fill whatever the identity colour is.
 */
@Composable
internal fun badgeTone(identity: Color): BadgeTone {
    val dark = com.pennywiseai.tracker.ui.theme.isAppInDarkTheme()
    val surface = MaterialTheme.colorScheme.surface
    return if (dark) {
        BadgeTone(
            container = androidx.compose.ui.graphics.lerp(surface, identity, 0.30f),
            content = androidx.compose.ui.graphics.lerp(identity, Color.White, 0.55f),
        )
    } else {
        BadgeTone(
            container = androidx.compose.ui.graphics.lerp(surface, identity, 0.20f),
            content = androidx.compose.ui.graphics.lerp(identity, Color.Black, 0.45f),
        )
    }
}

/**
 * Category icon with consistent styling
 */
@Composable
fun CategoryIcon(
    category: String,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color? = null
) {
    CategoryMapping.emojiFor(category)?.let { emoji ->
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
            EmojiGlyph(emoji, size * 0.8f)
        }
        return
    }
    val categoryInfo = CategoryMapping.categories[category]
        ?: CategoryMapping.categories["Others"]!!

    Icon(
        imageVector = categoryInfo.icon,
        contentDescription = categoryLabel(category),
        tint = tint ?: CategoryMapping.colorFor(category),
        modifier = modifier.size(size)
    )
}

/** An emoji drawn at a font size that fills [box] like a glyph would (#760). */
@Composable
fun EmojiGlyph(emoji: String, box: Dp) {
    val fontSize = with(LocalDensity.current) { box.toSp() }
    Text(
        text = emoji,
        fontSize = fontSize,
        lineHeight = fontSize,
        maxLines = 1,
        softWrap = false,
        textAlign = TextAlign.Center
    )
}

/**
 * Utility function to generate consistent colors from strings
 */
private fun generateColorFromString(str: String): Color {
    val colors = listOf(
        Color(0xFF6750A4), // Material Purple
        Color(0xFF0061A4), // Material Blue
        Color(0xFF006D40), // Material Green
        Color(0xFFB3261E), // Material Red
        Color(0xFF9A4521), // Material Orange
        Color(0xFF6D4C41), // Material Brown
        Color(0xFF455A64), // Material Blue Grey
        Color(0xFF5E35B1), // Deep Purple
        Color(0xFF43A047), // Green
        Color(0xFFE53935), // Red
    )
    
    val hash = str.hashCode()
    return colors[Math.abs(hash) % colors.size]
}

/**
 * Extension to convert hex string to Color Int
 */
private fun String.toColorInt(): Int {
    // Remove # if present and parse hex
    val hex = this.removePrefix("#")
    return android.graphics.Color.parseColor("#$hex")
}