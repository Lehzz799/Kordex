/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Studio screen for the photo-poster feature, opened from a LOCAL
 * playlist (route photo_poster_studio/{playlistId}). Flow: pick 3 to 5
 * songs from that playlist, then pick a photo with the system photo
 * picker (PickVisualMedia — no broad storage permission), let the engine
 * segment the subject + inpaint the background, then edit a live
 * preview: song cards and sparkles are draggable on the preview, mode can
 * be Foto (still PNG) or Live (6 s MP4), 3 to 5 cards, then export with
 * Save-to-Gallery / Share. Structure mirrors VideoLyricsStudioScreen.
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.kordex.R
import coil3.compose.AsyncImage
import kotlin.math.hypot
import kotlinx.coroutines.delay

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
                    text = "Foto kamu + kartu lagu kaca • foto diam atau live",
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
                            "Subjek di foto bakal dipisahin dari latarnya, terus lagu " +
                                "pilihanmu jadi kartu kaca di atasnya.",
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
                    project = state.project,
                    previewBitmap = previewBitmap,
                    exportState = exportState,
                    pickerSongs = pickerSongs,
                    onLoadPickerSongs = { viewModel.loadPickerSongs() },
                    onPickAnotherPhoto = launchPicker,
                    onLiveFrame = { viewModel.renderLiveFrame(it) },
                    onSetMode = { viewModel.setMode(it) },
                    onMoveCard = { index, x, y -> viewModel.moveCard(index, x, y) },
                    onMoveSparkle = { index, x, y -> viewModel.moveSparkle(index, x, y) },
                    onDragEnd = { viewModel.onDragEnd() },
                    onAddCard = { viewModel.addCard(it) },
                    onRemoveCard = { viewModel.removeCard(it) },
                    onExport = { viewModel.startExport() },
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
 * First step of the studio: pick [PosterProject.MIN_CARDS]..
 * [PosterProject.MAX_CARDS] songs from the playlist this studio was
 * opened from. Pick order becomes card order. Continuing is only
 * possible with at least MIN_CARDS picks — and impossible to satisfy
 * at all when the playlist itself holds fewer songs, which is said
 * honestly instead of letting the user tap in vain.
 */
@Composable
private fun PhotoPosterSongPicker(
    state: PhotoPosterUiState.PickSongs,
    onToggle: (PosterSong) -> Unit,
    onConfirm: () -> Unit,
) {
    val minCards = PosterProject.MIN_CARDS
    val maxCards = PosterProject.MAX_CARDS
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = "Pilih $minCards–$maxCards lagu (${state.selectedIds.size}/$maxCards)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Lagu dari playlist ini yang mau jadi kartu di poster.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        if (state.songs.size < minCards) {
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
                                "Poster butuh minimal $minCards lagu — tambahkan lagu lagi ke playlist ini ya."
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
                    if (song.artworkRef != null) {
                        AsyncImage(
                            model = song.artworkRef,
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
            enabled = state.selectedIds.size >= minCards,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Text("Lanjut")
        }
    }
}

/** What the current drag gesture is moving (set on drag start by hit-testing). */
private sealed interface PosterDragTarget {
    data class Card(val index: Int) : PosterDragTarget

    data class Sparkle(val index: Int) : PosterDragTarget
}

