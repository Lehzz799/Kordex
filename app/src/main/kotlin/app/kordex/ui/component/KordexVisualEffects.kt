/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.ui.component

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.kordex.audio.AudioVisualizerController
import app.kordex.constants.PlayerArtStyle
import app.kordex.extensions.togglePlayPause
import app.kordex.lyrics.LyricsUtils
import app.kordex.models.MediaMetadata
import app.kordex.playback.PlayerConnection
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val KordexAzure = Color(0xFF2F7CF6)
private val KordexSoftBlue = Color(0xFF7CC6FE)
private val KordexSilver = Color(0xFFE6F0FC)

@Composable
fun AudioVisualizerBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 5,
    primaryColor: Color = KordexAzure,
    secondaryColor: Color = KordexSoftBlue,
    barWidth: Dp = 3.dp,
    barSpacing: Dp = 2.dp,
) {
    val bands by AudioVisualizerController.bands.collectAsStateWithLifecycle()
    Canvas(modifier = modifier) {
        val count = barCount.coerceIn(3, bands.size)
        val wPx = barWidth.toPx()
        val gapPx = barSpacing.toPx()
        val totalW = count * wPx + (count - 1) * gapPx
        val startX = ((size.width - totalW) / 2f).coerceAtLeast(0f)
        val brush = Brush.verticalGradient(listOf(secondaryColor, primaryColor))

        for (i in 0 until count) {
            val bandIdx = (i * bands.size) / count
            val raw = if (isPlaying) bands.getOrElse(bandIdx) { 0.2f } else 0.12f
            val heightFrac = raw.coerceIn(0.14f, 1f)
            val barH = size.height * heightFrac
            val x = startX + i * (wPx + gapPx)
            val y = (size.height - barH) / 2f
            drawRoundRect(
                brush = brush,
                topLeft = Offset(x, y),
                size = Size(wPx, barH),
                cornerRadius = CornerRadius(wPx / 2f, wPx / 2f),
            )
        }
    }
}

fun Modifier.specularTilt(enabled: Boolean): Modifier =
    composed {
        if (!enabled) return@composed this
        val context = LocalContext.current
        var tiltX by remember { mutableFloatStateOf(0f) }
        var tiltY by remember { mutableFloatStateOf(0f) }

        DisposableEffect(context, enabled) {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val listener =
                object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent?) {
                        val v = event?.values ?: return
                        tiltX = (tiltX * 0.85f) + ((v[0] / 9.8f).coerceIn(-1f, 1f) * 0.15f)
                        tiltY = (tiltY * 0.85f) + ((v[1] / 9.8f).coerceIn(-1f, 1f) * 0.15f)
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
            if (sensor != null) {
                sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            }
            onDispose {
                sensorManager?.unregisterListener(listener)
            }
        }

        this.drawWithContent {
            drawContent()
            val cx = size.width * (0.5f - tiltX * 0.45f)
            val cy = size.height * (0.4f + tiltY * 0.35f)
            val sheen =
                Brush.radialGradient(
                    colors =
                        listOf(
                            Color.White.copy(alpha = 0.20f),
                            KordexSoftBlue.copy(alpha = 0.08f),
                            Color.Transparent,
                        ),
                    center = Offset(cx, cy),
                    radius = size.maxDimension * 0.7f,
                )
            drawRect(brush = sheen)
        }
    }

