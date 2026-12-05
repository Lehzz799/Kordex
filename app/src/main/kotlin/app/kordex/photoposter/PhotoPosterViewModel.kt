/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * ViewModel for the Poster Foto studio. The studio is opened from a
 * LOCAL playlist (route photo_poster_studio/{playlistId}); the flow is:
 *   pick 3..5 songs from that playlist -> pick a photo -> pipeline:
 *   decode (PhotoPosterBitmapLoader) -> ML Kit subject segmentation
 *   (SubjectSegmenter) -> background inpainting (BackgroundInpainter,
 *   Dispatchers.Default) -> render assets + a PosterProject whose cards
 *   are the picked songs, in pick order.
 *
 * Playlist songs come from MusicDatabase.playlistSongs — the same DAO
 * query LocalPlaylistViewModel is built on — mapped to PosterSong at
 * this boundary via PlaylistSong.song (the Room Song relation model).
 * If segmentation (or the inpainting after it) fails — ML Kit's beta
 * subject segmentation is unreliable on some devices, e.g. Android 10 —
 * processing does NOT fail: the poster is built in an honest fallback
 * mode (original photo as the full background, no subject cutout, no
 * inpainting; [PosterProject.subjectCutoutAvailable] = false) and the
 * editor shows a notice saying so. No fake cutout is ever fabricated.
 * Every processing stage logs its failures to Logcat under the
 * "PhotoPoster" tag with the stage name; the UI only ever shows clean
 * Indonesian messages.
 *
 * The editor's add-card picker draws from the same playlist's songs
 * (excluding songs already on cards); removal keeps at least
 * [PosterProject.MIN_CARDS] cards.
 */

package app.kordex.photoposter

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.kordex.db.MusicDatabase
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface PhotoPosterUiState {
    /** The playlist's songs are still loading — show a spinner. */
    data object LoadingSongs : PhotoPosterUiState

    /**
     * First step: pick [PosterProject.MIN_CARDS]..[PosterProject.MAX_CARDS]
     * songs from the playlist. [songs] is every song in the playlist (in
     * playlist order); [selectedIds] holds the picked song ids in pick
     * order — that order becomes the card order.
     */
    data class PickSongs(
        val songs: List<PosterSong>,
        val selectedIds: List<String>,
    ) : PhotoPosterUiState

    /** Songs confirmed, no photo chosen yet — show the photo picker prompt. */
    data object NeedPhoto : PhotoPosterUiState

    /** Decode / segmentation / inpainting is running; [stageText] says which step. */
    data class Processing(
        val stageText: String,
    ) : PhotoPosterUiState

    data class Ready(
        val project: PosterProject,
    ) : PhotoPosterUiState

    data class Failed(
        val message: String,
    ) : PhotoPosterUiState
}

sealed interface PhotoPosterExportState {
    data object Idle : PhotoPosterExportState

    data class Rendering(
        val progress: Float,
        val stageText: String,
    ) : PhotoPosterExportState

    data class Completed(
        val filePath: String,
        val isLive: Boolean,
        val mimeType: String,
        val savedToGallery: Boolean = false,
    ) : PhotoPosterExportState

    data class Failed(
        val message: String,
    ) : PhotoPosterExportState
}

