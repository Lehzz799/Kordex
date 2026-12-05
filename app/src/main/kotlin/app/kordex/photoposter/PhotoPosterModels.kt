/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Core models for the photo-poster feature. This package is the CORE ENGINE
 * only: no Compose UI lives here. The editor UI, the still renderer and the
 * live (MP4) renderer all share these models.
 *
 * Coordinate contract: every position/size that describes placement on the
 * poster is NORMALISED to 0f..1f relative to the poster canvas
 * (1080x1920, see [PhotoPosterRenderer.POSTER_WIDTH] /
 * [PhotoPosterRenderer.POSTER_HEIGHT]), so a state edited at preview size
 * renders identically at export size.
 */

package app.kordex.photoposter

import app.kordex.db.entities.Song
import app.kordex.models.MediaMetadata
import kotlin.random.Random

/** Whether a project is exported as a still image or an animated (live) MP4. */
enum class PosterMode {
    PHOTO,
    LIVE,
}

/**
 * A song attached to a poster card.
 *
 * [artworkRef] is the artwork *source reference* exactly as the rest of
 * Kordex carries it: the song's `thumbnailUrl` (an http(s) URL for streamed
 * songs, or a content/file reference for local songs). The UI wave loads the
 * actual bitmap with Coil 3 the same way [app.kordex.videolyrics.VideoLyricsViewModel]
 * does (`ImageRequest` + `allowHardware(false)` + `imageLoader.execute(...).image?.toBitmap()`)
 * and hands the decoded bitmaps to the renderer/exporter keyed by [id]
 * (see [PhotoPosterRenderAssets.artworkBySongId]).
 */
data class PosterSong(
    val id: String,
    val title: String,
    val artist: String,
    val artworkRef: String? = null,
    val durationMs: Long = 0L,
) {
    companion object {
        /** Builds a [PosterSong] from the Now Playing metadata model. */
        fun fromMediaMetadata(metadata: MediaMetadata): PosterSong =
            PosterSong(
                id = metadata.id,
                title = metadata.title,
                artist = metadata.artists.joinToString { it.name },
                artworkRef = metadata.thumbnailUrl,
                durationMs = metadata.duration.toLong() * 1_000L,
            )

        /** Builds a [PosterSong] from the Room-backed [Song] relation model. */
        fun fromSong(song: Song): PosterSong =
            PosterSong(
                id = song.song.id,
                title = song.song.title,
                artist = song.artists.joinToString { it.name },
                artworkRef = song.song.thumbnailUrl,
                durationMs = song.song.duration.toLong() * 1_000L,
            )
    }
}

/** Convenience mirroring `Song.toMediaMetadata()` style used elsewhere in the app. */
fun Song.toPosterSong(): PosterSong = PosterSong.fromSong(this)

fun MediaMetadata.toPosterSong(): PosterSong = PosterSong.fromMediaMetadata(this)

/**
 * One liquid-glass song card placed on the poster.
 *
 * [x]/[y] are the NORMALISED coordinates of the card's CENTRE on the poster
 * (0f..1f). [progress] is the song progress fraction 0f..1f shown in the
 * card's progress bar; in LIVE mode the renderer advances it with time
 * (see [PhotoPosterRenderer]).
 */
data class PosterCardState(
    val song: PosterSong,
    val x: Float,
    val y: Float,
    val progress: Float = 0f,
    /** Card width as a fraction of poster width (portrait cards: ~0.34f). */
    val widthFraction: Float = DEFAULT_WIDTH_FRACTION,
) {
    init {
        require(x in 0f..1f) { "card x must be normalised 0..1, was $x" }
        require(y in 0f..1f) { "card y must be normalised 0..1, was $y" }
        require(progress in 0f..1f) { "progress must be 0..1, was $progress" }
        require(widthFraction in 0.2f..1f) { "widthFraction must be 0.2..1, was $widthFraction" }
    }

    companion object {
        const val DEFAULT_WIDTH_FRACTION: Float = 0.34f
    }
}

/**
 * One glowing 4-point sparkle.
 *
 * [x]/[y] are NORMALISED centre coordinates (0f..1f). [size] is the sparkle's
 * full diameter as a fraction of poster WIDTH (0.018f..0.045f sensible —
 * sparkles are soft glows, kept deliberately small).
 * [phase] is the twinkle phase 0f..1f (one full twinkle cycle); the renderer
 * combines it with the time parameter so every sparkle twinkles out of sync.
 */
data class SparkleState(
    val x: Float,
    val y: Float,
    val size: Float = 0.03f,
    val phase: Float = 0f,
) {
    init {
        require(x in 0f..1f) { "sparkle x must be normalised 0..1, was $x" }
        require(y in 0f..1f) { "sparkle y must be normalised 0..1, was $y" }
        require(size in 0.005f..0.3f) { "sparkle size must be 0.005..0.3, was $size" }
        require(phase in 0f..1f) { "sparkle phase must be 0..1, was $phase" }
    }
}

/**
 * A complete poster project: the user's photo plus everything placed on it.
 *
 * [photoUri] is the user's ORIGINAL photo as a URI string (`content://` from
 * the photo picker, or a `file://`/path reference). The engine never writes
 * back to it; exporters decode it at the resolution they need.
 * [cards] holds 3..5 song cards. [mode] decides still vs live export.
 * [subjectCutoutAvailable] is false when subject segmentation could not
 * run on this device: the poster is then built from the original photo as
 * the full background with NO subject cutout and NO inpainting, and the
 * editor shows an honest notice saying so. Everything else (cards,
 * sparkles, exports) works identically in that fallback mode.
 */
