/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.overlay

import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import app.kordex.MainActivity
import app.kordex.audio.AudioVisualizerController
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
import app.kordex.constants.FloatingLyricsEnabledKey
import app.kordex.constants.FloatingLyricsLockedKey
import app.kordex.constants.LockScreenLyricsEnabledKey
import app.kordex.extensions.toEnum
import app.kordex.playback.MusicService
import app.kordex.videolyrics.ArtworkPalette
import app.kordex.videolyrics.LyricLine
import app.kordex.videolyrics.LyricWord
import app.kordex.videolyrics.VideoArtworkPaletteExtractor
import app.kordex.ui.component.AudioVisualizerBars
import app.kordex.utils.dataStore
import kotlin.math.roundToInt

private data class OverlayPrefsSnapshot(
    val dynamicIslandEnabled: Boolean = false,
    val lyricsOnExpand: Boolean = true,
    val tickerMode: Boolean = false,
    val offsetX: Float = 0f,
    val offsetY: Float = 14f,
    val scale: Float = 1f,
    val showProgress: Boolean = true,
    val dynamicIslandTheme: DynamicIslandTheme = DynamicIslandTheme.GLASS,
    val floatingLyricsEnabled: Boolean = false,
    val floatingLyricsLocked: Boolean = false,
    val lockScreenLyricsEnabled: Boolean = false,
    val edgeLightingEnabled: Boolean = false,
    val edgeQuickDrawerEnabled: Boolean = false,
)