@Composable
fun KordexMeshGradientBackground(
    modifier: Modifier = Modifier,
    accentPrimary: Color = KordexAzure,
    accentSecondary: Color = KordexSoftBlue,
) {
    val transition = rememberInfiniteTransition(label = "kordexMeshBg")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 14_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        label = "kordexMeshPhase",
    )
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(Color(0xFF071121))
        val w = size.width
        val h = size.height
        val c1 = Offset(w * (0.25f + 0.18f * cos(phase)), h * (0.28f + 0.14f * sin(phase)))
        val c2 = Offset(w * (0.76f + 0.15f * sin(phase * 0.8f)), h * (0.64f + 0.16f * cos(phase * 0.9f)))
        val c3 = Offset(w * (0.5f + 0.22f * cos(phase * 1.2f)), h * (0.85f + 0.1f * sin(phase)))

        drawCircle(
            brush = Brush.radialGradient(listOf(accentPrimary.copy(alpha = 0.55f), Color.Transparent), center = c1, radius = w * 0.85f),
            center = c1,
            radius = w * 0.85f,
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(accentSecondary.copy(alpha = 0.42f), Color.Transparent), center = c2, radius = w * 0.8f),
            center = c2,
            radius = w * 0.8f,
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(KordexSilver.copy(alpha = 0.18f), Color.Transparent), center = c3, radius = w * 0.7f),
            center = c3,
            radius = w * 0.7f,
        )
    }
}

@Composable
fun KordexPlayerArtDecorator(
    style: PlayerArtStyle,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "kordexVinylSpin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec =
            infiniteRepeatable(
                animation = tween(durationMillis = 9_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
        label = "kordexVinylAngle",
    )

    when (style) {
        PlayerArtStyle.DEFAULT -> {
            Box(modifier = modifier) { content() }
        }

        PlayerArtStyle.VINYL -> {
            Box(modifier = modifier, contentAlignment = Alignment.Center) {
                // Dark glossy vinyl disc peeking slightly underneath/behind artwork
                Canvas(
                    modifier =
                        Modifier
                            .fillMaxSize(0.96f)
                            .graphicsLayer {
                                rotationZ = if (isPlaying) angle else 0f
                            },
                ) {
                    val r = size.minDimension / 2f
                    drawCircle(color = Color(0xFF0E131D), radius = r)
                    drawCircle(
                        brush = Brush.sweepGradient(listOf(Color.Transparent, KordexSilver.copy(alpha = 0.22f), Color.Transparent, KordexSoftBlue.copy(alpha = 0.16f))),
                        radius = r * 0.92f,
                        style = Stroke(width = 3.dp.toPx()),
                    )
                    drawCircle(color = KordexAzure.copy(alpha = 0.35f), radius = r * 0.45f, style = Stroke(width = 1.5.dp.toPx()))
                }
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize(0.86f)
                            .clip(CircleShape)
                            .graphicsLayer {
                                rotationZ = if (isPlaying) angle else 0f
                            },
                ) {
                    content()
                }
                // Center spindle hole
                Box(
                    modifier =
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0B1B34))
                            .border(2.dp, KordexSilver.copy(alpha = 0.85f), CircleShape),
                )
            }
        }

        PlayerArtStyle.CD_JEWEL -> {
            Box(
                modifier =
                    modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF101D33))
                        .border(
                            1.5.dp,
                            Brush.linearGradient(listOf(KordexSilver.copy(alpha = 0.8f), KordexSoftBlue.copy(alpha = 0.45f))),
                            RoundedCornerShape(14.dp),
                        ),
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    // Left clear CD jewel spine
                    Box(
                        modifier =
                            Modifier
                                .width(18.dp)
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.White.copy(alpha = 0.28f),
                                            KordexSoftBlue.copy(alpha = 0.12f),
                                            Color.White.copy(alpha = 0.22f),
                                        ),
                                    ),
                                ),
                    )
                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        content()
                        // Subtle acrylic reflection
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                Color.White.copy(alpha = 0.18f),
                                                Color.Transparent,
                                                KordexSoftBlue.copy(alpha = 0.08f),
                                            ),
                                        ),
                                    ),
                        )
                    }
                }
            }
        }

        PlayerArtStyle.GLASS_SLEEVE -> {
            Box(
                modifier =
                    modifier
                        .clip(RoundedCornerShape(24.dp))
                        .border(
                            1.5.dp,
                            Brush.linearGradient(listOf(KordexSilver.copy(alpha = 0.85f), KordexAzure.copy(alpha = 0.65f))),
                            RoundedCornerShape(24.dp),
                        ),
            ) {
                content()
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.14f),
                                        Color.Transparent,
                                        KordexAzure.copy(alpha = 0.10f),
                                    ),
                                ),
                            ),
                )
            }
        }
    }
}

