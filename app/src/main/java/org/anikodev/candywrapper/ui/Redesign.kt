package org.anikodev.candywrapper.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp

/**
 * CandyWrapper's Redesign theme on the Mac (internally "Dither", after Capy's desktop app), the app's
 * default look. [on] false is Settings > Appearance > T3 classic. [background] is the Mac's Gradient,
 * accent cells across the top of the new-thread page over plain ground, or the owner's photo dithered
 * behind every page; [picture] is that photo as a [DitherPictures] id, kept while Gradient shows. [dim]
 * is the share of the ground over the photo behind an open thread, 0 to 90 (35 by default).
 */
@Immutable
data class RedesignStyle(
    val on: Boolean = true,
    val accent: String = RedesignAccent.TEAL.id,
    val background: String = GRADIENT,
    val picture: String? = null,
    val dim: Int = 35,
) {
    /** The photo shows behind the panel: Photo is picked and one is stored. */
    val photo get() = on && background == PHOTO && picture != null

    companion object {
        const val GRADIENT = "gradient"
        const val PHOTO = "photo"

        /**
         * From the stored values; [on] null means the user never chose a look, which is Redesign. An install
         * that ran Redesign with a photo before Gradient existed keeps its photo. A painted id older builds
         * stored (dusk, lagoon, ember, meadow) reads as no picture.
         */
        fun stored(on: Boolean?, accent: String?, picture: String?, dim: String?, background: String? = null): RedesignStyle {
            val photo = picture?.takeIf(DitherPictures::isPhoto)
            return RedesignStyle(
                on ?: true, accent ?: RedesignAccent.TEAL.id,
                background ?: if (on == true && photo != null) PHOTO else GRADIENT,
                photo, dim?.toIntOrNull() ?: 35,
            )
        }
    }
}

/**
 * Redesign's accent choices, from CandyWrapper's `DitherAccent`: teal is Capy's own `--primary`, the
 * others sit at about its lightness. Light draws each darkened in its own hue until white on it reads
 * 4.6:1 (`lightAccent`). Text on the accent is white while it reads 4.5:1, else near black.
 */
@Immutable
data class RedesignAccent(val id: String, val label: String, val light: Color, val dark: Color) {
    fun color(dark: Boolean) = if (dark) this.dark else lightAccent(light)

    fun foreground(dark: Boolean): Color = if (contrast(color(dark).luminance(), 1f) >= 4.5f) Color.White else Color(0xFF111111)

    companion object {
        val TEAL = RedesignAccent("teal", "Teal", Color(0xFF0B9F95), Color(0xFF2B948B))
        val ALL = listOf(
            TEAL,
            RedesignAccent("blue", "Blue", Color(0xFF2F6FDB), Color(0xFF3F7EE0)),
            RedesignAccent("violet", "Violet", Color(0xFF7552E0), Color(0xFF8466E6)),
            RedesignAccent("pink", "Pink", Color(0xFFCF3F86), Color(0xFFD4558F)),
            RedesignAccent("red", "Red", Color(0xFFD03A35), Color(0xFFD4504A)),
            RedesignAccent("orange", "Orange", Color(0xFFD9632A), Color(0xFFE0763E)),
            RedesignAccent("amber", "Amber", Color(0xFFD99A0B), Color(0xFFE0A82E)),
            RedesignAccent("green", "Green", Color(0xFF2F9A45), Color(0xFF46A35A)),
        )

        fun named(id: String) = ALL.firstOrNull { it.id == id } ?: TEAL

        private fun contrast(a: Float, b: Float) = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)

        /** DitherAccent.lightAccent: scales the linear channels down by 1% steps until white reads 4.6:1. Teal gives #07837a. */
        fun lightAccent(c: Color): Color {
            fun lin(v: Float) = if (v <= 0.04045f) v / 12.92f else Math.pow((v + 0.055) / 1.055, 2.4).toFloat()
            fun gamma(v: Float) = if (v <= 0.0031308f) 12.92f * v else (1.055 * Math.pow(v.toDouble(), 1 / 2.4) - 0.055).toFloat()
            val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
            var scale = 1f
            while (scale > 0f && 1.05f / ((r * 0.2126f + g * 0.7152f + b * 0.0722f) * scale + 0.05f) < 4.6f) scale -= 0.01f
            return Color(gamma(r * scale).coerceIn(0f, 1f), gamma(g * scale).coerceIn(0f, 1f), gamma(b * scale).coerceIn(0f, 1f))
        }
    }
}

/**
 * Capy's palette as CandyWrapper's Redesign draws it (`capyDarkColors`, `capyLightColors` in
 * ThemePalette.swift, the darker one from 2026-11-21): a near-black ground with the chrome a step
 * darker and solid surfaces a small step up in dark; an off-white ground with white cards and a
 * darker chrome in light. The accent is the ring, primary and send button. Status colours stay T3's,
 * with light's darker success, warning and error text. [glass] is the photo background, where panes
 * frost what is behind them.
 */