data class PosterProject(
    val photoUri: String,
    val cards: List<PosterCardState>,
    val sparkles: List<SparkleState> = emptyList(),
    val mode: PosterMode = PosterMode.PHOTO,
    val subjectCutoutAvailable: Boolean = true,
) {
    init {
        require(photoUri.isNotBlank()) { "photoUri must not be blank" }
        require(cards.size in MIN_CARDS..MAX_CARDS) {
            "a poster needs $MIN_CARDS..$MAX_CARDS cards, had ${cards.size}"
        }
    }

    companion object {
        const val MIN_CARDS: Int = 3
        const val MAX_CARDS: Int = 5
    }
}

/**
 * Factory for new projects — including sparkle randomisation.
 *
 * Sparkle randomness is initialised HERE, once, when a project is created:
 * [randomSparkles] scatters [count] sparkles over the poster with a bias
 * toward the upper two-thirds (where they read best over a photo), random
 * sizes in 0.018f..0.045f of poster width, and uniformly random twinkle
 * phases. The editor may then drag/resize them like cards; the renderer is
 * fully deterministic given the resulting [PosterProject] state, so still
 * and live exports of the same project always agree.
 *
 * Pass a seeded [Random] in tests/previews for reproducible layouts.
 */
object PhotoPosterFactory {

    const val DEFAULT_SPARKLE_COUNT: Int = 7

    fun randomSparkles(
        count: Int = DEFAULT_SPARKLE_COUNT,
        random: Random = Random.Default,
    ): List<SparkleState> {
        require(count >= 0) { "sparkle count must be >= 0" }
        return List(count) {
            SparkleState(
                x = 0.06f + random.nextFloat() * 0.88f,
                // Bias upward: sparkles clustered in the top 70% of the poster.
                y = 0.05f + (random.nextFloat() * random.nextFloat()) * 0.75f + random.nextFloat() * 0.12f,
                size = 0.018f + random.nextFloat() * 0.027f,
                phase = random.nextFloat(),
            )
        }
    }

    /**
     * Sensible default card slots (normalised centres) for the PORTRAIT
     * cards: scattered AROUND the subject like the reference layout —
     * upper-left, upper-right, lower-left, lower-right, plus centre-lower
     * for the fifth — biased toward the sides so the subject's face (usually
     * upper-centre in a portrait photo) stays clear. Card half-extents are
     * ~0.17 of poster width and ~0.128 of poster height, so every slot
     * below keeps the whole card on-canvas.
     */
    fun defaultCardPositions(cardCount: Int): List<Pair<Float, Float>> =
        when (cardCount) {
            1 -> listOf(0.5f to 0.72f)
            2 -> listOf(0.24f to 0.30f, 0.76f to 0.68f)
            3 -> listOf(0.24f to 0.29f, 0.76f to 0.29f, 0.24f to 0.70f)
            4 -> listOf(0.24f to 0.29f, 0.76f to 0.29f, 0.24f to 0.70f, 0.76f to 0.70f)
            5 -> listOf(0.24f to 0.29f, 0.76f to 0.29f, 0.24f to 0.70f, 0.76f to 0.70f, 0.5f to 0.84f)
            else -> listOf(0.24f to 0.29f, 0.76f to 0.29f, 0.24f to 0.70f, 0.76f to 0.70f, 0.5f to 0.84f)
        }

    /**
     * Default song selection for a new project: starts with [current] (the
     * song that is playing, if any), then appends [candidates] in order,
     * deduped by [PosterSong.id], stopping at [PosterProject.MAX_CARDS].
     * Exists so a new project starts with at least [PosterProject.MIN_CARDS]
     * cards whenever the library provides at least that many distinct songs.
     */
    fun defaultSelection(
        current: PosterSong?,
        candidates: List<PosterSong>,
    ): List<PosterSong> {
        val result = mutableListOf<PosterSong>()
        val seenIds = mutableSetOf<String>()
        fun append(song: PosterSong) {
            if (result.size >= PosterProject.MAX_CARDS) return
            if (seenIds.add(song.id)) result.add(song)
        }
        if (current != null) append(current)
        for (candidate in candidates) {
            if (result.size >= PosterProject.MAX_CARDS) break
            append(candidate)
        }
        return result
    }

    fun newProject(
        photoUri: String,
        songs: List<PosterSong>,
        mode: PosterMode = PosterMode.PHOTO,
        sparkleCount: Int = DEFAULT_SPARKLE_COUNT,
        random: Random = Random.Default,
        subjectCutoutAvailable: Boolean = true,
    ): PosterProject {
        require(songs.size in PosterProject.MIN_CARDS..PosterProject.MAX_CARDS) {
            "a poster needs ${PosterProject.MIN_CARDS}..${PosterProject.MAX_CARDS} songs, had ${songs.size}"
        }
        val positions = defaultCardPositions(songs.size)
        val cards = songs.mapIndexed { index, song ->
            val (x, y) = positions[index]
            PosterCardState(song = song, x = x, y = y, progress = 0f)
        }
        return PosterProject(
            photoUri = photoUri,
            cards = cards,
            sparkles = randomSparkles(sparkleCount, random),
            mode = mode,
            subjectCutoutAvailable = subjectCutoutAvailable,
        )
    }
}
