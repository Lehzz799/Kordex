/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Shared bitmap helpers for the poster engine: a separable box blur that
 * preserves the alpha channel (used for mask feathering, the frosted-glass
 * backdrop and cutout edge refinement) and cover-crop geometry shared by the
 * renderer so the subject/background layers always align.
 *
 * The blur follows the same two-pass separable box-blur approach as
 * `VideoArtworkPaletteExtractor.createFastBlurredBitmap` in the videolyrics
 * package, generalised here to full RGBA and arbitrary sizes.
 */

package app.kordex.photoposter

import android.graphics.Bitmap
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object PhotoPosterBitmapUtils {

    /**
     * Returns a NEW bitmap: [src] box-blurred with the given [radius] (in
     * source pixels), [iterations] passes (2 passes ≈ a smooth Gaussian).
     * Alpha is blurred too (premultiplied-style averaging is NOT applied;
     * channels are averaged independently, which is what mask feathering and
     * frosted glass want). [src] is never mutated or recycled.
     */
    fun boxBlur(src: Bitmap, radius: Int, iterations: Int = 2): Bitmap {
        val w = src.width
        val h = src.height
        require(w > 0 && h > 0) { "cannot blur an empty bitmap" }
        val r = radius.coerceIn(1, 64)
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val temp = IntArray(w * h)
        repeat(iterations.coerceIn(1, 4)) {
            blurHorizontal(pixels, temp, w, h, r)
            blurVertical(temp, pixels, w, h, r)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun blurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (dx in -r..r) {
                val p = src[row + dx.coerceIn(0, w - 1)]
                sa += (p ushr 24) and 0xFF
                sr += (p shr 16) and 0xFF
                sg += (p shr 8) and 0xFF
                sb += p and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val addP = src[row + min(w - 1, x + r + 1)]
                val remP = src[row + max(0, x - r)]
                sa += ((addP ushr 24) and 0xFF) - ((remP ushr 24) and 0xFF)
                sr += ((addP shr 16) and 0xFF) - ((remP shr 16) and 0xFF)
                sg += ((addP shr 8) and 0xFF) - ((remP shr 8) and 0xFF)
                sb += (addP and 0xFF) - (remP and 0xFF)
            }
        }
    }

    private fun blurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var sa = 0
            var sr = 0
            var sg = 0
            var sb = 0
            for (dy in -r..r) {
                val p = src[dy.coerceIn(0, h - 1) * w + x]
                sa += (p ushr 24) and 0xFF
                sr += (p shr 16) and 0xFF
                sg += (p shr 8) and 0xFF
                sb += p and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val addP = src[min(h - 1, y + r + 1) * w + x]
                val remP = src[max(0, y - r) * w + x]
                sa += ((addP ushr 24) and 0xFF) - ((remP ushr 24) and 0xFF)
                sr += ((addP shr 16) and 0xFF) - ((remP shr 16) and 0xFF)
                sg += ((addP shr 8) and 0xFF) - ((remP shr 8) and 0xFF)
                sb += (addP and 0xFF) - (remP and 0xFF)
            }
        }
    }

    /**
     * Destination rect that draws [srcW]x[srcH] into a [dstW]x[dstH] canvas
     * with "cover" semantics (fill the canvas, centre-crop the overflow),
     * optionally shifted by [offsetX]/[offsetY] pixels (parallax).
     */
    fun coverRect(
        srcW: Int,
        srcH: Int,
        dstW: Float,
        dstH: Float,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ): RectF {
        if (srcW <= 0 || srcH <= 0) return RectF(offsetX, offsetY, dstW + offsetX, dstH + offsetY)
        val scale = max(dstW / srcW.toFloat(), dstH / srcH.toFloat())
        val drawnW = srcW * scale
        val drawnH = srcH * scale
        val left = (dstW - drawnW) / 2f + offsetX
        val top = (dstH - drawnH) / 2f + offsetY
        return RectF(left, top, left + drawnW, top + drawnH)
    }

    /** Downscales [src] so its width is at most [maxWidth] (never upscales). Caller owns the result. */
    fun downscaleToWidth(src: Bitmap, maxWidth: Int): Bitmap {
        if (src.width <= maxWidth) return src
        val scale = maxWidth.toFloat() / src.width.toFloat()
        val targetH = (src.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, maxWidth, targetH, true)
    }
}