@Composable
private fun PhotoPosterEditorContent(
    project: PosterProject,
    previewBitmap: Bitmap?,
    exportState: PhotoPosterExportState,
    pickerSongs: List<PosterSong>,
    onLoadPickerSongs: () -> Unit,
    onPickAnotherPhoto: () -> Unit,
    onLiveFrame: (Long) -> Unit,
    onSetMode: (PosterMode) -> Unit,
    onMoveCard: (Int, Float, Float) -> Unit,
    onMoveSparkle: (Int, Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onAddCard: (PosterSong) -> Unit,
    onRemoveCard: (Int) -> Unit,
    onExport: () -> Unit,
    onCancelExport: () -> Unit,
    onResetExport: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
) {
    var showSongPicker by remember { mutableStateOf(false) }
    // One-time notice per photo: once dismissed it stays dismissed while
    // this photo's project is being edited.
    var fallbackNoticeDismissed by remember(project.photoUri) { mutableStateOf(false) }
    var dragTarget by remember { mutableStateOf<PosterDragTarget?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    val latestProject by rememberUpdatedState(project)

    // LIVE preview: advance time and ask the view model for frames; frames
    // are dropped while one is still rendering, so this stays cheap.
    LaunchedEffect(project.mode) {
        if (project.mode != PosterMode.LIVE) return@LaunchedEffect
        var timeMs = 0L
        while (true) {
            onLiveFrame(timeMs)
            delay(120)
            timeMs += 120
            if (timeMs > 6_000L) timeMs = 0L
        }
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Fallback-mode notice: segmentation could not run on this device,
        // so the poster was built without a subject cutout. Shown once per
        // photo (dismissible); editing and both exports work as usual.
        if (!project.subjectCutoutAvailable && !fallbackNoticeDismissed) {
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
                    text = "Pemisahan subjek nggak tersedia di HP ini — poster dibuat tanpa potongan subjek. Kartu tetap bisa diatur & diekspor.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { fallbackNoticeDismissed = true }) {
                    Text("Mengerti")
                }
            }
        }

        // Preview (9:16) with drag handling for cards AND sparkles.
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
                                val current = latestProject
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                if (w <= 0f || h <= 0f) {
                                    dragTarget = null
                                    return@detectDragGestures
                                }
                                val nx = offset.x / w
                                val ny = offset.y / h
                                // Cards first (topmost = last drawn wins).
                                val cardIndex =
                                    current.cards.indices.reversed().firstOrNull { i ->
                                        val card = current.cards[i]
                                        val cardW = card.widthFraction
                                        // Card height fraction: width * 4:3 aspect,
                                        // converted from width- to height-normalised.
                                        // The rendered card is also ROTATED a few
                                        // degrees; a slightly generous axis-aligned
                                        // box (x1.15) covers the rotated corners.
                                        val cardH = cardW * CARD_ASPECT * (w / h)
                                        kotlin.math.abs(nx - card.x) <= cardW / 2f * HIT_BOX_GENEROSITY &&
                                            kotlin.math.abs(ny - card.y) <= cardH / 2f * HIT_BOX_GENEROSITY
                                    }
                                if (cardIndex != null) {
                                    val card = current.cards[cardIndex]
                                    dragTarget = PosterDragTarget.Card(cardIndex)
                                    dragPos = Offset(card.x, card.y)
                                    return@detectDragGestures
                                }
                                // Sparkles: nearest centre within a generous radius.
                                var bestIndex: Int? = null
                                var bestDist = SPARKLE_HIT_RADIUS
                                current.sparkles.forEachIndexed { i, sparkle ->
                                    val d = hypot(nx - sparkle.x, (ny - sparkle.y) * (h / w))
                                    if (d < bestDist) {
                                        bestDist = d
                                        bestIndex = i
                                    }
                                }
                                val sparkleIndex = bestIndex
                                if (sparkleIndex != null) {
                                    val sparkle = current.sparkles[sparkleIndex]
                                    dragTarget = PosterDragTarget.Sparkle(sparkleIndex)
                                    dragPos = Offset(sparkle.x, sparkle.y)
                                } else {
                                    dragTarget = null
                                }
                            },
                            onDrag = { change, dragAmount ->
                                val target = dragTarget ?: return@detectDragGestures
                                val w = size.width.toFloat()
                                val h = size.height.toFloat()
                                if (w <= 0f || h <= 0f) return@detectDragGestures
                                change.consume()
                                dragPos =
                                    Offset(
                                        x = (dragPos.x + dragAmount.x / w).coerceIn(0f, 1f),
                                        y = (dragPos.y + dragAmount.y / h).coerceIn(0f, 1f),
                                    )
                                when (target) {
                                    is PosterDragTarget.Card ->
                                        onMoveCard(target.index, dragPos.x, dragPos.y)
                                    is PosterDragTarget.Sparkle ->
                                        onMoveSparkle(target.index, dragPos.x, dragPos.y)
                                }
                            },
                            onDragEnd = {
                                dragTarget = null
                                onDragEnd()
                            },
                            onDragCancel = {
                                dragTarget = null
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
            text = "Seret kartu lagu atau sparkle di pratinjau buat mindahin posisinya.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Mode toggle
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Mode", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = project.mode == PosterMode.PHOTO,
                    onClick = { onSetMode(PosterMode.PHOTO) },
                    label = { Text("Foto (PNG)") },
                )
                FilterChip(
                    selected = project.mode == PosterMode.LIVE,
                    onClick = { onSetMode(PosterMode.LIVE) },
                    label = { Text("Live (MP4 6 dtk)") },
                )
            }
        }

        // Cards
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = "Kartu lagu (${project.cards.size}/${PosterProject.MAX_CARDS})", style = MaterialTheme.typography.labelLarge)
            project.cards.forEachIndexed { index, card ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = card.song.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Text(
                            text = card.song.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    if (project.cards.size > PosterProject.MIN_CARDS) {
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
                enabled = project.cards.size < PosterProject.MAX_CARDS,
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
        when (val state = exportState) {
            PhotoPosterExportState.Idle -> {
                Button(
                    onClick = onExport,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.image),
                        contentDescription = null,
                    )
                    Text(
                        text =
                            if (project.mode == PosterMode.LIVE) {
                                "  Buat Poster Live MP4"
                            } else {
                                "  Buat Poster PNG"
                            },
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }

            is PhotoPosterExportState.Rendering -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = state.stageText,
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
                                if (state.isLive) {
                                    "Poster live selesai dibuat"
                                } else {
                                    "Poster selesai dibuat"
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onSaveToGallery,
                            enabled = !state.savedToGallery,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.download),
                                contentDescription = null,
                            )
                            Text(if (state.savedToGallery) "  Tersimpan" else "  Simpan")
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
                        text = "Ekspor gagal: ${state.message}",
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
}

/** Must match PhotoPosterRenderer's portrait card aspect (height = width * 4/3). */
private const val CARD_ASPECT: Float = 4f / 3f

/** Hit-box slack so the rotated cards' corners stay grabbable. */
private const val HIT_BOX_GENEROSITY: Float = 1.15f
private const val SPARKLE_HIT_RADIUS: Float = 0.09f
