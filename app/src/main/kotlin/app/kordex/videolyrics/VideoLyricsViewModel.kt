/*
 * Kordex — Video Lirik (Vinyl Klasik)
 *
 * Loads everything the studio needs for the currently playing song:
 *  - lyrics through LyricsHelper (the same provider chain Now Playing uses,
 *    BetterLyrics first) and adapts them via BetterLyricsAdapter so word
 *    timings match the Now Playing karaoke highlight exactly;
 *  - artwork bitmap through Coil (same pattern as ShareLyricsPosterDialog);
 *  - an artwork palette via the ported Lyrvo palette extractor;
 *  - an audio source for the exporter: the local media URI for local songs,
 *    otherwise the playback stream URL resolved by YTPlayerUtils (the same
 *    resolver MusicService uses). Export failures degrade to a silent video,
 *    mirroring the Lyrvo exporter's behaviour.
 */

package app.kordex.videolyrics

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.kordex.constants.AudioQuality
import app.kordex.lyrics.LyricsHelper
import app.kordex.models.MediaMetadata
import app.kordex.utils.YTPlayerUtils
import app.kordex.utils.isLocalMediaId
import app.kordex.videolyrics.BetterLyricsAdapter.toVideoLyricsDocument
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.toBitmap
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface VideoLyricsUiState {
    data object Loading : VideoLyricsUiState

    data class Ready(
        val input: VideoLyricsSongInput,
    ) : VideoLyricsUiState

    data object NoLyrics : VideoLyricsUiState

    data class Failed(
        val message: String,
    ) : VideoLyricsUiState
}

