/*
 * Kordex — Video Lirik (Vinyl Klasik)
 *
 * Ported from Jane's Lyrvo "Video Lyrics Studio" (com.example.domain.model.VideoLyricsModels)
 * and adapted to Kordex: only the VINYL_CLASSIC template is kept, laptop-template
 * configuration was dropped, and the lyric document model is defined locally in this
 * package (filled by BetterLyricsAdapter from app.kordex.betterlyrics.models).
 */

package app.kordex.videolyrics

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import kotlin.math.abs

/**
 * Kordex-side song input for the video lyrics feature (replaces Lyrvo's Track model).
 * The renderer/exporter only need title + artist; audio and artwork travel separately,
 * mirroring the original exporter signature.
 */
data class VideoLyricsSong(
    val title: String,
    val artist: String,
    val durationMs: Long = 0L,
)

/** Everything the studio needs for one song, assembled by [VideoLyricsViewModel]. */
data class VideoLyricsSongInput(
    val song: VideoLyricsSong,
    val document: LyricsDocument,
    val audioSourceUri: String?,
    val artworkBitmap: Bitmap?,
    val palette: ArtworkPalette,
    val providerName: String?,
)

enum class SyncGranularity {
    CHARACTER,
    WORD_INTERPOLATED,
    LINE_ONLY,
    UNSYNCED,
}

data class LyricCharTiming(
    val char: Char,
    val startMs: Long,
    val endMs: Long,
)

data class LyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val charTimings: List<LyricCharTiming> = emptyList(),
)

data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String? = null,
    val words: List<LyricWord> = emptyList(),
)

data class LyricsDocument(
    val videoId: String,
    val title: String,
    val artist: String,
    val providerName: String?,
    val granularity: SyncGranularity,
    val lines: List<LyricLine>,
)

enum class VideoAspectRatio(
    val id: String,
    val label: String,
    val width720: Int,
    val height720: Int,
    val width1080: Int,
    val height1080: Int,
) {
    LANDSCAPE_16_9("16:9", "16:9 Sinematik", 1280, 720, 1920, 1080),
    PORTRAIT_4_5("4:5", "4:5 Besar WA", 864, 1080, 1080, 1350),
    PORTRAIT_9_16("9:16", "9:16 Status / Reels", 720, 1280, 1080, 1920),
    SQUARE_1_1("1:1", "1:1 Persegi", 720, 720, 1080, 1080),
    ;

    fun resolution(quality: VideoResolutionQuality): Pair<Int, Int> =
        when (quality) {
            VideoResolutionQuality.HD_720P -> width720 to height720
            VideoResolutionQuality.FULL_HD_1080P -> width1080 to height1080
        }

    val aspectFloat: Float
        get() = width720.toFloat() / height720.toFloat()
}

enum class VideoResolutionQuality(
    val id: String,
    val label: String,
    val bitrateBps: Int,
) {
    HD_720P("720p", "720p Tajam & Pas WA", 3_500_000),
    FULL_HD_1080P("1080p", "1080p Full HD", 6_800_000),
}

enum class VideoParticlePreset(
    val id: String,
    val label: String,
    val description: String,
) {
    STARDUST("stardust", "Stardust", "Partikel cahaya halus melayang dalam pusaran angin"),
    BOKEH_ORBS("bokeh", "Bokeh Orbs", "Cakram bokeh optik ber-depth seperti lensa sinema"),
    FIREFLIES("fireflies", "Kunang-Kunang", "Titik cahaya organik berkedip & berkelok alami"),
    EMBERS("embers", "Bara Api", "Percikan bara hangat naik terbawa arus termal"),
    SOFT_SNOW("snow", "Kabut Salju", "Butiran kabut lembut multi-kedalaman & vortex halus"),
    GLASS_BUBBLES("bubbles", "Gelembung Kaca", "Mikro-gelembung bening berkilau naik perlahan"),
    VINYL_AURA("aura", "Aura Nada", "Energi partikel memancar dari piringan mengikuti ketukan"),
    NONE("none", "Mati", "Tanpa efek partikel"),
}

enum class VinylFrameStyle(
    val id: String,
    val label: String,
) {
    CHROME_METALIC("chrome", "Chrome Metalik"),
    NEON_GLOW("neon", "Neon Glow"),
    GLASS("glass", "Kaca Minimalis"),
    NONE("none", "Tanpa Bingkai"),
}

enum class VinylCornerOrnament(
    val id: String,
    val label: String,
) {
    CROWN("crown", "Mahkota"),
    STAR("star", "Kilau Bintang"),
    MUSIC_NOTE("note", "Simbol Nada"),
    NONE("none", "Polos"),
}

