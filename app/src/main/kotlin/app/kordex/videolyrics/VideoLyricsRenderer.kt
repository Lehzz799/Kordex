package app.kordex.videolyrics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.CharacterStyle
import androidx.core.content.res.ResourcesCompat
import app.kordex.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Genuine physics-driven procedural particle simulation engine.
 * Zero emojis and zero flat sliding SVGs — all particles are multi-depth
 * physics bodies with curl-noise wind turbulence, buoyancy, velocity streaks,
 * optical bokeh halos, and shader radial bloom.
 */
class VideoLyricsParticleEngine(
    seed: Long = 20260310L
) {
    data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var zDepth: Float,
        var radiusFactor: Float,
        var age: Float,
        var maxAge: Float,
        var twinklePhase: Float,
        var twinkleSpeed: Float,
        var curlPhase: Float,
        var colorMix: Float,
        var wobbleAmp: Float
    )

    private val rng = Random(seed)
    val particles: MutableList<Particle> = ArrayList(MAX_PARTICLES)
    private var initializedPreset: VideoParticlePreset? = null

    fun reset(preset: VideoParticlePreset) {
        particles.clear()
        initializedPreset = preset
        if (preset == VideoParticlePreset.NONE) return
        repeat(MAX_PARTICLES) { idx ->
            val p = spawnParticle(preset, initialSpread = true, index = idx)
            particles.add(p)
        }
        // Warm up simulation so frame 0 is naturally flowing
        repeat(24) {
            step(1f / 30f, preset, density = 1f, audioEnergy = 0.35f)
        }
    }

    fun step(
        dtSec: Float,
        preset: VideoParticlePreset,
        density: Float,
        audioEnergy: Float
    ) {
        if (preset == VideoParticlePreset.NONE) {
            if (particles.isNotEmpty()) particles.clear()
            initializedPreset = preset
            return
        }
        if (initializedPreset != preset || particles.isEmpty()) {
            reset(preset)
        }
        val dt = dtSec.coerceIn(0.001f, 0.08f)
        val activeCount = activeCountFor(density)
        val energyBoost = 1f + audioEnergy.coerceIn(0f, 1f) * 0.75f

        for (i in 0 until activeCount) {
            val p = particles[i]
            p.age += dt
            p.twinklePhase += dt * p.twinkleSpeed
            p.curlPhase += dt * (0.65f + p.zDepth * 0.55f)

            val depthSpeed = 0.45f + p.zDepth * 0.75f
            val curlX = sin(p.y * 5.2f + p.curlPhase) * cos(p.x * 3.8f - p.curlPhase * 0.7f)
            val curlY = cos(p.x * 4.7f + p.curlPhase * 0.8f) * sin(p.y * 3.5f + p.curlPhase)

            when (preset) {
                VideoParticlePreset.STARDUST -> {
                    p.vx += curlX * 0.035f * dt * energyBoost
                    p.vy += (curlY * 0.025f - 0.012f) * dt * energyBoost
                    p.vx *= 0.985f
                    p.vy *= 0.985f
                    p.x += p.vx * dt * depthSpeed
                    p.y += p.vy * dt * depthSpeed
                }
                VideoParticlePreset.BOKEH_ORBS -> {
                    p.vx += curlX * 0.018f * dt
                    p.vy += curlY * 0.014f * dt - 0.004f * dt
                    p.vx *= 0.99f
                    p.vy *= 0.99f
                    p.x += p.vx * dt * depthSpeed
                    p.y += p.vy * dt * depthSpeed
                }
                VideoParticlePreset.FIREFLIES -> {
                    val wanderAngle = p.curlPhase * 1.9f + p.twinklePhase * 0.4f
                    p.vx += cos(wanderAngle) * 0.09f * dt + curlX * 0.04f * dt
                    p.vy += sin(wanderAngle * 1.25f) * 0.09f * dt + curlY * 0.04f * dt
                    p.vx *= 0.96f
                    p.vy *= 0.96f
                    p.x += p.vx * dt * (0.7f + p.zDepth * 0.5f)
                    p.y += p.vy * dt * (0.7f + p.zDepth * 0.5f)
                }
                VideoParticlePreset.EMBERS -> {
                    // Rising thermal buoyancy + turbulent eddy kicks
                    p.vy -= (0.085f + p.zDepth * 0.06f) * dt * energyBoost
                    p.vx += (curlX * 0.14f + sin(p.age * 3.1f + p.curlPhase) * 0.05f) * dt
                    p.vx *= 0.97f
                    p.vy = p.vy.coerceIn(-0.42f, -0.04f)
                    p.x += p.vx * dt * depthSpeed
                    p.y += p.vy * dt * depthSpeed
                }
                VideoParticlePreset.SOFT_SNOW -> {
                    p.vy += (0.045f + p.zDepth * 0.03f) * dt
                    p.vx += (curlX * 0.045f + sin(p.age * 1.8f + p.curlPhase) * p.wobbleAmp) * dt
                    p.vx *= 0.975f
                    p.vy = p.vy.coerceIn(0.02f, 0.19f)
                    p.x += p.vx * dt * depthSpeed
                    p.y += p.vy * dt * depthSpeed
                }
                VideoParticlePreset.GLASS_BUBBLES -> {
                    p.vy -= (0.055f + p.zDepth * 0.045f) * dt * energyBoost
                    p.vx += sin(p.age * 2.6f + p.curlPhase) * 0.06f * dt
                    p.vx *= 0.97f
                    p.vy = p.vy.coerceIn(-0.24f, -0.03f)
                    p.x += p.vx * dt * depthSpeed
                    p.y += p.vy * dt * depthSpeed
                }
                VideoParticlePreset.VINYL_AURA -> {
                    // Radiate gently outward from vinyl center (~0.70, 0.50 in 16:9 or 0.50, 0.36)
                    val cx = 0.68f
                    val cy = 0.48f
                    val dx = p.x - cx
                    val dy = p.y - cy
                    val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(0.02f)
                    val radForce = (0.06f + audioEnergy * 0.11f) * dt
                    p.vx += (dx / dist) * radForce + curlX * 0.03f * dt
                    p.vy += (dy / dist) * radForce + curlY * 0.03f * dt
                    p.vx *= 0.97f
                    p.vy *= 0.97f
                    p.x += p.vx * dt * depthSpeed
                    p.y += p.vy * dt * depthSpeed
                }
                VideoParticlePreset.NONE -> Unit
            }

            if (p.age >= p.maxAge || p.x < -0.15f || p.x > 1.15f || p.y < -0.15f || p.y > 1.15f) {
                particles[i] = spawnParticle(preset, initialSpread = false, index = i)
            }
        }
    }

    fun activeCountFor(density: Float): Int {
        return (MAX_PARTICLES * density.coerceIn(0.1f, 1f)).roundToInt().coerceIn(12, MAX_PARTICLES)
    }

    private fun spawnParticle(
        preset: VideoParticlePreset,
        initialSpread: Boolean,
        index: Int
    ): Particle {
        val zDepth = (0.22f + rng.nextFloat().pow(1.35f) * 0.78f)
        val maxAge = 3.5f + rng.nextFloat() * 5.5f
        val age = if (initialSpread) rng.nextFloat() * maxAge else 0f

        var x = rng.nextFloat()
        var y = rng.nextFloat()
        var vx = (rng.nextFloat() - 0.5f) * 0.04f
        var vy = (rng.nextFloat() - 0.5f) * 0.04f

        when (preset) {
            VideoParticlePreset.EMBERS -> {
                x = rng.nextFloat()
                y = if (initialSpread) rng.nextFloat() else 0.96f + rng.nextFloat() * 0.14f
                vx = (rng.nextFloat() - 0.5f) * 0.06f
                vy = -(0.07f + rng.nextFloat() * 0.14f)
            }
            VideoParticlePreset.SOFT_SNOW -> {
                x = rng.nextFloat()
                y = if (initialSpread) rng.nextFloat() else -0.06f - rng.nextFloat() * 0.12f
                vx = (rng.nextFloat() - 0.5f) * 0.03f
                vy = 0.03f + rng.nextFloat() * 0.07f
            }
            VideoParticlePreset.GLASS_BUBBLES -> {
                x = rng.nextFloat()
                y = if (initialSpread) rng.nextFloat() else 0.95f + rng.nextFloat() * 0.15f
                vx = (rng.nextFloat() - 0.5f) * 0.03f
                vy = -(0.04f + rng.nextFloat() * 0.09f)
            }
            VideoParticlePreset.VINYL_AURA -> {
                val angle = rng.nextFloat() * (2f * PI.toFloat())
                val r = if (initialSpread) 0.05f + rng.nextFloat() * 0.45f else 0.04f + rng.nextFloat() * 0.10f
                x = (0.68f + cos(angle) * r).coerceIn(0f, 1f)
                y = (0.48f + sin(angle) * r).coerceIn(0f, 1f)
                vx = cos(angle) * (0.04f + rng.nextFloat() * 0.08f)
                vy = sin(angle) * (0.04f + rng.nextFloat() * 0.08f)
            }
            else -> {
                x = rng.nextFloat()
                y = rng.nextFloat()
            }
        }

        val radiusFactor = when (preset) {
            VideoParticlePreset.BOKEH_ORBS -> 0.55f + rng.nextFloat() * 1.45f
            VideoParticlePreset.EMBERS -> 0.35f + rng.nextFloat() * 0.75f
            VideoParticlePreset.GLASS_BUBBLES -> 0.45f + rng.nextFloat() * 1.15f
            else -> 0.35f + rng.nextFloat() * 0.95f
        }

        return Particle(
            x = x,
            y = y,
            vx = vx,
            vy = vy,
            zDepth = zDepth,
            radiusFactor = radiusFactor,
            age = age,
            maxAge = maxAge,
            twinklePhase = rng.nextFloat() * 6.28f + index * 0.13f,
            twinkleSpeed = 1.6f + rng.nextFloat() * 3.4f,
            curlPhase = rng.nextFloat() * 6.28f,
            colorMix = rng.nextFloat(),
            wobbleAmp = 0.02f + rng.nextFloat() * 0.04f
        )
    }

    companion object {
        const val MAX_PARTICLES = 140
    }
}

