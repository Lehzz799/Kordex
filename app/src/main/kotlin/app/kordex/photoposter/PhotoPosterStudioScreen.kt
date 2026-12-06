/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Studio screen for the photo-poster feature, opened from a LOCAL
 * playlist (route photo_poster_studio/{playlistId}). Flow: pick 3 to 5
 * songs from that playlist, then pick a photo with the system photo
 * picker (PickVisualMedia — no broad storage permission), let the
 * engine cut out the person (MODNet/ONNX, bundled model), then edit:
 * cards are draggable on the preview, arrangement / background / glass
 * / glint strength are adjustable, and the poster exports as a Picture
 * (PNG/JPEG), a Video (MP4 loop, with song audio when the song is a
 * local file) or a Motion Photo (*.MP.jpg). The rendering engine is
 * adapted from Auvalys (GPLv3) — see assets/licenses/auvalys-NOTICE.txt.
 * Structure mirrors VideoLyricsStudioScreen.
 */

package app.kordex.photoposter

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.kordex.LocalPlayerAwareWindowInsets
import app.kordex.photoposter.Arrangement as PosterArrangement
import app.kordex.R
import coil3.compose.AsyncImage

@Composable
fun PhotoPosterStudioScreen(
    navController: NavController,
    viewModel: PhotoPosterViewModel = hiltViewModel(),
) {
    val context = LocalContext.current

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()
    val previewBitmap by viewModel.previewBitmap.collectAsStateWithLifecycle()
    val pickerSongs by viewModel.pickerSongs.collectAsStateWithLifecycle()
    val livePreview by viewModel.livePreview.collectAsStateWithLifecycle()

    val photoPicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) viewModel.onPhotoPicked(uri.toString())
        }
    val launchPicker = {
        photoPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    // Bottom content (the picker's "Lanjut" button, the editor's export
    // button) must clear both the system navigation bar and whatever player
    // surface floats over the bottom: the full mini player normally, or —
    // while this studio is open — just the compact round cover-art button.
    // LocalPlayerAwareWindowInsets already encodes exactly that reservation
    // (its bottom includes the navigation-bar inset), so consume it here
    // like the other screens do.
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(
                    bottom =
                        LocalPlayerAwareWindowInsets.current
                            .asPaddingValues()
                            .calculateBottomPadding(),
                ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = { navController.navigateUp() }) {
                Icon(
                    painter = painterResource(R.drawable.arrow_back),
                    contentDescription = "Kembali",
                )
            }
            Column {
                Text(
                    text = "Poster Foto",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Foto kamu + kartu lagu kaca • foto, video, atau foto bergerak",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        when (val state = uiState) {
            PhotoPosterUiState.LoadingSongs -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = "Memuat lagu playlist...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }

            is PhotoPosterUiState.PickSongs -> {
                PhotoPosterSongPicker(
                    state = state,
                    onToggle = { viewModel.toggleSongSelection(it) },
                    onConfirm = { viewModel.confirmSongSelection() },
                )
            }

            PhotoPosterUiState.NeedPhoto -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Pilih foto buat jadi poster",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text =
                            "Orang di foto bakal dipisahin dari latarnya, terus lagu " +
                                "pilihanmu jadi kartu kaca melayang di sekelilingnya.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp, bottom = 20.dp),
                    )
                    Button(onClick = launchPicker) {
                        Icon(
                            painter = painterResource(R.drawable.image),
                            contentDescription = null,
                        )
                        Text("  Pilih Foto")
                    }
                }
            }

            is PhotoPosterUiState.Processing -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(
                        text = state.stageText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }

            is PhotoPosterUiState.Failed -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PosterMessage(title = "Gagal memproses foto", body = state.message)
                    Button(onClick = launchPicker, modifier = Modifier.padding(top = 16.dp)) {
                        Text("Pilih Foto Lagi")
                    }
                }
            }

            is PhotoPosterUiState.Ready -> {
                PhotoPosterEditorContent(
                    state = state,
                    previewBitmap = previewBitmap,
                    livePreview = livePreview,
                    exportState = exportState,
                    pickerSongs = pickerSongs,
                    isSoundAvailable = { viewModel.isSoundAvailable(it) },
                    onLoadPickerSongs = { viewModel.loadPickerSongs() },
                    onPickAnotherPhoto = launchPicker,
                    onSetLivePreview = { viewModel.setLivePreview(it) },
                    onMoveCard = { index, x, y -> viewModel.moveCard(index, x, y) },
                    onDragEnd = { viewModel.onDragEnd() },
                    onSetArrangement = { viewModel.setArrangement(it) },
                    onSetBackground = { viewModel.setBackground(it) },
                    onSetGlassPreset = { viewModel.setGlassPreset(it) },
                    onSetSparkle = { viewModel.setSparkle(it) },
                    onAddCard = { viewModel.addCard(it) },
                    onRemoveCard = { viewModel.removeCard(it) },
                    onExport = { viewModel.startExport(it) },
                    onCancelExport = { viewModel.cancelExport() },
                    onResetExport = { viewModel.resetExport() },
                    onSaveToGallery = {
                        val ok = viewModel.saveToGallery()
                        Toast
                            .makeText(
                                context,
                                if (ok) {
                                    "Poster tersimpan di galeri"
                                } else {
                                    "Gagal menyimpan poster"
                                },
                                Toast.LENGTH_SHORT,
                            ).show()
                    },
                    onShare = {
                        val intent = viewModel.shareIntent()
                        if (intent != null) {
                            context.startActivity(
                                android.content.Intent
                                    .createChooser(intent, "Bagikan poster foto"),
                            )
                        } else {
                            Toast
                                .makeText(context, "File poster tidak ditemukan", Toast.LENGTH_SHORT)
                                .show()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PosterMessage(
    title: String,
    body: String,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * First step of the studio: pick [POSTER_MIN_SONGS]..[POSTER_MAX_SONGS]
 * songs from the playlist this studio was opened from. Pick order
 * becomes card order. Continuing is only possible with at least
 * POSTER_MIN_SONGS picks — and impossible to satisfy at all when the
 * playlist itself holds fewer songs, which is said honestly instead of
 * letting the user tap in vain.
 */
@Composable
private fun PhotoPosterSongPicker(
    state: PhotoPosterUiState.PickSongs,
    onToggle: (PosterSong) -> Unit,
    onConfirm: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = "Pilih $POSTER_MIN_SONGS–$POSTER_MAX_SONGS lagu (${state.selectedIds.size}/$POSTER_MAX_SONGS)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Lagu dari playlist ini yang mau jadi kartu di poster.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        if (state.songs.size < POSTER_MIN_SONGS) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PosterMessage(
                    title = "Lagu di playlist belum cukup",
                    body =
                        if (state.songs.isEmpty()) {
                            "Playlist ini belum punya lagu. Tambahkan lagu ke playlist ini dulu ya."
                        } else {
                            "Playlist ini cuma punya ${state.songs.size} lagu. " +
                                "Poster butuh minimal $POSTER_MIN_SONGS lagu — tambahkan lagu lagi ke playlist ini ya."
                        },
                )
            }
            return@Column
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(state.songs, key = { it.id }) { song ->
                val checked = song.id in state.selectedIds
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { onToggle(song) }
                            .padding(vertical = 6.dp),
                ) {
                    if (song.coverUrl != null) {
                        AsyncImage(
                            model = song.coverUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                        )
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier =
                                Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.music_note),
                                contentDescription = null,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                    ) {
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Text(
                            text = song.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggle(song) },
                    )
                }
            }
        }
        Button(
            onClick = onConfirm,
            enabled = state.selectedIds.size >= POSTER_MIN_SONGS,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Text("Lanjut")
        }
    }
}

