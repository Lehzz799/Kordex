/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * ViewModel for the Poster Foto studio. The studio is opened from a
 * LOCAL playlist (route photo_poster_studio/{playlistId}); the flow is:
 *   pick 3..5 songs from that playlist -> pick a photo -> pipeline:
 *   decode (PhotoLoader) -> MODNet person cut-out (PersonCutout, ONNX,
 *   model bundled in assets) -> build a PosterDoc (ORBIT layout) ->
 *   load card artwork (Coil) -> editor.
 *
 * The rendering engine (PosterDoc, PosterRenderer/PosterScene,
 * PersonCutout, PosterMotion, PosterVideoJob, MotionPhoto) is adapted
 * from Auvalys 5.0.0 (GPLv3) by DAPZ.DEV — see
 * assets/licenses/auvalys-NOTICE.txt. The person layer is locked over
 * the original photo exactly as the engine draws it; there is no
 * inpainting. If the cut-out cannot run (no person in the photo, an
 * unsupported device, OOM), processing does NOT fail: the poster is
 * built without a person layer and the editor shows an honest notice.
 * No fake cut-out is ever fabricated.
 *
 * Playlist songs come from MusicDatabase.playlistSongs — the same DAO
 * query LocalPlaylistViewModel is built on — mapped to the engine's
 * PosterSong at this boundary (see PosterSongBridge).
 *
 * Exports: Picture (PNG/JPEG at 1080x1920), Video (MP4 loop of
 * 8/10/12/15 s via PosterVideoJob + Media3 Transformer, WITH a song
 * segment as AAC audio when the chosen song is a local file whose id
 * is its content/file Uri; otherwise the export is silent and the
 * sound option is disabled in the sheet), and Motion Photo (a true
 * Google Motion Photo 1.0 *.MP.jpg: the JPEG still with the same loop
 * MP4 embedded).
 */

package app.kordex.photoposter

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.kordex.db.MusicDatabase
import app.kordex.photoposter.cutout.CutoutProblem
import app.kordex.photoposter.cutout.PersonCutout
import app.kordex.photoposter.export.MotionPhoto
import app.kordex.photoposter.export.PosterVideoJob
import app.kordex.photoposter.export.VideoQuality
import app.kordex.photoposter.motion.MotionPreview
import app.kordex.photoposter.render.CardFonts
import app.kordex.photoposter.render.CoverColors
import app.kordex.photoposter.render.PhotoLayer
import app.kordex.photoposter.render.PosterRenderer
import app.kordex.photoposter.render.RenderInput
import app.kordex.photoposter.render.SceneMode
import app.kordex.utils.isLocalMediaId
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface PhotoPosterUiState {
    /** The playlist's songs are still loading — show a spinner. */
    data object LoadingSongs : PhotoPosterUiState

    /**
     * First step: pick [POSTER_MIN_SONGS]..[POSTER_MAX_SONGS] songs from
     * the playlist. [songs] is every song in the playlist (in playlist
     * order); [selectedIds] holds the picked song ids in pick order —
     * that order becomes the card order.
     */
    data class PickSongs(
        val songs: List<PosterSong>,
        val selectedIds: List<String>,
    ) : PhotoPosterUiState

    /** Songs confirmed, no photo chosen yet — show the photo picker prompt. */
    data object NeedPhoto : PhotoPosterUiState

    /** Decode / cut-out is running; [stageText] says which step. */
    data class Processing(
        val stageText: String,
    ) : PhotoPosterUiState

    data class Ready(
        val doc: PosterDoc,
        /** Honest notice about the cut-out, or null when it worked fully. */
        val cutoutNotice: String? = null,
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
        val output: MotionOutput,
        val mimeType: String,
        val savedToGallery: Boolean = false,
    ) : PhotoPosterExportState

    data class Failed(
        val message: String,
    ) : PhotoPosterExportState
}

