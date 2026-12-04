/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.ui.screens.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import app.kordex.constants.BluetoothFadeInEnabledKey
import app.kordex.constants.CoverFlowCarouselEnabledKey
import app.kordex.constants.DynamicIslandEnabledKey
import app.kordex.constants.DynamicIslandProgressKey
import app.kordex.constants.DynamicIslandLyricsOnExpandKey
import app.kordex.constants.DynamicIslandOffsetXKey
import app.kordex.constants.DynamicIslandOffsetYKey
import app.kordex.constants.DynamicIslandScaleKey
import app.kordex.constants.DynamicIslandTheme
import app.kordex.constants.DynamicIslandThemeKey
import app.kordex.constants.DynamicIslandTickerModeKey
import app.kordex.constants.EdgeLightingEnabledKey
import app.kordex.constants.EdgeQuickDrawerEnabledKey
import app.kordex.constants.FlipToPauseEnabledKey
import app.kordex.constants.FloatingLyricsEnabledKey
import app.kordex.constants.FloatingLyricsLockedKey
import app.kordex.constants.LockScreenLyricsEnabledKey
import app.kordex.constants.MeshGradientBgEnabledKey
import app.kordex.constants.PlayerArtStyle
import app.kordex.constants.PlayerArtStyleKey
import app.kordex.constants.ShakeToSkipEnabledKey
import app.kordex.constants.SpecularTiltEnabledKey
import app.kordex.ui.component.AudioVisualizerBars
import app.kordex.utils.rememberEnumPreference
import app.kordex.utils.rememberPreference
import kotlin.math.roundToInt