private fun PosterArrangement.label(): String =
    when (this) {
        PosterArrangement.ORBIT -> "Orbit"
        PosterArrangement.STACK -> "Tumpuk"
        PosterArrangement.ROW -> "Baris"
        PosterArrangement.COLUMN -> "Kolom"
        PosterArrangement.COLLAGE -> "Kolase"
        PosterArrangement.ONE_LARGE -> "Satu Besar"
    }

private fun Background.label(): String =
    when (this) {
        Background.ORIGINAL -> "Foto Asli"
        Background.BLURRED_COVER -> "Cover Buram"
        Background.GRADIENT -> "Gradasi"
        Background.PLAIN -> "Polos"
    }

private fun GlassPreset.label(): String =
    when (this) {
        GlassPreset.SMOKED -> "Bawaan"
        GlassPreset.CLEAR -> "Jernih"
        GlassPreset.MILK -> "Susu"
        GlassPreset.DARK -> "Gelap"
    }

@Composable
private fun PhotoPosterEditorContent(
    state: PhotoPosterUiState.Ready,
    previewBitmap: Bitmap?,
    livePreview: Boolean,
    exportState: PhotoPosterExportState,
    pickerSongs: List<PosterSong>,
    isSoundAvailable: (PosterSong) -> Boolean,
    onLoadPickerSongs: () -> Unit,
    onPickAnotherPhoto: () -> Unit,
    onSetLivePreview: (Boolean) -> Unit,
    onMoveCard: (Int, Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onSetArrangement: (PosterArrangement) -> Unit,
    onSetBackground: (Background) -> Unit,
    onSetGlassPreset: (GlassPreset) -> Unit,
    onSetSparkle: (Float) -> Unit,
    onAddCard: (PosterSong) -> Unit,
    onRemoveCard: (Int) -> Unit,
    onExport: (PosterExportRequest) -> Unit,
    onCancelExport: () -> Unit,
    onResetExport: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
) {
    val doc = state.doc
    var showSongPicker by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var dismissedNotice by remember { mutableStateOf<String?>(null) }
    var selectedPreset by remember { mutableStateOf(GlassPreset.SMOKED) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    val latestDoc by rememberUpdatedState(doc)

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Cut-out notice: shown when the poster was built without a
        // person layer (no person found, or the cut-out is unavailable
        // on this device). Dismissible; editing and exports work as usual.
        val notice = state.cutoutNotice
        if (notice != null && notice != dismissedNotice) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            ) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { dismissedNotice = notice }) {
                    Text("Mengerti")
                }
            }
        }

        // Preview (9:16) with card dragging. Hit tests use the engine's
        // own card bounds (poster pixels), slightly inflated.
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(9f / 16f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val current = latestDoc
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                if (w <= 0f || h <= 0f) {
                                    dragIndex = -1
                                    return@detectDragGestures
                                }
                                val px = offset.x / w * current.w
                                val py = offset.y / h * current.h
                                val hit =
                                    current.cards.indices.reversed().firstOrNull { i ->
                                        val b = PosterLayouts.bounds(current.cards[i])
                                        val cx = (b.left + b.right) / 2f
                                        val cy = (b.top + b.bottom) / 2f
                                        val hw = (b.right - b.left) / 2f * HIT_BOX_GENEROSITY
                                        val hh = (b.bottom - b.top) / 2f * HIT_BOX_GENEROSITY
                                        kotlin.math.abs(px - cx) <= hw && kotlin.math.abs(py - cy) <= hh
                                    }
                                if (hit != null) {
                                    val card = current.cards[hit]
                                    dragIndex = hit
                                    dragPos = Offset(card.x / current.w, card.y / current.h)
                                } else {
                                    dragIndex = -1
                                }
                            },
                            onDrag = { change, dragAmount ->
                                val index = dragIndex
                                if (index < 0) return@detectDragGestures
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                if (w <= 0f || h <= 0f) return@detectDragGestures
                                change.consume()
                                dragPos =
                                    Offset(
                                        x = (dragPos.x + dragAmount.x / w).coerceIn(0f, 1f),
                                        y = (dragPos.y + dragAmount.y / h).coerceIn(0f, 1f),
                                    )
                                onMoveCard(index, dragPos.x, dragPos.y)
                            },
                            onDragEnd = {
                                dragIndex = -1
                                onDragEnd()
                            },
                            onDragCancel = {
                                dragIndex = -1
                                onDragEnd()
                            },
                        )
                    },
            contentAlignment = Alignment.Center,
        ) {
            val bmp = previewBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Pratinjau poster foto",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                CircularProgressIndicator()
            }
        }

        Text(
            text = "Seret kartu lagu di pratinjau buat mindahin posisinya.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Preview mode
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Pratinjau", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !livePreview,
                    onClick = { onSetLivePreview(false) },
                    label = { Text("Foto") },
                )
                FilterChip(
                    selected = livePreview,
                    onClick = { onSetLivePreview(true) },
                    label = { Text("Live") },
                )
            }
        }

        // Arrangement
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Tata Letak Kartu", style = MaterialTheme.typography.labelLarge)
            androidx.compose.foundation.layout.FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PosterArrangement.entries.forEach { kind ->
                    FilterChip(
                        selected = doc.arrangement == kind,
                        onClick = { onSetArrangement(kind) },
                        label = { Text(kind.label()) },
                    )
                }
            }
        }

        // Background
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Latar", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Background.entries.forEach { bg ->
                    FilterChip(
                        selected = doc.background == bg,
                        onClick = { onSetBackground(bg) },
                        label = { Text(bg.label()) },
                    )
                }
            }
        }

        // Glass
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Kaca Kartu", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = selectedPreset == preset,
                        onClick = {
                            selectedPreset = preset
                            onSetGlassPreset(preset)
                        },
                        label = { Text(preset.label()) },
                    )
                }
            }
        }

        // Glints
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Kilau (sparkle)", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = doc.look.sparkle,
                onValueChange = { onSetSparkle(it) },
                valueRange = 0f..1f,
            )
        }

        // Cards
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Kartu lagu (${doc.songs.size}/$POSTER_MAX_SONGS)", style = MaterialTheme.typography.labelLarge)
            doc.songs.forEachIndexed { index, song ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = song.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Text(
                            text = song.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (doc.songs.size > POSTER_MIN_SONGS) {
                        IconButton(onClick = { onRemoveCard(index) }) {
                            Icon(
                                painter = painterResource(R.drawable.delete),
                                contentDescription = "Hapus kartu",
                            )
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    onLoadPickerSongs()
                    showSongPicker = true
                },
                enabled = doc.songs.size < POSTER_MAX_SONGS,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(painter = painterResource(R.drawable.add), contentDescription = null)
                Text("  Tambah Kartu Lagu")
            }
            TextButton(onClick = onPickAnotherPhoto) {
                Text("Ganti foto")
            }
        }

        // Export area
        when (val export = exportState) {
            PhotoPosterExportState.Idle -> {
                Button(
                    onClick = { showExportSheet = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.image),
                        contentDescription = null,
                    )
                    Text(text = "  Buat Poster", style = MaterialTheme.typography.titleSmall)
                }
            }

            is PhotoPosterExportState.Rendering -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { export.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = export.stageText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = onCancelExport,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Batalkan")
                    }
                }
            }

            is PhotoPosterExportState.Completed -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.check),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text =
                                when (export.output) {
                                    MotionOutput.PICTURE -> "Poster selesai dibuat"
                                    MotionOutput.VIDEO -> "Poster live selesai dibuat"
                                    MotionOutput.MOTION_PHOTO -> "Foto bergerak selesai dibuat"
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onSaveToGallery,
                            enabled = !export.savedToGallery,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.download),
                                contentDescription = null,
                            )
                            Text(if (export.savedToGallery) "  Tersimpan" else "  Simpan")
                        }
                        OutlinedButton(
                            onClick = onShare,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.share),
                                contentDescription = null,
                            )
                            Text("  Bagikan")
                        }
                    }
                    TextButton(onClick = onResetExport) {
                        Text("Buat ulang")
                    }
                }
            }

            is PhotoPosterExportState.Failed -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Ekspor gagal: ${export.message}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(
                        onClick = onResetExport,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Coba lagi")
                    }
                }
            }
        }
    }

    if (showSongPicker) {
        AlertDialog(
            onDismissRequest = { showSongPicker = false },
            title = { Text("Pilih lagu") },
            text = {
                if (pickerSongs.isEmpty()) {
                    Text(
                        text = "Semua lagu di playlist ini sudah jadi kartu.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(pickerSongs, key = { it.id }) { song ->
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onAddCard(song)
                                            showSongPicker = false
                                        }.padding(vertical = 10.dp),
                            ) {
                                Text(
                                    text = song.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                                Text(
                                    text = song.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSongPicker = false }) {
                    Text("Tutup")
                }
            },
        )
    }

    if (showExportSheet) {
        PosterExportSheet(
            doc = doc,
            isSoundAvailable = isSoundAvailable,
            onDismiss = { showExportSheet = false },
            onConfirm = { request ->
                showExportSheet = false
                onExport(request)
            },
        )
    }
}