enum class VideoLyricsThemePreset(
    val id: String,
    val label: String,
    val bgTopArgb: Int,
    val bgBottomArgb: Int,
    val accentArgb: Int,
) {
    AUTO_COVER("auto", "Sesuai Cover", 0xFF0A0B0E.toInt(), 0xFF040507.toInt(), 0xFFFF6D38.toInt()),
    MIDNIGHT_NOIR("noir", "Midnight Noir", 0xFF070709.toInt(), 0xFF020203.toInt(), 0xFFE5E7EB.toInt()),
    WARM_AMBER("amber", "Senja Hangat", 0xFF1A0F0A.toInt(), 0xFF090504.toInt(), 0xFFFF8C42.toInt()),
    CRIMSON_VELVET("crimson", "Crimson Velvet", 0xFF19080E.toInt(), 0xFF070306.toInt(), 0xFFFF4D6D.toInt()),
    NEON_CYAN("cyan", "Cyber Cyan", 0xFF06131C.toInt(), 0xFF02070B.toInt(), 0xFF38BDF8.toInt()),
    FOREST_AURORA("emerald", "Aurora Malam", 0xFF071611.toInt(), 0xFF020806.toInt(), 0xFF34D399.toInt()),
    ;

    val previewColor: Color get() = Color(accentArgb)
}

enum class VideoLyricsStyle(
    val id: String,
    val label: String,
) {
    FOCUS_GLOW("focus_glow", "Fokus & Glow"),
    KARAOKE_POP("karaoke_pop", "Karaoke Terang"),
    MINIMAL_BOLD("minimal_bold", "Tebal Klasik"),
}

enum class VideoLyricsFontStyle(
    val id: String,
    val label: String,
) {
    MODERN_BOLD("modern", "Modern Bold"),
    CLASSIC_SERIF("serif", "Estetik Serif"),
    CLEAN_SANS("sans", "Clean Minimal"),
}

/** Kordex v1 ships exactly one template: the vinyl one Jane picked. */
enum class VideoTemplateMode(
    val id: String,
    val label: String,
    val description: String,
) {
    VINYL_CLASSIC("vinyl", "Vinyl Klasik", "Piringan cover berputar + ornamen & visualizer"),
}

data class VideoLyricsConfig(
    val startMs: Long = 0L,
    val endMs: Long = 30_000L,
    val aspectRatio: VideoAspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
    val resolution: VideoResolutionQuality = VideoResolutionQuality.HD_720P,
    val templateMode: VideoTemplateMode = VideoTemplateMode.VINYL_CLASSIC,
    // Particles default OFF in Kordex v1 (engine is ported; VINYL_AURA can be enabled later).
    val particlePreset: VideoParticlePreset = VideoParticlePreset.NONE,
    val particleDensity: Float = 0.65f, // 0.1f .. 1.0f
    val particleSizeScale: Float = 1.0f, // 0.5f .. 1.8f
    val bobbingEnabled: Boolean = true, // Efek ombang-ambing
    val bobbingIntensity: Float = 0.65f, // 0.0f .. 1.0f
    val bobbingSpeed: Float = 1.0f, // 0.4f .. 2.0f
    val vinylSpinSpeed: Float = 1.0f, // 0.0f .. 2.0f
    val vinylFrameStyle: VinylFrameStyle = VinylFrameStyle.CHROME_METALIC,
    val cornerOrnament: VinylCornerOrnament = VinylCornerOrnament.CROWN,
    val showSpindleTarget: Boolean = true,
    val showVisualizerDots: Boolean = true,
    val showSongTitleBadge: Boolean = true,
    val showTranslation: Boolean = true,
    val topWatermark: String = "Kordex",
    val sideWatermark: String = "",
    val themePreset: VideoLyricsThemePreset = VideoLyricsThemePreset.AUTO_COVER,
    val lyricsStyle: VideoLyricsStyle = VideoLyricsStyle.FOCUS_GLOW,
    val lyricsFontStyle: VideoLyricsFontStyle = VideoLyricsFontStyle.MODERN_BOLD,
    val audioFadeEnabled: Boolean = true,
) {
    val clipDurationMs: Long
        get() = (endMs - startMs).coerceAtLeast(1_000L)
}

data class VideoLyricsWindow(
    val previousLine: LyricLine?,
    val activeLine: LyricLine?,
    val nextLine: LyricLine?,
    val activeIndex: Int,
    val activeProgress: Float, // 0f .. 1f within activeLine
)

sealed interface VideoExportState {
    data object Idle : VideoExportState

    data class Rendering(
        val progress: Float,
        val stageText: String,
    ) : VideoExportState