@HiltViewModel
class PhotoPosterViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        /** The local playlist this studio session builds a poster from. */
        val playlistId: String = savedStateHandle.get<String>("playlistId")!!

        private val _uiState = MutableStateFlow<PhotoPosterUiState>(PhotoPosterUiState.LoadingSongs)
        val uiState: StateFlow<PhotoPosterUiState> = _uiState.asStateFlow()

        private val _exportState = MutableStateFlow<PhotoPosterExportState>(PhotoPosterExportState.Idle)
        val exportState: StateFlow<PhotoPosterExportState> = _exportState.asStateFlow()

        private val _previewBitmap = MutableStateFlow<Bitmap?>(null)
        val previewBitmap: StateFlow<Bitmap?> = _previewBitmap.asStateFlow()

        private val _pickerSongs = MutableStateFlow<List<PosterSong>>(emptyList())
        val pickerSongs: StateFlow<List<PosterSong>> = _pickerSongs.asStateFlow()

        /** Every song in the playlist, in playlist order (deduped by id). */
        private var playlistSongs: List<PosterSong> = emptyList()

        /** The songs confirmed in the picker step, in pick order. */
        private var selectedSongs: List<PosterSong> = emptyList()

        private var processJob: Job? = null
        private var previewJob: Job? = null
        private var renderJob: Job? = null
        private var exportJob: Job? = null

        private var assets: PhotoPosterRenderAssets? = null
        private var renderer: PhotoPosterRenderer? = null
        private val segmenter = SubjectSegmenter(context)

        @Volatile
        private var liveFrameRendering = false

        init {
            loadPlaylistSongs()
        }

        private fun loadPlaylistSongs() {
            viewModelScope.launch {
                val songs =
                    runCatching {
                        database
                            .playlistSongs(playlistId)
                            .first()
                            .map { it.song.toPosterSong() }
                            .distinctBy { it.id }
                    }.getOrElse { error ->
                        Log.e(TAG, "playlist songs load failed", error)
                        emptyList()
                    }
                playlistSongs = songs
                _pickerSongs.value = songs
                _uiState.value =
                    PhotoPosterUiState.PickSongs(songs = songs, selectedIds = emptyList())
            }
        }

        /** Checkbox toggle in the song picker step; a 6th pick is ignored. */
        fun toggleSongSelection(song: PosterSong) {
            val state = _uiState.value as? PhotoPosterUiState.PickSongs ?: return
            val selected =
                if (song.id in state.selectedIds) {
                    state.selectedIds - song.id
                } else {
                    if (state.selectedIds.size >= PosterProject.MAX_CARDS) return
                    state.selectedIds + song.id
                }
            _uiState.value = state.copy(selectedIds = selected)
        }

        /** "Lanjut" in the song picker step — enabled at >= MIN_CARDS picks. */
        fun confirmSongSelection() {
            val state = _uiState.value as? PhotoPosterUiState.PickSongs ?: return
            if (state.selectedIds.size !in PosterProject.MIN_CARDS..PosterProject.MAX_CARDS) return
            val byId = state.songs.associateBy { it.id }
            selectedSongs = state.selectedIds.mapNotNull { byId[it] }
            if (selectedSongs.size !in PosterProject.MIN_CARDS..PosterProject.MAX_CARDS) return
            _uiState.value = PhotoPosterUiState.NeedPhoto
        }

        fun onPhotoPicked(uriString: String) {
            if (selectedSongs.size !in PosterProject.MIN_CARDS..PosterProject.MAX_CARDS) return
            startProcessing(uriString)
        }

        private fun startProcessing(uriString: String) {
            processJob?.cancel()
            processJob =
                viewModelScope.launch {
                    _exportState.value = PhotoPosterExportState.Idle
                    try {
                        // -- Stage 1: decode --------------------------------
                        _uiState.value = PhotoPosterUiState.Processing("Membaca foto...")
                        val photo =
                            try {
                                PhotoPosterBitmapLoader.decodePhoto(context, uriString)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                Log.e(TAG, "decode stage failed", t)
                                null
                            }
                        if (photo == null) {
                            _uiState.value =
                                PhotoPosterUiState.Failed(
                                    "Foto tidak bisa dibaca. Coba pilih foto lain.",
                                )
                            return@launch
                        }

                        // -- Stage 2: subject segmentation ------------------
                        // ANY failure here (typed ML Kit error, a refine()
                        // failure, even an Error) degrades to the no-cutout
                        // fallback below instead of failing the poster:
                        // segmentation is an enhancement, not a requirement,
                        // and the beta library is unreliable on some
                        // devices. The failure is logged with its stage.
                        _uiState.value =
                            PhotoPosterUiState.Processing("Memisahkan subjek foto...")
                        var segmentation: SegmentationResult? = null
                        var segmentationFallback = false
                        try {
                            segmentation = segmenter.segment(photo)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            Log.e(
                                TAG,
                                "segmentation stage failed; degrading to no-cutout fallback",
                                t,
                            )
                            segmentationFallback = true
                        }

                        // -- Stage 3: background inpainting -----------------
                        // Primary path only (segmentation succeeded). ANY
                        // failure — including OutOfMemoryError from the
                        // Telea fill on a low-RAM device — degrades to the
                        // same fallback: original photo as the background,
                        // no cutout layer, no inpainting.
                        var background: Bitmap = photo
                        var cutout: Bitmap? = null
                        val seg = segmentation
                        if (seg != null) {
                            _uiState.value =
                                PhotoPosterUiState.Processing("Mengisi latar belakang...")
                            try {
                                background =
                                    withContext(Dispatchers.Default) {
                                        BackgroundInpainter.inpaint(photo, seg.maskBitmap)
                                    }
                                cutout = seg.cutoutBitmap
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                Log.e(
                                    TAG,
                                    "inpainting stage failed; degrading to no-cutout fallback",
                                    t,
                                )
                                segmentationFallback = true
                                background = photo
                                cutout = null
                            }
                        }

                        // The cards are exactly the songs confirmed in
                        // the picker step, in pick order — the picker
                        // already enforced MIN_CARDS..MAX_CARDS, so the
                        // factory's require cannot trip from a valid flow;
                        // the catch stays as an honest safety net.
                        val project =
                            try {
                                PhotoPosterFactory.newProject(
                                    photoUri = uriString,
                                    songs = selectedSongs,
                                    mode = PosterMode.PHOTO,
                                    subjectCutoutAvailable = !segmentationFallback,
                                )
                            } catch (e: IllegalArgumentException) {
                                Log.e(TAG, "project creation rejected the picked songs", e)
                                _uiState.value =
                                    PhotoPosterUiState.Failed(
                                        "Poster butuh ${PosterProject.MIN_CARDS}–${PosterProject.MAX_CARDS} lagu, " +
                                            "tapi pilihan lagu nggak valid. Coba pilih lagi ya.",
                                    )
                                return@launch
                            }

                        _uiState.value =
                            PhotoPosterUiState.Processing("Memuat sampul lagu...")
                        val artwork = PhotoPosterBitmapLoader.loadArtworkMap(context, project)

                        assets =
                            PhotoPosterRenderAssets(
                                backgroundBitmap = background,
                                cutoutBitmap = cutout,
                                artworkBySongId = artwork,
                            )
                        _uiState.value = PhotoPosterUiState.Ready(project)
                        renderPreviewNow(timeMs = 0L)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SubjectSegmentationException) {
                        // Safety net only: segmentation failures are handled
                        // per-stage above (fallback mode), so this should be
                        // unreachable in practice.
                        Log.e(TAG, "segmentation exception escaped stage handling", e)
                        _uiState.value =
                            PhotoPosterUiState.Failed(segmentationMessage(e))
                    } catch (e: Exception) {
                        // Never surface a raw exception message (e.g. an ML Kit
                        // NPE's) — the user gets a clean, generic explanation.
                        Log.e(TAG, "processing failed outside a guarded stage", e)
                        _uiState.value =
                            PhotoPosterUiState.Failed(
                                "Gagal memproses foto. Coba foto lain atau coba lagi.",
                            )
                    }
                }
        }

        private fun segmentationMessage(e: SubjectSegmentationException): String =
            when (e.kind) {
                SegmentationErrorKind.MODEL_NOT_READY ->
                    "Model segmentasi belum siap di perangkat ini. " +
                        "Modelnya diunduh Google Play services di latar belakang — " +
                        "tunggu sebentar lalu coba lagi."
                SegmentationErrorKind.NO_SUBJECT_FOUND ->
                    "Tidak ada subjek yang terdeteksi di foto ini. " +
                        "Coba foto dengan subjek yang lebih jelas di depan latar."
                SegmentationErrorKind.INVALID_INPUT ->
                    "Foto ini tidak valid untuk segmentasi. Coba pilih foto lain."
                SegmentationErrorKind.SEGMENTATION_FAILED ->
                    "Segmentasi subjek gagal. Coba lagi dengan foto lain."
            }

        // -- Editing ---------------------------------------------------------

        private fun updateProject(transform: (PosterProject) -> PosterProject) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            _uiState.value = PhotoPosterUiState.Ready(transform(ready.project))
        }

        fun setMode(mode: PosterMode) {
            updateProject { it.copy(mode = mode) }
            renderPreviewNow(timeMs = 0L)
        }

        /** Drag update for a card centre (normalised). Preview render is debounced. */
        fun moveCard(index: Int, x: Float, y: Float) {
            updateProject { project ->
                if (index !in project.cards.indices) return@updateProject project
                val cards =
                    project.cards.mapIndexed { i, card ->
                        if (i == index) {
                            card.copy(
                                x = x.coerceIn(0.05f, 0.95f),
                                y = y.coerceIn(0.03f, 0.97f),
                            )
                        } else {
                            card
                        }
                    }
                project.copy(cards = cards)
            }
            schedulePreviewRender()
        }

        /** Drag update for a sparkle centre (normalised). Preview render is debounced. */
        fun moveSparkle(index: Int, x: Float, y: Float) {
            updateProject { project ->
                if (index !in project.sparkles.indices) return@updateProject project
                val sparkles =
                    project.sparkles.mapIndexed { i, sparkle ->
                        if (i == index) {
                            sparkle.copy(
                                x = x.coerceIn(0.02f, 0.98f),
                                y = y.coerceIn(0.02f, 0.98f),
                            )
                        } else {
                            sparkle
                        }
                    }
                project.copy(sparkles = sparkles)
            }
            schedulePreviewRender()
        }

        fun onDragEnd() {
            renderPreviewNow(timeMs = 0L)
        }

        fun addCard(song: PosterSong) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            if (ready.project.cards.size >= PosterProject.MAX_CARDS) return
            if (ready.project.cards.any { it.song.id == song.id }) return
            val newSize = ready.project.cards.size + 1
            val (x, y) = PhotoPosterFactory.defaultCardPositions(newSize).last()
            val card = PosterCardState(song = song, x = x, y = y, progress = 0f)
            updateProject { it.copy(cards = it.cards + card) }
            // Load the new card's artwork, then re-render.
            viewModelScope.launch {
                val bitmap = PhotoPosterBitmapLoader.loadArtwork(context, song.artworkRef)
                val current = assets ?: return@launch
                assets = current.copy(artworkBySongId = current.artworkBySongId + (song.id to bitmap))
                renderPreviewNow(timeMs = 0L)
            }
            renderPreviewNow(timeMs = 0L)
        }

        fun removeCard(index: Int) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            if (ready.project.cards.size <= PosterProject.MIN_CARDS || index !in ready.project.cards.indices) return
            updateProject { project ->
                project.copy(cards = project.cards.filterIndexed { i, _ -> i != index })
            }
            renderPreviewNow(timeMs = 0L)
        }

        // -- Editor add-card picker --------------------------------------------
        // Source is the SAME playlist the studio was opened from, minus the
        // songs already on cards (the dialog re-reads this on every open).

        fun loadPickerSongs() {
            val ready = _uiState.value as? PhotoPosterUiState.Ready
            if (ready == null) {
                _pickerSongs.value = playlistSongs
                return
            }
            val inCards = ready.project.cards.map { it.song.id }.toSet()
            _pickerSongs.value = playlistSongs.filter { it.id !in inCards }
        }

        // -- Preview -----------------------------------------------------------

        private fun previewSize(project: PosterProject): Pair<Int, Int> =
            if (project.mode == PosterMode.LIVE) {
                // Animated live preview runs at a smaller size so the frame
                // loop stays cheap; exports always use full 1080x1920 assets.
                PREVIEW_LIVE_WIDTH to PREVIEW_LIVE_HEIGHT
            } else {
                PREVIEW_WIDTH to PREVIEW_HEIGHT
            }

        private fun schedulePreviewRender() {
            previewJob?.cancel()
            previewJob =
                viewModelScope.launch {
                    delay(PREVIEW_DEBOUNCE_MS)
                    renderPreviewNow(timeMs = 0L)
                }
        }

        fun renderPreviewNow(timeMs: Long) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            val currentAssets = assets ?: return
            // The renderer is single-instance stateful (glass backdrop cache):
            // never let two preview renders run on it at the same time.
            renderJob?.cancel()
            renderJob =
                viewModelScope.launch {
                val rendered =
                    withContext(Dispatchers.Default) {
                        val r = renderer ?: PhotoPosterRenderer(context).also { renderer = it }
                        val (w, h) = previewSize(ready.project)
                        r.renderToBitmap(ready.project, currentAssets, timeMs = timeMs, width = w, height = h)
                    }
                val old = _previewBitmap.value
                _previewBitmap.value = rendered
                if (old != null && old !== rendered && !old.isRecycled) old.recycle()
            }
        }

        /**
         * One LIVE-preview frame. Frames are dropped (not queued) while a
         * previous frame is still rendering, so the loop in the screen can
         * tick freely without piling up renders.
         */
        fun renderLiveFrame(timeMs: Long) {
            if (liveFrameRendering) return
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            if (ready.project.mode != PosterMode.LIVE) return
            val currentAssets = assets ?: return
            liveFrameRendering = true
            viewModelScope.launch {
                try {
                    val rendered =
                        withContext(Dispatchers.Default) {
                            val r = renderer ?: PhotoPosterRenderer(context).also { renderer = it }
                            val (w, h) = previewSize(ready.project)
                            r.renderToBitmap(ready.project, currentAssets, timeMs = timeMs, width = w, height = h)
                        }
                    val old = _previewBitmap.value
                    _previewBitmap.value = rendered
                    if (old != null && old !== rendered && !old.isRecycled) old.recycle()
                } finally {
                    liveFrameRendering = false
                }
            }
        }

        // -- Export --------------------------------------------------------------

        fun startExport() {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            val currentAssets = assets ?: return
            if (exportJob?.isActive == true) return
            val project = ready.project
            exportJob =
                viewModelScope.launch {
                    _exportState.value = PhotoPosterExportState.Rendering(0f, "Menyiapkan...")
                    if (project.mode == PosterMode.PHOTO) {
                        val result =
                            PhotoPosterExporter.exportStill(
                                context = context,
                                project = project,
                                assets = currentAssets,
                                format = StillImageFormat.PNG,
                            )
                        result.fold(
                            onSuccess = { file ->
                                _exportState.value =
                                    PhotoPosterExportState.Completed(
                                        filePath = file.absolutePath,
                                        isLive = false,
                                        mimeType = StillImageFormat.PNG.mimeType,
                                    )
                            },
                            onFailure = {
                                _exportState.value =
                                    PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                            },
                        )
                    } else {
                        val result =
                            PhotoPosterExporter.exportLive(
                                context = context,
                                project = project,
                                assets = currentAssets,
                                durationMs = PhotoPosterExporter.DEFAULT_LIVE_DURATION_MS,
                                onProgress = { fraction, stage ->
                                    _exportState.value =
                                        PhotoPosterExportState.Rendering(fraction, stage)
                                },
                            )
                        result.fold(
                            onSuccess = { liveResult ->
                                _exportState.value =
                                    PhotoPosterExportState.Completed(
                                        filePath = liveResult.file.absolutePath,
                                        isLive = true,
                                        mimeType = "video/mp4",
                                    )
                            },
                            onFailure = {
                                _exportState.value =
                                    PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                            },
                        )
                    }
                }
        }

        fun cancelExport() {
            exportJob?.cancel()
            exportJob = null
            _exportState.value = PhotoPosterExportState.Idle
        }

        fun resetExport() {
            if (exportJob?.isActive == true) return
            _exportState.value = PhotoPosterExportState.Idle
        }

        /** Saves the exported file into the gallery (Pictures/Kordex or Movies/Kordex). */
        fun saveToGallery(): Boolean {
            val completed = _exportState.value as? PhotoPosterExportState.Completed ?: return false
            val file = File(completed.filePath)
            val uri =
                if (completed.isLive) {
                    PhotoPosterExporter.saveLiveToGallery(context, file)
                } else {
                    PhotoPosterExporter.saveStillToGallery(context, file, StillImageFormat.PNG)
                }
            if (uri != null) {
                _exportState.value = completed.copy(savedToGallery = true)
            }
            return uri != null
        }

        fun shareIntent(): Intent? {
            val completed = _exportState.value as? PhotoPosterExportState.Completed ?: return null
            val file = File(completed.filePath)
            if (!file.exists()) return null
            return PhotoPosterExporter.createShareIntent(context, file, completed.mimeType)
        }

        override fun onCleared() {
            segmenter.close()
            renderer?.release()
            renderer = null
            super.onCleared()
        }

        companion object {
            /** Logcat tag for every Poster Foto pipeline stage failure. */
            private const val TAG: String = "PhotoPoster"

            const val PREVIEW_WIDTH: Int = 540
            const val PREVIEW_HEIGHT: Int = 960
            const val PREVIEW_LIVE_WIDTH: Int = 360
            const val PREVIEW_LIVE_HEIGHT: Int = 640
            private const val PREVIEW_DEBOUNCE_MS: Long = 90L
        }
    }