private val LabAzure = Color(0xFF2F7CF6)
private val LabSoftBlue = Color(0xFF7CC6FE)
private val LabSilver = Color(0xFFE6F0FC)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KordexLabSettings(navController: NavController) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var canDrawOverlays by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    canDrawOverlays = Settings.canDrawOverlays(context)
                    hasAudioPermission =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val audioPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasAudioPermission = granted
        }

    var dynamicIslandEnabled by rememberPreference(DynamicIslandEnabledKey, defaultValue = false)
    var islandProgress by rememberPreference(DynamicIslandProgressKey, defaultValue = true)
    var lyricsOnExpand by rememberPreference(DynamicIslandLyricsOnExpandKey, defaultValue = true)
    var tickerMode by rememberPreference(DynamicIslandTickerModeKey, defaultValue = false)
    var offsetX by rememberPreference(DynamicIslandOffsetXKey, defaultValue = 0f)
    var offsetY by rememberPreference(DynamicIslandOffsetYKey, defaultValue = 14f)
    var islandScale by rememberPreference(DynamicIslandScaleKey, defaultValue = 1f)
    var islandTheme by rememberEnumPreference(DynamicIslandThemeKey, defaultValue = DynamicIslandTheme.GLASS)

    var floatingLyricsEnabled by rememberPreference(FloatingLyricsEnabledKey, defaultValue = false)
    var floatingLyricsLocked by rememberPreference(FloatingLyricsLockedKey, defaultValue = false)
    var lockScreenLyricsEnabled by rememberPreference(LockScreenLyricsEnabledKey, defaultValue = false)
    var edgeLightingEnabled by rememberPreference(EdgeLightingEnabledKey, defaultValue = false)
    var edgeDrawerEnabled by rememberPreference(EdgeQuickDrawerEnabledKey, defaultValue = false)

    var shakeToSkip by rememberPreference(ShakeToSkipEnabledKey, defaultValue = false)
    var flipToPause by rememberPreference(FlipToPauseEnabledKey, defaultValue = false)
    var btFadeIn by rememberPreference(BluetoothFadeInEnabledKey, defaultValue = true)

    var playerArtStyle by rememberEnumPreference(PlayerArtStyleKey, defaultValue = PlayerArtStyle.DEFAULT)
    var specularTilt by rememberPreference(SpecularTiltEnabledKey, defaultValue = true)
    var meshBg by rememberPreference(MeshGradientBgEnabledKey, defaultValue = true)
    var coverFlow by rememberPreference(CoverFlowCarouselEnabledKey, defaultValue = false)

    var previewExpanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Kordex Lab & Dynamic Island") },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Permission Banner
            if (!canDrawOverlays || !hasAudioPermission) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp, LabSoftBlue.copy(alpha = 0.5f), RoundedCornerShape(22.dp)),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Text(
                            text = "Izin Tambahan Overlay & Visualizer",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                        Text(
                            text =
                                "Dynamic Island & Floating Lyrics hanya muncul otomatis di luar aplikasi Kordex.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!canDrawOverlays) {
                                Button(
                                    onClick = {
                                        val intent =
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}"),
                                            )
                                        context.startActivity(intent)
                                    },
                                    modifier = Modifier.testTag("grant_overlay_button"),
                                ) {
                                    Text("Izin Overlay")
                                }
                            }
                            if (!hasAudioPermission) {
                                FilledTonalButton(
                                    onClick = { audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                    modifier = Modifier.testTag("grant_audio_visualizer_button"),
                                ) {
                                    Text("Izin Visualizer")
                                }
                            }
                        }
                    }
                }
            }

            // Live Interactive Dynamic Island Calibration Preview
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF0A162B),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            Brush.linearGradient(listOf(LabSilver.copy(alpha = 0.5f), LabAzure.copy(alpha = 0.6f))),
                            RoundedCornerShape(24.dp),
                        ),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Preview & Kalibrasi Island",
                            style = MaterialTheme.typography.labelLarge,
                            color = LabSoftBlue,
                        )
                        Text(
                            text = "Tap pill untuk cek lirik",
                            style = MaterialTheme.typography.labelSmall,
                            color = LabSilver.copy(alpha = 0.7f),
                        )
                    }

                    Box(
                        contentAlignment = Alignment.TopCenter,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(112.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .offset(x = (offsetX * 0.2f).dp, y = (offsetY * 0.25f).coerceIn(0f, 24f).dp)
                                    .graphicsLayer {
                                        scaleX = islandScale.coerceIn(0.8f, 1.35f)
                                        scaleY = islandScale.coerceIn(0.8f, 1.35f)
                                    }.clip(RoundedCornerShape(if (previewExpanded) 24.dp else 50.dp))
                                    .background(Color(0xFF102444))
                                    .border(
                                        1.2.dp,
                                        Brush.linearGradient(listOf(LabSilver, LabAzure)),
                                        RoundedCornerShape(if (previewExpanded) 24.dp else 50.dp),
                                    ).clickable { previewExpanded = !previewExpanded }
                                    .animateContentSize()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.size(22.dp).clip(CircleShape).background(LabAzure),
                                    ) {
                                        Icon(
                                            Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                    Text(
                                        text = if (tickerMode && !previewExpanded) "Azure breeze on my mind..." else "Kordex Mix — Live",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    AudioVisualizerBars(
                                        isPlaying = true,
                                        barCount = 4,
                                        modifier = Modifier.size(width = 18.dp, height = 14.dp),
                                    )
                                }
                                if (previewExpanded && lyricsOnExpand) {
                                    Text(
                                        text = "♫ Silver waves & soft blue sky tonight...",
                                        color = LabSilver,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    LabSliderRow(
                        label = "Posisi Horizontal (X): ${offsetX.roundToInt()}dp",
                        value = offsetX,
                        valueRange = -120f..120f,
                        onValueChange = { offsetX = it },
                    )
                    LabSliderRow(
                        label = "Posisi Vertikal (Y): ${offsetY.roundToInt()}dp",
                        value = offsetY,
                        valueRange = 0f..90f,
                        onValueChange = { offsetY = it },
                    )
                    LabSliderRow(
                        label = "Skala Island: ${(islandScale * 100).roundToInt()}%",
                        value = islandScale,
                        valueRange = 0.8f..1.35f,
                        onValueChange = { islandScale = it },
                    )
                }
            }

            // Section 1: Dynamic Island & Overlays (External Only)
            LabSectionCard(title = "Dynamic Island & Overlays (Luar App)") {
                LabSwitchRow(
                    icon = Icons.Rounded.PhoneAndroid,
                    title = "Dynamic Island",
                    subtitle = "Muncul otomatis saat lo keluar dari aplikasi Kordex",
                    checked = dynamicIslandEnabled,
                    onCheckedChange = { dynamicIslandEnabled = it },
                    testTag = "switch_dynamic_island",
                )
                LabSwitchRow(
                    icon = Icons.Rounded.GraphicEq,
                    title = "Progress Bar Island",
                    subtitle = "Garis progres + waktu lagu pas island diperbesar, kayak mini player",
                    checked = islandProgress,
                    onCheckedChange = { islandProgress = it },
                )
                LabSwitchRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Lirik 1-Baris saat Di-klik",
                    subtitle = "Perbesar pill untuk menampilkan 1 baris lirik real-time",
                    checked = lyricsOnExpand,
                    onCheckedChange = { lyricsOnExpand = it },
                )
                Text(
                    text = "Tema Dynamic Island",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    listOf(
                        DynamicIslandTheme.GLASS to "Glass",
                        DynamicIslandTheme.SOLID_DARK to "Solid Dark",
                        DynamicIslandTheme.COVER_TINT to "Cover Tint",
                    ).forEach { (theme, label) ->
                        FilterChip(
                            selected = islandTheme == theme,
                            onClick = { islandTheme = theme },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
                Text(
                    text =
                        when (islandTheme) {
                            DynamicIslandTheme.GLASS ->
                                "Kaca putih transparan + teks tinta gelap biar tetap kebaca (default)"
                            DynamicIslandTheme.SOLID_DARK ->
                                "Pill nyaris hitam + teks putih, gaya island klasik Kordex"
                            DynamicIslandTheme.COVER_TINT ->
                                "Warna island ngikutin cover lagu yang lagi main; kalau cover nggak ada, balik ke Solid Dark"
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LabSwitchRow(
                    icon = Icons.Rounded.GraphicEq,
                    title = "Live Lyric Ticker Mode",
                    subtitle = "Tampilkan penggalan lirik langsung di pill mini",
                    checked = tickerMode,
                    onCheckedChange = { tickerMode = it },
                )
                LabSwitchRow(
                    icon = Icons.Rounded.Layers,
                    title = "Floating Lyrics Bubble",
                    subtitle = "Balon lirik mengambang transparan saat buka app lain",
                    checked = floatingLyricsEnabled,
                    onCheckedChange = { floatingLyricsEnabled = it },
                    testTag = "switch_floating_lyrics",
                )
                LabSwitchRow(
                    icon = Icons.Rounded.LockOpen,
                    title = "Kunci Sentuhan Floating Lyrics",
                    subtitle = "Sentuhan tembus ke layar belakang ketika terkunci",
                    checked = floatingLyricsLocked,
                    onCheckedChange = { floatingLyricsLocked = it },
                )
                LabSwitchRow(
                    icon = Icons.Rounded.Lock,
                    title = "Lirik di Layar Kunci",
                    subtitle = "Lirik tersinkron per kata tampil full-screen pas layar kekunci",
                    checked = lockScreenLyricsEnabled,
                    onCheckedChange = { lockScreenLyricsEnabled = it },
                    testTag = "switch_lock_screen_lyrics",
                )
                LabSwitchRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Edge Lighting Beat",
                    subtitle = "Kilau tepi layar Soft Blue × Azure mengikuti bass",
                    checked = edgeLightingEnabled,
                    onCheckedChange = { edgeLightingEnabled = it },
                    testTag = "switch_edge_lighting",
                )
                LabSwitchRow(
                    icon = Icons.Rounded.Tune,
                    title = "Edge Quick Drawer",
                    subtitle = "Laci antrean mini di pinggir kanan layar",
                    checked = edgeDrawerEnabled,
                    onCheckedChange = { edgeDrawerEnabled = it },
                )
            }

            // Section 2: Tampilan Player & Liquid Glass
            LabSectionCard(title = "Tampilan Player & Liquid Glass") {
                Text(
                    text = "Gaya Cover Art Player",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    listOf(
                        PlayerArtStyle.DEFAULT to "Default",
                        PlayerArtStyle.VINYL to "Vinyl",
                        PlayerArtStyle.CD_JEWEL to "CD Case",
                        PlayerArtStyle.GLASS_SLEEVE to "Glass",
                    ).forEach { (style, label) ->
                        FilterChip(
                            selected = playerArtStyle == style,
                            onClick = { playerArtStyle = style },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
                LabSwitchRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Specular Highlight Tilt",
                    subtitle = "Kilau silver kaca bereaksi terhadap kemiringan HP",
                    checked = specularTilt,
                    onCheckedChange = { specularTilt = it },
                )
                LabSwitchRow(
                    icon = Icons.Rounded.Layers,
                    title = "Animated Mesh Gradient",
                    subtitle = "Latar animasi halus Azure × Soft Blue di player utama",
                    checked = meshBg,
                    onCheckedChange = { meshBg = it },
                )
                LabSwitchRow(
                    icon = Icons.Rounded.Tune,
                    title = "Cover Flow Queue Carousel",
                    subtitle = "Deretan cover 3D antrean lagu tepat di layar player",
                    checked = coverFlow,
                    onCheckedChange = { coverFlow = it },
                )
            }

            // Section 3: Sensor & Audio
            LabSectionCard(title = "Sensor Gestures & Audio") {
                LabSwitchRow(
                    icon = Icons.Rounded.Sensors,
                    title = "Shake to Skip Track",
                    subtitle = "Goyang HP untuk langsung lompat ke lagu berikutnya",
                    checked = shakeToSkip,
                    onCheckedChange = { shakeToSkip = it },
                    testTag = "switch_shake_skip",
                )
                LabSwitchRow(
                    icon = Icons.Rounded.PhoneAndroid,
                    title = "Flip Face-Down to Pause",
                    subtitle = "Balikkan layar HP ke bawah untuk otomatis menjeda lagu",
                    checked = flipToPause,
                    onCheckedChange = { flipToPause = it },
                )
                LabSwitchRow(
                    icon = Icons.Rounded.Bluetooth,
                    title = "Bluetooth Gentle Fade-In",
                    subtitle = "Volume naik perlahan saat TWS/headset Bluetooth tersambung",
                    checked = btFadeIn,
                    onCheckedChange = { btFadeIn = it },
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun LabSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

@Composable
private fun LabSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onCheckedChange(!checked) }
                .padding(vertical = 6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier,
        )
    }
}

@Composable
private fun LabSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = LabSilver,
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
        )
    }
}