@Composable
fun CoverFlowQueueStrip(
    playerConnection: PlayerConnection,
    modifier: Modifier = Modifier,
) {
    val queue by playerConnection.queue.collectAsStateWithLifecycle()
    val windows = queue.windows
    if (windows.size <= 1) return

    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Text(
            text = "Cover Flow Queue",
            style = MaterialTheme.typography.labelMedium,
            color = KordexSoftBlue,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(windows.take(15)) { idx, window ->
                val isCurrent = idx == queue.currentIndex
                val artUri = window.mediaItem.mediaMetadata.artworkUri?.toString()
                val title = window.mediaItem.mediaMetadata.title?.toString().orEmpty()
                val scale = if (isCurrent) 1.06f else 0.92f
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier =
                        Modifier
                            .width(74.dp)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                rotationY = when {
                                    idx < queue.currentIndex -> 18f
                                    idx > queue.currentIndex -> -18f
                                    else -> 0f
                                }
                            }.clickable {
                                playerConnection.player.seekToDefaultPosition(idx)
                                playerConnection.player.play()
                            },
                ) {
                    AsyncImage(
                        model = artUri,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    width = if (isCurrent) 2.dp else 1.dp,
                                    color = if (isCurrent) KordexSoftBlue else Color.White.copy(alpha = 0.25f),
                                    shape = RoundedCornerShape(14.dp),
                                ),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KordexControlCenterSheet(
    mediaMetadata: MediaMetadata?,
    isPlaying: Boolean,
    volumeFraction: Float,
    onVolumeChange: (Float) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenFocusTimer: () -> Unit,
    onOpenSharePoster: () -> Unit,
    onOpenAuraCard: () -> Unit,
    onOpenKordexLab: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0E1B31),
        contentColor = Color.White,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "Kordex Control Center",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = KordexSilver,
            )

            // Now Playing Glass Card
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF172A4A).copy(alpha = 0.85f),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            Brush.linearGradient(listOf(KordexSilver.copy(alpha = 0.4f), KordexAzure.copy(alpha = 0.4f))),
                            RoundedCornerShape(24.dp),
                        ),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AsyncImage(
                        model = mediaMetadata?.thumbnailUrl,
                        contentDescription = mediaMetadata?.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = mediaMetadata?.title ?: "No Track",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = Color.White,
                        )
                        Text(
                            text = mediaMetadata?.artists?.joinToString { it.name }.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = KordexSoftBlue,
                        )
                    }
                    AudioVisualizerBars(
                        isPlaying = isPlaying,
                        barCount = 5,
                        modifier = Modifier.size(width = 30.dp, height = 22.dp),
                    )
                }
            }

            // Transport & Output Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF172A4A),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onSkipPrevious) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = Color.White)
                        }
                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier.size(44.dp).clip(CircleShape).background(KordexAzure),
                        ) {
                            Icon(
                                if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Play/Pause",
                                tint = Color.White,
                            )
                        }
                        IconButton(onClick = onSkipNext) {
                            Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White)
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF172A4A),
                    modifier =
                        Modifier
                            .clickable {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                }
                            },
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Rounded.Bluetooth, contentDescription = "Audio Output", tint = KordexSoftBlue)
                        Text("Output", style = MaterialTheme.typography.labelSmall, color = KordexSilver)
                    }
                }
            }

            // Volume Bar
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF172A4A),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.VolumeUp, contentDescription = "Volume", tint = KordexSoftBlue)
                    Slider(
                        value = volumeFraction,
                        onValueChange = onVolumeChange,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${(volumeFraction * 100).roundToInt()}%", color = KordexSilver, fontSize = 12.sp)
                }
            }

            // Feature Action Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onOpenSharePoster()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share Poster", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onOpenFocusTimer()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Focus Timer", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onOpenAuraCard()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Listening Aura", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onOpenKordexLab()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Dynamic Island & Lab", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            TextButton(
                onClick = {
                    onDismiss()
                    onOpenSleepTimer()
                },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text("Sleep Timer", color = KordexSoftBlue)
            }
        }
    }
}