/** What the export sheet asks for; [soundSongIndex] indexes [PosterDoc.songs]. */
data class PosterExportRequest(
    val output: MotionOutput,
    val format: ExportFormat = ExportFormat.PNG,
    val lengthSec: Int = 10,
    val sound: Boolean = true,
    val soundSongIndex: Int = 0,
)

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

        /** True while the editor shows the animated (motion) preview. */
        private val _livePreview = MutableStateFlow(false)
        val livePreview: StateFlow<Boolean> = _livePreview.asStateFlow()

        /** Every song in the playlist, in playlist order (deduped by id). */
        private var playlistSongs: List<PosterSong> = emptyList()

        /** The songs confirmed in the picker step, in pick order. */
        private var selectedSongs: List<PosterSong> = emptyList()

        // -- Engine assets for the current photo -------------------------

        private var fullPhoto: Bitmap? = null
        private var fullMask: Bitmap? = null
        private var personBox: RectF? = null
        private var highlights: List<app.kordex.photoposter.render.Highlight> = emptyList()
        private var previewPhoto: Bitmap? = null
        private var previewMask: Bitmap? = null
        private var previewPerson: Bitmap? = null

        /** Artwork bitmaps by song id (null = no artwork / failed to load). */
        private val coverCache = mutableMapOf<String, Bitmap?>()
        private var coverColors: CoverColors = CoverColors.of(emptyList())
        private var watermark: Bitmap? = null

        private val fonts: CardFonts by lazy {
            CardFonts(
                bold = Typeface.create("sans-serif", Typeface.BOLD),
                medium = Typeface.create("sans-serif-medium", Typeface.NORMAL),
                semibold = Typeface.create("sans-serif-medium", Typeface.BOLD),
                extraBold = Typeface.create("sans-serif-black", Typeface.NORMAL),
            )
        }

        /** Still/preview renderer (its own instance; the motion preview has another). */
        private val renderer = PosterRenderer()
        private var motionPreview: MotionPreview? = null

        /** Serialises every render on [renderer] (it is not thread-safe). */
        private val renderMutex = Mutex()

        private var processJob: Job? = null
        private var previewJob: Job? = null
        private var exportJob: Job? = null
        private var videoJob: PosterVideoJob? = null
        private var cutoutCancel: PersonCutout.Cancel? = null

        /** True when the current preview bitmap is owned by the motion preview's buffer pool. */
        private var previewFromMotion = false

        init {
            // A leftover cut-out crash marker means the previous process died inside ONNX inference:
            // latch the lightweight cut-out profile for this phone before anything runs the network.
            PersonCutout.consumeCrashMarker(context)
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
                    if (state.selectedIds.size >= POSTER_MAX_SONGS) return
                    state.selectedIds + song.id
                }
            _uiState.value = state.copy(selectedIds = selected)
        }

        /** "Lanjut" in the song picker step — enabled at >= POSTER_MIN_SONGS picks. */
        fun confirmSongSelection() {
            val state = _uiState.value as? PhotoPosterUiState.PickSongs ?: return
            if (state.selectedIds.size !in POSTER_MIN_SONGS..POSTER_MAX_SONGS) return
            val byId = state.songs.associateBy { it.id }
            selectedSongs = state.selectedIds.mapNotNull { byId[it] }
            if (selectedSongs.size !in POSTER_MIN_SONGS..POSTER_MAX_SONGS) return
            _uiState.value = PhotoPosterUiState.NeedPhoto
        }

        fun onPhotoPicked(uriString: String) {
            if (selectedSongs.size !in POSTER_MIN_SONGS..POSTER_MAX_SONGS) return
            startProcessing(uriString)
        }

        private fun startProcessing(uriString: String) {
            processJob?.cancel()
            cutoutCancel?.cancel()
            stopLivePreview()
            processJob =
                viewModelScope.launch {
                    _exportState.value = PhotoPosterExportState.Idle
                    try {
                        // -- Stage 1: decode ------------------------------
                        _uiState.value = PhotoPosterUiState.Processing("Membaca foto...")
                        val photo =
                            withContext(Dispatchers.IO) {
                                when (val result = PhotoLoader.load(context, Uri.parse(uriString), MAX_PHOTO_SIDE)) {
                                    is PhotoLoader.Result.Ok -> result.bitmap
                                    else -> null
                                }
                            }
                        if (photo == null) {
                            _uiState.value =
                                PhotoPosterUiState.Failed(
                                    "Foto tidak bisa dibaca. Coba pilih foto lain.",
                                )
                            return@launch
                        }
                        fullPhoto = photo

                        // -- Stage 2: person cut-out (MODNet / ONNX) ------
                        // ANY problem here degrades to a poster without a
                        // person layer (honest notice in the editor); the
                        // poster itself never fails because of it.
                        _uiState.value =
                            PhotoPosterUiState.Processing("Memisahkan subjek foto...")
                        val cancel = PersonCutout.Cancel().also { cutoutCancel = it }
                        val cutoutProfile = PersonCutout.profile(context)
                        var mask: Bitmap? = null
                        var notice: String? = null
                        var shadowDirection: Float? = null
                        try {
                            val result =
                                withContext(Dispatchers.Default) {
                                    PersonCutout.run(context, photo, cancel) { }
                                }
                            if (result.problem == null && result.mask != null) {
                                mask = result.mask
                                val m = result.mask
                                personBox =
                                    withContext(Dispatchers.Default) { PersonCutout.bounds(m) }
                                val side =
                                    withContext(Dispatchers.Default) { PersonCutout.lightSide(photo, m) }
                                shadowDirection = 90f - 50f * (side / 0.15f).coerceIn(-1f, 1f)
                            } else {
                                notice =
                                    when (result.problem) {
                                        CutoutProblem.NO_PERSON ->
                                            "Nggak ada orang yang terdeteksi di foto ini — poster dibuat tanpa potongan subjek. Kartu tetap bisa diatur & diekspor."
                                        else ->
                                            "Pemisahan subjek nggak tersedia di HP ini — poster dibuat tanpa potongan subjek. Kartu tetap bisa diatur & diekspor."
                                    }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            Log.e(TAG, "cut-out stage failed; continuing without a person layer", t)
                            notice =
                                "Pemisahan subjek nggak tersedia di HP ini — poster dibuat tanpa potongan subjek. Kartu tetap bisa diatur & diekspor."
                        }
                        // Say honestly when the lightweight profile ran: on a fallback it explains the
                        // lighter separation, and after a previous crash (the latched profile) it is the
                        // only notice even when the light cut-out succeeded.
                        notice =
                            when {
                                notice == null && cutoutProfile.forcedLightweight -> LIGHTWEIGHT_NOTICE
                                notice != null && cutoutProfile.lowEnd -> notice + "\n" + LIGHTWEIGHT_NOTICE
                                else -> notice
                            }
                        fullMask = mask

                        highlights =
                            withContext(Dispatchers.Default) { PhotoLoader.highlights(photo) }

                        // -- Stage 3: document + artwork -------------------
                        _uiState.value =
                            PhotoPosterUiState.Processing("Memuat sampul lagu...")
                        val songs = selectedSongs
                        val cards = PosterLayouts.arrange(Arrangement.ORBIT, songs.size, PosterShape.R9x16)
                        val glass =
                            if (shadowDirection != null) {
                                GlassStyle(shadowDirection = shadowDirection)
                            } else {
                                GlassStyle()
                            }
                        val doc =
                            PosterDoc(
                                shape = PosterShape.R9x16,
                                songs = songs,
                                cards = cards,
                                arrangement = Arrangement.ORBIT,
                                glass = glass,
                                background = Background.ORIGINAL,
                            )
                        loadCovers(songs)
                        refreshCoverColors(doc)
                        if (watermark == null) {
                            watermark =
                                withContext(Dispatchers.IO) { PosterArtworkLoader.loadWatermark(context) }
                        }
                        buildPreviewLayers()
                        _uiState.value = PhotoPosterUiState.Ready(doc, cutoutNotice = notice)
                        renderPreviewNow()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Never surface a raw exception message — the user
                        // gets a clean, generic explanation.
                        Log.e(TAG, "processing failed outside a guarded stage", e)
                        _uiState.value =
                            PhotoPosterUiState.Failed(
                                "Gagal memproses foto. Coba foto lain atau coba lagi.",
                            )
                    }
                }
        }

        // -- Render inputs ---------------------------------------------------

        private fun coversFor(doc: PosterDoc): List<Bitmap?> = doc.songs.map { coverCache[it.id] }

        private suspend fun loadCovers(songs: List<PosterSong>) {
            for (song in songs) {
                if (song.id !in coverCache) {
                    coverCache[song.id] = PosterArtworkLoader.loadArtwork(context, song.coverUrl)
                }
            }
            val ready = _uiState.value as? PhotoPosterUiState.Ready
            val doc = ready?.doc
            if (doc != null) coverColors = CoverColors.of(coversFor(doc))
        }

        private fun refreshCoverColors(doc: PosterDoc) {
            coverColors = CoverColors.of(coversFor(doc))
        }

        /** Downscaled photo/mask/person for the editor preview (the export rebuilds at full size). */
        private suspend fun buildPreviewLayers() {
            val photo = fullPhoto ?: return
            withContext(Dispatchers.Default) {
                val scale = PREVIEW_PHOTO_WIDTH.toFloat() / photo.width
                if (scale < 1f) {
                    val pw = PREVIEW_PHOTO_WIDTH
                    val ph = (photo.height * scale).toInt().coerceAtLeast(1)
                    previewPhoto = Bitmap.createScaledBitmap(photo, pw, ph, true)
                    previewMask =
                        fullMask?.let { Bitmap.createScaledBitmap(it, pw, ph, true) }
                } else {
                    previewPhoto = photo
                    previewMask = fullMask
                }
                previewPerson =
                    if (previewPhoto != null && previewMask != null) {
                        PersonCutout.personLayer(previewPhoto!!, previewMask!!)
                    } else {
                        null
                    }
            }
        }

        private fun previewInput(doc: PosterDoc): RenderInput {
            val photo = previewPhoto
            val layer =
                if (photo != null && fullPhoto != null) {
                    PhotoLayer(photo, fullPhoto!!.width, fullPhoto!!.height, previewPerson, previewMask)
                } else {
                    null
                }
            return RenderInput(
                covers = coversFor(doc),
                coverColors = coverColors,
                photo = layer,
                highlights = highlights,
                userStickers = emptyMap(),
                userStickerAlpha = emptyMap(),
                fonts = fonts,
                personBox = personBox,
                watermark = watermark,
            )
        }

        private suspend fun fullInput(doc: PosterDoc, person: Bitmap?): RenderInput {
            val photo = fullPhoto
            val layer =
                if (photo != null) {
                    PhotoLayer(photo, photo.width, photo.height, person, fullMask)
                } else {
                    null
                }
            return RenderInput(
                covers = coversFor(doc),
                coverColors = coverColors,
                photo = layer,
                highlights = highlights,
                userStickers = emptyMap(),
                userStickerAlpha = emptyMap(),
                fonts = fonts,
                personBox = personBox,
                watermark = watermark,
            )
        }

        // -- Editing -----------------------------------------------------------

        private fun updateDoc(transform: (PosterDoc) -> PosterDoc) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            val newDoc = transform(ready.doc)
            if (newDoc === ready.doc) return
            _uiState.value = ready.copy(doc = newDoc)
            afterDocChanged(newDoc)
        }

        private fun afterDocChanged(doc: PosterDoc) {
            if (_livePreview.value) {
                pushMotionRequest(doc)
            } else {
                schedulePreviewRender()
            }
        }

        /** Drag update for a card centre (normalised 0..1 over the poster). */
        fun moveCard(index: Int, nx: Float, ny: Float) {
            updateDoc { doc ->
                if (index !in doc.cards.indices) return@updateDoc doc
                val cards =
                    doc.cards.mapIndexed { i, card ->
                        if (i == index) {
                            PosterLayouts.safety(
                                card.copy(x = nx * doc.w, y = ny * doc.h, moved = true),
                                doc.shape,
                            )
                        } else {
                            card
                        }
                    }
                doc.copy(cards = cards)
            }
        }

        fun onDragEnd() {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            if (!_livePreview.value) renderPreviewNow()
        }

        fun setArrangement(kind: Arrangement) {
            updateDoc { doc ->
                if (doc.arrangement == kind) return@updateDoc doc
                val arranged = PosterLayouts.arrange(kind, doc.songs.size, doc.shape)
                // Cards the user already placed keep their place (the
                // engine's rule); the rest follow the new arrangement.
                val cards =
                    arranged.mapIndexed { i, fresh ->
                        val old = doc.cards.getOrNull(i)
                        if (old != null && old.moved) old else fresh
                    }
                doc.copy(arrangement = kind, cards = cards)
            }
        }

        fun setBackground(background: Background) {
            updateDoc { doc ->
                if (doc.background == background) return@updateDoc doc
                doc.copy(background = background)
            }
        }

        fun setGlassPreset(preset: GlassPreset) {
            updateDoc { doc ->
                doc.copy(
                    glass =
                        doc.glass.copy(
                            frost = preset.frost,
                            opacity = preset.opacity,
                            reflection = preset.reflection,
                        ),
                )
            }
        }

        /** Glint ("Kilau") strength 0..1 — the engine's Look.sparkle. */
        fun setSparkle(value: Float) {
            updateDoc { doc -> doc.copy(look = doc.look.copy(sparkle = value.coerceIn(0f, 1f))) }
        }

        fun addCard(song: PosterSong) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            val doc = ready.doc
            if (doc.songs.size >= POSTER_MAX_SONGS) return
            if (doc.songs.any { it.id == song.id }) return
            val newSongs = doc.songs + song
            val arranged = PosterLayouts.arrange(doc.arrangement, newSongs.size, doc.shape)
            val cards = doc.cards + arranged.last()
            _uiState.value = ready.copy(doc = doc.copy(songs = newSongs, cards = cards))
            viewModelScope.launch {
                loadCovers(newSongs)
                refreshCoverColors((_uiState.value as? PhotoPosterUiState.Ready)?.doc ?: doc)
                afterDocChanged((_uiState.value as? PhotoPosterUiState.Ready)?.doc ?: doc)
            }
        }

        fun removeCard(index: Int) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            val doc = ready.doc
            if (doc.songs.size <= POSTER_MIN_SONGS || index !in doc.songs.indices) return
            val newSongs = doc.songs.filterIndexed { i, _ -> i != index }
            val newCards = doc.cards.filterIndexed { i, _ -> i != index }
            val newDoc = doc.copy(songs = newSongs, cards = newCards)
            _uiState.value = ready.copy(doc = newDoc)
            refreshCoverColors(newDoc)
            afterDocChanged(newDoc)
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
            val inCards = ready.doc.songs.map { it.id }.toSet()
            _pickerSongs.value = playlistSongs.filter { it.id !in inCards }
        }

        // -- Preview -------------------------------------------------------------

        fun renderPreviewNow() {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            val doc = ready.doc
            previewJob?.cancel()
            previewJob =
                viewModelScope.launch {
                    val rendered =
                        renderMutex.withLock {
                            withContext(Dispatchers.Default) {
                                runCatching {
                                    renderer.render(doc, previewInput(doc), PREVIEW_OUT_SCALE, full = false)
                                }.getOrNull()
                            }
                        }
                    if (rendered != null) {
                        val old = _previewBitmap.value
                        val oldWasMotion = previewFromMotion
                        _previewBitmap.value = rendered
                        previewFromMotion = false
                        // Recycle only stills we rendered ourselves — motion
                        // frames belong to the motion preview's buffer pool.
                        if (old != null && old !== rendered && !oldWasMotion && !old.isRecycled) {
                            old.recycle()
                        }
                    }
                }
        }

        private fun schedulePreviewRender() {
            previewJob?.cancel()
            previewJob =
                viewModelScope.launch {
                    delay(PREVIEW_DEBOUNCE_MS)
                    renderPreviewNow()
                }
        }

        // -- Live (motion) preview ----------------------------------------------

        fun setLivePreview(on: Boolean) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            if (on == _livePreview.value) return
            _livePreview.value = on
            if (on) {
                pushMotionRequest(ready.doc)
            } else {
                stopLivePreview()
                renderPreviewNow()
            }
        }

        private fun pushMotionRequest(doc: PosterDoc) {
            val mp =
                motionPreview
                    ?: MotionPreview(PosterRenderer()) { frame ->
                        val bmp = frame?.image?.asAndroidBitmap()
                        if (bmp != null) {
                            previewFromMotion = true
                            _previewBitmap.value = bmp
                        }
                    }.also { motionPreview = it }
            val lengthMs = doc.motion.lengthSec * 1000L
            mp.show(
                MotionPreview.Request(
                    doc = doc,
                    input = previewInput(doc),
                    width = PREVIEW_LIVE_WIDTH,
                    height = PREVIEW_LIVE_HEIGHT,
                    lite = true,
                    mode = SceneMode.MOTION,
                    lengthMs = lengthMs,
                ),
            )
        }

        private fun stopLivePreview() {
            motionPreview?.show(null)
            if (_livePreview.value) _livePreview.value = false
        }

        // -- Export ---------------------------------------------------------------

        /** True when [song] can be heard in a moving poster: it is a local file (its id is its Uri). */
        fun isSoundAvailable(song: PosterSong): Boolean = song.id.isLocalMediaId()

        fun startExport(request: PosterExportRequest) {
            val ready = _uiState.value as? PhotoPosterUiState.Ready ?: return
            if (exportJob?.isActive == true) return
            val baseDoc = ready.doc
            val soundSong = baseDoc.songs.getOrNull(request.soundSongIndex)
            val soundOn = request.sound && soundSong != null && isSoundAvailable(soundSong)
            val doc =
                baseDoc.copy(
                    format = request.format,
                    motion =
                        MotionChoice(
                            output = request.output,
                            lengthSec = request.lengthSec,
                            sound = if (soundOn) PosterSound.SONG else PosterSound.NONE,
                            songIndex = request.soundSongIndex.coerceIn(0, (baseDoc.songs.size - 1).coerceAtLeast(0)),
                        ),
                )
            exportJob =
                viewModelScope.launch {
                    _exportState.value =
                        PhotoPosterExportState.Rendering(0f, "Menyiapkan...")
                    try {
                        when (request.output) {
                            MotionOutput.PICTURE -> exportPicture(doc)
                            MotionOutput.VIDEO -> exportVideo(doc, motionPhoto = false)
                            MotionOutput.MOTION_PHOTO -> exportVideo(doc, motionPhoto = true)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "export failed", t)
                        _exportState.value =
                            PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                    }
                }
        }

        private suspend fun exportPicture(doc: PosterDoc) {
            val bmp =
                renderMutex.withLock {
                    withContext(Dispatchers.Default) { renderFull(doc) }
                }
            if (bmp == null) {
                _exportState.value = PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                return
            }
            val format = doc.format
            val ext = if (format == ExportFormat.PNG) "png" else "jpg"
            val mime = if (format == ExportFormat.PNG) "image/png" else "image/jpeg"
            val file = File(exportDir(), "Kordex-Poster-${timestamp()}.$ext")
            val ok =
                withContext(Dispatchers.IO) {
                    runCatching {
                        file.outputStream().use { out -> writeStill(bmp, format, out) }
                        file.length() > 0
                    }.getOrDefault(false)
                }
            bmp.recycle()
            _exportState.value =
                if (ok) {
                    PhotoPosterExportState.Completed(file.absolutePath, MotionOutput.PICTURE, mime)
                } else {
                    PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                }
        }

        private suspend fun exportVideo(doc: PosterDoc, motionPhoto: Boolean) {
            val input =
                renderMutex.withLock {
                    withContext(Dispatchers.Default) { buildFullInput(doc) }
                }
            val offered = VideoQuality.Encoders.heights(doc.shape)
            val fallback = if (PersonCutout.lowRam(context)) 720 else 1080
            val height = VideoQuality.height(VideoQuality.DEFAULT_HEIGHT_CHOICE, fallback, offered)
            val fps = VideoQuality.fps(VideoQuality.DEFAULT_FPS, VideoQuality.Encoders.fps(doc.shape, height))
            val base = "Kordex-Poster-${timestamp()}"
            val mp4 = File(exportDir(), "$base.mp4")
            val job =
                PosterVideoJob(
                    context = context,
                    doc = doc,
                    input = input,
                    sizeClass = height,
                    fps = fps,
                    playingMs = -1L,
                    out = mp4,
                    audioResolver = { song, _ ->
                        if (song.id.isLocalMediaId()) song.id.toUri() else null
                    },
                )
            videoJob = job
            try {
                withContext(Dispatchers.Default) { job.prepare() }
            } catch (t: Throwable) {
                Log.e(TAG, "video export could not start", t)
                videoJob = null
                input.photo?.person?.recycle()
                _exportState.value = PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                return
            }
            val done =
                kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { cont ->
                    job.start(
                        onDone = { _, _ -> if (cont.isActive) cont.resume(true) {} },
                        onError = { if (cont.isActive) cont.resume(false) {} },
                    )
                    cont.invokeOnCancellation { job.cancel() }
                    // progress polling on a side job
                    viewModelScope.launch {
                        while (cont.isActive) {
                            _exportState.value =
                                PhotoPosterExportState.Rendering(
                                    job.progress * if (motionPhoto) 0.92f else 1f,
                                    "Membuat video...",
                                )
                            delay(120)
                        }
                    }
                }
            videoJob = null
            // The job is finished with the input; its person layer was built
            // for this export only (renderFull builds its own).
            input.photo?.person?.recycle()
            if (!done || !mp4.exists() || mp4.length() <= 0L) {
                _exportState.value = PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                return
            }
            if (!motionPhoto) {
                _exportState.value =
                    PhotoPosterExportState.Completed(mp4.absolutePath, MotionOutput.VIDEO, "video/mp4")
                return
            }
            // Motion Photo: the JPEG still with the same loop MP4 inside it.
            _exportState.value = PhotoPosterExportState.Rendering(0.95f, "Membuat foto bergerak...")
            val bmp =
                renderMutex.withLock {
                    withContext(Dispatchers.Default) { renderFull(doc) }
                }
            if (bmp == null) {
                _exportState.value = PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                return
            }
            val target = File(exportDir(), MotionPhoto.fileName(base))
            val ok =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val jpeg =
                            java.io.ByteArrayOutputStream()
                                .also { writeStill(bmp, ExportFormat.JPEG, it) }
                                .toByteArray()
                        MotionPhoto.write(jpeg, mp4, target, presentationTimestampUs = 0)
                        target.length() > 0
                    }.getOrDefault(false)
                }
            bmp.recycle()
            mp4.delete()
            _exportState.value =
                if (ok) {
                    PhotoPosterExportState.Completed(target.absolutePath, MotionOutput.MOTION_PHOTO, "image/jpeg")
                } else {
                    PhotoPosterExportState.Failed("Ekspor gagal. Coba lagi.")
                }
        }

        /** Full-size still render on a throwaway renderer (the Auvalys export pattern). */
        private fun renderFull(doc: PosterDoc): Bitmap? {
            val exportRenderer = PosterRenderer()
            return try {
                val photo = fullPhoto ?: return null
                val person =
                    fullMask?.let { PersonCutout.personLayer(photo, it) }
                val input =
                    RenderInput(
                        covers = coversFor(doc),
                        coverColors = coverColors,
                        photo = PhotoLayer(photo, photo.width, photo.height, person, fullMask),
                        highlights = highlights,
                        userStickers = emptyMap(),
                        userStickerAlpha = emptyMap(),
                        fonts = fonts,
                        personBox = personBox,
                        watermark = watermark,
                    )
                val out = exportRenderer.render(doc, input, 1f, full = true)
                person?.recycle()
                out
            } catch (e: OutOfMemoryError) {
                System.gc()
                null
            } catch (t: Throwable) {
                Log.w(TAG, "full render failed", t)
                null
            } finally {
                exportRenderer.clear()
            }
        }

        /** Full-size input for the video job; the job's renderer builds the person layer itself per frame. */
        private suspend fun buildFullInput(doc: PosterDoc): RenderInput {
            val photo = fullPhoto ?: error("no photo")
            val person =
                withContext(Dispatchers.Default) {
                    fullMask?.let { PersonCutout.personLayer(photo, it) }
                }
            return fullInput(doc, person)
        }

        private fun writeStill(bmp: Bitmap, format: ExportFormat, out: java.io.OutputStream): Boolean {
            val compressFormat =
                if (format == ExportFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val quality = if (format == ExportFormat.PNG) 100 else 92
            return runCatching { bmp.compress(compressFormat, quality, out) }.getOrDefault(false)
        }

        private fun exportDir(): File =
            File(context.cacheDir, "poster-exports").apply { mkdirs() }

        private fun timestamp(): String =
            java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())

        fun cancelExport() {
            videoJob?.cancel()
            videoJob = null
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
                if (completed.output == MotionOutput.VIDEO) {
                    PosterGallery.saveVideoToGallery(context, file)
                } else {
                    PosterGallery.saveImageToGallery(context, file, completed.mimeType)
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
            return PosterGallery.createShareIntent(context, file, completed.mimeType)
        }

        override fun onCleared() {
            cutoutCancel?.cancel()
            motionPreview?.release()
            motionPreview = null
            PersonCutout.release()
            renderer.clear()
            super.onCleared()
        }

        companion object {
            /** Logcat tag for every Poster Foto pipeline stage failure. */
            private const val TAG: String = "PhotoPoster"

            /** Full photo decode cap (long side): poster is 1080 wide; headroom for the breathing zoom. */
            private const val MAX_PHOTO_SIDE: Int = 2048

            /** Note appended to the cut-out notice when the lightweight profile ran on this phone. */
            private const val LIGHTWEIGHT_NOTICE: String =
                "Mode pemisah ringan aktif untuk perangkat ini."

            /** Preview photo width; the preview layer is rendered from this downscale. */
            private const val PREVIEW_PHOTO_WIDTH: Int = 1080

            /** Still preview output: 540x960 (outScale 0.5 of 1080x1920). */
            private const val PREVIEW_OUT_SCALE: Float = 0.5f

            /** Motion preview output size (lite frames). */
            private const val PREVIEW_LIVE_WIDTH: Int = 360
            private const val PREVIEW_LIVE_HEIGHT: Int = 640

            private const val PREVIEW_DEBOUNCE_MS: Long = 90L
        }
    }
