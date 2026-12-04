/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.overlay

import androidx.compose.ui.graphics.Color
import app.kordex.constants.DynamicIslandTheme
import app.kordex.videolyrics.ArtworkPalette

/**
 * Fully resolved colours for one Dynamic Island theme, applied identically to
 * the compact and the expanded island (background, border, text, progress bar,
 * lyric block, controls and visualizer) by KordexOverlayService.
 *
 * Backgrounds/borders are kept as two gradient stops so the composable can
 * build its Brushes without knowing which theme produced them.
 */
data class DynamicIslandColors(
    val backgroundTop: Color,
    val backgroundBottom: Color,
    val borderStart: Color,
    val borderEnd: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val accent: Color,
    val progressTrack: Color,
    val progressFillStart: Color,
    val progressFillEnd: Color,
    val lyricSurface: Color,
    val lyricBorder: Color,
    val lyricSung: Color,
    val lyricCurrent: Color,
    val lyricUpcoming: Color,
    val lyricPrevNext: Color,
    val controlIcon: Color,
    val playButtonTop: Color,
    val playButtonBottom: Color,
    val playButtonIcon: Color,
    val visualizerPrimary: Color,
    val visualizerSecondary: Color,
    val artworkBorder: Color,
    val artworkPlaceholder: Color,
)

/** Legacy island palette, kept as the SOLID_DARK theme and the COVER_TINT fallback. */
private val SolidDarkColors =
    DynamicIslandColors(
        // Near-black navy pill: #050B14 -> #0A1629 (the old PillBg), fully opaque.
        backgroundTop = Color(0xFF050B14),
        backgroundBottom = Color(0xFF0A1629),
        borderStart = Color(0xFFE6F0FC).copy(alpha = 0.75f),
        borderEnd = Color(0xFF2F7CF6).copy(alpha = 0.65f),
        primaryText = Color.White,
        secondaryText = Color(0xFFE6F0FC).copy(alpha = 0.78f),
        accent = Color(0xFF2F7CF6),
        progressTrack = Color.White.copy(alpha = 0.18f),
        progressFillStart = Color(0xFF2F7CF6),
        progressFillEnd = Color(0xFF7CC6FE),
        lyricSurface = Color(0xFF2F7CF6).copy(alpha = 0.22f),
        lyricBorder = Color(0xFF7CC6FE).copy(alpha = 0.45f),
        lyricSung = Color.White,
        lyricCurrent = Color(0xFF7CC6FE),
        lyricUpcoming = Color.White.copy(alpha = 0.45f),
        lyricPrevNext = Color.White.copy(alpha = 0.38f),
        controlIcon = Color(0xFFE6F0FC),
        playButtonTop = Color(0xFF2F7CF6),
        playButtonBottom = Color(0xFF7CC6FE),
        playButtonIcon = Color.White,
        visualizerPrimary = Color(0xFF2F7CF6),
        visualizerSecondary = Color(0xFF7CC6FE),
        artworkBorder = Color(0xFFE6F0FC).copy(alpha = 0.5f),
        artworkPlaceholder = Color(0xFF2F7CF6).copy(alpha = 0.35f),
    )

/**
 * Glassmorphism (the default): translucent WHITE glass, so the readable pairing
 * is DARK INK text on the light glass — white text would wash out on it.
 * Fill #FFFFFF at 80% (top) -> pale ice #EAF3F7 at 70% (bottom); thin light
 * border white 85% -> azure #38BDF8 at 40%.
 */
private val GlassColors =
    DynamicIslandColors(
        backgroundTop = Color(0xCCFFFFFF),
        backgroundBottom = Color(0xB3EAF3F7),
        borderStart = Color(0xD9FFFFFF),
        borderEnd = Color(0x6638BDF8),
        primaryText = Color(0xFF102444),
        secondaryText = Color(0xFF102444).copy(alpha = 0.68f),
        accent = Color(0xFF2F7CF6),
        progressTrack = Color(0xFF102444).copy(alpha = 0.16f),
        progressFillStart = Color(0xFF2F7CF6),
        progressFillEnd = Color(0xFF7CC6FE),
        lyricSurface = Color.White.copy(alpha = 0.48f),
        lyricBorder = Color(0xFF2F7CF6).copy(alpha = 0.35f),
        lyricSung = Color(0xFF102444),
        lyricCurrent = Color(0xFF2F7CF6),
        lyricUpcoming = Color(0xFF102444).copy(alpha = 0.45f),
        lyricPrevNext = Color(0xFF102444).copy(alpha = 0.55f),
        controlIcon = Color(0xFF102444),
        playButtonTop = Color(0xFF2F7CF6),
        playButtonBottom = Color(0xFF7CC6FE),
        playButtonIcon = Color.White,
        visualizerPrimary = Color(0xFF2F7CF6),
        visualizerSecondary = Color(0xFF173F56),
        artworkBorder = Color(0xFF102444).copy(alpha = 0.25f),
        artworkPlaceholder = Color(0xFF2F7CF6).copy(alpha = 0.25f),
    )

/**
 * Resolves [theme] to concrete colours. COVER_TINT derives everything from the
 * current artwork's [ArtworkPalette] (the Video Lyrics extractor's model: its
 * onBackground colours already guarantee readable text on its own backgrounds,
 * for both dark and bright artwork). When no palette is available yet — no
 * artwork, or extraction has not finished — COVER_TINT falls back to
 * SOLID_DARK so the island is never left unstyled.
 */
fun resolveDynamicIslandColors(
    theme: DynamicIslandTheme,
    coverPalette: ArtworkPalette?,
): DynamicIslandColors =
    when (theme) {
        DynamicIslandTheme.GLASS -> GlassColors
        DynamicIslandTheme.SOLID_DARK -> SolidDarkColors
        DynamicIslandTheme.COVER_TINT ->
            coverPalette?.let { palette ->
                DynamicIslandColors(
                    backgroundTop = palette.backgroundTop.copy(alpha = 0.97f),
                    backgroundBottom = palette.backgroundBottom.copy(alpha = 0.97f),
                    borderStart = palette.glassBorder,
                    borderEnd = palette.accentColor.copy(alpha = 0.65f),
                    primaryText = palette.onBackgroundPrimary,
                    secondaryText = palette.onBackgroundSecondary,
                    accent = palette.accentColor,
                    progressTrack = palette.progressInactive,
                    progressFillStart = palette.progressActive,
                    progressFillEnd = palette.accentColor,
                    lyricSurface = palette.glassSurface,
                    lyricBorder = palette.glassBorder,
                    lyricSung = palette.onBackgroundPrimary,
                    lyricCurrent = palette.accentColor,
                    lyricUpcoming = palette.onBackgroundPrimary.copy(alpha = 0.45f),
                    lyricPrevNext = palette.onBackgroundSecondary,
                    controlIcon = palette.onBackgroundPrimary,
                    playButtonTop = palette.accentColor,
                    playButtonBottom = palette.secondaryColor,
                    playButtonIcon = palette.onAccentColor,
                    visualizerPrimary = palette.accentColor,
                    visualizerSecondary = palette.secondaryColor,
                    artworkBorder = palette.glassBorder,
                    artworkPlaceholder = palette.accentColor.copy(alpha = 0.35f),
                )
            } ?: SolidDarkColors
    }