class KordexOverlayService :
    Service(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val store = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = store

    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager

    private val prefsFlow = MutableStateFlow(OverlayPrefsSnapshot())

    private var islandView: ComposeView? = null
    private var islandParams: WindowManager.LayoutParams? = null

    private var lyricsView: ComposeView? = null
    private var lyricsParams: WindowManager.LayoutParams? = null

    private var edgeLightingView: ComposeView? = null
    private var edgeDrawerView: ComposeView? = null
    private var edgeDrawerParams: WindowManager.LayoutParams? = null

    private var lockLyricsView: ComposeView? = null

    private var keyguardManager: KeyguardManager? = null
    private val lockStateFlow = MutableStateFlow(false)

    private val lockStateReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                when (intent?.action) {
                    Intent.ACTION_USER_PRESENT -> lockStateFlow.value = false
                    Intent.ACTION_SCREEN_OFF, Intent.ACTION_SCREEN_ON -> refreshLockState()
                }
            }
        }

    private fun refreshLockState() {
        lockStateFlow.value = keyguardManager?.isKeyguardLocked == true
    }

    private var stateJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        refreshLockState()
        val lockIntentFilter =
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(lockStateReceiver, lockIntentFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(lockStateReceiver, lockIntentFilter)
        }

        stateJob =
            serviceScope.launch {
                launch {
                    applicationContext.dataStore.data.collectLatest { prefs ->
                        prefsFlow.value =
                            OverlayPrefsSnapshot(
                                dynamicIslandEnabled = prefs[DynamicIslandEnabledKey] ?: false,
                                lyricsOnExpand = prefs[DynamicIslandLyricsOnExpandKey] ?: true,
                                tickerMode = prefs[DynamicIslandTickerModeKey] ?: false,
                                offsetX = prefs[DynamicIslandOffsetXKey] ?: 0f,
                                offsetY = prefs[DynamicIslandOffsetYKey] ?: 14f,
                                scale = prefs[DynamicIslandScaleKey] ?: 1f,
                                showProgress = prefs[DynamicIslandProgressKey] ?: true,
                                dynamicIslandTheme = prefs[DynamicIslandThemeKey].toEnum(DynamicIslandTheme.GLASS),
                                floatingLyricsEnabled = prefs[FloatingLyricsEnabledKey] ?: false,
                                floatingLyricsLocked = prefs[FloatingLyricsLockedKey] ?: false,
                                lockScreenLyricsEnabled = prefs[LockScreenLyricsEnabledKey] ?: false,
                                edgeLightingEnabled = prefs[EdgeLightingEnabledKey] ?: false,
                                edgeQuickDrawerEnabled = prefs[EdgeQuickDrawerEnabledKey] ?: false,
                            )
                    }
                }

                combine(KordexOverlayStateHolder.state, prefsFlow, lockStateFlow) { snapshot, prefs, deviceLocked ->
                    Triple(snapshot, prefs, deviceLocked)
                }.collectLatest { (snapshot, prefs, deviceLocked) ->
                    reconcileWindows(snapshot, prefs, deviceLocked)
                }
            }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int = START_STICKY

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun createComposeWindow(): ComposeView =
        ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@KordexOverlayService)
            setViewTreeViewModelStoreOwner(this@KordexOverlayService)
            setViewTreeSavedStateRegistryOwner(this@KordexOverlayService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        }

    private fun reconcileWindows(
        snapshot: KordexOverlaySnapshot,
        prefs: OverlayPrefsSnapshot,
        deviceLocked: Boolean,
    ) {
        val canDraw = Settings.canDrawOverlays(this)

        // 0. Lock Screen Lyrics — full-screen takeover, ONLY while the keyguard is
        // locked and music is playing. While it is up, every other overlay stays
        // down (their show conditions below all include !showLockLyrics via
        // allowExternal), so it never fights the Dynamic Island.
        val showLockLyrics =
            canDraw &&
                prefs.lockScreenLyricsEnabled &&
                snapshot.hasActiveMedia &&
                snapshot.isPlaying &&
                deviceLocked
        if (showLockLyrics) {
            if (lockLyricsView == null) {
                val params =
                    WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        overlayWindowType(),
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                        PixelFormat.TRANSLUCENT,
                    )
                val view =
                    createComposeWindow().apply {
                        setContent {
                            val currentSnap by KordexOverlayStateHolder.state.collectAsStateWithLifecycle()
                            LockScreenLyricsContent(snapshot = currentSnap)
                        }
                    }
                runCatching {
                    windowManager.addView(view, params)
                    lockLyricsView = view
                }
            }
        } else {
            removeViewSafely(lockLyricsView)
            lockLyricsView = null
        }

        // Strict rule: overlays ONLY outside Kordex (!isAppInForeground)
        val allowExternal = canDraw && !snapshot.isAppInForeground && snapshot.hasActiveMedia && !showLockLyrics

        // 1. Dynamic Island Pro
        val showIsland = allowExternal && prefs.dynamicIslandEnabled
        if (showIsland) {
            val density = resources.displayMetrics.density
            val xPx = (prefs.offsetX * density).roundToInt()
            val yPx = (prefs.offsetY * density).roundToInt()
            if (islandView == null) {
                val params =
                    WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        overlayWindowType(),
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT,
                    ).apply {
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        x = xPx
                        y = yPx
                    }
                val view =
                    createComposeWindow().apply {
                        setContent {
                            val currentSnap by KordexOverlayStateHolder.state.collectAsStateWithLifecycle()
                            val currentPrefs by prefsFlow.collectAsStateWithLifecycle()
                            DynamicIslandOverlayContent(
                                snapshot = currentSnap,
                                lyricsOnExpand = currentPrefs.lyricsOnExpand,
                                tickerMode = currentPrefs.tickerMode,
                                scale = currentPrefs.scale,
                                showProgress = currentPrefs.showProgress,
                                theme = currentPrefs.dynamicIslandTheme,
                                onTogglePlayPause = { sendMusicAction(ACTION_KORDEX_PLAY_PAUSE) },
                                onNext = { sendMusicAction(ACTION_KORDEX_NEXT) },
                                onPrevious = { sendMusicAction(ACTION_KORDEX_PREV) },
                                onOpenApp = ::openMainApp,
                            )
                        }
                    }
                runCatching {
                    windowManager.addView(view, params)
                    islandView = view
                    islandParams = params
                }
            } else {
                val params = islandParams
                val view = islandView
                if (params != null && view != null && (params.x != xPx || params.y != yPx)) {
                    params.x = xPx
                    params.y = yPx
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
            }
        } else {
            removeViewSafely(islandView)
            islandView = null
            islandParams = null
        }

        // 2. Floating Lyrics Bubble
        val showLyrics = allowExternal && prefs.floatingLyricsEnabled
        if (showLyrics) {
            val touchFlags =
                if (prefs.floatingLyricsLocked) {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                }
            if (lyricsView == null) {
                val density = resources.displayMetrics.density
                val params =
                    WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        overlayWindowType(),
                        touchFlags,
                        PixelFormat.TRANSLUCENT,
                    ).apply {
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        x = 0
                        y = (160 * density).roundToInt()
                    }
                val view =
                    createComposeWindow().apply {
                        setContent {
                            val currentSnap by KordexOverlayStateHolder.state.collectAsStateWithLifecycle()
                            val currentPrefs by prefsFlow.collectAsStateWithLifecycle()
                            val scope = rememberCoroutineScope()
                            FloatingLyricsBubbleContent(
                                snapshot = currentSnap,
                                locked = currentPrefs.floatingLyricsLocked,
                                onToggleLock = {
                                    scope.launch {
                                        applicationContext.dataStore.edit { editPrefs ->
                                            editPrefs[FloatingLyricsLockedKey] = !currentPrefs.floatingLyricsLocked
                                        }
                                    }
                                },
                                onDragDelta = { dx, dy ->
                                    if (!currentPrefs.floatingLyricsLocked) {
                                        params.x += dx.roundToInt()
                                        params.y += dy.roundToInt()
                                        runCatching { windowManager.updateViewLayout(this, params) }
                                    }
                                },
                            )
                        }
                    }
                runCatching {
                    windowManager.addView(view, params)
                    lyricsView = view
                    lyricsParams = params
                }
            } else {
                val params = lyricsParams
                val view = lyricsView
                if (params != null && view != null && params.flags != touchFlags) {
                    params.flags = touchFlags
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
            }
        } else {
            removeViewSafely(lyricsView)
            lyricsView = null
            lyricsParams = null
        }

        // 3. Edge Lighting Beat (Non-touchable border aura synced to bass)
        val showEdgeLight = allowExternal && prefs.edgeLightingEnabled && snapshot.isPlaying
        if (showEdgeLight) {
            if (edgeLightingView == null) {
                val params =
                    WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                        overlayWindowType(),
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT,
                    )
                val view =
                    createComposeWindow().apply {
                        setContent {
                            EdgeLightingOverlayCanvas()
                        }
                    }
                runCatching {
                    windowManager.addView(view, params)
                    edgeLightingView = view
                }
            }
        } else {
            removeViewSafely(edgeLightingView)
            edgeLightingView = null
        }

        // 4. Edge Quick Drawer
        val showEdgeDrawer = allowExternal && prefs.edgeQuickDrawerEnabled
        if (showEdgeDrawer) {
            if (edgeDrawerView == null) {
                val params =
                    WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        overlayWindowType(),
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                        PixelFormat.TRANSLUCENT,
                    ).apply {
                        gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    }
                val view =
                    createComposeWindow().apply {
                        setContent {
                            val currentSnap by KordexOverlayStateHolder.state.collectAsStateWithLifecycle()
                            EdgeQuickDrawerOverlayContent(
                                snapshot = currentSnap,
                                onTogglePlayPause = { sendMusicAction(ACTION_KORDEX_PLAY_PAUSE) },
                                onNext = { sendMusicAction(ACTION_KORDEX_NEXT) },
                                onPlayQueueIndex = { index ->
                                    sendMusicAction(ACTION_KORDEX_PLAY_QUEUE_INDEX) {
                                        putExtra(EXTRA_QUEUE_INDEX, index)
                                    }
                                },
                                onOpenApp = ::openMainApp,
                            )
                        }
                    }
                runCatching {
                    windowManager.addView(view, params)
                    edgeDrawerView = view
                    edgeDrawerParams = params
                }
            }
        } else {
            removeViewSafely(edgeDrawerView)
            edgeDrawerView = null
            edgeDrawerParams = null
        }
    }

    private fun removeViewSafely(view: ComposeView?) {
        if (view != null) {
            runCatching { windowManager.removeView(view) }
        }
    }

    private inline fun sendMusicAction(
        action: String,
        configure: Intent.() -> Unit = {},
    ) {
        val intent = Intent(action).setClass(this, MusicService::class.java).apply(configure)
        runCatching { startService(intent) }
    }

    private fun openMainApp() {
        val intent =
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        runCatching { startActivity(intent) }
    }

    override fun onDestroy() {
        stateJob?.cancel()
        runCatching { unregisterReceiver(lockStateReceiver) }
        removeViewSafely(islandView)
        removeViewSafely(lyricsView)
        removeViewSafely(edgeLightingView)
        removeViewSafely(edgeDrawerView)
        removeViewSafely(lockLyricsView)
        islandView = null
        lyricsView = null
        edgeLightingView = null
        edgeDrawerView = null
        lockLyricsView = null
        serviceScope.cancel()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
        super.onDestroy()
    }

    companion object {
        const val ACTION_KORDEX_PLAY_PAUSE = "app.kordex.OVERLAY_PLAY_PAUSE"
        const val ACTION_KORDEX_NEXT = "app.kordex.OVERLAY_NEXT"
        const val ACTION_KORDEX_PREV = "app.kordex.OVERLAY_PREV"
        const val ACTION_KORDEX_PLAY_QUEUE_INDEX = "app.kordex.OVERLAY_PLAY_QUEUE_INDEX"
        const val ACTION_KORDEX_SHUFFLE_LIKED = "app.kordex.TILE_SHUFFLE_LIKED"
        const val EXTRA_QUEUE_INDEX = "kordex_queue_index"

        fun syncRunningState(
            context: Context,
            anyOverlayEnabled: Boolean,
        ) {
            val canDraw = Settings.canDrawOverlays(context)
            val intent = Intent(context, KordexOverlayService::class.java)
            if (anyOverlayEnabled && canDraw) {
                runCatching { context.startService(intent) }
            } else {
                runCatching { context.stopService(intent) }
            }
        }
    }
}

