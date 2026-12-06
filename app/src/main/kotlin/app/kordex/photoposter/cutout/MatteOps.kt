// Adapted from Auvalys 5.0.0 (GPLv3) by DAPZ.DEV — poster engine. See assets/licenses/auvalys-NOTICE.txt.
package app.kordex.photoposter.cutout

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pixel work on mattes (one byte of alpha per pixel, 0 = background, 255 = person).
 * Extracted from Auvalys' MatteTimeline.kt: only the box-blur helpers the photo
 * cut-out ([PhotoMatte], [PersonCutout] via the scene's shadow pass) actually use.
 * Plain JVM code.
 */
object MatteOps {
    /**
     * A soft blur of a [w] x [h] matte (three box passes each way, about a Gaussian of [sigma] px), for the person's
     * shadow. [a] and [tmp] must each hold w x h values.
     */
    fun blur(src: ByteArray, w: Int, h: Int, sigma: Float, out: ByteArray, a: IntArray, tmp: IntArray) {
        val r = boxRadius(sigma)
        val n = w * h
        if (r <= 0) {
            System.arraycopy(src, 0, out, 0, n)
            return
        }
        for (i in 0 until n) a[i] = src[i].toInt() and 0xFF
        repeat(3) {
            boxRows(a, tmp, w, h, r)
            boxCols(tmp, a, w, h, r)
        }
        for (i in 0 until n) out[i] = a[i].coerceIn(0, 255).toByte()
    }

    /** One box average of radius [r] of [a] (w x h) in place; [tmp] holds w x h values. */
    fun box(a: IntArray, w: Int, h: Int, r: Int, tmp: IntArray) {
        if (r <= 0) return
        boxRows(a, tmp, w, h, r)
        boxCols(tmp, a, w, h, r)
    }

    /** The box radius whose three passes give about a Gaussian of [sigma] (variance r (r + 1) for three passes). */
    fun boxRadius(sigma: Float): Int = if (sigma <= 0.3f) 0 else (sqrt(sigma * sigma + 0.25f) - 0.5f).roundToInt().coerceAtLeast(1)

    internal fun boxRows(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val span = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0
            // edges repeat the outermost value
            for (k in -r..r) sum += src[row + k.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = (sum + span / 2) / span
                sum += src[row + min(w - 1, x + r + 1)] - src[row + max(0, x - r)]
            }
        }
    }

    internal fun boxCols(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val span = 2 * r + 1
        for (x in 0 until w) {
            var sum = 0
            for (k in -r..r) sum += src[k.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = (sum + span / 2) / span
                sum += src[min(h - 1, y + r + 1) * w + x] - src[max(0, y - r) * w + x]
            }
        }
    }
}