fun capyColors(dark: Boolean, accent: RedesignAccent, glass: Boolean = false): CandyColors {
    val a = accent.color(dark)
    val base = candyColors(dark)
    return if (dark) base.copy(
        background = Color(0xFF080808),
        foreground = Color(0xFFF5F5F5),
        card = Color(0xFF0E0E0E),
        popover = Color(0xFF141414),
        muted = Color(0xFF161616),
        mutedForeground = Color(0xFFAAAAAB),
        secondary = Color(0x14FFFFFF),
        secondaryLabel = Color(0xFF848485),
        accent = Color(0x14FFFFFF),
        border = Color(0xFF1D1D1D),
        input = Color(0xFF262626),
        ring = a,
        primary = a,
        primaryForeground = accent.foreground(true),
        messageSurface = Color(0xFF1E1E1E),
        // Code blocks, tables and tool output take the card recipe's inset fill, not the palette's #0c0c0c.
        codeBackground = Color(0xFF141414),
        iconMuted = Color(0xFF868687),
        placeholder = Color(0xFF868687),
        toolbarControl = Color(0xFF0F0F0F),
        sidebar = Color(0xFF030303),
        sidebarForeground = Color(0xFFF5F5F5),
        sidebarMutedForeground = Color(0xFF848485),
        sidebarBorder = Color(0xFF030303),
        sidebarIconColor = Color(0xFF868687),
        sidebarRowHover = Color(0x0FFFFFFF),
        sidebarRowActive = Color(0x1AFFFFFF),
        sidebarRowSelected = Color(0x1AFFFFFF),
        sidebarControlSurface = Color(0xFF0F0F0F),
        send = a,
        pressed = Color(0x1AFFFFFF),
        scrim = Color(0xA3080808),
        redesign = true,
        glass = glass,
    ) else base.copy(
        background = Color(0xFFF8F8F7),
        foreground = Color(0xFF171717),
        card = Color(0xFFFFFFFF),
        popover = Color(0xFFFFFFFF),
        muted = Color(0xFFEFEFED),
        mutedForeground = Color(0xFF5C5C5A),
        secondary = Color(0x0A000000),
        secondaryLabel = Color(0xFF5C5C5A),
        accent = Color(0x0A000000),
        border = Color(0xFFE3E3E0),
        input = Color(0xFF8A8A87),
        ring = a,
        primary = a,
        primaryForeground = accent.foreground(false),
        messageSurface = Color(0xFFEDEDEB),
        codeBackground = Color(0xFFECECEB),
        iconMuted = Color(0xFF646462),
        placeholder = Color(0xFF5C5C5A),
        toolbarControl = Color(0xFFFFFFFF),
        success = Color(0xFF0E7A50),
        successForeground = Color(0xFF0E7A50),
        warningForeground = Color(0xFF983D00),
        errorForeground = Color(0xFFA80005),
        sidebar = Color(0xFFF1F1EF),
        sidebarForeground = Color(0xFF171717),
        sidebarMutedForeground = Color(0xFF5C5C5A),
        sidebarBorder = Color(0xFFF1F1EF),
        sidebarIconColor = Color(0xFF646462),
        sidebarRowHover = Color(0x0A000000),
        sidebarRowActive = Color(0x1F000000),
        sidebarRowSelected = Color(0x1F000000),
        sidebarControlSurface = Color(0xFFFFFFFF),
        send = a,
        pressed = Color(0x12000000),
        scrim = Color(0x99F8F8F7),
        redesign = true,
        glass = glass,
    )
}

/**
 * The fill of a Redesign surface that rests on the ground (RedesignTokens.Surface.fill): the composer,
 * the pills, the header pill, Settings cards. Solid, halfway from the ground to `surfaceRaised` in dark
 * and the card white in light. Over the photo it is that colour at 62%, frosted.
 */
fun CandyColors.paneTint() = when {
    glass -> if (dark) Color(0x9E0F0F0F) else Color(0x9EFFFFFF)
    dark -> Color(0xFF0C0C0C)
    else -> Color(0xFFFFFFFF)
}

/** A card on a surface (RedesignTokens.Card): code blocks, tables and tool output, the ground 5% toward the text colour. */
fun CandyColors.insetCard() = if (dark) Color(0xFF141414) else Color(0xFFECECEB)

/** The edge of a card in the thread: T3's border, or Redesign's rim (RedesignTokens.Card.border). */
fun CandyColors.cardBorder() = if (redesign) rim() else border

/** The 1dp rim every Redesign surface draws (RedesignTokens.Surface.rim): the text colour at 5% in dark, 12% in light. */
fun CandyColors.rim() = if (dark) Color(0x0DFFFFFF) else Color(0x1F000000)

/** Redesign's settings card: the resting surface, at 86% over the photo. */
fun CandyColors.settingsCard() = if (glass) paneTint().copy(alpha = 0.86f) else paneTint()

/** A hover or pressed overlay over [over], opaque, for rows that sit on the art. */
fun Color.over(over: Color) = compositeOver(over)

/** The accent mixed toward black, for a pressed send button (DitherAccent `mix(black: 0.12)`). */
fun Color.pressedAccent() = lerp(this, Color.Black, 0.12f)