/**
 * Shared high-craft Android Canvas renderer used identically for:
 * 1) Real-time 60fps preview inside VideoLyricsStudioScreen
 * 2) Hardware-timed H.264 MP4 video frame rendering inside VideoLyricsMp4Exporter
 */
class VideoLyricsCanvasRenderer(context: Context) {

    internal val outfitTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.sfprodisplaybold) ?: Typeface.SANS_SERIF
    internal val jakartaTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.poppins) ?: Typeface.SANS_SERIF
    internal val serifTypeface: Typeface =
        Typeface.SERIF

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val discMatrix = Matrix()
    private val clipPath = Path()
    private val rectF = RectF()

    private var cachedSquareArtSrc: Bitmap? = null
    private var cachedDiscShaderBitmap: Bitmap? = null
    private var cachedDiscSizePx: Int = -1
    internal var cachedBlurBgBitmap: Bitmap? = null

    fun prepareArtwork(artworkBitmap: Bitmap?) {
        if (artworkBitmap === cachedSquareArtSrc) return
        cachedSquareArtSrc = artworkBitmap
        cachedDiscShaderBitmap = null
        cachedDiscSizePx = -1
        cachedBlurBgBitmap?.let { if (!it.isRecycled) it.recycle() }
        cachedBlurBgBitmap = artworkBitmap?.let { src ->
            if (src.isRecycled) null
            else VideoArtworkPaletteExtractor.createFastBlurredBitmap(
                src = src,
                targetWidth = 140,
                radius = 18
            )
        }
    }

    fun release() {
        cachedBlurBgBitmap?.let { if (!it.isRecycled) it.recycle() }
        cachedBlurBgBitmap = null
        cachedDiscShaderBitmap?.let { if (!it.isRecycled) it.recycle() }
        cachedDiscShaderBitmap = null
        cachedSquareArtSrc = null
    }

    fun renderFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        track: VideoLyricsSong,
        document: LyricsDocument,
        config: VideoLyricsConfig,
        artworkBitmap: Bitmap?,
        palette: ArtworkPalette,
        particleEngine: VideoLyricsParticleEngine,
        positionMs: Long,
        syncOffsetMs: Long,
        audioEnergy: Float
    ) {
        prepareArtwork(artworkBitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        val minDim = min(w, h)
        val elapsedSec = (positionMs - config.startMs).coerceAtLeast(0L) / 1000f
        val songSec = positionMs.coerceAtLeast(0L) / 1000f

        val effectiveBgTop: Int
        val effectiveBgBottom: Int
        val effectiveAccent: Int
        if (config.themePreset == VideoLyricsThemePreset.AUTO_COVER) {
            effectiveBgTop = darkenColor(composeToArgb(palette.backgroundTop), 0.34f)
            effectiveBgBottom = darkenColor(composeToArgb(palette.backgroundBottom), 0.22f)
            effectiveAccent = composeToArgb(palette.accentColor)
        } else {
            effectiveBgTop = config.themePreset.bgTopArgb
            effectiveBgBottom = config.themePreset.bgBottomArgb
            effectiveAccent = config.themePreset.accentArgb
        }

        // 1. Deep Atmospheric Dark Background (blurred cover bloom over a dark gradient)
        drawBackground(canvas, w, h, effectiveBgTop, effectiveBgBottom, effectiveAccent, audioEnergy)

        // 2. Genuine Multi-Depth Physics Particles (Background Layer)
        if (config.particlePreset != VideoParticlePreset.NONE) {
            drawParticles(
                canvas = canvas,
                w = w,
                h = h,
                minDim = minDim,
                engine = particleEngine,
                preset = config.particlePreset,
                density = config.particleDensity,
                sizeScale = config.particleSizeScale,
                accentColor = effectiveAccent,
                audioEnergy = audioEnergy,
                foregroundPass = false
            )
        }

        val lyricsWindow = VideoLyricsTimelineHelper.resolveLyricsWindow(
            document = document,
            positionMs = positionMs,
            syncOffsetMs = syncOffsetMs
        )

        // 3. Layout — VINYL_CLASSIC is the only template ported to Kordex
        if (config.aspectRatio == VideoAspectRatio.LANDSCAPE_16_9) {
            renderLandscape16x9(
                canvas = canvas,
                w = w,
                h = h,
                minDim = minDim,
                track = track,
                config = config,
                lyricsWindow = lyricsWindow,
                artworkBitmap = artworkBitmap,
                accentColor = effectiveAccent,
                positionMs = positionMs,
                syncOffsetMs = syncOffsetMs,
                elapsedSec = elapsedSec,
                songSec = songSec,
                audioEnergy = audioEnergy
            )
        } else {
            renderPortraitOrSquare(
                canvas = canvas,
                w = w,
                h = h,
                minDim = minDim,
                track = track,
                config = config,
                lyricsWindow = lyricsWindow,
                artworkBitmap = artworkBitmap,
                accentColor = effectiveAccent,
                positionMs = positionMs,
                syncOffsetMs = syncOffsetMs,
                elapsedSec = elapsedSec,
                songSec = songSec,
                audioEnergy = audioEnergy
            )
        }

        // 4. Foreground Depth Particles (Soft Parallax Bokeh/Sparks in front)
        if (config.particlePreset != VideoParticlePreset.NONE) {
            drawParticles(
                canvas = canvas,
                w = w,
                h = h,
                minDim = minDim,
                engine = particleEngine,
                preset = config.particlePreset,
                density = config.particleDensity,
                sizeScale = config.particleSizeScale,
                accentColor = effectiveAccent,
                audioEnergy = audioEnergy,
                foregroundPass = true
            )
        }

        // 5. Smooth visual fade-in / fade-out at clip boundaries
        if (config.audioFadeEnabled) {
            val clipSec = config.clipDurationMs / 1000f
            val fadeInSec = min(0.45f, clipSec * 0.18f)
            val fadeOutSec = min(0.55f, clipSec * 0.22f)
            val remainingSec = (config.endMs - positionMs).coerceAtLeast(0L) / 1000f
            val inMul = if (fadeInSec > 0.05f && elapsedSec < fadeInSec) (elapsedSec / fadeInSec).coerceIn(0f, 1f) else 1f
            val outMul = if (fadeOutSec > 0.05f && remainingSec < fadeOutSec) (remainingSec / fadeOutSec).coerceIn(0f, 1f) else 1f
            val visAlpha = ((1f - min(inMul, outMul)) * 220f).roundToInt().coerceIn(0, 220)
            if (visAlpha > 2) {
                paint.reset()
                paint.color = withAlpha(Color.BLACK, visAlpha)
                canvas.drawRect(0f, 0f, w, h, paint)
            }
        }
    }

    private fun drawBackground(
        canvas: Canvas,
        w: Float,
        h: Float,
        bgTop: Int,
        bgBottom: Int,
        accent: Int,
        audioEnergy: Float
    ) {
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = LinearGradient(
            0f, 0f, w * 0.45f, h,
            intArrayOf(bgTop, Color.rgb(6, 7, 10), bgBottom),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        cachedBlurBgBitmap?.takeIf { !it.isRecycled }?.let { blurBmp ->
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            paint.alpha = (38 + (audioEnergy * 24f).roundToInt()).coerceIn(28, 70)
            val scale = max(w / blurBmp.width.toFloat(), h / blurBmp.height.toFloat())
            val bw = blurBmp.width * scale
            val bh = blurBmp.height * scale
            rectF.set((w - bw) / 2f, (h - bh) / 2f, (w + bw) / 2f, (h + bh) / 2f)
            canvas.drawBitmap(blurBmp, null, rectF, paint)
        }

        // Deep edge vignette + subtle accent ambient aura behind center-right vinyl
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(
            w * 0.68f,
            h * 0.48f,
            max(w, h) * 0.58f,
            intArrayOf(
                withAlpha(accent, (26 + audioEnergy * 28f).roundToInt()),
                withAlpha(Color.BLACK, 130),
                withAlpha(Color.BLACK, 232)
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    private fun renderLandscape16x9(
        canvas: Canvas,
        w: Float,
        h: Float,
        minDim: Float,
        track: VideoLyricsSong,
        config: VideoLyricsConfig,
        lyricsWindow: VideoLyricsWindow,
        artworkBitmap: Bitmap?,
        accentColor: Int,
        positionMs: Long,
        syncOffsetMs: Long,
        elapsedSec: Float,
        songSec: Float,
        audioEnergy: Float
    ) {
        // Left Lyrics Column pulled comfortably inward (11.5% left margin, generous buffer before vinyl frame)
        val lyricsLeft = w * 0.115f
        val lyricsWidth = w * 0.395f
        val topBound = h * 0.105f
        val bottomBound = if (config.showSongTitleBadge) h * 0.775f else h * 0.895f

        drawLyricsStack(
            canvas = canvas,
            left = lyricsLeft,
            topBound = topBound,
            bottomBound = bottomBound,
            maxWidth = lyricsWidth,
            minDim = minDim,
            aspectRatio = config.aspectRatio,
            window = lyricsWindow,
            config = config,
            accentColor = accentColor,
            positionMs = positionMs,
            syncOffsetMs = syncOffsetMs,
            audioEnergy = audioEnergy,
            align = Layout.Alignment.ALIGN_NORMAL
        )

        if (config.showSongTitleBadge) {
            drawSongTitleBadge(
                canvas = canvas,
                left = lyricsLeft,
                bottomY = h * 0.905f,
                maxWidth = lyricsWidth,
                minDim = minDim,
                track = track,
                accentColor = accentColor
            )
        }

        // Right Vinyl + Frame + Watermarks + Visualizer Assembly (clear of center lyrics & right edge)
        val frameSize = h * 0.575f
        val baseCenterX = w * 0.740f
        val baseCenterY = h * 0.455f

        drawVinylStageAssembly(
            canvas = canvas,
            baseCenterX = baseCenterX,
            baseCenterY = baseCenterY,
            frameSize = frameSize,
            minDim = minDim,
            track = track,
            config = config,
            artworkBitmap = artworkBitmap,
            accentColor = accentColor,
            elapsedSec = elapsedSec,
            songSec = songSec,
            audioEnergy = audioEnergy
        )
    }

    private fun renderPortraitOrSquare(
        canvas: Canvas,
        w: Float,
        h: Float,
        minDim: Float,
        track: VideoLyricsSong,
        config: VideoLyricsConfig,
        lyricsWindow: VideoLyricsWindow,
        artworkBitmap: Bitmap?,
        accentColor: Int,
        positionMs: Long,
        syncOffsetMs: Long,
        elapsedSec: Float,
        songSec: Float,
        audioEnergy: Float
    ) {
        val frameSize = when (config.aspectRatio) {
            VideoAspectRatio.SQUARE_1_1 -> minDim * 0.40f
            VideoAspectRatio.PORTRAIT_4_5 -> w * 0.49f
            else -> w * 0.58f
        }
        val baseCenterX = w * 0.50f
        val baseCenterY = when (config.aspectRatio) {
            VideoAspectRatio.SQUARE_1_1 -> h * 0.270f
            VideoAspectRatio.PORTRAIT_4_5 -> h * 0.280f
            else -> h * 0.270f
        }

        drawVinylStageAssembly(
            canvas = canvas,
            baseCenterX = baseCenterX,
            baseCenterY = baseCenterY,
            frameSize = frameSize,
            minDim = minDim,
            track = track,
            config = config,
            artworkBitmap = artworkBitmap,
            accentColor = accentColor,
            elapsedSec = elapsedSec,
            songSec = songSec,
            audioEnergy = audioEnergy
        )

        val lyricsTopBound = when (config.aspectRatio) {
            VideoAspectRatio.SQUARE_1_1 -> h * 0.575f
            VideoAspectRatio.PORTRAIT_4_5 -> h * 0.575f
            else -> h * 0.545f
        }
        val lyricsBottomBound = if (config.showSongTitleBadge) {
            when (config.aspectRatio) {
                VideoAspectRatio.SQUARE_1_1 -> h * 0.850f
                VideoAspectRatio.PORTRAIT_4_5 -> h * 0.855f
                else -> h * 0.865f
            }
        } else {
            h * 0.925f
        }
        // Generous 13% side margins on both sides so text sits cleanly in the middle away from walls
        val lyricsWidth = w * 0.74f

        drawLyricsStack(
            canvas = canvas,
            left = (w - lyricsWidth) / 2f,
            topBound = lyricsTopBound,
            bottomBound = lyricsBottomBound,
            maxWidth = lyricsWidth,
            minDim = minDim,
            aspectRatio = config.aspectRatio,
            window = lyricsWindow,
            config = config,
            accentColor = accentColor,
            positionMs = positionMs,
            syncOffsetMs = syncOffsetMs,
            audioEnergy = audioEnergy,
            align = Layout.Alignment.ALIGN_CENTER
        )

        if (config.showSongTitleBadge) {
            drawSongTitleBadge(
                canvas = canvas,
                left = w * 0.13f,
                bottomY = h * 0.945f,
                maxWidth = w * 0.74f,
                minDim = minDim * 0.94f,
                track = track,
                accentColor = accentColor,
                centered = true
            )
        }
    }

    private fun drawVinylStageAssembly(
        canvas: Canvas,
        baseCenterX: Float,
        baseCenterY: Float,
        frameSize: Float,
        minDim: Float,
        track: VideoLyricsSong,
        config: VideoLyricsConfig,
        artworkBitmap: Bitmap?,
        accentColor: Int,
        elapsedSec: Float,
        songSec: Float,
        audioEnergy: Float
    ) {
        // Ombang-Ambing (smooth multi-harmonic floating, swaying & gentle tilt)
        val bobIntensity = if (config.bobbingEnabled) config.bobbingIntensity.coerceIn(0f, 1f) else 0f
        val bobSpeed = config.bobbingSpeed.coerceIn(0.3f, 2.5f)
        val bobX = if (bobIntensity > 0f) cos(elapsedSec * bobSpeed * 0.95f) * frameSize * 0.022f * bobIntensity else 0f
        val bobY = if (bobIntensity > 0f) sin(elapsedSec * bobSpeed * 1.48f) * frameSize * 0.036f * bobIntensity else 0f
        val bobTiltDeg = if (bobIntensity > 0f) sin(elapsedSec * bobSpeed * 1.12f) * 3.1f * bobIntensity else 0f

        val cx = baseCenterX + bobX
        val cy = baseCenterY + bobY

        canvas.save()
        canvas.rotate(bobTiltDeg, cx, cy)

        val frameRect = RectF(
            cx - frameSize / 2f,
            cy - frameSize / 2f,
            cx + frameSize / 2f,
            cy + frameSize / 2f
        )

        // Subtle dark backing inside frame
        paint.reset()
        paint.isAntiAlias = true
        paint.color = withAlpha(Color.BLACK, 185)
        canvas.drawRoundRect(frameRect, frameSize * 0.025f, frameSize * 0.025f, paint)

        // Spinning Vinyl Disc (piringan cover lagu)
        val discDiameter = frameSize * 0.89f
        val discRadius = discDiameter / 2f
        val spinAngleDeg = (songSec * 36f * config.vinylSpinSpeed) % 360f
        drawSpinningVinylDisc(
            canvas = canvas,
            cx = cx,
            cy = cy,
            radius = discRadius,
            spinAngleDeg = spinAngleDeg,
            artworkBitmap = artworkBitmap,
            accentColor = accentColor,
            showSpindleTarget = config.showSpindleTarget
        )

        // Decorative Frame Overlay (Chrome Metalik matching screenshot, Neon Glow, Glass, or None)
        drawVinylFrame(
            canvas = canvas,
            frameRect = frameRect,
            frameSize = frameSize,
            style = config.vinylFrameStyle,
            accentColor = accentColor,
            audioEnergy = audioEnergy
        )

        // Corner Ornament (Tilted Crown matching screenshot!)
        if (config.cornerOrnament != VinylCornerOrnament.NONE) {
            drawCornerOrnament(
                canvas = canvas,
                ornament = config.cornerOrnament,
                anchorX = frameRect.right - frameSize * 0.02f,
                anchorY = frameRect.top + frameSize * 0.01f,
                size = frameSize * 0.165f,
                accentColor = accentColor
            )
        }

        // Top Watermark (@BeatlesMusic style)
        val topWm = config.topWatermark.trim()
        if (topWm.isNotEmpty()) {
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.typeface = Typeface.create(outfitTypeface, Typeface.BOLD)
            textPaint.textSize = (frameSize * 0.068f).coerceAtLeast(15f)
            textPaint.color = Color.WHITE
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.setShadowLayer(8f, 0f, 2f, withAlpha(Color.BLACK, 200))
            canvas.drawText(
                topWm,
                cx,
                frameRect.top - frameSize * 0.065f,
                textPaint
            )
        }

        // Right-Edge Vertical Watermark (@Ravyn Lenae style)
        val sideWm = config.sideWatermark.trim().ifBlank { "@${track.artist}" }
        if (sideWm.isNotEmpty()) {
            canvas.save()
            val sideX = frameRect.right + frameSize * 0.075f
            val sideY = cy
            canvas.rotate(90f, sideX, sideY)
            textPaint.reset()
            textPaint.isAntiAlias = true
            textPaint.typeface = Typeface.create(serifTypeface, Typeface.NORMAL)
            textPaint.textSize = (frameSize * 0.088f).coerceAtLeast(16f)
            textPaint.color = withAlpha(Color.WHITE, 238)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.setShadowLayer(8f, 0f, 2f, withAlpha(Color.BLACK, 210))
            canvas.drawText(sideWm, sideX, sideY + textPaint.textSize * 0.34f, textPaint)
            canvas.restore()
        }

        canvas.restore()

        // Pill-Dot Audio Visualizer cleanly beneath frame (anchored gently to bobbing X)
        if (config.showVisualizerDots) {
            drawPillVisualizerDots(
                canvas = canvas,
                cx = baseCenterX + bobX * 0.35f,
                cy = frameRect.bottom + frameSize * 0.125f,
                totalWidth = frameSize * 0.96f,
                maxBarHeight = frameSize * 0.095f,
                elapsedSec = elapsedSec,
                audioEnergy = audioEnergy,
                accentColor = accentColor
            )
        }
    }

    private fun drawSpinningVinylDisc(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        spinAngleDeg: Float,
        artworkBitmap: Bitmap?,
        accentColor: Int,
        showSpindleTarget: Boolean
    ) {
        // Soft drop shadow beneath vinyl
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(
            cx, cy, radius * 1.09f,
            intArrayOf(withAlpha(Color.BLACK, 190), Color.TRANSPARENT),
            floatArrayOf(0.76f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 1.09f, paint)

        canvas.save()
        canvas.rotate(spinAngleDeg, cx, cy)

        clipPath.reset()
        clipPath.addCircle(cx, cy, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        if (artworkBitmap != null && !artworkBitmap.isRecycled) {
            val scale = max(
                (radius * 2f) / artworkBitmap.width.toFloat(),
                (radius * 2f) / artworkBitmap.height.toFloat()
            )
            val drawW = artworkBitmap.width * scale
            val drawH = artworkBitmap.height * scale
            rectF.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f)
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            canvas.drawBitmap(artworkBitmap, null, rectF, paint)
        } else {
            paint.reset()
            paint.isAntiAlias = true
            paint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(lightenColor(accentColor, 0.18f), Color.rgb(34, 34, 40), Color.rgb(16, 16, 20)),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, paint)
        }

        // Subtle dark vignette & realistic concentric vinyl micro-grooves
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(Color.TRANSPARENT, withAlpha(Color.BLACK, 25), withAlpha(Color.BLACK, 125)),
            floatArrayOf(0.55f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)

        strokePaint.reset()
        strokePaint.isAntiAlias = true
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = max(1f, radius * 0.006f)
        for (ringIdx in 1..6) {
            val rRing = radius * (0.36f + ringIdx * 0.10f)
            strokePaint.color = withAlpha(Color.WHITE, if (ringIdx % 2 == 0) 24 else 14)
            canvas.drawCircle(cx, cy, rRing, strokePaint)
        }

        // Diagonal glossy vinyl light-reflection sweep
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = LinearGradient(
            cx - radius, cy - radius, cx + radius, cy + radius,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(Color.WHITE, 34),
                Color.TRANSPARENT,
                withAlpha(Color.WHITE, 22),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.18f, 0.34f, 0.50f, 0.68f, 0.86f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)

        canvas.restore()

        // Crisp thin outer rim ring around vinyl edge (like the white circle border in the photo)
        strokePaint.reset()
        strokePaint.isAntiAlias = true
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = max(1.5f, radius * 0.014f)
        strokePaint.color = withAlpha(Color.WHITE, 195)
        canvas.drawCircle(cx, cy, radius - strokePaint.strokeWidth * 0.5f, strokePaint)

        // Concentric Orange/White Target Spindle Center Label (exact match to screenshot)
        if (showSpindleTarget) {
            val labelR = radius * 0.225f
            // Outer white ring separator
            paint.reset()
            paint.isAntiAlias = true
            paint.color = Color.rgb(28, 28, 32)
            canvas.drawCircle(cx, cy, labelR * 1.12f, paint)

            strokePaint.reset()
            strokePaint.isAntiAlias = true
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeWidth = max(1.4f, labelR * 0.08f)
            strokePaint.color = withAlpha(Color.WHITE, 220)
            canvas.drawCircle(cx, cy, labelR * 1.07f, strokePaint)

            // Warm burnt-orange vinyl label
            paint.reset()
            paint.isAntiAlias = true
            paint.color = Color.rgb(225, 92, 34)
            canvas.drawCircle(cx, cy, labelR, paint)

            // Crisp crosshair + concentric white target rings
            strokePaint.strokeWidth = max(1.1f, labelR * 0.055f)
            strokePaint.color = withAlpha(Color.WHITE, 210)
            canvas.drawCircle(cx, cy, labelR * 0.72f, strokePaint)
            canvas.drawCircle(cx, cy, labelR * 0.42f, strokePaint)

            strokePaint.strokeWidth = max(1f, labelR * 0.04f)
            strokePaint.color = withAlpha(Color.WHITE, 150)
            canvas.drawLine(cx - labelR * 0.92f, cy, cx - labelR * 0.28f, cy, strokePaint)
            canvas.drawLine(cx + labelR * 0.28f, cy, cx + labelR * 0.92f, cy, strokePaint)
            canvas.drawLine(cx, cy - labelR * 0.92f, cx, cy - labelR * 0.28f, strokePaint)
            canvas.drawLine(cx, cy + labelR * 0.28f, cx, cy + labelR * 0.92f, strokePaint)

            // Spindle center hole
            paint.reset()
            paint.isAntiAlias = true
            paint.color = Color.rgb(10, 10, 14)
            canvas.drawCircle(cx, cy, labelR * 0.21f, paint)
            strokePaint.color = withAlpha(Color.WHITE, 235)
            strokePaint.strokeWidth = max(1f, labelR * 0.05f)
            canvas.drawCircle(cx, cy, labelR * 0.21f, strokePaint)
        } else {
            // Simple clean dark spindle hole
            paint.reset()
            paint.isAntiAlias = true
            paint.color = Color.rgb(12, 12, 16)
            canvas.drawCircle(cx, cy, radius * 0.055f, paint)
            strokePaint.reset()
            strokePaint.isAntiAlias = true
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeWidth = max(1.2f, radius * 0.01f)
            strokePaint.color = withAlpha(Color.WHITE, 210)
            canvas.drawCircle(cx, cy, radius * 0.055f, strokePaint)
        }

        canvas.restore()
    }

    private fun drawVinylFrame(
        canvas: Canvas,
        frameRect: RectF,
        frameSize: Float,
        style: VinylFrameStyle,
        accentColor: Int,
        audioEnergy: Float
    ) {
        when (style) {
            VinylFrameStyle.NONE -> Unit
            VinylFrameStyle.GLASS -> {
                val corner = frameSize * 0.055f
                strokePaint.reset()
                strokePaint.isAntiAlias = true
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = max(2f, frameSize * 0.012f)
                strokePaint.shader = LinearGradient(
                    frameRect.left, frameRect.top, frameRect.right, frameRect.bottom,
                    intArrayOf(withAlpha(Color.WHITE, 200), withAlpha(Color.WHITE, 55), withAlpha(Color.WHITE, 175)),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(frameRect, corner, corner, strokePaint)
            }
            VinylFrameStyle.NEON_GLOW -> {
                val corner = frameSize * 0.045f
                val glowAlpha = (140 + (audioEnergy * 100f).roundToInt()).coerceIn(120, 255)
                // Soft outer neon halo
                strokePaint.reset()
                strokePaint.isAntiAlias = true
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = max(5f, frameSize * 0.032f)
                strokePaint.color = withAlpha(accentColor, glowAlpha / 3)
                canvas.drawRoundRect(frameRect, corner, corner, strokePaint)
                // Bright inner neon tube
                strokePaint.strokeWidth = max(2.2f, frameSize * 0.012f)
                strokePaint.color = lightenColor(accentColor, 0.35f)
                canvas.drawRoundRect(frameRect, corner, corner, strokePaint)
            }
            VinylFrameStyle.CHROME_METALIC -> {
                // Y2K / Liquid Chrome Metallic Frame inspired directly by the screenshot
                val strokeW = max(3.5f, frameSize * 0.042f)
                val half = strokeW * 0.5f
                val chromeRect = RectF(
                    frameRect.left + half,
                    frameRect.top + half,
                    frameRect.right - half,
                    frameRect.bottom - half
                )
                val corner = frameSize * 0.032f

                // Outer shadow & bevel
                strokePaint.reset()
                strokePaint.isAntiAlias = true
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = strokeW
                strokePaint.shader = LinearGradient(
                    frameRect.left, frameRect.top, frameRect.right, frameRect.bottom,
                    intArrayOf(
                        Color.rgb(255, 255, 255),
                        Color.rgb(125, 132, 145),
                        Color.rgb(245, 248, 255),
                        Color.rgb(68, 74, 86),
                        Color.rgb(235, 240, 250)
                    ),
                    floatArrayOf(0f, 0.25f, 0.5f, 0.76f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(chromeRect, corner, corner, strokePaint)

                // Dark metallic inner groove line
                val innerInset = strokeW * 0.62f
                val innerRect = RectF(
                    chromeRect.left + innerInset,
                    chromeRect.top + innerInset,
                    chromeRect.right - innerInset,
                    chromeRect.bottom - innerInset
                )
                strokePaint.reset()
                strokePaint.isAntiAlias = true
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = max(1.4f, frameSize * 0.008f)
                strokePaint.color = Color.rgb(34, 38, 46)
                canvas.drawRoundRect(innerRect, corner * 0.7f, corner * 0.7f, strokePaint)

                // Bright architectural chrome corner brackets + tech cutouts
                val brkLen = frameSize * 0.145f
                val notchOff = strokeW * 0.16f
                paint.reset()
                paint.isAntiAlias = true
                paint.shader = LinearGradient(
                    frameRect.left, frameRect.top, frameRect.right, frameRect.bottom,
                    intArrayOf(Color.WHITE, Color.rgb(185, 195, 210), Color.WHITE),
                    null,
                    Shader.TileMode.CLAMP
                )
                drawChromeCornerBracket(canvas, frameRect.left + notchOff, frameRect.top + notchOff, brkLen, strokeW * 0.55f, 1f, 1f)
                drawChromeCornerBracket(canvas, frameRect.right - notchOff, frameRect.top + notchOff, brkLen, strokeW * 0.55f, -1f, 1f)
                drawChromeCornerBracket(canvas, frameRect.left + notchOff, frameRect.bottom - notchOff, brkLen, strokeW * 0.55f, 1f, -1f)
                drawChromeCornerBracket(canvas, frameRect.right - notchOff, frameRect.bottom - notchOff, brkLen, strokeW * 0.55f, -1f, -1f)

                // Edge rivet/tech capsules matching chrome detail in screenshot
                val midX = frameRect.centerX()
                val midY = frameRect.centerY()
                val capW = frameSize * 0.055f
                val capH = strokeW * 0.36f
                paint.color = Color.WHITE
                canvas.drawRoundRect(midX - capW, frameRect.top + strokeW * 0.2f, midX + capW, frameRect.top + strokeW * 0.2f + capH, capH, capH, paint)
                canvas.drawRoundRect(midX - capW, frameRect.bottom - strokeW * 0.2f - capH, midX + capW, frameRect.bottom - strokeW * 0.2f, capH, capH, paint)
                canvas.drawRoundRect(frameRect.left + strokeW * 0.2f, midY - capW, frameRect.left + strokeW * 0.2f + capH, midY + capW, capH, capH, paint)
                canvas.drawRoundRect(frameRect.right - strokeW * 0.2f - capH, midY - capW, frameRect.right - strokeW * 0.2f, midY + capW, capH, capH, paint)
            }
        }
    }

    private fun drawChromeCornerBracket(
        canvas: Canvas,
        cornerX: Float,
        cornerY: Float,
        length: Float,
        thickness: Float,
        dirX: Float,
        dirY: Float
    ) {
        val hRect = RectF(
            min(cornerX, cornerX + dirX * length),
            min(cornerY, cornerY + dirY * thickness),
            max(cornerX, cornerX + dirX * length),
            max(cornerY, cornerY + dirY * thickness)
        )
        val vRect = RectF(
            min(cornerX, cornerX + dirX * thickness),
            min(cornerY, cornerY + dirY * length),
            max(cornerX, cornerX + dirX * thickness),
            max(cornerY, cornerY + dirY * length)
        )
        canvas.drawRoundRect(hRect, thickness * 0.3f, thickness * 0.3f, paint)
        canvas.drawRoundRect(vRect, thickness * 0.3f, thickness * 0.3f, paint)
    }

    private fun drawCornerOrnament(
        canvas: Canvas,
        ornament: VinylCornerOrnament,
        anchorX: Float,
        anchorY: Float,
        size: Float,
        accentColor: Int
    ) {
        canvas.save()
        canvas.translate(anchorX, anchorY)
        canvas.rotate(26f)

        paint.reset()
        paint.isAntiAlias = true
        paint.shader = LinearGradient(
            -size * 0.5f, -size * 0.5f, size * 0.5f, size * 0.4f,
            intArrayOf(Color.WHITE, Color.rgb(175, 185, 200), Color.rgb(245, 248, 255)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.setShadowLayer(8f, 0f, 3f, withAlpha(Color.BLACK, 190))

        when (ornament) {
            VinylCornerOrnament.CROWN -> {
                val halfW = size * 0.50f
                val topY = -size * 0.46f
                val botY = size * 0.24f
                clipPath.reset()
                clipPath.moveTo(-halfW, botY)
                clipPath.lineTo(-halfW * 1.12f, topY * 0.72f)
                clipPath.lineTo(-halfW * 0.46f, topY * 0.12f)
                clipPath.lineTo(0f, topY)
                clipPath.lineTo(halfW * 0.46f, topY * 0.12f)
                clipPath.lineTo(halfW * 1.12f, topY * 0.72f)
                clipPath.lineTo(halfW, botY)
                clipPath.close()
                canvas.drawPath(clipPath, paint)

                // Crown jewel tips
                paint.shader = null
                paint.color = Color.WHITE
                canvas.drawCircle(0f, topY, size * 0.065f, paint)
                canvas.drawCircle(-halfW * 1.12f, topY * 0.72f, size * 0.055f, paint)
                canvas.drawCircle(halfW * 1.12f, topY * 0.72f, size * 0.055f, paint)
            }
            VinylCornerOrnament.STAR -> {
                val rOut = size * 0.48f
                val rIn = size * 0.13f
                clipPath.reset()
                clipPath.moveTo(0f, -rOut)
                clipPath.lineTo(rIn, -rIn)
                clipPath.lineTo(rOut, 0f)
                clipPath.lineTo(rIn, rIn)
                clipPath.lineTo(0f, rOut)
                clipPath.lineTo(-rIn, rIn)
                clipPath.lineTo(-rOut, 0f)
                clipPath.lineTo(-rIn, -rIn)
                clipPath.close()
                canvas.drawPath(clipPath, paint)
            }
            VinylCornerOrnament.MUSIC_NOTE -> {
                paint.color = lightenColor(accentColor, 0.35f)
                val noteR = size * 0.16f
                canvas.drawCircle(-noteR * 0.8f, size * 0.2f, noteR, paint)
                strokePaint.reset()
                strokePaint.isAntiAlias = true
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = size * 0.11f
                strokePaint.strokeCap = Paint.Cap.ROUND
                strokePaint.color = Color.WHITE
                canvas.drawLine(noteR * 0.1f, size * 0.18f, noteR * 0.1f, -size * 0.34f, strokePaint)
                canvas.drawLine(noteR * 0.1f, -size * 0.34f, size * 0.34f, -size * 0.20f, strokePaint)
            }
            VinylCornerOrnament.NONE -> Unit
        }
        canvas.restore()
    }

    private fun drawPillVisualizerDots(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        totalWidth: Float,
        maxBarHeight: Float,
        elapsedSec: Float,
        audioEnergy: Float,
        accentColor: Int
    ) {
        val barCount = 31
        val step = totalWidth / barCount.toFloat()
        val barWidth = (step * 0.44f).coerceAtLeast(2.2f)
        val startX = cx - totalWidth / 2f + step * 0.5f

        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.WHITE

        for (i in 0 until barCount) {
            val normDistFromCenter = abs(i - (barCount - 1) / 2f) / ((barCount - 1) / 2f)
            val envelope = (1f - normDistFromCenter.pow(1.45f)).coerceIn(0.18f, 1f)
            val wave1 = 0.5f + 0.5f * sin(elapsedSec * 9.5f - normDistFromCenter * 4.2f + i * 0.35f)
            val wave2 = 0.5f + 0.5f * cos(elapsedSec * 6.2f + i * 0.8f)
            val amp = (0.16f + (0.34f * wave1 + 0.26f * wave2) * (0.45f + audioEnergy * 0.95f)) * envelope

            val barH = (maxBarHeight * amp).coerceIn(barWidth, maxBarHeight)
            val bx = startX + i * step
            rectF.set(bx - barWidth / 2f, cy - barH / 2f, bx + barWidth / 2f, cy + barH / 2f)
            paint.color = if (normDistFromCenter < 0.22f && audioEnergy > 0.65f) {
                lightenColor(accentColor, 0.72f)
            } else {
                withAlpha(Color.WHITE, (185 + envelope * 70f).roundToInt().coerceIn(160, 255))
            }
            canvas.drawRoundRect(rectF, barWidth, barWidth, paint)
        }
    }

    private class LyricCharGlowSpan(
        private val color: Int,
        private val shadowRadius: Float,
        private val shadowColor: Int,
        private val bold: Boolean
    ) : CharacterStyle() {
        override fun updateDrawState(tp: TextPaint) {
            tp.color = color
            tp.isFakeBoldText = bold
            if (shadowRadius > 0.5f) {
                tp.setShadowLayer(shadowRadius, 0f, 0f, shadowColor)
            } else {
                tp.clearShadowLayer()
            }
        }
    }

    internal fun resolveActiveTypeface(fontStyle: VideoLyricsFontStyle): Typeface = when (fontStyle) {
        VideoLyricsFontStyle.MODERN_BOLD -> Typeface.create(outfitTypeface, Typeface.BOLD)
        VideoLyricsFontStyle.CLASSIC_SERIF -> Typeface.create(serifTypeface, Typeface.BOLD)
        VideoLyricsFontStyle.CLEAN_SANS -> Typeface.create(jakartaTypeface, Typeface.BOLD)
    }

    internal fun resolveSecondaryTypeface(fontStyle: VideoLyricsFontStyle): Typeface = when (fontStyle) {
        VideoLyricsFontStyle.CLASSIC_SERIF -> Typeface.create(serifTypeface, Typeface.NORMAL)
        else -> Typeface.create(jakartaTypeface, Typeface.NORMAL)
    }

    internal fun buildNowPlayingGlowSpannable(
        line: LyricLine,
        effectivePosMs: Long,
        style: VideoLyricsStyle,
        accentColor: Int,
        activeSizePx: Float,
        audioEnergy: Float
    ): CharSequence {
        val text = line.text.trim()
        if (text.isEmpty()) return ""
        if (style == VideoLyricsStyle.MINIMAL_BOLD) {
            return text
        }

        val glowBaseColor = if (style == VideoLyricsStyle.FOCUS_GLOW) {
            blendColors(Color.WHITE, lightenColor(accentColor, 0.45f), 0.35f)
        } else {
            lightenColor(accentColor, 0.55f)
        }
        val energyPulse = 1f + audioEnergy.coerceIn(0f, 1f) * 0.28f
        val shadowRadius = (activeSizePx * 0.30f * energyPulse).coerceAtLeast(2f)
        val shadowColor = withAlpha(glowBaseColor, 185)

        // Kordex addition over the Lyrvo original: PER-WORD karaoke highlight driven by
        // BetterLyrics word timings — words already sung glow bright white, the word
        // currently being sung pops in a light accent tint, upcoming words stay dim.
        // Falls back to the original whole-line glow when the line has no word timings.
        val timedWords = line.words
        if (timedWords.isNotEmpty()) {
            val sungColor = Color.WHITE
            val currentColor = if (style == VideoLyricsStyle.KARAOKE_POP) {
                lightenColor(accentColor, 0.72f)
            } else {
                blendColors(Color.WHITE, lightenColor(accentColor, 0.30f), 0.45f)
            }
            val upcomingColor = withAlpha(Color.WHITE, 105)

            val builder = SpannableStringBuilder(text)
            var searchFrom = 0
            for (word in timedWords) {
                val wordText = word.text.trim()
                if (wordText.isEmpty()) continue
                val start = text.indexOf(wordText, startIndex = searchFrom)
                if (start < 0) continue
                val end = start + wordText.length
                searchFrom = end
                val wordColor: Int
                val wordGlow: Boolean
                when {
                    effectivePosMs >= word.endMs -> {
                        wordColor = sungColor
                        wordGlow = true
                    }
                    effectivePosMs >= word.startMs -> {
                        wordColor = currentColor
                        wordGlow = true
                    }
                    else -> {
                        wordColor = upcomingColor
                        wordGlow = false
                    }
                }
                builder.setSpan(
                    LyricCharGlowSpan(
                        color = wordColor,
                        shadowRadius = if (wordGlow) shadowRadius else 0f,
                        shadowColor = shadowColor,
                        bold = false
                    ),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            return builder
        }

        // Whole-sentence NowPlaying glow across the entire active line (no per-letter sweep)
        val filledColor = if (style == VideoLyricsStyle.KARAOKE_POP) {
            lightenColor(accentColor, 0.72f)
        } else {
            Color.WHITE
        }

        return SpannableStringBuilder(text).apply {
            setSpan(
                LyricCharGlowSpan(
                    color = filledColor,
                    shadowRadius = shadowRadius,
                    shadowColor = shadowColor,
                    bold = false
                ),
                0,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun drawLyricsStack(
        canvas: Canvas,
        left: Float,
        topBound: Float,
        bottomBound: Float,
        maxWidth: Float,
        minDim: Float,
        aspectRatio: VideoAspectRatio,
        window: VideoLyricsWindow,
        config: VideoLyricsConfig,
        accentColor: Int,
        positionMs: Long,
        syncOffsetMs: Long,
        audioEnergy: Float,
        align: Layout.Alignment
    ) {
        val safeWidth = maxWidth.roundToInt().coerceAtLeast(120)
        val availableHeight = (bottomBound - topBound).coerceAtLeast(80f)
        val centerY = (topBound + bottomBound) * 0.5f

        val baseRatio = when (aspectRatio) {
            VideoAspectRatio.LANDSCAPE_16_9 -> 0.064f
            VideoAspectRatio.PORTRAIT_4_5 -> 0.058f
            VideoAspectRatio.PORTRAIT_9_16 -> 0.062f
            VideoAspectRatio.SQUARE_1_1 -> 0.053f
        }
        val baseActiveSizePx = (minDim * baseRatio).coerceIn(18f, 74f)

        val activeLine = window.activeLine
        val activeText = activeLine?.text?.trim().orEmpty()
        val prevText = window.previousLine?.text?.trim().orEmpty()
        val nextText = window.nextLine?.text?.trim().orEmpty()
        val translationText = if (config.showTranslation) {
            activeLine?.translation?.trim().orEmpty()
        } else ""
        val effectivePosMs = (positionMs + syncOffsetMs).coerceAtLeast(0L)
        val activeTf = resolveActiveTypeface(config.lyricsFontStyle)
        val secondaryTf = resolveSecondaryTypeface(config.lyricsFontStyle)

        // Intro waiting state before first lyric: show upcoming first line softly centered
        if (activeText.isEmpty() && nextText.isNotEmpty()) {
            var introScale = 1f
            var introLayout: StaticLayout
            while (true) {
                val introPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = secondaryTf
                    textSize = (baseActiveSizePx * 0.78f * introScale).coerceAtLeast(12f)
                    color = withAlpha(Color.WHITE, 165)
                    textAlign = Paint.Align.LEFT
                }
                introLayout = buildStaticLayout("♪  $nextText", introPaint, safeWidth, align)
                if (introLayout.height <= availableHeight || introScale <= 0.40f) break
                introScale *= 0.85f
            }
            val drawY = (centerY - introLayout.height / 2f).coerceIn(topBound, bottomBound - introLayout.height)
            canvas.save()
            canvas.translate(left, drawY)
            introLayout.draw(canvas)
            canvas.restore()
            return
        }

        // Auto-fit scale so previous + active + translation + next ALWAYS fit without getting clipped
        var fitScale = 1.0f
        var includePrevAndNext = true
        var activeSizePx: Float
        var secondarySizePx: Float
        var gap: Float
        var transGap: Float
        var activeLayout: StaticLayout?
        var activeBloomLayout: StaticLayout?
        var translationLayout: StaticLayout?
        var prevLayout: StaticLayout?
        var nextLayout: StaticLayout?

        while (true) {
            activeSizePx = (baseActiveSizePx * fitScale).coerceAtLeast(11f)
            secondarySizePx = activeSizePx * 0.70f
            gap = activeSizePx * 0.46f
            transGap = activeSizePx * 0.22f

            if (activeLine != null && activeText.isNotEmpty()) {
                val spanned = buildNowPlayingGlowSpannable(
                    line = activeLine,
                    effectivePosMs = effectivePosMs,
                    style = config.lyricsStyle,
                    accentColor = accentColor,
                    activeSizePx = activeSizePx,
                    audioEnergy = audioEnergy
                )

                // Soft outer bloom layer behind active lyric (NowPlaying blooming light feel)
                activeBloomLayout = if (config.lyricsStyle != VideoLyricsStyle.MINIMAL_BOLD) {
                    val bloomPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                        typeface = activeTf
                        textSize = activeSizePx
                        textAlign = Paint.Align.LEFT
                        val bloomTint = if (config.lyricsStyle == VideoLyricsStyle.FOCUS_GLOW) {
                            blendColors(Color.WHITE, lightenColor(accentColor, 0.45f), 0.45f)
                        } else {
                            lightenColor(accentColor, 0.55f)
                        }
                        color = withAlpha(bloomTint, (86 + (audioEnergy * 42f).roundToInt()).coerceIn(75, 140))
                        maskFilter = BlurMaskFilter(
                            (activeSizePx * 0.34f).coerceAtLeast(4f),
                            BlurMaskFilter.Blur.NORMAL
                        )
                    }
                    buildStaticLayout(activeText, bloomPaint, safeWidth, align)
                } else null

                val activePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = activeTf
                    textSize = activeSizePx
                    textAlign = Paint.Align.LEFT
                    color = when (config.lyricsStyle) {
                        VideoLyricsStyle.KARAOKE_POP -> lightenColor(accentColor, 0.72f)
                        else -> Color.WHITE
                    }
                    setShadowLayer(
                        (activeSizePx * 0.30f).coerceAtLeast(2f),
                        0f,
                        0f,
                        withAlpha(
                            if (config.lyricsStyle == VideoLyricsStyle.FOCUS_GLOW) Color.WHITE else accentColor,
                            135
                        )
                    )
                }
                activeLayout = buildStaticLayout(spanned, activePaint, safeWidth, align)
            } else {
                activeLayout = null
                activeBloomLayout = null
            }

            translationLayout = if (translationText.isNotEmpty() && activeLayout != null) {
                val transPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = Typeface.create(jakartaTypeface, Typeface.ITALIC)
                    textSize = (activeSizePx * 0.54f).coerceAtLeast(10f)
                    textAlign = Paint.Align.LEFT
                    color = withAlpha(lightenColor(accentColor, 0.55f), 220)
                }
                buildStaticLayout(translationText, transPaint, safeWidth, align)
            } else null

            prevLayout = if (includePrevAndNext && prevText.isNotEmpty()) {
                val prevPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = secondaryTf
                    textSize = secondarySizePx
                    textAlign = Paint.Align.LEFT
                    color = withAlpha(Color.WHITE, 96)
                    setShadowLayer(secondarySizePx * 0.22f, 0f, 0f, withAlpha(Color.WHITE, 32))
                }
                buildStaticLayout(prevText, prevPaint, safeWidth, align)
            } else null

            nextLayout = if (includePrevAndNext && nextText.isNotEmpty()) {
                val nextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                    typeface = secondaryTf
                    textSize = secondarySizePx
                    textAlign = Paint.Align.LEFT
                    color = withAlpha(Color.WHITE, 86)
                    setShadowLayer(secondarySizePx * 0.18f, 0f, 0f, withAlpha(Color.WHITE, 26))
                }
                buildStaticLayout(nextText, nextPaint, safeWidth, align)
            } else null

            val activeBlockH = (activeLayout?.height ?: 0) +
                (if (translationLayout != null) translationLayout.height + transGap.roundToInt() else 0)
            val prevBlockH = prevLayout?.let { it.height + gap.roundToInt() } ?: 0
            val nextBlockH = nextLayout?.let { it.height + gap.roundToInt() } ?: 0
            val totalNeeded = prevBlockH + activeBlockH + nextBlockH

            if (totalNeeded <= availableHeight) break
            if (fitScale > 0.44f) {
                fitScale *= 0.88f
            } else if (includePrevAndNext) {
                includePrevAndNext = false
                fitScale = 0.82f
            } else if (fitScale > 0.30f) {
                fitScale *= 0.88f
            } else {
                break
            }
        }

        val activeBlockHeight = (activeLayout?.height ?: 0) +
            (if (translationLayout != null) translationLayout.height + transGap.roundToInt() else 0)
        val prevBlockHeight = prevLayout?.let { it.height + gap } ?: 0f
        val nextBlockHeight = nextLayout?.let { it.height + gap } ?: 0f

        var activeTop = centerY - activeBlockHeight / 2f
        val minActiveTop = topBound + prevBlockHeight
        val maxActiveTop = bottomBound - activeBlockHeight - nextBlockHeight
        if (minActiveTop <= maxActiveTop) {
            activeTop = activeTop.coerceIn(minActiveTop, maxActiveTop)
        } else {
            activeTop = (topBound + (availableHeight - activeBlockHeight) * 0.5f)
                .coerceIn(topBound, (bottomBound - activeBlockHeight).coerceAtLeast(topBound))
        }

        // Previous line (dimmed above)
        if (prevLayout != null) {
            val prevY = (activeTop - gap - prevLayout.height).coerceAtLeast(topBound)
            canvas.save()
            canvas.translate(left, prevY)
            prevLayout.draw(canvas)
            canvas.restore()
        }

        // Active line (ambient aura + soft bloom + NowPlaying per-character glow sweep)
        if (activeLayout != null) {
            paint.reset()
            paint.isAntiAlias = true
            val glowCenterX = if (align == Layout.Alignment.ALIGN_CENTER) left + safeWidth * 0.5f else left + safeWidth * 0.42f
            val glowCenterY = activeTop + activeBlockHeight * 0.5f
            val auraAlpha = (48 + (audioEnergy * 28f).roundToInt()).coerceIn(42, 82)
            paint.shader = RadialGradient(
                glowCenterX,
                glowCenterY,
                safeWidth * 0.56f,
                intArrayOf(
                    withAlpha(lightenColor(accentColor, 0.35f), auraAlpha),
                    withAlpha(accentColor, auraAlpha / 3),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(glowCenterX, glowCenterY, safeWidth * 0.56f, paint)

            canvas.save()
            canvas.translate(left, activeTop)
            activeBloomLayout?.draw(canvas)
            activeLayout.draw(canvas)
            if (translationLayout != null) {
                canvas.translate(0f, activeLayout.height + transGap)
                translationLayout.draw(canvas)
            }
            canvas.restore()
        }

        // Next line (dimmed below)
        if (nextLayout != null) {
            val nextY = (activeTop + activeBlockHeight + gap)
                .coerceAtMost((bottomBound - nextLayout.height).coerceAtLeast(topBound))
            canvas.save()
            canvas.translate(left, nextY)
            nextLayout.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawSongTitleBadge(
        canvas: Canvas,
        left: Float,
        bottomY: Float,
        maxWidth: Float,
        minDim: Float,
        track: VideoLyricsSong,
        accentColor: Int,
        centered: Boolean = false
    ) {
        val titleSize = (minDim * 0.042f).coerceIn(15f, 44f)
        val artistSize = titleSize * 0.78f

        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(outfitTypeface, Typeface.BOLD)
        textPaint.textSize = titleSize
        textPaint.color = withAlpha(Color.WHITE, 236)
        textPaint.textAlign = if (centered) Paint.Align.CENTER else Paint.Align.LEFT
        val titleEllipsized = ellipsize(track.title, textPaint, maxWidth)

        val anchorX = if (centered) left + maxWidth / 2f else left
        canvas.drawText(titleEllipsized, anchorX, bottomY - artistSize * 1.25f, textPaint)

        textPaint.typeface = Typeface.create(jakartaTypeface, Typeface.NORMAL)
        textPaint.textSize = artistSize
        textPaint.color = withAlpha(lightenColor(accentColor, 0.55f), 210)
        val artistEllipsized = ellipsize(track.artist, textPaint, maxWidth)
        canvas.drawText(artistEllipsized, anchorX, bottomY, textPaint)
    }

    private fun drawParticles(
        canvas: Canvas,
        w: Float,
        h: Float,
        minDim: Float,
        engine: VideoLyricsParticleEngine,
        preset: VideoParticlePreset,
        density: Float,
        sizeScale: Float,
        accentColor: Int,
        audioEnergy: Float,
        foregroundPass: Boolean
    ) {
        val count = engine.activeCountFor(density)
        val list = engine.particles
        if (list.isEmpty()) return

        for (i in 0 until min(count, list.size)) {
            val p = list[i]
            val isFg = p.zDepth >= 0.72f
            if (isFg != foregroundPass) continue

            val px = p.x * w
            val py = p.y * h
            val lifeNorm = (p.age / p.maxAge).coerceIn(0f, 1f)
            val lifeFade = when {
                lifeNorm < 0.15f -> lifeNorm / 0.15f
                lifeNorm > 0.78f -> (1f - lifeNorm) / 0.22f
                else -> 1f
            }.coerceIn(0f, 1f)

            val twinkle = when (preset) {
                VideoParticlePreset.FIREFLIES -> (0.20f + 0.80f * ((0.5f + 0.5f * sin(p.twinklePhase)).pow(2.2f)))
                VideoParticlePreset.STARDUST -> 0.45f + 0.55f * (0.5f + 0.5f * sin(p.twinklePhase))
                else -> 0.75f + 0.25f * sin(p.twinklePhase)
            }

            val basePx = minDim * 0.0085f * p.radiusFactor * (0.55f + p.zDepth * 0.75f) * sizeScale
            val alpha = (lifeFade * twinkle * (0.35f + p.zDepth * 0.60f)).coerceIn(0f, 1f)
            if (alpha <= 0.02f || basePx <= 0.5f) continue

            when (preset) {
                VideoParticlePreset.BOKEH_ORBS -> {
                    val r = basePx * 3.8f
                    val col = blendColors(Color.WHITE, lightenColor(accentColor, 0.4f), p.colorMix)
                    val aInt = (alpha * 76f).roundToInt().coerceIn(4, 96)
                    particlePaint.reset()
                    particlePaint.isAntiAlias = true
                    particlePaint.shader = RadialGradient(
                        px, py, r,
                        intArrayOf(
                            withAlpha(col, (aInt * 0.42f).toInt()),
                            withAlpha(col, (aInt * 0.65f).toInt()),
                            withAlpha(col, aInt),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.68f, 0.88f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(px, py, r, particlePaint)
                }

                VideoParticlePreset.FIREFLIES -> {
                    val glowR = basePx * 3.4f * (0.9f + audioEnergy * 0.25f)
                    val col = blendColors(Color.rgb(255, 226, 122), lightenColor(accentColor, 0.35f), p.colorMix * 0.55f)
                    val aInt = (alpha * 225f).roundToInt().coerceIn(8, 240)
                    particlePaint.reset()
                    particlePaint.isAntiAlias = true
                    particlePaint.shader = RadialGradient(
                        px, py, glowR,
                        intArrayOf(
                            withAlpha(Color.WHITE, aInt),
                            withAlpha(col, (aInt * 0.65f).toInt()),
                            withAlpha(col, (aInt * 0.16f).toInt()),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.24f, 0.60f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(px, py, glowR, particlePaint)
                }

                VideoParticlePreset.EMBERS -> {
                    val glowR = basePx * 2.5f
                    val hotColor = blendColors(Color.rgb(255, 210, 95), Color.rgb(255, 78, 28), 1f - lifeFade * 0.6f + p.colorMix * 0.3f)
                    val aInt = (alpha * 240f).roundToInt().coerceIn(10, 250)
                    particlePaint.reset()
                    particlePaint.isAntiAlias = true
                    particlePaint.shader = RadialGradient(
                        px, py, glowR,
                        intArrayOf(
                            withAlpha(Color.rgb(255, 245, 210), aInt),
                            withAlpha(hotColor, (aInt * 0.70f).toInt()),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.36f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(px, py, glowR, particlePaint)
                    // Subtle velocity spark streak
                    strokePaint.reset()
                    strokePaint.isAntiAlias = true
                    strokePaint.strokeWidth = max(1.2f, basePx * 0.45f)
                    strokePaint.strokeCap = Paint.Cap.ROUND
                    strokePaint.color = withAlpha(hotColor, (aInt * 0.72f).toInt())
                    canvas.drawLine(px, py, px - p.vx * w * 0.045f, py - p.vy * h * 0.045f, strokePaint)
                }

                VideoParticlePreset.GLASS_BUBBLES -> {
                    val r = basePx * 2.3f
                    val aInt = (alpha * 135f).roundToInt().coerceIn(8, 160)
                    particlePaint.reset()
                    particlePaint.isAntiAlias = true
                    particlePaint.shader = RadialGradient(
                        px, py, r,
                        intArrayOf(
                            Color.TRANSPARENT,
                            withAlpha(lightenColor(accentColor, 0.55f), (aInt * 0.25f).toInt()),
                            withAlpha(Color.WHITE, aInt),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.68f, 0.90f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(px, py, r, particlePaint)
                    // Crisp crescent highlight on top-left of bubble
                    particlePaint.shader = null
                    particlePaint.color = withAlpha(Color.WHITE, (aInt * 0.95f).toInt().coerceIn(20, 220))
                    canvas.drawCircle(px - r * 0.34f, py - r * 0.34f, max(1.2f, r * 0.18f), particlePaint)
                }

                VideoParticlePreset.SOFT_SNOW -> {
                    val r = basePx * 2.1f
                    val aInt = (alpha * 190f).roundToInt().coerceIn(10, 210)
                    particlePaint.reset()
                    particlePaint.isAntiAlias = true
                    particlePaint.shader = RadialGradient(
                        px, py, r,
                        intArrayOf(
                            withAlpha(Color.WHITE, aInt),
                            withAlpha(Color.rgb(220, 236, 255), (aInt * 0.42f).toInt()),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.48f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(px, py, r, particlePaint)
                }

                VideoParticlePreset.STARDUST,
                VideoParticlePreset.VINYL_AURA -> {
                    val col = if (preset == VideoParticlePreset.VINYL_AURA) {
                        blendColors(lightenColor(accentColor, 0.45f), Color.WHITE, p.colorMix)
                    } else {
                        blendColors(Color.WHITE, lightenColor(accentColor, 0.55f), p.colorMix * 0.45f)
                    }
                    val glowR = basePx * 2.7f * (1f + audioEnergy * 0.22f)
                    val aInt = (alpha * 220f).roundToInt().coerceIn(10, 240)
                    particlePaint.reset()
                    particlePaint.isAntiAlias = true
                    particlePaint.shader = RadialGradient(
                        px, py, glowR,
                        intArrayOf(
                            withAlpha(Color.WHITE, aInt),
                            withAlpha(col, (aInt * 0.52f).toInt()),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.32f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(px, py, glowR, particlePaint)

                    // Subtle optical star glint cross on foreground bright motes
                    if (p.zDepth > 0.78f && twinkle > 0.75f) {
                        strokePaint.reset()
                        strokePaint.isAntiAlias = true
                        strokePaint.strokeWidth = max(1f, basePx * 0.22f)
                        strokePaint.color = withAlpha(Color.WHITE, (aInt * 0.75f).toInt())
                        val arm = glowR * 0.88f
                        canvas.drawLine(px - arm, py, px + arm, py, strokePaint)
                        canvas.drawLine(px, py - arm, px, py + arm, strokePaint)
                    }
                }

                VideoParticlePreset.NONE -> Unit
            }
        }
    }

    internal fun buildStaticLayout(
        text: CharSequence,
        tp: TextPaint,
        width: Int,
        align: Layout.Alignment
    ): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, tp, width)
            .setAlignment(align)
            .setLineSpacing(0f, 1.14f)
            .setIncludePad(false)
            .setMaxLines(Int.MAX_VALUE)
            .build()
    }

    internal fun ellipsize(text: String, tp: TextPaint, maxWidth: Float): String {
        if (tp.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && tp.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end.coerceAtLeast(1)) + "…"
    }

    internal fun composeToArgb(color: androidx.compose.ui.graphics.Color): Int =
        Color.argb(
            (color.alpha * 255f).roundToInt().coerceIn(0, 255),
            (color.red * 255f).roundToInt().coerceIn(0, 255),
            (color.green * 255f).roundToInt().coerceIn(0, 255),
            (color.blue * 255f).roundToInt().coerceIn(0, 255)
        )

    internal fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    internal fun darkenColor(color: Int, factor: Float): Int = Color.rgb(
        (Color.red(color) * factor).roundToInt().coerceIn(0, 255),
        (Color.green(color) * factor).roundToInt().coerceIn(0, 255),
        (Color.blue(color) * factor).roundToInt().coerceIn(0, 255)
    )

    internal fun lightenColor(color: Int, mixWhite: Float): Int = blendColors(color, Color.WHITE, mixWhite)

    internal fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        return Color.rgb(
            (Color.red(c1) * inv + Color.red(c2) * t).roundToInt().coerceIn(0, 255),
            (Color.green(c1) * inv + Color.green(c2) * t).roundToInt().coerceIn(0, 255),
            (Color.blue(c1) * inv + Color.blue(c2) * t).roundToInt().coerceIn(0, 255)
        )
    }
}
