/*
 * Kordex — Video Lirik (Vinyl Klasik)
 *
 * Loads everything the studio needs for the currently playing song:
 *  - lyrics through LyricsHelper (the same provider chain Now Playing uses,
 *    BetterLyrics first) and adapts them via BetterLyricsAdapter so word
 *    timings match the Now Playing karaoke highlight exactly;
 *  - artwork bitmap through Coil (same pattern as ShareLyricsPosterDialog);
 *  - an artwork palette via the ported Lyrvo palette extractor;
 *  - an audio source for the exporter: the local media URI for local songs;
 *    for streamed songs, the bytes of the ⋮-menu download when the song is
 *    fully present in the shared @DownloadCache (copied out of the media3
 *    cache into a temp file — the same cache DownloadUtil fills, so an
 *    already-downloaded song is never re-downloaded); otherwise the playback
 *    stream URL resolved by YTPlayerUtils (the same resolver MusicService
 *    uses). Export failures degrade to a silent video, mirroring the Lyrvo
 *    exporter's behaviour.
 */

package app.kordex.videolyrics

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import app.kordex.constants.AudioQuality
import app.kordex.di.DownloadCache
import app.kordex.lyrics.LyricsHelper
import app.kordex.models.MediaMetadata
import app.kordex.utils.YTPlayerUtils
import app.kordex.utils.isLocalMediaId
import app.kordex.videolyrics.BetterLyricsAdapter.toVideoLyricsDocument
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/**
 * Builds the studio-preview [MediaItem] from a value produced by
 * [VideoLyricsViewModel.resolveAudioSource] (carried to the studio as
 * [VideoLyricsSongInput.audioSourceUri], i.e. exactly the source the exporter
 * receives). That resolver returns three different shapes, one per branch:
 *  - local songs: the media id itself, already a `content://` / `file://` /
 *    `android.resource://` URI string (see `isLocalMediaId`) — parse as-is;
 *  - downloaded songs: `extractDownloadedAudio` returns `File.absolutePath`,
 *    a plain filesystem path with no scheme — wrap it with [Uri.fromFile]
 *    (`Uri.parse` would treat it as a relative URI and playback would fail);
 *  - streamed songs: the direct `http(s)://` stream URL — parse as-is.
 * This mirrors the exporter's own distinction in reverse: it hands
 * content/file URIs to MediaExtractor via `Uri.parse` and everything else as
 * a raw path/URL string.
 */
internal fun videoLyricsPreviewMediaItem(audioSourceUri: String): MediaItem {
    val source = audioSourceUri.trim()
    val uri =
        if (source.startsWith("/")) {
            Uri.fromFile(File(source))
        } else {
            Uri.parse(source)
        }
    return MediaItem
        .Builder()
        .setUri(uri)
        .build()
}

@HiltViewModel
class VideoLyricsViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val lyricsHelper: LyricsHelper,
        @DownloadCache private val downloadCache: Cache,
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
            // Downloaded songs: reuse the ⋮-menu download cache (the @DownloadCache
            // SimpleCache that DownloadUtil fills) instead of re-resolving a stream.
            extractDownloadedAudio(mediaMetadata.id)?.let { return it.absolutePath }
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

        /**
         * Copies a fully downloaded song out of the shared download cache into a
         * plain temp file the exporter can feed to MediaExtractor.
         *
         * Presence uses the exact check MusicService uses to route playback to the
         * download cache: a known content length that is fully cached under the
         * mediaId key. The read itself goes through a cache-only CacheDataSource
         * (same factory shape as MusicService's downloadedFactory — no upstream, no
         * cache writes), so a song that is not completely cached fails fast and the
         * caller falls back to the stream URL instead of touching the network here.
         */
        private suspend fun extractDownloadedAudio(mediaId: String): File? =
            withContext(Dispatchers.IO) {
                runCatching {
                    val contentLength =
                        ContentMetadata.getContentLength(downloadCache.getContentMetadata(mediaId))
                    if (contentLength <= 0L || !downloadCache.isCached(mediaId, 0L, contentLength)) {
                        return@runCatching null
                    }

                    val exportDir = File(context.cacheDir, "lyric_videos").apply { mkdirs() }
                    val safeId = mediaId.replace(Regex("[^A-Za-z0-9_-]"), "_")
                    val outFile = File(exportDir, "cache_audio_$safeId.bin")
                    if (outFile.isFile && outFile.length() == contentLength) return@runCatching outFile

                    val dataSource =
                        CacheDataSource
                            .Factory()
                            .setCache(downloadCache)
                            .setCacheWriteDataSinkFactory(null)
                            .createDataSource()
                    // Playback addresses cached content by mediaId for both uri and key
                    // (see Song.toMediaItem: setUri(id) + setCustomCacheKey(id)).
                    val dataSpec =
                        DataSpec
                            .Builder()
                            .setUri(mediaId.toUri())
                            .setKey(mediaId)
                            .setLength(contentLength)
                            .build()
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    dataSource.open(dataSpec)
                    try {
                        outFile.outputStream().buffered().use { output ->
                            while (true) {
                                val read = dataSource.read(buffer, 0, buffer.size)
                                if (read == C.RESULT_END_OF_INPUT) break
                                output.write(buffer, 0, read)
                                copied += read
                            }
                        }
                    } finally {
                        dataSource.close()
                    }
                    if (copied == contentLength) {
                        outFile
                    } else {
                        outFile.delete()
                        null
                    }
                }.getOrNull()
            }
    }