@Composable
fun ShareLyricsPosterDialog(
    mediaMetadata: MediaMetadata?,
    lyricsRaw: String?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lines =
        remember(lyricsRaw) {
            val raw = lyricsRaw.orEmpty()
            if (raw.isBlank()) {
                listOf("Feel the Azure vibe on Kordex")
            } else {
                runCatching {
                    LyricsUtils.parseLyrics(raw).map { it.text.trim() }.filter { it.isNotBlank() }
                }.getOrElse {
                    raw.lines().map { it.trim() }.filter { it.isNotBlank() }
                }.ifEmpty { listOf("Feel the Azure vibe on Kordex") }
            }
        }
    var selectedIndices by remember(lines) { mutableStateOf(setOf(0)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share Lyrics Poster") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
                // Live Silver x Azure Glass Card Preview
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF0B1B34), KordexAzure.copy(alpha = 0.85f), KordexSoftBlue.copy(alpha = 0.7f)),
                                ),
                            )
                            .border(1.dp, KordexSilver.copy(alpha = 0.6f), RoundedCornerShape(22.dp))
                            .padding(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AsyncImage(
                                model = mediaMetadata?.thumbnailUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mediaMetadata?.title ?: "Kordex",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = mediaMetadata?.artists?.joinToString { it.name }.orEmpty(),
                                    color = KordexSilver,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        val quoteText =
                            selectedIndices.sorted().mapNotNull { lines.getOrNull(it) }.joinToString("\n")
                                .ifBlank { lines.first() }
                        Text(
                            text = "“$quoteText”",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "KORDEX",
                            color = KordexSilver.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }

                Text("Pilih maksimal 4 baris lirik:", style = MaterialTheme.typography.labelMedium)
                lines.take(12).forEachIndexed { idx, line ->
                    val chosen = idx in selectedIndices
                    FilterChip(
                        selected = chosen,
                        onClick = {
                            selectedIndices =
                                if (chosen) {
                                    (selectedIndices - idx).ifEmpty { setOf(idx) }
                                } else {
                                    (selectedIndices + idx).take(4).toSet()
                                }
                        },
                        label = { Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val quote =
                        selectedIndices.sorted().mapNotNull { lines.getOrNull(it) }.joinToString("\n")
                            .ifBlank { lines.first() }
                    scope.launch {
                        sharePosterBitmap(
                            context = context,
                            title = mediaMetadata?.title ?: "Kordex",
                            artist = mediaMetadata?.artists?.joinToString { it.name }.orEmpty(),
                            artworkUrl = mediaMetadata?.thumbnailUrl,
                            quote = quote,
                        )
                        onDismiss()
                    }
                },
            ) {
                Text("Bagikan PNG")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Tutup")
            }
        },
    )
}

