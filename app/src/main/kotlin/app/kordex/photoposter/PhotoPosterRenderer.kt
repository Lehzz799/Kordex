/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Canvas renderer for the poster composition. ONE code path serves both
 * stills and live video: [render] is parameterised by [timeMs]
 * (0 = the still frame). The exporter calls it with advancing timeMs at
 * 30 fps; the editor preview can call it the same way.
 *
 * Composition order:
 *   1. inpainted background, cover-cropped to the poster;
 *   2. cutout subject layer above it, with a few px of time-driven
 *      parallax shift (the depth effect the inpainting makes possible);
 *   3. liquid-glass song cards (gently floating in LIVE mode);
 *   4. glowing 4-point sparkles (twinkle = phase + time);
 *   5. exactly ONE small watermark (bottom corner). The "Kordex" text
 *      printed on every card is card content, NOT this watermark, and no
 *      other watermark is drawn anywhere.
 *
 * Liquid glass approximation on Canvas: for each frame the base scene
 * (background + subject) is also drawn into a small offscreen bitmap,
 * box-blurred and slightly brightened. A card clips that blurred backdrop
 * to its rounded rect, then adds a translucent white fill, a top sheen
 * gradient, a bright 1-2 px border and a soft drop shadow — the standard
 * frosted-glass recipe, with the blur genuinely sampled from whatever is
 * behind that card.
 */

package app.kordex.photoposter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import app.kordex.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Bitmaps the renderer composites, assembled by the UI wave's pipeline:
 *
 * [backgroundBitmap] — the INPAINTED background (see [BackgroundInpainter]),
 * or the original photo if no subject layer is used. Any size; it is
 * cover-cropped to the poster.
 * [cutoutBitmap] — the edge-refined subject cutout (see
 * [SegmentationResult.cutoutBitmap]), same framing as the background, or
 * null for a flat poster.
 * [artworkBySongId] — decoded artwork bitmaps keyed by [PosterSong.id]
 * (load with Coil 3 exactly like VideoLyricsViewModel.loadArtworkBitmap).
 * Missing entries render a neutral placeholder tile, never a crash.
 *
 * Ownership stays with the caller; the renderer never recycles these.
 */
data class PhotoPosterRenderAssets(
    val backgroundBitmap: Bitmap,
    val cutoutBitmap: Bitmap? = null,
    val artworkBySongId: Map<String, Bitmap?> = emptyMap(),
)

class PhotoPosterRenderer(context: Context) {