/**
 * The export sheet: output type (Foto / Video / Foto Bergerak), picture
 * format, loop length, and the song sound. The sound can only come from
 * a song whose file is on this device (a local song); when none of the
 * poster's songs qualifies, that is said honestly and the moving
 * poster is made silent.
 */
@Composable
private fun PosterExportSheet(
    doc: PosterDoc,
    isSoundAvailable: (PosterSong) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: (PosterExportRequest) -> Unit,
) {
    var output by remember { mutableStateOf(MotionOutput.PICTURE) }
    var format by remember { mutableStateOf(ExportFormat.PNG) }
    var lengthSec by remember { mutableIntStateOf(10) }
    var soundOn by remember { mutableStateOf(true) }
    val firstLocal = doc.songs.indexOfFirst { isSoundAvailable(it) }
    var soundSongIndex by remember { mutableIntStateOf(if (firstLocal >= 0) firstLocal else 0) }
    val anySound = firstLocal >= 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Buat Poster") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "Jenis", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = output == MotionOutput.PICTURE,
                            onClick = { output = MotionOutput.PICTURE },
                            label = { Text("Foto") },
                        )
                        FilterChip(
                            selected = output == MotionOutput.VIDEO,
                            onClick = { output = MotionOutput.VIDEO },
                            label = { Text("Video") },
                        )
                        FilterChip(
                            selected = output == MotionOutput.MOTION_PHOTO,
                            onClick = { output = MotionOutput.MOTION_PHOTO },
                            label = { Text("Foto Bergerak") },
                        )
                    }
                }
                if (output == MotionOutput.PICTURE) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(text = "Format", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = format == ExportFormat.PNG,
                                onClick = { format = ExportFormat.PNG },
                                label = { Text("PNG") },
                            )
                            FilterChip(
                                selected = format == ExportFormat.JPEG,
                                onClick = { format = ExportFormat.JPEG },
                                label = { Text("JPEG") },
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(text = "Durasi putaran", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(8, 10, 12, 15).forEach { sec ->
                                FilterChip(
                                    selected = lengthSec == sec,
                                    onClick = { lengthSec = sec },
                                    label = { Text("$sec dtk") },
                                )
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(text = "Suara lagu", style = MaterialTheme.typography.labelLarge)
                        if (!anySound) {
                            Text(
                                text =
                                    "Nggak bisa dipake di poster ini: suara cuma bisa dari lagu lokal " +
                                        "yang filenya ada di HP ini. Poster bergeraknya dibuat tanpa suara.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = soundOn,
                                    onClick = { soundOn = true },
                                    label = { Text("Ada") },
                                )
                                FilterChip(
                                    selected = !soundOn,
                                    onClick = { soundOn = false },
                                    label = { Text("Tanpa suara") },
                                )
                            }
                            if (soundOn) {
                                Text(
                                    text = "Lagu yang bunyi:",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                doc.songs.forEachIndexed { index, song ->
                                    val available = isSoundAvailable(song)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = available) {
                                                    soundSongIndex = index
                                                }
                                                .padding(vertical = 4.dp),
                                    ) {
                                        Checkbox(
                                            checked = soundSongIndex == index,
                                            onCheckedChange =
                                                if (available) {
                                                    { soundSongIndex = index }
                                                } else {
                                                    null
                                                },
                                            enabled = available,
                                        )
                                        Text(
                                            text =
                                                if (available) {
                                                    song.title
                                                } else {
                                                    "${song.title} (bukan lagu lokal)"
                                                },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color =
                                                if (available) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        PosterExportRequest(
                            output = output,
                            format = format,
                            lengthSec = lengthSec,
                            sound = soundOn && anySound,
                            soundSongIndex = soundSongIndex,
                        ),
                    )
                },
            ) {
                Text("Buat")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        },
    )
}

/** Hit-box slack so the tilted cards' corners stay grabbable. */
private const val HIT_BOX_GENEROSITY: Float = 1.15f