private suspend fun sharePosterBitmap(
    context: Context,
    title: String,
    artist: String,
    artworkUrl: String?,
    quote: String,
) {
    val file =
        withContext(Dispatchers.IO) {
            val width = 1080
            val height = 1350
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bgPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader =
                        LinearGradient(
                            0f,
                            0f,
                            width.toFloat(),
                            height.toFloat(),
                            intArrayOf(0xFF0A162B.toInt(), 0xFF1D4ED8.toInt(), 0xFF7CC6FE.toInt()),
                            null,
                            Shader.TileMode.CLAMP,
                        )
                }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

            val cardPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x33FFFFFF
                }
            canvas.drawRoundRect(RectF(72f, 120f, width - 72f, height - 120f), 56f, 56f, cardPaint)

            val borderPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3f
                    color = 0x99E6F0FC.toInt()
                }
            canvas.drawRoundRect(RectF(72f, 120f, width - 72f, height - 120f), 56f, 56f, borderPaint)

            val artBitmap =
                artworkUrl?.let { url ->
                    runCatching {
                        val req = ImageRequest.Builder(context).data(url).allowHardware(false).size(240).build()
                        context.imageLoader.execute(req).image?.toBitmap()
                    }.getOrNull()
                }
            if (artBitmap != null) {
                val scaled = Bitmap.createScaledBitmap(artBitmap, 160, 160, true)
                canvas.drawBitmap(scaled, 128f, 184f, null)
            }

            val titlePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = 44f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
            val artistPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xFFDCEBFF.toInt()
                    textSize = 32f
                }
            val textX = if (artBitmap != null) 316f else 128f
            canvas.drawText(title.take(28), textX, 245f, titlePaint)
            canvas.drawText(artist.take(34), textX, 298f, artistPaint)

            val quotePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = 56f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
            var y = 520f
            quote.lines().forEach { qLine ->
                qLine.chunked(26).forEach { part ->
                    canvas.drawText(part, 128f, y, quotePaint)
                    y += 78f
                }
                y += 18f
            }

            val brandPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0xCCE6F0FC.toInt()
                    textSize = 28f
                    letterSpacing = 0.25f
                }
            canvas.drawText("KORDEX • SILVER AZURE GLASS", 128f, height - 180f, brandPaint)

            val outFile = File(context.cacheDir, "kordex_lyrics_poster.png")
            FileOutputStream(outFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 96, out)
            }
            outFile
        }

    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
        val shareIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.startActivity(Intent.createChooser(shareIntent, "Share Kordex Poster"))
    }.onFailure {
        Toast.makeText(context, "Gagal membagikan poster", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun ListeningAuraDialog(
    mediaMetadata: MediaMetadata?,
    isPlaying: Boolean,
    onDismiss: () -> Unit,
) {
    val bass by AudioVisualizerController.bassEnergy.collectAsStateWithLifecycle()
    val pulse = 1f + (bass * 0.14f)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kordex Listening Aura") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier
                            .size(148.dp)
                            .graphicsLayer {
                                scaleX = pulse
                                scaleY = pulse
                            }
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    listOf(KordexSoftBlue, KordexAzure, Color(0xFF0B1B34)),
                                ),
                            )
                            .border(2.dp, KordexSilver.copy(alpha = 0.7f), CircleShape),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AudioVisualizerBars(
                            isPlaying = isPlaying,
                            barCount = 7,
                            primaryColor = Color.White,
                            secondaryColor = KordexSilver,
                            modifier = Modifier.size(width = 56.dp, height = 34.dp),
                        )
                        Text(
                            text = if (isPlaying) "Azure Flow" else "Calm Silver",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                Text(
                    text = mediaMetadata?.title ?: "Ready to Play",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                )
                Text(
                    text =
                        "Energimu hari ini bernuansa Soft Blue × Azure. " +
                            "Visual orb bereaksi langsung ke ketukan audio real-time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Mantap") }
        },
    )
}

@Composable
fun FocusStudyTimerDialog(
    onTimerCompletePause: () -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedMinutes by remember { mutableIntStateOf(25) }
    var remainingSeconds by remember { mutableIntStateOf(25 * 60) }
    var running by remember { mutableStateOf(false) }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (isActive && remainingSeconds > 0) {
            delay(1000L)
            remainingSeconds--
        }
        if (remainingSeconds <= 0 && running) {
            running = false
            onTimerCompletePause()
        }
    }

    val mins = remainingSeconds / 60
    val secs = remainingSeconds % 60
    val formatted = "%02d:%02d".format(mins, secs)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Focus & Study Timer") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier
                            .size(130.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF0F2242))
                            .border(3.dp, KordexSoftBlue, CircleShape),
                ) {
                    Text(
                        text = formatted,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = KordexSilver,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    listOf(15, 25, 45, 60).forEach { m ->
                        FilterChip(
                            selected = selectedMinutes == m,
                            onClick = {
                                selectedMinutes = m
                                remainingSeconds = m * 60
                                running = false
                            },
                            label = { Text("${m}m") },
                        )
                    }
                }
                Text(
                    text = "Saat timer selesai, musik otomatis berhenti biar fokus tetap terjaga.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(onClick = { running = !running }) {
                Text(if (running) "Pause Timer" else "Mulai Fokus")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Tutup") }
        },
    )
}