    data class Completed(
        val filePath: String,
        val durationMs: Long,
        val hasAudio: Boolean,
        val savedToGallery: Boolean = false,
    ) : VideoExportState

    data class Failed(
        val message: String,
    ) : VideoExportState
}

object VideoLyricsTimelineHelper {
    const val MIN_CLIP_MS = 3_000L

    fun clampRange(
        startMs: Long,
        endMs: Long,
        totalDurationMs: Long,
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(MIN_CLIP_MS)
        val clampedStart = startMs.coerceIn(0L, (safeTotal - MIN_CLIP_MS).coerceAtLeast(0L))
        val clampedEnd =
            endMs.coerceIn(
                (clampedStart + MIN_CLIP_MS).coerceAtMost(safeTotal),
                safeTotal,
            )
        return clampedStart to clampedEnd
    }

    fun applyDurationPreset(
        anchorStartMs: Long,
        presetDurationMs: Long?, // null = full song
        totalDurationMs: Long,
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(MIN_CLIP_MS)
        if (presetDurationMs == null) return 0L to safeTotal
        val s = anchorStartMs.coerceIn(0L, (safeTotal - MIN_CLIP_MS).coerceAtLeast(0L))
        return if (s + presetDurationMs > safeTotal) {
            (safeTotal - presetDurationMs.coerceAtMost(safeTotal)).coerceAtLeast(0L) to safeTotal
        } else {
            s to (s + presetDurationMs)
        }
    }

    fun defaultInitialRange(
        lines: List<LyricLine>,
        totalDurationMs: Long,
    ): Pair<Long, Long> {
        val safeTotal = totalDurationMs.coerceAtLeast(MIN_CLIP_MS)
        if (lines.isEmpty()) {
            return 0L to minOf(30_000L, safeTotal)
        }
        val firstLyricStart = lines.first().startMs.coerceIn(0L, (safeTotal - MIN_CLIP_MS).coerceAtLeast(0L))
        val idealEnd = minOf(firstLyricStart + 35_000L, safeTotal)
        return clampRange(firstLyricStart, idealEnd, safeTotal)
    }

    fun resolveLyricsWindow(
        document: LyricsDocument,
        positionMs: Long,
        syncOffsetMs: Long,
    ): VideoLyricsWindow {
        val lines = document.lines
        if (lines.isEmpty()) {
            return VideoLyricsWindow(null, null, null, -1, 0f)
        }
        if (document.granularity == SyncGranularity.UNSYNCED) {
            // Evenly pace unsynced lines over a rough progression if timestamps are synthetic
            val adjusted = (positionMs + syncOffsetMs).coerceAtLeast(0L)
            val idx = lines.indexOfLast { it.startMs <= adjusted }.coerceAtLeast(0)
            val cur = lines[idx]
            val span = (cur.endMs - cur.startMs).coerceAtLeast(1_500L)
            val frac = ((adjusted - cur.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
            return VideoLyricsWindow(
                previousLine = lines.getOrNull(idx - 1),
                activeLine = cur,
                nextLine = lines.getOrNull(idx + 1),
                activeIndex = idx,
                activeProgress = frac,
            )
        }

        val adjusted = (positionMs + syncOffsetMs).coerceAtLeast(0L)
        val idx = lines.indexOfLast { it.startMs <= adjusted }
        if (idx < 0) {
            // Before first line: preview upcoming first line softly as nextLine
            return VideoLyricsWindow(
                previousLine = null,
                activeLine = null,
                nextLine = lines.firstOrNull(),
                activeIndex = -1,
                activeProgress = 0f,
            )
        }
        val cur = lines[idx]
        val next = lines.getOrNull(idx + 1)
        val effectiveEnd =
            when {
                cur.endMs > cur.startMs -> cur.endMs
                next != null && next.startMs > cur.startMs -> next.startMs
                else -> cur.startMs + 4_000L
            }
        val span = (effectiveEnd - cur.startMs).coerceAtLeast(400L)
        val frac = ((adjusted - cur.startMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
        return VideoLyricsWindow(
            previousLine = lines.getOrNull(idx - 1),
            activeLine = cur,
            nextLine = next,
            activeIndex = idx,
            activeProgress = frac,
        )
    }

    fun findSuggestedChorusOrBridgeStart(
        lines: List<LyricLine>,
        totalDurationMs: Long,
    ): Long {
        if (lines.size < 4) return 0L
        // Favor ~25%-45% into the track if synced, avoiding intro silence
        val targetMs = (totalDurationMs * 0.28f).toLong()
        val closest = lines.minByOrNull { abs(it.startMs - targetMs) }
        return closest?.startMs?.coerceIn(0L, (totalDurationMs - MIN_CLIP_MS).coerceAtLeast(0L)) ?: 0L
    }
}