private val PillBg = Color(0xFF0A1629)
private val PillRimSilver = Color(0xFFE6F0FC)
private val PillSoftBlue = Color(0xFF7CC6FE)
private val PillAzure = Color(0xFF2F7CF6)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DynamicIslandOverlayContent(
    snapshot: KordexOverlaySnapshot,
    lyricsOnExpand: Boolean,
    tickerMode: Boolean,
    scale: Float,
    showProgress: Boolean,
    theme: DynamicIslandTheme,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onOpenApp: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val clampedScale = scale.coerceIn(0.8f, 1.35f)
    val animatedScale by animateFloatAsState(
        targetValue = if (expanded) clampedScale * 1.03f else clampedScale,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "islandScale",
    )

    // COVER_TINT only: palette for the current artwork, via the Video Lyrics
    // extractor (cache first; otherwise load the artwork once through Coil —
    // the same pattern VideoLyricsViewModel.loadArtworkBitmap uses). Null
    // palette -> resolveDynamicIslandColors falls back to SOLID_DARK.
    val context = LocalContext.current
    var coverPalette by remember(snapshot.mediaId) { mutableStateOf<ArtworkPalette?>(null) }
    LaunchedEffect(theme, snapshot.mediaId, snapshot.artworkUrl) {
        if (theme != DynamicIslandTheme.COVER_TINT) {
            coverPalette = null
            return@LaunchedEffect
        }
        val paletteKey = snapshot.mediaId ?: snapshot.artworkUrl
        coverPalette = paletteKey?.let { VideoArtworkPaletteExtractor.getCached(it) }
        if (coverPalette == null && paletteKey != null && !snapshot.artworkUrl.isNullOrBlank()) {
            coverPalette =
                runCatching {
                    val request =
                        ImageRequest
                            .Builder(context)
                            .data(snapshot.artworkUrl)
                            .allowHardware(false)
                            .size(256)
                            .build()
                    val bitmap = context.imageLoader.execute(request).image?.toBitmap()
                    bitmap?.let { VideoArtworkPaletteExtractor.extractPalette(paletteKey, it) }
                }.getOrNull()
        }
    }
    val colors = resolveDynamicIslandColors(theme, coverPalette)

    // Interpolated position so the word-timed lyrics stay in sync between the
    // holder's event-driven snapshot updates (same estimator the lock screen uses).
    val estimatedPositionMs = rememberEstimatedPositionMs(snapshot)

    val cornerShape = RoundedCornerShape(if (expanded) 26.dp else 50.dp)
    val backgroundBrush =
        Brush.linearGradient(
            listOf(colors.backgroundTop, colors.backgroundBottom),
        )
    val borderBrush =
        Brush.linearGradient(
            listOf(colors.borderStart, colors.borderEnd),
        )

    Box(
        modifier =
            Modifier
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .graphicsLayer {
                    scaleX = animatedScale
                    scaleY = animatedScale
                }.clip(cornerShape)
                .background(backgroundBrush, cornerShape)
                .border(1.25.dp, borderBrush, cornerShape)
                .combinedClickable(
                    onClick = { expanded = !expanded },
                    onLongClick = onOpenApp,
                ).animateContentSize(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
                ).padding(
                    horizontal = if (expanded) 14.dp else 11.dp,
                    vertical = if (expanded) 10.dp else 7.dp,
                ),
    ) {
        if (!expanded) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.widthIn(min = 176.dp, max = 250.dp),
            ) {
                IslandArtworkThumb(
                    url = snapshot.artworkUrl,
                    sizeDp = 24,
                    borderColor = colors.artworkBorder,
                    placeholderColor = colors.artworkPlaceholder,
                    placeholderIconColor = colors.controlIcon,
                )
                val compactLabel =
                    if (tickerMode && snapshot.currentLyricLine.isNotBlank()) {
                        snapshot.currentLyricLine
                    } else {
                        snapshot.trackTitle.ifBlank { "Kordex" }
                    }
                Text(
                    text = compactLabel,
                    color = colors.primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AudioVisualizerBars(
                    isPlaying = snapshot.isPlaying,
                    barCount = 4,
                    primaryColor = colors.visualizerPrimary,
                    secondaryColor = colors.visualizerSecondary,
                    modifier = Modifier.size(width = 18.dp, height = 14.dp),
                )
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.widthIn(min = 256.dp, max = 310.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IslandArtworkThumb(
                        url = snapshot.artworkUrl,
                        sizeDp = 40,
                        rounded = true,
                        borderColor = colors.artworkBorder,
                        placeholderColor = colors.artworkPlaceholder,
                        placeholderIconColor = colors.controlIcon,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = snapshot.trackTitle.ifBlank { "Kordex" },
                            color = colors.primaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = snapshot.artist,
                            color = colors.secondaryText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    AudioVisualizerBars(
                        isPlaying = snapshot.isPlaying,
                        barCount = 5,
                        primaryColor = colors.visualizerPrimary,
                        secondaryColor = colors.visualizerSecondary,
                        modifier = Modifier.size(width = 24.dp, height = 18.dp),
                    )
                }

                // Synced lyrics inside the expanded island: same word-timed
                // rendering as the lock screen (prev/next dimmed, current line
                // highlighted per word), with the plain current/next line pair
                // as fallback when no timed document matches this song.
                if (lyricsOnExpand) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.lyricSurface)
                                .border(0.75.dp, colors.lyricBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        SyncedLyricsBlock(
                            snapshot = snapshot,
                            positionMs = estimatedPositionMs,
                            prevNextColor = colors.lyricPrevNext,
                            sungColor = colors.lyricSung,
                            currentColor = colors.lyricCurrent,
                            upcomingColor = colors.lyricUpcoming,
                            fallbackPrimaryColor = colors.lyricSung,
                            fallbackSecondaryColor = colors.lyricPrevNext,
                            prevNextFontSize = 11.sp,
                            currentFontSize = 13.sp,
                            textAlign = TextAlign.Start,
                            currentMaxLines = 2,
                        )
                    }
                }

                if (showProgress && snapshot.durationMs > 0L) {
                    val progressFraction =
                        (snapshot.positionMs.toFloat() / snapshot.durationMs.toFloat()).coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(colors.progressTrack),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth(progressFraction)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(colors.progressFillStart, colors.progressFillEnd),
                                            ),
                                        ),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = formatIslandTime(snapshot.positionMs),
                                color = colors.secondaryText,
                                fontSize = 9.sp,
                            )
                            Text(
                                text = formatIslandTime(snapshot.durationMs),
                                color = colors.secondaryText,
                                fontSize = 9.sp,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onPrevious, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.SkipPrevious,
                            contentDescription = "Previous",
                            tint = colors.controlIcon,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(listOf(colors.playButtonTop, colors.playButtonBottom)),
                                ).clickable { onTogglePlayPause() },
                    ) {
                        Icon(
                            if (snapshot.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            tint = colors.playButtonIcon,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.SkipNext,
                            contentDescription = "Next",
                            tint = colors.controlIcon,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
private fun formatIslandTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

@Composable
private fun IslandArtworkThumb(
    url: String?,
    sizeDp: Int,
    rounded: Boolean = false,
    borderColor: Color = PillRimSilver.copy(alpha = 0.5f),
    placeholderColor: Color = PillAzure.copy(alpha = 0.35f),
    placeholderIconColor: Color = PillRimSilver,
) {
    val thumbShape = if (rounded) RoundedCornerShape(10.dp) else CircleShape
    if (!url.isNullOrBlank()) {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .size(sizeDp.dp)
                    .clip(thumbShape)
                    .border(0.8.dp, borderColor, thumbShape),
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(sizeDp.dp)
                    .clip(thumbShape)
                    .background(placeholderColor),
        ) {
            Icon(
                Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = placeholderIconColor,
                modifier = Modifier.size((sizeDp * 0.6f).dp),
            )
        }
    }
}

@Composable
private fun FloatingLyricsBubbleContent(
    snapshot: KordexOverlaySnapshot,
    locked: Boolean,
    onToggleLock: () -> Unit,
    onDragDelta: (Float, Float) -> Unit,
) {
    val activeLine = snapshot.currentLyricLine.ifBlank { snapshot.trackTitle.ifBlank { "Kordex Lyrics" } }
    val nextLine = snapshot.nextLyricLine.ifBlank { snapshot.artist }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = PillBg.copy(alpha = 0.88f),
        modifier =
            Modifier
                .padding(8.dp)
                .widthIn(min = 210.dp, max = 300.dp)
                .border(
                    1.dp,
                    Brush.linearGradient(listOf(PillRimSilver.copy(alpha = 0.6f), PillSoftBlue.copy(alpha = 0.6f))),
                    RoundedCornerShape(22.dp),
                ).pointerInput(locked) {
                    if (!locked) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDragDelta(dragAmount.x, dragAmount.y)
                        }
                    }
                },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = activeLine,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (nextLine.isNotBlank()) {
                    Text(
                        text = nextLine,
                        color = PillSoftBlue.copy(alpha = 0.82f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            IconButton(onClick = onToggleLock, modifier = Modifier.size(30.dp)) {
                Icon(
                    if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    contentDescription = "Lock Lyrics",
                    tint = PillRimSilver.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun EdgeLightingOverlayCanvas() {
    val bass by AudioVisualizerController.bassEnergy.collectAsStateWithLifecycle()
    val alpha = (0.18f + bass * 0.62f).coerceIn(0.15f, 0.85f)
    Canvas(modifier = Modifier.fillMaxSize()) {
        val strokePx = (4.dp.toPx() + bass * 8.dp.toPx())
        drawRoundRect(
            brush =
                Brush.linearGradient(
                    listOf(
                        PillRimSilver.copy(alpha = alpha * 0.85f),
                        PillSoftBlue.copy(alpha = alpha),
                        PillAzure.copy(alpha = alpha),
                        PillSoftBlue.copy(alpha = alpha),
                    ),
                ),
            topLeft = Offset(strokePx / 2f, strokePx / 2f),
            size = Size(size.width - strokePx, size.height - strokePx),
            cornerRadius = CornerRadius(38.dp.toPx(), 38.dp.toPx()),
            style = Stroke(width = strokePx),
        )
    }
}

@Composable
private fun EdgeQuickDrawerOverlayContent(
    snapshot: KordexOverlaySnapshot,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onOpenApp: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(end = 2.dp),
    ) {
        AnimatedVisibility(visible = open) {
            Surface(
                shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp),
                color = PillBg.copy(alpha = 0.94f),
                modifier =
                    Modifier
                        .width(216.dp)
                        .border(
                            1.dp,
                            Brush.linearGradient(listOf(PillRimSilver.copy(alpha = 0.65f), PillAzure.copy(alpha = 0.7f))),
                            RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp),
                        ),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Kordex Quick",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = PillSoftBlue,
                            modifier = Modifier.clickable { onOpenApp() },
                        )
                        Row {
                            IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (snapshot.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = "Play/Pause",
                                    tint = Color.White,
                                )
                            }
                            IconButton(onClick = onNext, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = PillRimSilver)
                            }
                        }
                    }

                    if (snapshot.upNext.isNotEmpty()) {
                        snapshot.upNext.take(4).forEach { item ->
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.06f))
                                        .clickable {
                                            onPlayQueueIndex(item.queueIndex)
                                            open = false
                                        }.padding(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.artist.isNotBlank()) {
                                    Text(
                                        text = item.artist,
                                        color = PillRimSilver.copy(alpha = 0.7f),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = snapshot.trackTitle.ifBlank { "No Queue" },
                            color = PillRimSilver,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Edge handle pill
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .height(68.dp)
                    .width(24.dp)
                    .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                    .background(Brush.verticalGradient(listOf(PillAzure, PillSoftBlue)))
                    .border(
                        1.dp,
                        PillRimSilver.copy(alpha = 0.8f),
                        RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
                    ).clickable { open = !open },
        ) {
            Icon(
                Icons.Rounded.QueueMusic,
                contentDescription = "Quick Queue Drawer",
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Interpolates the playback position between the event-driven snapshot updates:
 * the holder's positionMs only changes on player events, so while playing we
 * advance it locally from the last anchor (re-anchored on every snapshot change).
 */
@Composable
private fun rememberEstimatedPositionMs(snapshot: KordexOverlaySnapshot): Long {
    var anchorPosition by remember { mutableStateOf(snapshot.positionMs) }
    var anchorTime by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(snapshot.positionMs, snapshot.mediaId, snapshot.isPlaying) {
        anchorPosition = snapshot.positionMs
        anchorTime = SystemClock.elapsedRealtime()
    }
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(snapshot.isPlaying, snapshot.mediaId) {
        while (snapshot.isPlaying) {
            now = SystemClock.elapsedRealtime()
            delay(100)
        }
    }
    val estimated =
        if (snapshot.isPlaying) anchorPosition + (now - anchorTime) else anchorPosition
    val duration = snapshot.durationMs
    return if (duration > 0L) estimated.coerceIn(0L, duration) else estimated.coerceAtLeast(0L)
}

/** Previous/current/next lines resolved from the snapshot's word-timed document. */
private data class TimedLyricsWindow(
    val previousLine: LyricLine?,
    val currentLine: LyricLine?,
    val nextLine: LyricLine?,
    val activeIndex: Int,
)

/**
 * Resolves the timed-lyrics window for [positionMs], or null when there is no
 * usable document: none published, empty, or its videoId does not match the
 * currently playing media (stale document from the previous song).
 */
private fun resolveTimedLyricsWindow(
    snapshot: KordexOverlaySnapshot,
    positionMs: Long,
): TimedLyricsWindow? {
    val document = snapshot.lyricsDocument?.takeIf { it.videoId == snapshot.mediaId } ?: return null
    val lines = document.lines
    if (lines.isEmpty()) return null
    val activeIndex = lines.indexOfLast { it.startMs <= positionMs }
    return TimedLyricsWindow(
        previousLine = if (activeIndex > 0) lines[activeIndex - 1] else null,
        currentLine =
            when {
                activeIndex >= 0 -> lines[activeIndex]
                else -> lines.firstOrNull()
            },
        nextLine =
            when {
                activeIndex >= 0 -> lines.getOrNull(activeIndex + 1)
                else -> lines.getOrNull(1)
            },
        activeIndex = activeIndex,
    )
}

/**
 * Shared synced-lyrics rendering used by BOTH the lock-screen lyrics and the
 * expanded Dynamic Island: previous/next lines dimmed, the current line with
 * per-word highlighting from the word-timed document. Falls back to the plain
 * current/next line pair from the snapshot when no timed document applies.
 */
@Composable
private fun SyncedLyricsBlock(
    snapshot: KordexOverlaySnapshot,
    positionMs: Long,
    prevNextColor: Color,
    sungColor: Color,
    currentColor: Color,
    upcomingColor: Color,
    fallbackPrimaryColor: Color,
    fallbackSecondaryColor: Color,
    prevNextFontSize: TextUnit,
    currentFontSize: TextUnit,
    textAlign: TextAlign,
    currentMaxLines: Int,
    prevNextMaxLines: Int = 1,
    lineSpacing: Dp = 4.dp,
    fallbackFontWeight: FontWeight = FontWeight.Medium,
    fallbackUseTitleWhenBlank: Boolean = true,
) {
    val window = resolveTimedLyricsWindow(snapshot, positionMs)
    val previousLine = window?.previousLine
    val currentLine = window?.currentLine
    val nextLine = window?.nextLine
    Column(
        horizontalAlignment =
            if (textAlign == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(lineSpacing),
    ) {
        if (window != null) {
            if (previousLine != null) {
                Text(
                    text = previousLine.text,
                    color = prevNextColor,
                    fontSize = prevNextFontSize,
                    textAlign = textAlign,
                    maxLines = prevNextMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (currentLine != null) {
                Text(
                    text =
                        buildTimedLyricLine(
                            line = currentLine,
                            positionMs = if (window.activeIndex >= 0) positionMs else 0L,
                            sungColor = sungColor,
                            currentColor = currentColor,
                            upcomingColor = upcomingColor,
                        ),
                    fontSize = currentFontSize,
                    fontWeight = FontWeight.Bold,
                    textAlign = textAlign,
                    maxLines = currentMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (nextLine != null) {
                Text(
                    text = nextLine.text,
                    color = prevNextColor,
                    fontSize = prevNextFontSize,
                    textAlign = textAlign,
                    maxLines = prevNextMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            val fallbackCurrent =
                snapshot.currentLyricLine.takeIf { it.isNotBlank() }
                    ?: if (fallbackUseTitleWhenBlank) {
                        "${snapshot.trackTitle} • ${snapshot.artist}".trim(' ', '•')
                    } else {
                        ""
                    }
            if (fallbackCurrent.isNotBlank()) {
                Text(
                    text = fallbackCurrent,
                    color = fallbackPrimaryColor,
                    fontSize = currentFontSize,
                    fontWeight = fallbackFontWeight,
                    textAlign = textAlign,
                    maxLines = currentMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (snapshot.nextLyricLine.isNotBlank()) {
                Text(
                    text = snapshot.nextLyricLine,
                    color = fallbackSecondaryColor,
                    fontSize = prevNextFontSize,
                    textAlign = textAlign,
                    maxLines = prevNextMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Full-screen lock-screen lyrics: blurred artwork backdrop under a dark scrim,
 * title/artist, and the active lyric line with per-word highlight (BetterLyrics
 * word timings published by MusicService through the overlay state holder).
 * Falls back to the plain current/next line pair when no timed document exists.
 */
@Composable
private fun LockScreenLyricsContent(snapshot: KordexOverlaySnapshot) {
    val positionMs = rememberEstimatedPositionMs(snapshot)

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color(0xFF04070C)),
    ) {
        if (!snapshot.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = snapshot.artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .blur(36.dp),
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.58f)),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp, vertical = 56.dp),
        ) {
            Spacer(modifier = Modifier.weight(1f))

            IslandArtworkThumb(url = snapshot.artworkUrl, sizeDp = 88, rounded = true)
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = snapshot.trackTitle,
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (snapshot.artist.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = snapshot.artist,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(36.dp))

            SyncedLyricsBlock(
                snapshot = snapshot,
                positionMs = positionMs,
                prevNextColor = Color.White.copy(alpha = 0.38f),
                sungColor = Color.White,
                currentColor = PillSoftBlue,
                upcomingColor = Color.White.copy(alpha = 0.45f),
                fallbackPrimaryColor = Color.White,
                fallbackSecondaryColor = Color.White.copy(alpha = 0.38f),
                prevNextFontSize = 16.sp,
                currentFontSize = 25.sp,
                textAlign = TextAlign.Center,
                currentMaxLines = 3,
                prevNextMaxLines = 2,
                lineSpacing = 14.dp,
                fallbackFontWeight = FontWeight.Bold,
                fallbackUseTitleWhenBlank = false,
            )

            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

/**
 * Builds the active line with per-word highlighting in the caller's colours:
 * sung words in [sungColor], the word currently being sung in [currentColor],
 * upcoming words in [upcomingColor]. Shared by the lock-screen lyrics and the
 * expanded Dynamic Island (via SyncedLyricsBlock).
 * Word spans are located sequentially in the original line text (same approach
 * as the Video Lyrics renderer), so spacing/punctuation is preserved exactly.
 * Lines without word timings degrade to whole-line highlighting.
 */
private fun buildTimedLyricLine(
    line: LyricLine,
    positionMs: Long,
    sungColor: Color,
    currentColor: Color,
    upcomingColor: Color,
): AnnotatedString {
    val sungStyle = SpanStyle(color = sungColor, fontWeight = FontWeight.Bold)
    val currentStyle = SpanStyle(color = currentColor, fontWeight = FontWeight.Bold)
    val upcomingStyle = SpanStyle(color = upcomingColor, fontWeight = FontWeight.Bold)

    // Pre-locate every word span in the original line text; if any word cannot be
    // found, degrade to whole-line highlighting instead of a broken reconstruction.
    val spans = mutableListOf<Pair<IntRange, LyricWord>>()
    if (line.words.isNotEmpty()) {
        var cursor = 0
        var locatedAll = true
        for (word in line.words) {
            val index = line.text.indexOf(word.text, cursor)
            if (index < 0) {
                locatedAll = false
                break
            }
            spans += (index until index + word.text.length) to word
            cursor = index + word.text.length
        }
        if (!locatedAll) spans.clear()
    }

    return buildAnnotatedString {
        if (spans.isEmpty()) {
            withStyle(if (positionMs >= line.startMs) sungStyle else upcomingStyle) {
                append(line.text)
            }
            return@buildAnnotatedString
        }
        var cursor = 0
        for ((range, word) in spans) {
            if (range.first > cursor) {
                withStyle(upcomingStyle) { append(line.text.substring(cursor, range.first)) }
            }
            val wordStyle =
                when {
                    positionMs >= word.endMs -> sungStyle
                    positionMs >= word.startMs -> currentStyle
                    else -> upcomingStyle
                }
            withStyle(wordStyle) { append(word.text) }
            cursor = range.last + 1
        }
        if (cursor < line.text.length) {
            withStyle(upcomingStyle) { append(line.text.substring(cursor)) }
        }
    }
}