@HiltViewModel
class VideoLyricsViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val lyricsHelper: LyricsHelper,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow<VideoLyricsUiState>(VideoLyricsUiState.Loading)
        val uiState: StateFlow<VideoLyricsUiState> = _uiState.asStateFlow()

        private val _exportState = MutableStateFlow<VideoExportState>(VideoExportState.Idle)
        val exportState: StateFlow<VideoExportState> = _exportState.asStateFlow()

        private var loadedSongId: String? = null
        private var loadJob: Job? = null
        private var exportJob: Job? = null
        private var lastExportedFile: File? = null

        fun load(mediaMetadata: MediaMetadata) {
            if (loadedSongId == mediaMetadata.id && _uiState.value !is VideoLyricsUiState.Failed) return
            loadedSongId = mediaMetadata.id
            loadJob?.cancel()
            loadJob =
                viewModelScope.launch {
                    _uiState.value = VideoLyricsUiState.Loading

                    val fetched =
                        runCatching { lyricsHelper.getLyrics(mediaMetadata) }
                            .getOrElse {
                                _uiState.value =
                                    VideoLyricsUiState.Failed(it.message ?: "Gagal memuat lirik")
                                return@launch
                            }
                    if (!fetched.isFound) {
                        _uiState.value = VideoLyricsUiState.NoLyrics
                        return@launch
                    }

                    val model =
                        runCatching { BetterLyricsAdapter.toBetterLyricsModel(fetched.lyrics) }
                            .getOrNull()
                    if (model == null) {
                        _uiState.value = VideoLyricsUiState.NoLyrics
                        return@launch
                    }

                    val artistName = mediaMetadata.artists.joinToString { it.name }
                    val document =
                        model.toVideoLyricsDocument(
                            videoId = mediaMetadata.id,
                            title = mediaMetadata.title,
                            artist = artistName,
                            providerName = fetched.providerName,
                        )

                    val artwork = loadArtworkBitmap(mediaMetadata.thumbnailUrl)
                    val palette =
                        artwork?.let {
                            runCatching {
                                VideoArtworkPaletteExtractor.extractPalette(mediaMetadata.id, it)
                            }.getOrNull()
                        } ?: ArtworkPalette.Default
                    val audioSourceUri = resolveAudioSource(mediaMetadata)

                    _uiState.value =
                        VideoLyricsUiState.Ready(
                            VideoLyricsSongInput(
                                song =
                                    VideoLyricsSong(
                                        title = mediaMetadata.title,
                                        artist = artistName,
                                        durationMs = mediaMetadata.duration.toLong() * 1000L,
                                    ),
                                document = document,
                                audioSourceUri = audioSourceUri,
                                artworkBitmap = artwork,
                                palette = palette,
                                providerName = fetched.providerName,
                            ),
                        )
                }
        }

        fun startExport(config: VideoLyricsConfig) {
            val ready = _uiState.value as? VideoLyricsUiState.Ready ?: return
            if (exportJob?.isActive == true) return
            val input = ready.input
            exportJob =
                viewModelScope.launch {
                    _exportState.value = VideoExportState.Rendering(0f, "Menyiapkan...")
                    val result =
                        VideoLyricsMp4Exporter.exportMp4(
                            context = context,
                            track = input.song,
                            document = input.document,
                            config = config,
                            audioSourceUri = input.audioSourceUri,
                            artworkBitmap = input.artworkBitmap,
                            palette = input.palette,
                            syncOffsetMs = 0L,
                            onProgress = { fraction, stage ->
                                _exportState.value = VideoExportState.Rendering(fraction, stage)
                            },
                        )
                    result.fold(
                        onSuccess = { exportResult ->
                            lastExportedFile = exportResult.file
                            _exportState.value =
                                VideoExportState.Completed(
                                    filePath = exportResult.file.absolutePath,
                                    durationMs = exportResult.durationMs,
                                    hasAudio = exportResult.hasAudio,
                                )
                        },
                        onFailure = { error ->
                            _exportState.value =
                                VideoExportState.Failed(error.message ?: "Ekspor gagal")
                        },
                    )
                }
        }

        fun cancelExport() {
            exportJob?.cancel()
            exportJob = null
            _exportState.value = VideoExportState.Idle
        }

        fun resetExport() {
            if (exportJob?.isActive == true) return
            _exportState.value = VideoExportState.Idle
        }

        /** Saves the last exported MP4 into the gallery (Movies/Kordex). Returns true on success. */
        fun saveToGallery(): Boolean {
            val completed = _exportState.value as? VideoExportState.Completed ?: return false
            val file = lastExportedFile ?: File(completed.filePath)
            val uri = VideoLyricsMp4Exporter.saveVideoToGallery(context, file)
            if (uri != null) {
                _exportState.value = completed.copy(savedToGallery = true)
            }
            return uri != null
        }

        fun shareIntent(): Intent? {
            val completed = _exportState.value as? VideoExportState.Completed ?: return null
            val file = lastExportedFile ?: File(completed.filePath)
            if (!file.exists()) return null
            return VideoLyricsMp4Exporter.createShareVideoIntent(context, file)
        }

        private suspend fun loadArtworkBitmap(url: String?): Bitmap? {
            if (url.isNullOrBlank()) return null
            return runCatching {
                val request =
                    ImageRequest
                        .Builder(context)
                        .data(url)
                        .allowHardware(false)
                        .size(800)
                        .build()
                context.imageLoader.execute(request).image?.toBitmap()
            }.getOrNull()
        }

        private suspend fun resolveAudioSource(mediaMetadata: MediaMetadata): String? {
            // Local songs: the media id itself is the content/file URI (see isLocalMediaId).
            if (mediaMetadata.id.isLocalMediaId()) return mediaMetadata.id
            // Streamed songs: resolve the same direct stream URL playback uses.
            val connectivityManager =
                context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return null
            return runCatching {
                YTPlayerUtils
                    .playerResponseForPlayback(
                        videoId = mediaMetadata.id,
                        playlistId = null,
                        audioQuality = AudioQuality.AUTO,
                        connectivityManager = connectivityManager,
                    ).getOrNull()
                    ?.streamUrl
            }.getOrNull()
        }
    }
