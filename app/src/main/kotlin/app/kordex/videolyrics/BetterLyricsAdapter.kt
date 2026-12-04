/*
 * Kordex — Video Lirik (Vinyl Klasik)
 *
 * Adapter between Kordex's BetterLyrics data and the video lyrics renderer.
 *
 * Source model: app.kordex.betterlyrics.models (Lyrics / Line / Word — word timings in
 * SECONDS as Double), exactly the model the BetterLyrics module exposes and the same
 * TTMLParser the app's Now Playing lyrics use (see LyricsUtils.parseTtml), so the video
 * gets identical word timings to the Now Playing karaoke highlight.
 *
 * Target model: the local LyricsDocument / LyricLine / LyricWord in this package
 * (millisecond Longs), consumed by VideoLyricsCanvasRenderer + VideoLyricsTimelineHelper.
 */

package app.kordex.videolyrics

import app.kordex.betterlyrics.TTMLParser
import app.kordex.betterlyrics.models.Line
import app.kordex.betterlyrics.models.Lyrics
import app.kordex.betterlyrics.models.Word
import app.kordex.lyrics.LyricsUtils
import kotlin.math.roundToLong

object BetterLyricsAdapter {

    /**
     * Builds the BetterLyrics [Lyrics] model from a raw lyrics payload as returned by
     * LyricsHelper (TTML from BetterLyrics, or LRC/QRC/enhanced-LRC from fallback
     * providers). Returns null when nothing parseable is found.
     *
     * Background-vocal lines/words are dropped: the video template renders a single
     * lead vocal line, like the reference Lyrvo template does.
     */
    fun toBetterLyricsModel(rawLyrics: String): Lyrics? {
        if (rawLyrics.isBlank()) return null
        val lines: List<Line> =
            if (LyricsUtils.isTtml(rawLyrics)) {
                TTMLParser.parseTTML(LyricsUtils.normalizeLyricsText(rawLyrics))
                    .filter { !it.isBackground }
                    .map { parsed ->
                        Line(
                            text = parsed.text.trim(),
                            startTime = parsed.startTime,
                            words = parsed.words
                                .filter { !it.isBackground && it.text.isNotBlank() }
                                .map { Word(text = it.text, startTime = it.startTime, endTime = it.endTime) }
                                .takeIf { it.isNotEmpty() },
                        )
                    }
            } else {
                LyricsUtils.parseLyrics(rawLyrics).map { entry ->
                    Line(
                        text = entry.text.trim(),
                        startTime = entry.time / 1000.0,
                        words = entry.words
                            ?.filter { !it.isBackground && it.text.isNotBlank() }
                            ?.map { Word(text = it.text, startTime = it.startTime, endTime = it.endTime) }
                            ?.takeIf { it.isNotEmpty() },
                    )
                }
            }
        val cleaned =
            lines
                .filter { it.text.isNotBlank() }
                .sortedBy { it.startTime }
        return if (cleaned.isEmpty()) null else Lyrics(lines = cleaned)
    }

    /**
     * Converts the BetterLyrics model into the renderer's document model.
     * BetterLyrics lines carry no end time, so each line's end is derived from its
     * last word, the next line's start, or a 4-second default (the timeline helper
     * applies the same fallbacks again at render time).
     * Songs without any word timings degrade to LINE_ONLY highlighting.
     */
    fun Lyrics.toVideoLyricsDocument(
        videoId: String,
        title: String,
        artist: String,
        providerName: String?,
    ): LyricsDocument {
        val sorted = lines.sortedBy { it.startTime }
        val hasWords = sorted.any { !it.words.isNullOrEmpty() }
        val lyricLines =
            sorted.mapIndexed { index, line ->
                val startMs = (line.startTime * 1000.0).roundToLong().coerceAtLeast(0L)
                val words =
                    line.words.orEmpty()
                        .filter { it.text.isNotBlank() }
                        .map { word ->
                            val wStart = (word.startTime * 1000.0).roundToLong().coerceAtLeast(0L)
                            val wEnd = (word.endTime * 1000.0).roundToLong().coerceAtLeast(wStart)
                            LyricWord(text = word.text, startMs = wStart, endMs = wEnd)
                        }
                val endMs =
                    when {
                        words.isNotEmpty() -> words.maxOf { it.endMs }.coerceAtLeast(startMs)
                        index + 1 < sorted.size -> (sorted[index + 1].startTime * 1000.0).roundToLong()
                        else -> startMs + 4_000L
                    }
                LyricLine(
                    startMs = startMs,
                    endMs = endMs.coerceAtLeast(startMs),
                    text = line.text.trim(),
                    words = words,
                )
            }
        return LyricsDocument(
            videoId = videoId,
            title = title,
            artist = artist,
            providerName = providerName,
            granularity = if (hasWords) SyncGranularity.WORD_INTERPOLATED else SyncGranularity.LINE_ONLY,
            lines = lyricLines,
        )
    }
}