    private val titleTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.sfprodisplaybold) ?: Typeface.SANS_SERIF
    private val bodyTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.poppins) ?: Typeface.SANS_SERIF

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val rectF = RectF()
    private val clipPath = Path()
    private val starPath = Path()

    // Frosted-glass backdrop cache (poster/GLASS_SCALE resolution).
    private var glassScene: Bitmap? = null
    private var glassBlurred: Bitmap? = null
    private var glassW: Int = -1
    private var glassH: Int = -1

    fun release() {
        glassScene?.let { if (!it.isRecycled) it.recycle() }
        glassBlurred?.let { if (!it.isRecycled) it.recycle() }
        glassScene = null
        glassBlurred = null
        glassW = -1
        glassH = -1
    }

    /** Renders one frame at time [timeMs] into a new [POSTER_WIDTH]x[POSTER_HEIGHT] bitmap. */
    fun renderToBitmap(
        project: PosterProject,
        assets: PhotoPosterRenderAssets,
        timeMs: Long = 0L,
        width: Int = POSTER_WIDTH,
        height: Int = POSTER_HEIGHT,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        render(canvas, width, height, project, assets, timeMs)
        return bitmap
    }

    /**
     * Draws the full composition onto [canvas] at [width]x[height].
     * [timeMs] drives card float, subject parallax, sparkle twinkle and
     * (in LIVE mode) progress-bar advance; pass 0 for the still frame.
     */
    fun render(
        canvas: Canvas,
        width: Int,
        height: Int,
        project: PosterProject,
        assets: PhotoPosterRenderAssets,
        timeMs: Long,
    ) {
        val w = width.toFloat()
        val h = height.toFloat()
        val scaleUnit = w / POSTER_WIDTH.toFloat() // layout is authored at 1080 wide

        // Parallax: the subject drifts a few px against the background.
        val parallaxMax = 10f * scaleUnit
        val parallaxX = sin(timeMs / 2_600.0).toFloat() * parallaxMax
        val parallaxY = cos(timeMs / 3_100.0).toFloat() * parallaxMax * 0.45f

        // 1+2. Base scene (background + subject) at full resolution.
        drawBaseScene(canvas, w, h, assets, parallaxX, parallaxY)

        // Frosted-glass backdrop sampled from the same base scene.
        val backdrop = prepareGlassBackdrop(w, h, assets, parallaxX, parallaxY)

        // 3. Cards.
        project.cards.forEachIndexed { index, card ->
            drawCard(canvas, w, h, scaleUnit, card, index, assets, backdrop, project.mode, timeMs)
        }

        // 4. Sparkles.
        for (sparkle in project.sparkles) {
            drawSparkle(canvas, w, h, sparkle, timeMs)
        }

        // 5. The single poster watermark.
        drawWatermark(canvas, w, h, scaleUnit)
    }

    // -- Base scene ---------------------------------------------------------

    private fun drawBaseScene(
        canvas: Canvas,
        w: Float,
        h: Float,
        assets: PhotoPosterRenderAssets,
        parallaxX: Float,
        parallaxY: Float,
    ) {
        paint.reset()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        paint.color = Color.BLACK
        canvas.drawRect(0f, 0f, w, h, paint)

        val bg = assets.backgroundBitmap
        if (!bg.isRecycled) {
            val dst = PhotoPosterBitmapUtils.coverRect(bg.width, bg.height, w, h)
            canvas.drawBitmap(bg, null, dst, paint)
        }
        val cutout = assets.cutoutBitmap
        if (cutout != null && !cutout.isRecycled) {
            val dst = PhotoPosterBitmapUtils.coverRect(
                cutout.width, cutout.height, w, h,
                offsetX = parallaxX, offsetY = parallaxY,
            )
            canvas.drawBitmap(cutout, null, dst, paint)
        }
    }

    private fun prepareGlassBackdrop(
        w: Float,
        h: Float,
        assets: PhotoPosterRenderAssets,
        parallaxX: Float,
        parallaxY: Float,
    ): Bitmap? {
        val gw = max(2, (w / GLASS_SCALE).roundToInt())
        val gh = max(2, (h / GLASS_SCALE).roundToInt())
        if (glassScene == null || glassW != gw || glassH != gh) {
            release()
            glassScene = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
            glassW = gw
            glassH = gh
        }
        val scene = glassScene ?: return null
        val glassCanvas = Canvas(scene)
        glassCanvas.save()
        glassCanvas.scale(gw / w, gh / h)
        drawBaseScene(glassCanvas, w, h, assets, parallaxX, parallaxY)
        glassCanvas.restore()

        val blurred = PhotoPosterBitmapUtils.boxBlur(scene, radius = 5, iterations = 2)
        glassBlurred?.let { if (!it.isRecycled) it.recycle() }
        glassBlurred = blurred
        return blurred
    }

    // -- Liquid-glass card ----------------------------------------------------

    private fun drawCard(
        canvas: Canvas,
        w: Float,
        h: Float,
        scaleUnit: Float,
        card: PosterCardState,
        index: Int,
        assets: PhotoPosterRenderAssets,
        backdrop: Bitmap?,
        mode: PosterMode,
        timeMs: Long,
    ) {
        val cardW = card.widthFraction * w
        val cardH = cardW * CARD_ASPECT
        // Gentle float (zero at t=0 so the still matches the editor exactly
        // at phase-aligned moments; amplitude is only a few px regardless).
        val floatX = if (mode == PosterMode.LIVE) {
            sin(timeMs / 1_900.0 + index * 1.7) .toFloat() * 3.5f * scaleUnit
        } else 0f
        val floatY = if (mode == PosterMode.LIVE) {
            sin(timeMs / 1_500.0 + index * 1.3).toFloat() * 5f * scaleUnit
        } else 0f
        val cx = card.x * w + floatX
        val cy = card.y * h + floatY
        val left = cx - cardW / 2f
        val top = cy - cardH / 2f
        val corner = cardH * 0.24f
        rectF.set(left, top, left + cardW, top + cardH)

        // Soft shadow.
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.WHITE // colour is replaced by the shadow itself
        paint.setShadowLayer(28f * scaleUnit, 0f, 10f * scaleUnit, Color.argb(110, 0, 0, 0))
        canvas.drawRoundRect(rectF, corner, corner, paint)
        paint.clearShadowLayer()

        // Frosted glass body: blurred backdrop clipped to the rounded rect,
        // brightened with a translucent white wash + top sheen.
        canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(rectF, corner, corner, Path.Direction.CW)
        canvas.clipPath(clipPath)
        if (backdrop != null && !backdrop.isRecycled) {
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            canvas.drawBitmap(backdrop, null, RectF(0f, 0f, w, h), paint)
        }
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.argb(56, 255, 255, 255)
        canvas.drawRect(rectF, paint)
        paint.shader = LinearGradient(
            left, top, left, top + cardH * 0.55f,
            Color.argb(64, 255, 255, 255),
            Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(rectF, paint)
        paint.shader = null
        canvas.restore()

        // Bright glass border (1.5-2 px at 1080 wide).
        strokePaint.reset()
        strokePaint.isAntiAlias = true
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = max(1.5f, 1.8f * scaleUnit)
        strokePaint.color = Color.argb(215, 255, 255, 255)
        canvas.drawRoundRect(rectF, corner, corner, strokePaint)

        // Content.
        val pad = cardH * 0.15f
        val artSize = cardH - pad * 2f
        val artLeft = left + pad
        val artTop = top + pad
        val artCorner = artSize * 0.16f
        drawArtwork(canvas, assets.artworkBySongId[card.song.id], artLeft, artTop, artSize, artCorner)

        val textLeft = artLeft + artSize + pad * 0.9f
        val textRight = left + cardW - pad
        val textWidth = max(10f, textRight - textLeft)

        // "Kordex" — MANDATORY brand text on every card (top-right).
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(titleTypeface, Typeface.BOLD)
        textPaint.textSize = 25f * scaleUnit
        textPaint.letterSpacing = 0.06f
        textPaint.color = Color.argb(225, 255, 255, 255)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.setShadowLayer(4f, 0f, 1f, Color.argb(120, 0, 0, 0))
        canvas.drawText(BRAND_TEXT, textRight, top + pad + 24f * scaleUnit, textPaint)
        textPaint.clearShadowLayer()
        val brandWidth = textPaint.measureText(BRAND_TEXT)

        // Title (ellipsised to the space left of the brand text).
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(titleTypeface, Typeface.BOLD)
        textPaint.textSize = 42f * scaleUnit
        textPaint.color = Color.WHITE
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.setShadowLayer(5f, 0f, 2f, Color.argb(140, 0, 0, 0))
        val titleMaxWidth = max(10f, textWidth - brandWidth - 14f * scaleUnit)
        val title = ellipsize(card.song.title, textPaint, titleMaxWidth)
        canvas.drawText(title, textLeft, top + pad + 38f * scaleUnit, textPaint)
        textPaint.clearShadowLayer()

        // Artist.
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(bodyTypeface, Typeface.NORMAL)
        textPaint.textSize = 31f * scaleUnit
        textPaint.color = Color.argb(215, 255, 255, 255)
        textPaint.setShadowLayer(4f, 0f, 1f, Color.argb(120, 0, 0, 0))
        val artist = ellipsize(card.song.artist, textPaint, textWidth)
        canvas.drawText(artist, textLeft, top + pad + 82f * scaleUnit, textPaint)
        textPaint.clearShadowLayer()

        // Progress bar (advances with time in LIVE mode).
        val progress = effectiveProgress(card, mode, timeMs)
        val barH = max(4f, 9f * scaleUnit)
        val barTop = top + cardH - pad - barH
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.argb(70, 255, 255, 255)
        rectF.set(textLeft, barTop, textRight, barTop + barH)
        canvas.drawRoundRect(rectF, barH / 2f, barH / 2f, paint)
        if (progress > 0.003f) {
            paint.color = Color.WHITE
            rectF.set(textLeft, barTop, textLeft + (textRight - textLeft) * progress, barTop + barH)
            canvas.drawRoundRect(rectF, barH / 2f, barH / 2f, paint)
        }
        // Progress knob.
        if (progress > 0.003f) {
            paint.color = Color.WHITE
            val knobX = textLeft + (textRight - textLeft) * progress
            canvas.drawCircle(knobX, barTop + barH / 2f, barH * 0.95f, paint)
        }
    }

    private fun effectiveProgress(card: PosterCardState, mode: PosterMode, timeMs: Long): Float {
        if (mode != PosterMode.LIVE || timeMs <= 0L) return card.progress
        val duration = card.song.durationMs
        return if (duration > 0L) {
            (card.progress + timeMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        } else {
            card.progress
        }
    }

    private fun drawArtwork(canvas: Canvas, artwork: Bitmap?, left: Float, top: Float, size: Float, corner: Float) {
        rectF.set(left, top, left + size, top + size)
        if (artwork != null && !artwork.isRecycled) {
            canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(rectF, corner, corner, Path.Direction.CW)
            canvas.clipPath(clipPath)
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            val dst = PhotoPosterBitmapUtils.coverRect(artwork.width, artwork.height, size, size)
            dst.offset(left, top)
            canvas.drawBitmap(artwork, null, dst, paint)
            canvas.restore()
        } else {
            // Neutral placeholder tile (dark glass with a simple note glyph
            // drawn from strokes — no emoji, no fake artwork).
            paint.reset()
            paint.isAntiAlias = true
            paint.color = Color.argb(120, 30, 32, 38)
            canvas.drawRoundRect(rectF, corner, corner, paint)
            strokePaint.reset()
            strokePaint.isAntiAlias = true
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeWidth = size * 0.045f
            strokePaint.strokeCap = Paint.Cap.ROUND
            strokePaint.color = Color.argb(200, 255, 255, 255)
            val cx = left + size * 0.44f
            val cy = top + size * 0.62f
            val r = size * 0.13f
            canvas.drawCircle(cx, cy, r, strokePaint)
            canvas.drawLine(cx + r, cy, cx + r, top + size * 0.26f, strokePaint)
            canvas.drawLine(cx + r, top + size * 0.26f, left + size * 0.78f, top + size * 0.34f, strokePaint)
        }
        // Thin light edge on the artwork tile.
        strokePaint.reset()
        strokePaint.isAntiAlias = true
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = 1.2f
        strokePaint.color = Color.argb(90, 255, 255, 255)
        canvas.drawRoundRect(rectF, corner, corner, strokePaint)
    }

    // -- Sparkles -------------------------------------------------------------

    private fun drawSparkle(canvas: Canvas, w: Float, h: Float, sparkle: SparkleState, timeMs: Long) {
        val cx = sparkle.x * w
        val cy = sparkle.y * h
        val baseR = sparkle.size * w / 2f
        val twinkle = 0.5f + 0.5f * sin(2 * PI * (timeMs / TWINKLE_PERIOD_MS + sparkle.phase)).toFloat()
        val scalePulse = 0.68f + 0.5f * twinkle
        val r = baseR * scalePulse
        if (r < 1.5f) return
        val coreAlpha = (150 + 105 * twinkle).roundToInt().coerceIn(0, 255)

        // Soft halo.
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(
            cx, cy, r * 1.9f,
            Color.argb((coreAlpha * 0.55f).roundToInt(), 255, 255, 255),
            Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r * 1.9f, paint)
        paint.shader = null

        // Outer glow star (larger, faint).
        buildStarPath(cx, cy, r * 1.55f)
        paint.color = Color.argb((coreAlpha * 0.35f).roundToInt(), 255, 244, 214)
        canvas.drawPath(starPath, paint)

        // Bright core star.
        buildStarPath(cx, cy, r)
        paint.color = Color.argb(coreAlpha, 255, 255, 255)
        paint.setShadowLayer(r * 0.35f, 0f, 0f, Color.argb(coreAlpha / 2, 255, 236, 170))
        canvas.drawPath(starPath, paint)
        paint.clearShadowLayer()
    }

    /** Classic 4-point sparkle: quadratic curves pinched at the diagonals. */
    private fun buildStarPath(cx: Float, cy: Float, r: Float) {
        val pinch = r * 0.16f
        starPath.reset()
        starPath.moveTo(cx, cy - r)
        starPath.quadTo(cx + pinch, cy - pinch, cx + r, cy)
        starPath.quadTo(cx + pinch, cy + pinch, cx, cy + r)
        starPath.quadTo(cx - pinch, cy + pinch, cx - r, cy)
        starPath.quadTo(cx - pinch, cy - pinch, cx, cy - r)
        starPath.close()
    }

    // -- Watermark --------------------------------------------------------------

    /**
     * THE poster watermark — exactly one, small and tasteful, bottom-right.
     * (Per-card "Kordex" text is card content and does not count as this.)
     */
    private fun drawWatermark(canvas: Canvas, w: Float, h: Float, scaleUnit: Float) {
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(titleTypeface, Typeface.BOLD)
        textPaint.textSize = 30f * scaleUnit
        textPaint.letterSpacing = 0.05f
        textPaint.color = Color.argb(118, 255, 255, 255)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.setShadowLayer(4f, 0f, 1f, Color.argb(90, 0, 0, 0))
        canvas.drawText(BRAND_TEXT, w - 34f * scaleUnit, h - 30f * scaleUnit, textPaint)
        textPaint.clearShadowLayer()
    }

    // -- Text helper --------------------------------------------------------------

    private fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): String {
        if (text.isEmpty()) return text
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        var end = text.length
        while (end > 0 && paint.measureText(text, 0, end) + paint.measureText(ellipsis) > maxWidth) {
            end--
        }
        return if (end <= 0) ellipsis else text.substring(0, end).trimEnd() + ellipsis
    }

    companion object {
        const val POSTER_WIDTH: Int = 1080
        const val POSTER_HEIGHT: Int = 1920

        /** Brand text printed on every card and used for the one watermark. */
        const val BRAND_TEXT: String = "Kordex"

        /** Card height = card width * CARD_ASPECT. */
        private const val CARD_ASPECT: Float = 0.205f

        /** Glass backdrop is rendered at poster / GLASS_SCALE resolution. */
        private const val GLASS_SCALE: Float = 4f

        private const val TWINKLE_PERIOD_MS: Double = 1_800.0
    }
}
