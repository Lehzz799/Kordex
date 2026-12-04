/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.overlay

import app.kordex.videolyrics.LyricsDocument
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class OverlayQueueItem(
    val queueIndex: Int,
    val mediaId: String,
    val title: String,
    val artist: String,
)

data class KordexOverlaySnapshot(
    val isAppInForeground: Boolean = true,
    val hasActiveMedia: Boolean = false,
    val isPlaying: Boolean = false,
    val mediaId: String? = null,
    val trackTitle: String = "",
    val artist: String = "",
    val artworkUrl: String? = null,
    val currentLyricLine: String = "",
    val nextLyricLine: String = "",
    /** Full word-timed lyrics for the current song (lock-screen lyrics); null when unavailable. */
    val lyricsDocument: LyricsDocument? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val upNext: List<OverlayQueueItem> = emptyList(),
)

object KordexOverlayStateHolder {
    private val _state = MutableStateFlow(KordexOverlaySnapshot())
    val state: StateFlow<KordexOverlaySnapshot> = _state.asStateFlow()

    fun setAppForeground(inForeground: Boolean) {
        _state.update { current ->
            if (current.isAppInForeground == inForeground) current else current.copy(isAppInForeground = inForeground)
        }
    }

    fun updatePlayback(
        hasActiveMedia: Boolean,
        isPlaying: Boolean,
        mediaId: String?,
        trackTitle: String,
        artist: String,
        artworkUrl: String?,
        positionMs: Long,
        durationMs: Long,
        upNext: List<OverlayQueueItem>,
    ) {
        _state.update { current ->
            current.copy(
                hasActiveMedia = hasActiveMedia,
                isPlaying = isPlaying,
                mediaId = mediaId,
                trackTitle = trackTitle,
                artist = artist,
                artworkUrl = artworkUrl,
                positionMs = positionMs,
                durationMs = durationMs,
                upNext = upNext,
            )
        }
    }

    fun updateLyrics(
        currentLine: String,
        nextLine: String,
    ) {
        _state.update { current ->
            if (current.currentLyricLine == currentLine && current.nextLyricLine == nextLine) {
                current
            } else {
                current.copy(
                    currentLyricLine = currentLine,
                    nextLyricLine = nextLine,
                )
            }
        }
    }

    fun clearLyrics() {
        updateLyrics("", "")
    }

    fun updateLyricsDocument(document: LyricsDocument?) {
        _state.update { current ->
            if (current.lyricsDocument == document) current else current.copy(lyricsDocument = document)
        }
    }
}
