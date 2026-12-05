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
 *   3. PORTRAIT liquid-glass mini-player cards, each slightly rotated
 *      (gently floating in LIVE mode);
 *   4. soft glowing sparkles — radial halo + thin fading rays
 *      (twinkle = phase + time);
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
import android.graphics.Matrix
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
import kotlin.math.hypot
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
    private val rayPath = Path()
    private val transportPath = Path()
    private val backdropMatrix = Matrix()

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

    // -- Liquid-glass portrait card -------------------------------------------
    //
    // PORTRAIT mini-player card (3:4, see CARD_ASPECT), drawn in a local
    // frame centred on the card centre and ROTATED by a small per-index
    // angle (CARD_ROTATION_DEGREES). The LIVE float bob translates the
    // centre, so the whole rotated card floats as one group. Layout,
    // top to bottom: big artwork, title, artist, progress bar with time
    // labels, transport row (prev / play / next), and the mandatory
    // "Kordex" brand text centred underneath.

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
        val rotation = CARD_ROTATION_DEGREES[index % CARD_ROTATION_DEGREES.size]
        val corner = cardW * 0.08f
        val left = -cardW / 2f
        val top = -cardH / 2f

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotation)
        rectF.set(left, top, left + cardW, top + cardH)

        // Soft shadow.
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.WHITE // colour is replaced by the shadow itself
        paint.setShadowLayer(28f * scaleUnit, 0f, 10f * scaleUnit, Color.argb(110, 0, 0, 0))
        canvas.drawRoundRect(rectF, corner, corner, paint)
        paint.clearShadowLayer()

        // Frosted glass body: blurred backdrop clipped to the rounded rect,
        // brightened with a translucent white wash + top sheen. The backdrop
        // is the UNROTATED poster scene, so it is drawn through a matrix
        // that maps backdrop pixels into this rotated local frame — the
        // frost shows what is really behind the card, not a rotated copy.
        clipPath.reset()
        clipPath.addRoundRect(rectF, corner, corner, Path.Direction.CW)
        canvas.clipPath(clipPath)
        if (backdrop != null && !backdrop.isRecycled) {
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            backdropMatrix.reset()
            backdropMatrix.setScale(w / backdrop.width, h / backdrop.height)
            backdropMatrix.postTranslate(-cx, -cy)
            backdropMatrix.postRotate(-rotation)
            canvas.drawBitmap(backdrop, backdropMatrix, paint)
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

        // Border + content in the same rotated local frame, unclipped (so
        // the border stroke is not halved by the glass clip above).
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotation)

        // Bright glass border (1.5-2 px at 1080 wide).
        strokePaint.reset()
        strokePaint.isAntiAlias = true
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = max(1.5f, 1.8f * scaleUnit)
        strokePaint.color = Color.argb(215, 255, 255, 255)
        canvas.drawRoundRect(rectF, corner, corner, strokePaint)

        // ---- Content (local frame, top to bottom) ----
        val pad = cardW * 0.065f
        val innerLeft = left + pad
        val innerRight = left + cardW - pad
        val innerW = innerRight - innerLeft
        var y = top + cardH * 0.045f

        // Big artwork (~45% of card height, full inner width).
        val artH = cardH * 0.45f
        val artCorner = min(innerW, artH) * 0.07f
        drawArtworkRect(canvas, assets.artworkBySongId[card.song.id], innerLeft, y, innerW, artH, artCorner)
        y += artH + cardH * 0.028f

        // Title (one line, ellipsised to the inner width).
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(titleTypeface, Typeface.BOLD)
        textPaint.textSize = cardH * 0.072f
        textPaint.color = Color.WHITE
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.setShadowLayer(5f, 0f, 2f, Color.argb(140, 0, 0, 0))
        val title = ellipsize(card.song.title, textPaint, innerW)
        canvas.drawText(title, innerLeft, y + cardH * 0.066f, textPaint)
        textPaint.clearShadowLayer()
        y += cardH * 0.088f

        // Artist.
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(bodyTypeface, Typeface.NORMAL)
        textPaint.textSize = cardH * 0.056f
        textPaint.color = Color.argb(215, 255, 255, 255)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.setShadowLayer(4f, 0f, 1f, Color.argb(120, 0, 0, 0))
        val artist = ellipsize(card.song.artist, textPaint, innerW)
        canvas.drawText(artist, innerLeft, y + cardH * 0.051f, textPaint)
        textPaint.clearShadowLayer()
        y += cardH * 0.068f

        // Progress bar (advances with time in LIVE mode) + time labels.
        val progress = effectiveProgress(card, mode, timeMs)
        y += cardH * 0.014f
        val barH = max(3.5f, cardH * 0.016f)
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.argb(70, 255, 255, 255)
        rectF.set(innerLeft, y, innerRight, y + barH)
        canvas.drawRoundRect(rectF, barH / 2f, barH / 2f, paint)
        if (progress > 0.003f) {
            paint.color = Color.WHITE
            rectF.set(innerLeft, y, innerLeft + innerW * progress, y + barH)
            canvas.drawRoundRect(rectF, barH / 2f, barH / 2f, paint)
            // Progress knob.
            val knobX = innerLeft + innerW * progress
            canvas.drawCircle(knobX, y + barH / 2f, barH * 0.95f, paint)
        }
        y += barH
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(bodyTypeface, Typeface.NORMAL)
        textPaint.textSize = cardH * 0.048f
        textPaint.color = Color.argb(205, 255, 255, 255)
        val timeBaseline = y + cardH * 0.055f
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(formatTime((progress * card.song.durationMs).toLong()), innerLeft, timeBaseline, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(formatTime(card.song.durationMs), innerRight, timeBaseline, textPaint)
        y += cardH * 0.070f

        // Transport row: previous / play / next, centred.
        val transportCentreY = y + cardH * 0.0525f
        drawTransportControls(canvas, transportCentreY, cardW, cardH)
        y = transportCentreY + cardH * 0.0525f

        // "Kordex" — MANDATORY brand text on every card (centred, small,
        // under the transport row).
        textPaint.reset()
        textPaint.isAntiAlias = true
        textPaint.typeface = Typeface.create(titleTypeface, Typeface.BOLD)
        textPaint.textSize = cardH * 0.05f
        textPaint.letterSpacing = 0.06f
        textPaint.color = Color.argb(205, 255, 255, 255)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.setShadowLayer(4f, 0f, 1f, Color.argb(110, 0, 0, 0))
        canvas.drawText(BRAND_TEXT, 0f, y + cardH * 0.048f, textPaint)
        textPaint.clearShadowLayer()

        canvas.restore()
    }

    /** Prev / play / next glyphs for the portrait card's transport row. */
    private fun drawTransportControls(canvas: Canvas, centreY: Float, cardW: Float, cardH: Float) {
        val ink = Color.argb(235, 255, 255, 255)
        val glyphH = cardH * 0.062f
        val glyphW = glyphH * 0.85f
        val sideX = cardW * 0.21f
        drawSkipGlyph(canvas, centreX = -sideX, centreY = centreY, width = glyphW, height = glyphH, forward = false, ink = ink)
        drawSkipGlyph(canvas, centreX = sideX, centreY = centreY, width = glyphW, height = glyphH, forward = true, ink = ink)

        // Play: filled light circle with a dark triangle (static — a poster
        // shows the play affordance, it does not animate state).
        val playR = cardH * 0.0525f
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.argb(242, 255, 255, 255)
        canvas.drawCircle(0f, centreY, playR, paint)
        val triH = playR * 1.02f
        val triW = playR * 0.92f
        transportPath.reset()
        transportPath.moveTo(-triW * 0.30f, centreY - triH / 2f)
        transportPath.lineTo(-triW * 0.30f, centreY + triH / 2f)
        transportPath.lineTo(triW * 0.62f, centreY)
        transportPath.close()
        paint.color = Color.argb(235, 26, 30, 38)
        canvas.drawPath(transportPath, paint)
    }

    /** One skip glyph: a triangle pointing [forward] (or back) plus its edge bar. */
    private fun drawSkipGlyph(
        canvas: Canvas,
        centreX: Float,
        centreY: Float,
        width: Float,
        height: Float,
        forward: Boolean,
        ink: Int,
    ) {
        val dir = if (forward) 1f else -1f
        val halfW = width / 2f
        val halfH = height / 2f
        val barW = width * 0.20f
        val backX = centreX - dir * halfW
        val tipX = centreX + dir * (halfW - barW)
        val frontX = centreX + dir * halfW
        paint.reset()
        paint.isAntiAlias = true
        paint.color = ink
        transportPath.reset()
        transportPath.moveTo(backX, centreY - halfH)
        transportPath.lineTo(backX, centreY + halfH)
        transportPath.lineTo(tipX, centreY)
        transportPath.close()
        canvas.drawPath(transportPath, paint)
        rectF.set(min(tipX, frontX), centreY - halfH, max(tipX, frontX), centreY + halfH)
        canvas.drawRect(rectF, paint)
    }

    /** "m:ss" for a millisecond position/duration (no hour component). */
    private fun formatTime(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSeconds = ms / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "$minutes:${seconds.toString().padStart(2, '0')}"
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

    private fun drawArtworkRect(
        canvas: Canvas,
        artwork: Bitmap?,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        corner: Float,
    ) {
        rectF.set(left, top, left + width, top + height)
        if (artwork != null && !artwork.isRecycled) {
            canvas.save()
            clipPath.reset()
            clipPath.addRoundRect(rectF, corner, corner, Path.Direction.CW)
            canvas.clipPath(clipPath)
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            val dst = PhotoPosterBitmapUtils.coverRect(artwork.width, artwork.height, width, height)
            dst.offset(left, top)
            canvas.drawBitmap(artwork, null, dst, paint)
            canvas.restore()
        } else {
            // Neutral placeholder tile (dark glass with a simple note glyph
            // drawn from strokes — no emoji, no fake artwork). The glyph is
            // laid out on a square of side min(width, height), centred in
            // the rect.
            paint.reset()
            paint.isAntiAlias = true
            paint.color = Color.argb(120, 30, 32, 38)
            canvas.drawRoundRect(rectF, corner, corner, paint)
            val size = min(width, height)
            val ox = left + (width - size) / 2f
            val oy = top + (height - size) / 2f
            strokePaint.reset()
            strokePaint.isAntiAlias = true
            strokePaint.style = Paint.Style.STROKE
            strokePaint.strokeWidth = size * 0.045f
            strokePaint.strokeCap = Paint.Cap.ROUND
            strokePaint.color = Color.argb(200, 255, 255, 255)
            val cx = ox + size * 0.44f
            val cy = oy + size * 0.62f
            val r = size * 0.13f
            canvas.drawCircle(cx, cy, r, strokePaint)
            canvas.drawLine(cx + r, cy, cx + r, oy + size * 0.26f, strokePaint)
            canvas.drawLine(cx + r, oy + size * 0.26f, ox + size * 0.78f, oy + size * 0.34f, strokePaint)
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
        // Gentle twinkle: small scale pulse, narrow alpha range — a soft
        // glow breathing, not a clip-art star flashing.
        val scalePulse = 0.82f + 0.28f * twinkle
        val r = baseR * scalePulse
        if (r < 1.2f) return
        val coreAlpha = (105 + 95 * twinkle).roundToInt().coerceIn(0, 255)

        // 1. Soft radial halo — the dominant element.
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(
            cx, cy, r * 2.3f,
            Color.argb((coreAlpha * 0.50f).roundToInt(), 255, 250, 235),
            Color.argb(0, 255, 250, 235),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r * 2.3f, paint)
        paint.shader = null

        // 2. Four thin rays whose alpha fades to nothing at the tip
        //    (vertical rays slightly longer than horizontal ones).
        drawSparkleRay(canvas, cx, cy, cx, cy - r * 1.15f, coreAlpha)
        drawSparkleRay(canvas, cx, cy, cx, cy + r * 1.15f, coreAlpha)
        drawSparkleRay(canvas, cx, cy, cx - r * 0.9f, cy, coreAlpha)
        drawSparkleRay(canvas, cx, cy, cx + r * 0.9f, cy, coreAlpha)

        // 3. Small soft 4-point core + a bright centre dot.
        buildStarPath(cx, cy, r * 0.5f)
        paint.color = Color.argb((coreAlpha * 0.7f).roundToInt(), 255, 255, 255)
        canvas.drawPath(starPath, paint)
        paint.color = Color.argb(coreAlpha, 255, 255, 255)
        canvas.drawCircle(cx, cy, r * 0.13f, paint)
    }

    /** One thin sparkle ray: a narrow triangle filled with a length-wise gradient. */
    private fun drawSparkleRay(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        alpha: Int,
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val len = hypot(dx, dy)
        if (len < 1f) return
        val px = -dy / len
        val py = dx / len
        val halfW = len * 0.06f
        rayPath.reset()
        rayPath.moveTo(x0 + px * halfW, y0 + py * halfW)
        rayPath.lineTo(x1, y1)
        rayPath.lineTo(x0 - px * halfW, y0 - py * halfW)
        rayPath.close()
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = LinearGradient(
            x0, y0, x1, y1,
            Color.argb((alpha * 0.85f).roundToInt(), 255, 255, 255),
            Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(rayPath, paint)
        paint.shader = null
    }

    /** Soft 4-point sparkle core: quadratic curves pinched at the diagonals. */
    private fun buildStarPath(cx: Float, cy: Float, r: Float) {
        val pinch = r * 0.30f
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

        /** Card height = card width * CARD_ASPECT (portrait 3:4). */
        private const val CARD_ASPECT: Float = 4f / 3f

        /** Per-card rotation in degrees, alternating by card index. */
        private val CARD_ROTATION_DEGREES: FloatArray = floatArrayOf(-6f, 5f, -4f, 6f, 0f)

        /** Glass backdrop is rendered at poster / GLASS_SCALE resolution. */
        private const val GLASS_SCALE: Float = 4f

        private const val TWINKLE_PERIOD_MS: Double = 1_800.0
    }
}
