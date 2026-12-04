/*
 * Kordex — Video Lirik (Vinyl Klasik)
 *
 * Minimal studio for the ported Lyrvo "Video Lyrics" feature, Kordex v1:
 * one template (Vinyl Klasik, chrome frame + crown), word-by-word BetterLyrics
 * highlighting, static-frame preview rendered by the same canvas renderer the
 * exporter uses, clip start/duration + aspect + quality pickers, MP4 export
 * with progress, then Save-to-Gallery / Share.
 */

package app.kordex.videolyrics

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavController
import app.kordex.LocalPlayerConnection
import app.kordex.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun VideoLyricsStudioScreen(
    navController: NavController,
    viewModel: VideoLyricsViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val playerConnection = LocalPlayerConnection.current
    if (playerConnection == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            IconButton(onClick = { navController.navigateUp() }) {
                Icon(
                    painter = painterResource(R.drawable.arrow_back),
                    contentDescription = "Kembali",
                )
            }
            StudioMessage(
                title = "Tidak ada lagu",
                body = "Putar lagu dulu, lalu buka lagi Video Lirik dari menu Now Playing.",
            )
        }
        return
    }
    val mediaMetadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()

    LaunchedEffect(mediaMetadata?.id) {
        mediaMetadata?.let { viewModel.load(it) }
    }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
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
                    text = "Video Lirik",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Template Vinyl Klasik • lirik kata-per-kata BetterLyrics",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        when (val state = uiState) {
            VideoLyricsUiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            VideoLyricsUiState.NoLyrics -> {
                StudioMessage(
                    title = "Lirik belum ketemu",
                    body =
                        "Lirik tersinkron buat lagu ini belum tersedia, jadi video lirik " +
                            "belum bisa dibuat. Coba putar lagu lain atau buka liriknya dulu dari Now Playing.",
                )
            }

            is VideoLyricsUiState.Failed -> {
                StudioMessage(title = "Gagal memuat", body = state.message)
            }

            is VideoLyricsUiState.Ready -> {
                VideoLyricsStudioContent(
                    input = state.input,
                    exportState = exportState,
                    onExport = { config -> viewModel.startExport(config) },
                    onCancelExport = { viewModel.cancelExport() },
                    onResetExport = { viewModel.resetExport() },
                    onSaveToGallery = {
                        val ok = viewModel.saveToGallery()
                        Toast
                            .makeText(
                                context,
                                if (ok) "Video tersimpan di galeri (Movies/Kordex)" else "Gagal menyimpan video",
                                Toast.LENGTH_SHORT,
                            ).show()
                    },
                    onShare = {
                        val intent = viewModel.shareIntent()
                        if (intent != null) {
                            context.startActivity(
                                android.content.Intent
                                    .createChooser(intent, "Bagikan video lirik"),
                            )
                        } else {
                            Toast
                                .makeText(context, "File video tidak ditemukan", Toast.LENGTH_SHORT)
                                .show()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun StudioMessage(
    title: String,
    body: String,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun VideoLyricsStudioContent(
    input: VideoLyricsSongInput,
    exportState: VideoExportState,
    onExport: (VideoLyricsConfig) -> Unit,
    onCancelExport: () -> Unit,
    onResetExport: () -> Unit,
    onSaveToGallery: () -> Unit,
    onShare: () -> Unit,
) {
    val context = LocalContext.current
    val song = input.song
    val document = input.document

    val totalDurationMs =
        remember(song.durationMs, document.lines) {
            val lastLyricEnd =
                document.lines.maxOfOrNull { maxOf(it.endMs, it.startMs + 4_000L) } ?: 30_000L
            maxOf(song.durationMs, lastLyricEnd)
                .coerceAtLeast(VideoLyricsTimelineHelper.MIN_CLIP_MS)
        }

    var aspect by remember { mutableStateOf(VideoAspectRatio.LANDSCAPE_16_9) }
    var quality by remember { mutableStateOf(VideoResolutionQuality.HD_720P) }
    var clipDurationSec by remember { mutableStateOf(30) }

    val initialStart =
        remember(document.lines, totalDurationMs) {
            VideoLyricsTimelineHelper.defaultInitialRange(document.lines, totalDurationMs).first
        }
    var startMs by remember(initialStart) { mutableLongStateOf(initialStart) }
    var watermark by remember { mutableStateOf("Kordex") }

    val clipDurationMs = clipDurationSec * 1000L
    val (clampedStart, clampedEnd) =
        remember(startMs, clipDurationMs, totalDurationMs) {
            VideoLyricsTimelineHelper.clampRange(
                startMs,
                startMs + clipDurationMs,
                totalDurationMs,
            )
        }

    val config =
        remember(clampedStart, clampedEnd, aspect, quality, watermark, song.artist) {
            VideoLyricsConfig(
                startMs = clampedStart,
                endMs = clampedEnd,
                aspectRatio = aspect,
                resolution = quality,
                topWatermark = watermark,
                sideWatermark = "@${song.artist.ifBlank { "Kordex" }}",
            )
        }

    // ---- Static-frame preview (same renderer as the exporter) ----
    val renderer = remember(context) { VideoLyricsCanvasRenderer(context.applicationContext) }
    val particleEngine = remember { VideoLyricsParticleEngine() }
    DisposableEffect(renderer) {
        onDispose { renderer.release() }
    }

    var scrubMs by remember(config.startMs) { mutableLongStateOf(config.startMs + 1_200L) }
    var previewPlaying by remember { mutableStateOf(false) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    // ---- Audio-synced preview player ----
    // input.audioSourceUri is exactly the value VideoLyricsViewModel's
    // resolveAudioSource produced for this song — the same source the exporter
    // uses. A dedicated ExoPlayer (mirroring how CanvasArtworkPlayer builds
    // its own ExoPlayer in a composable) plays it in sync with the rendered
    // frames below. Null (silent fallback) keeps the old free-running preview.
    // Keyed on song + source: a song change builds a fresh player and the
    // DisposableEffect below releases the previous one.
    val previewPlayer =
        remember(context, input.document.videoId, input.audioSourceUri) {
            val source = input.audioSourceUri?.takeIf { it.isNotBlank() }
            if (source == null) {
                null
            } else {
                runCatching {
                    ExoPlayer
                        .Builder(context)
                        .build()
                        .apply {
                            setMediaItem(videoLyricsPreviewMediaItem(source))
                            prepare()
                        }
                }.getOrNull()
            }
        }
    DisposableEffect(previewPlayer) {
        onDispose { previewPlayer?.release() }
    }

    LaunchedEffect(config.startMs, config.endMs) {
        if (scrubMs < config.startMs || scrubMs > config.endMs) {
            scrubMs = config.startMs + 1_200L
        }
    }

    // Transport sync: pressing play seeks to the current preview position
    // (scrubMs is absolute, i.e. clipStart + preview offset) and plays;
    // pausing pauses the player, which freezes scrubMs because the position
    // loop below stops advancing it. This also pauses preview audio when the
    // export button flips previewPlaying to false.
    LaunchedEffect(previewPlaying, previewPlayer) {
        val player = previewPlayer ?: return@LaunchedEffect
        if (previewPlaying) {
            player.seekTo(scrubMs)
            player.play()
        } else {
            player.pause()
        }
    }

    // Position driver (~10fps, same cadence as before). With a player, the
    // rendered frame position follows player.currentPosition and playback
    // stops (paused + clamped) at the clip end instead of looping. Without a
    // player, the previous silent free-running loop is kept verbatim.
    LaunchedEffect(previewPlaying, previewPlayer, config.startMs, config.endMs) {
        if (!previewPlaying) return@LaunchedEffect
        val player = previewPlayer
        if (player == null) {
            while (true) {
                delay(100)
                scrubMs =
                    if (scrubMs + 100L >= config.endMs) config.startMs else scrubMs + 100L
            }
        } else {
            while (true) {
                delay(100)
                val playerPositionMs = player.currentPosition
                when {
                    playerPositionMs >= config.endMs ||
                        player.playbackState == Player.STATE_ENDED -> {
                        scrubMs = config.endMs
                        previewPlaying = false
                        break
                    }

                    // Before the clip start the seek/prepare is still pending:
                    // hold the last frame instead of jumping to position 0.
                    playerPositionMs >= config.startMs -> scrubMs = playerPositionMs
                    else -> Unit
                }
            }
        }
    }

    LaunchedEffect(input, config, scrubMs) {
        val (previewW, previewH) =
            if (aspect == VideoAspectRatio.LANDSCAPE_16_9) 640 to 360 else 360 to 640
        val rendered =
            withContext(Dispatchers.Default) {
                val bmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)
                renderer.renderFrame(
                    canvas = canvas,
                    width = previewW,
                    height = previewH,
                    track = song,
                    document = document,
                    config = config,
                    artworkBitmap = input.artworkBitmap,
                    palette = input.palette,
                    particleEngine = particleEngine,
                    positionMs = scrubMs,
                    syncOffsetMs = 0L,
                    audioEnergy = 0.45f,
                )
                bmp
            }
        val old = previewBitmap
        previewBitmap = rendered
        if (old != null && old !== rendered && !old.isRecycled) old.recycle()
    }

    val isRendering = exportState is VideoExportState.Rendering

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Song header
        Column {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = song.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text =
                    buildString {
                        append("Sumber lirik: ${input.providerName ?: "—"}")
                        append(
                            if (document.granularity == SyncGranularity.LINE_ONLY) {
                                " • sinkron per baris"
                            } else {
                                " • sinkron per kata"
                            },
                        )
                        append(
                            if (input.audioSourceUri != null) {
                                " • audio tersedia"
                            } else {
                                " • audio tidak tersedia (video senyap)"
                            },
                        )
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Preview
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = previewBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Pratinjau video lirik",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.padding(48.dp))
            }
        }

        // Preview transport
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = { previewPlaying = !previewPlaying }) {
                Icon(
                    painter = painterResource(if (previewPlaying) R.drawable.pause else R.drawable.play),
                    contentDescription = if (previewPlaying) "Jeda pratinjau" else "Putar pratinjau",
                )
            }
            Slider(
                value = (scrubMs - config.startMs).toFloat() / 1000f,
                onValueChange = { offsetSec ->
                    val newScrubMs = config.startMs + (offsetSec * 1000f).toLong()
                    scrubMs = newScrubMs
                    // Keep the preview player at the scrubbed position (required
                    // while paused so the frame and the audio stay in sync; while
                    // playing it also prevents the position loop snapping back).
                    previewPlayer?.seekTo(newScrubMs)
                },
                valueRange = 0f..(config.clipDurationMs / 1000f).coerceAtLeast(1f),
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatMs(scrubMs),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        // Clip start
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = "Mulai klip", style = MaterialTheme.typography.labelLarge)
                TextButton(
                    onClick = {
                        startMs =
                            VideoLyricsTimelineHelper.findSuggestedChorusOrBridgeStart(
                                document.lines,
                                totalDurationMs,
                            )
                    },
                ) {
                    Text("Saran chorus")
                }
            }
            val maxStartSec =
                ((totalDurationMs - config.clipDurationMs).coerceAtLeast(0L) / 1000f)
            Slider(
                value = clampedStart.toFloat() / 1000f,
                onValueChange = { startMs = (it * 1000f).toLong() },
                valueRange = 0f..maxStartSec.coerceAtLeast(1f),
            )
            Text(
                text = "${formatMs(clampedStart)} — ${formatMs(clampedEnd)} dari ${formatMs(totalDurationMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Duration presets
        PickerRow(label = "Durasi klip") {
            listOf(15, 30, 45).forEach { sec ->
                FilterChip(
                    selected = clipDurationSec == sec,
                    onClick = { clipDurationSec = sec },
                    label = { Text("$sec dtk") },
                )
            }
        }

        // Aspect ratio (Kordex v1: 16:9 + 9:16)
        PickerRow(label = "Rasio") {
            listOf(VideoAspectRatio.LANDSCAPE_16_9, VideoAspectRatio.PORTRAIT_9_16).forEach { ratio ->
                FilterChip(
                    selected = aspect == ratio,
                    onClick = { aspect = ratio },
                    label = { Text(ratio.id) },
                )
            }
        }

        // Quality
        PickerRow(label = "Kualitas") {
            VideoResolutionQuality.entries.forEach { option ->
                FilterChip(
                    selected = quality == option,
                    onClick = { quality = option },
                    label = { Text(option.id) },
                )
            }
        }

        // Watermark above the vinyl
        OutlinedTextField(
            value = watermark,
            onValueChange = { watermark = it.take(28) },
            label = { Text("Teks di atas vinyl") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Export area
        when (val state = exportState) {
            VideoExportState.Idle -> {
                Button(
                    onClick = {
                        previewPlaying = false
                        onExport(config)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.slow_motion_video),
                        contentDescription = null,
                    )
                    Text(
                        text = "  Buat Video MP4",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }

            is VideoExportState.Rendering -> {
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

            is VideoExportState.Completed -> {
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
                                "Video selesai dibuat (${formatMs(state.durationMs)}" +
                                    (if (state.hasAudio) ", dengan audio" else ", tanpa audio") + ")",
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

            is VideoExportState.Failed -> {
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

        if (isRendering) {
            Text(
                text = "Jangan tutup halaman ini selama video dibuat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PickerRow(
    label: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSec / 60
    val seconds = (totalSec % 60).toString().padStart(2, '0')
    return "$minutes:$seconds"
}
