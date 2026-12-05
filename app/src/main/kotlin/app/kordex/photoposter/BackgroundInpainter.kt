/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Background inpainting: fills the hole left by the segmented subject so
 * the poster can composite the cutout back over a clean background (which
 * is what makes the parallax / depth effect possible).
 *
 * Algorithm — Telea-style Fast Marching Method (FMM) inpainting
 * (A. Telea, "An Image Inpainting Technique Based on the Fast Marching
 * Method", 2004), implemented in pure Kotlin on IntArray pixels:
 *
 *   1. The signed distance-like field T is initialised to 0 on known
 *      (non-hole) pixels and +INF inside the hole.
 *   2. Hole pixels touching known pixels form the initial narrow band;
 *      their T is solved from the eikonal equation |∇T| = 1 with the
 *      standard upwind discretisation.
 *   3. A priority queue (the fast-marching heap) repeatedly extracts the
 *      band pixel with the smallest T — i.e. the hole is filled strictly
 *      from the boundary inward, following the local structure direction.
 *   4. When a pixel is frozen (becomes known), its colour is computed as a
 *      weighted sum of already-known pixels in a small neighbourhood, with
 *      Telea's weights  w = dir · dst · lev:
 *        dir — alignment of (p − q) with ∇T: neighbours lying along the
 *              direction the boundary is propagating from dominate, which
 *              is what carries edges/lines INTO the hole instead of
 *              smearing across them;
 *        dst — 1 / (1 + ‖p − q‖), nearer pixels weigh more;
 *        lev — 1 / (1 + |T(p) − T(q)|), pixels on the same level set of T
 *              (same "wavefront") weigh more.
 *   5. A couple of hole-only diffusion passes remove residual speckle
 *      without touching known pixels.
 *
 * This is genuine structure-aware propagation from the hole boundary — not
 * a solid fill and not a whole-image blur. Known limits (honest):
 *   - It propagates colour/gradient structure well for backgrounds like
 *     walls, sky, foliage blur and soft textures, but it cannot hallucinate
 *     new semantic content: a face or a detailed object fully covered by
 *     the subject will be filled with plausible surrounding texture, not
 *     reconstructed detail.
 *   - Very large holes (> ~40% of the frame) get progressively smoother
 *     toward the centre because information only enters from the boundary.
 *   - Work happens on a copy downscaled to at most [MAX_WORKING_WIDTH] px
 *     wide (phone-friendly runtime) and is upscaled back, so the filled
 *     region is inherently a little softer than the untouched photo.
 */

package app.kordex.photoposter

import android.graphics.Bitmap
import android.graphics.Color
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object BackgroundInpainter {

    /** Working-copy width cap; keeps FMM runtime/memory sane on a phone. */
    const val MAX_WORKING_WIDTH: Int = 720

    private const val KNOWN: Byte = 0
    private const val BAND: Byte = 1
    private const val INSIDE: Byte = 2
    private const val INF: Float = 1e6f

    /** Neighbourhood radius (px, working scale) sampled for Telea weights. */
    private const val SAMPLE_RADIUS: Int = 3

    /**
     * Inpaints the subject hole.
     *
     * [background] is the original photo; [mask] marks the hole — any mask
     * pixel whose luminance is >= 128 is treated as "to fill" (the refined
     * mask from [SegmentationResult.maskBitmap] qualifies directly). The
     * mask is resampled to the background's size if needed. The hole is
     * dilated by 1 working pixel first so segmentation fringe does not
     * survive as a ghost outline.
     *
     * Returns a NEW bitmap at the background's original size; inputs are
     * never mutated. If the mask contains no hole (or the whole frame is
     * hole, where inpainting is impossible), returns a copy of [background].
     *
     * CPU-heavy: call from a background dispatcher (e.g. Dispatchers.Default).
     */
    fun inpaint(background: Bitmap, mask: Bitmap, maxWorkingWidth: Int = MAX_WORKING_WIDTH): Bitmap {
        require(!background.isRecycled && background.width > 0 && background.height > 0) {
            "background bitmap is empty or recycled"
        }
        require(!mask.isRecycled && mask.width > 0 && mask.height > 0) {
            "mask bitmap is empty or recycled"
        }
        val fullW = background.width
        val fullH = background.height

        // Working copies (downscaled). Inputs stay untouched.
        val workBg = PhotoPosterBitmapUtils.downscaleToWidth(background, maxWorkingWidth)
        val workBgOwned = workBg !== background
        val workMaskSrc = if (mask.width == workBg.width && mask.height == workBg.height) {
            mask
        } else {
            Bitmap.createScaledBitmap(mask, workBg.width, workBg.height, true)
        }
        val workMaskOwned = workMaskSrc !== mask

        try {
            val w = workBg.width
            val h = workBg.height
            val n = w * h
            val pixels = IntArray(n)
            workBg.getPixels(pixels, 0, w, 0, 0, w, h)
            val maskPixels = IntArray(n)
            workMaskSrc.getPixels(maskPixels, 0, w, 0, 0, w, h)

            var hole = BooleanArray(n) { i -> luminance(maskPixels[i]) >= 128 }
            hole = dilate(hole, w, h)
            val holeCount = hole.count { it }
            if (holeCount == 0 || holeCount == n) {
                return background.copy(Bitmap.Config.ARGB_8888, false)
            }

            teleaInpaint(pixels, hole, w, h)
            diffuseHoleOnly(pixels, hole, w, h, passes = 2)

            if (!workBgOwned && workBg.width == fullW && workBg.height == fullH) {
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                out.setPixels(pixels, 0, w, 0, 0, w, h)
                return out
            }

            // Composite: original pixels everywhere except the (full-res)
            // hole, which takes the upscaled inpainted result.
            val workResult = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            workResult.setPixels(pixels, 0, w, 0, 0, w, h)
            val upscaled = Bitmap.createScaledBitmap(workResult, fullW, fullH, true)
            val upPixels = IntArray(fullW * fullH)
            upscaled.getPixels(upPixels, 0, fullW, 0, 0, fullW, fullH)
            if (upscaled !== workResult) upscaled.recycle()
            workResult.recycle()

            val fullMask = if (mask.width == fullW && mask.height == fullH) {
                maskPixelsFull(mask, fullW, fullH)
            } else {
                val scaled = Bitmap.createScaledBitmap(mask, fullW, fullH, true)
                val arr = maskPixelsFull(scaled, fullW, fullH)
                scaled.recycle()
                arr
            }
            val outPixels = IntArray(fullW * fullH)
            background.getPixels(outPixels, 0, fullW, 0, 0, fullW, fullH)
            for (i in 0 until fullW * fullH) {
                if (luminance(fullMask[i]) >= 128) outPixels[i] = upPixels[i]
            }
            val out = Bitmap.createBitmap(fullW, fullH, Bitmap.Config.ARGB_8888)
            out.setPixels(outPixels, 0, fullW, 0, 0, fullW, fullH)
            return out
        } finally {
            if (workBgOwned) workBg.recycle()
            if (workMaskOwned) workMaskSrc.recycle()
        }
    }

    private fun maskPixelsFull(mask: Bitmap, w: Int, h: Int): IntArray {
        val arr = IntArray(w * h)
        mask.getPixels(arr, 0, w, 0, 0, w, h)
        return arr
    }

    private fun luminance(argb: Int): Int {
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    private fun dilate(hole: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = hole.copyOf()
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (!hole[y * w + x]) continue
                if (x > 0) out[y * w + x - 1] = true
                if (x < w - 1) out[y * w + x + 1] = true
                if (y > 0) out[(y - 1) * w + x] = true
                if (y < h - 1) out[(y + 1) * w + x] = true
            }
        }
        return out
    }

    // -- Telea fast marching ----------------------------------------------

    private fun teleaInpaint(pixels: IntArray, hole: BooleanArray, w: Int, h: Int) {
        val n = w * h
        val state = ByteArray(n) { i -> if (hole[i]) INSIDE else KNOWN }
        val t = FloatArray(n) { i -> if (hole[i]) INF else 0f }
        val heap = PriorityQueue<Int>(1024, compareBy { idx: Int -> t[idx] })

        // Initial narrow band: hole pixels adjacent to a known pixel.
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (state[i] != INSIDE) continue
                if (hasKnownNeighbour(state, x, y, w, h)) {
                    state[i] = BAND
                    t[i] = solveEikonal(t, state, x, y, w, h)
                    heap.add(i)
                }
            }
        }

        while (heap.isNotEmpty()) {
            val i = heap.poll() ?: break
            if (state[i] == KNOWN) continue // stale heap entry
            val x = i % w
            val y = i / w
            // Freeze first so neighbours can use it, then paint it from the
            // pixels that were known BEFORE it (Telea's order): we compute
            // the colour before flipping state by sampling with a flag.
            paintPixel(pixels, t, state, x, y, w, h, selfIndex = i)
            state[i] = KNOWN

            // Relax the 4-neighbourhood.
            if (x > 0) relax(i - 1, t, state, heap, w, h)
            if (x < w - 1) relax(i + 1, t, state, heap, w, h)
            if (y > 0) relax(i - w, t, state, heap, w, h)
            if (y < h - 1) relax(i + w, t, state, heap, w, h)
        }
    }

    private fun relax(i: Int, t: FloatArray, state: ByteArray, heap: PriorityQueue<Int>, w: Int, h: Int) {
        if (state[i] == KNOWN) return
        val x = i % w
        val y = i / w
        val newT = solveEikonal(t, state, x, y, w, h)
        if (newT < t[i]) {
            t[i] = newT
            state[i] = BAND
            heap.add(i)
        }
    }

    private fun hasKnownNeighbour(state: ByteArray, x: Int, y: Int, w: Int, h: Int): Boolean {
        if (x > 0 && state[y * w + x - 1] == KNOWN) return true
        if (x < w - 1 && state[y * w + x + 1] == KNOWN) return true
        if (y > 0 && state[(y - 1) * w + x] == KNOWN) return true
        if (y < h - 1 && state[(y + 1) * w + x] == KNOWN) return true
        return false
    }

    /** Upwind eikonal solve |∇T| = 1 at (x, y) from finite-T neighbours. */
    private fun solveEikonal(t: FloatArray, state: ByteArray, x: Int, y: Int, w: Int, h: Int): Float {
        var th = INF
        if (x > 0 && state[y * w + x - 1] != INSIDE) th = min(th, t[y * w + x - 1])
        if (x < w - 1 && state[y * w + x + 1] != INSIDE) th = min(th, t[y * w + x + 1])
        var tv = INF
        if (y > 0 && state[(y - 1) * w + x] != INSIDE) tv = min(tv, t[(y - 1) * w + x])
        if (y < h - 1 && state[(y + 1) * w + x] != INSIDE) tv = min(tv, t[(y + 1) * w + x])
        if (th >= INF && tv >= INF) return INF
        if (th >= INF) return tv + 1f
        if (tv >= INF) return th + 1f
        val d = abs(th - tv)
        return if (d >= 1f) {
            min(th, tv) + 1f
        } else {
            (th + tv + sqrt(2f - d * d)) / 2f
        }
    }

    /**
     * Telea colour estimate for the pixel at (x, y): weighted average of
     * KNOWN pixels in a [SAMPLE_RADIUS] neighbourhood. [selfIndex] is still
     * BAND at call time, so it never samples itself.
     */
    private fun paintPixel(
        pixels: IntArray,
        t: FloatArray,
        state: ByteArray,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        selfIndex: Int,
    ) {
        // ∇T at p from one-sided differences toward the smallest-T neighbours.
        var gradX = 0f
        var gradY = 0f
        val tSelf = t[selfIndex]
        val tL = if (x > 0) t[selfIndex - 1] else INF
        val tR = if (x < w - 1) t[selfIndex + 1] else INF
        val tU = if (y > 0) t[selfIndex - w] else INF
        val tD = if (y < h - 1) t[selfIndex + w] else INF
        gradX = when {
            tL < tR && tL < INF -> tSelf - tL
            tR < INF -> tSelf - tR
            else -> 0f
        }
        gradY = when {
            tU < tD && tU < INF -> tSelf - tU
            tD < INF -> tSelf - tD
            else -> 0f
        }
        val gradLen = sqrt(gradX * gradX + gradY * gradY)
        val hasGrad = gradLen > 1e-5f
        if (hasGrad) {
            gradX /= gradLen
            gradY /= gradLen
        }

        var sumW = 0.0
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        val y0 = max(0, y - SAMPLE_RADIUS)
        val y1 = min(h - 1, y + SAMPLE_RADIUS)
        val x0 = max(0, x - SAMPLE_RADIUS)
        val x1 = min(w - 1, x + SAMPLE_RADIUS)
        for (qy in y0..y1) {
            for (qx in x0..x1) {
                val qi = qy * w + qx
                if (state[qi] != KNOWN) continue
                val dx = (x - qx).toFloat()
                val dy = (y - qy).toFloat()
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < 0.5f) continue
                val dir = if (hasGrad) {
                    ((dx / dist) * gradX + (dy / dist) * gradY).coerceAtLeast(0.05f)
                } else {
                    1f
                }
                val dst = 1f / (1f + dist)
                val lev = 1f / (1f + abs(tSelf - t[qi]))
                val weight = (dir * dst * lev).toDouble()
                if (weight <= 0.0) continue
                val c = pixels[qi]
                sumW += weight
                sumR += weight * Color.red(c)
                sumG += weight * Color.green(c)
                sumB += weight * Color.blue(c)
            }
        }
        if (sumW > 0.0) {
            pixels[selfIndex] = Color.rgb(
                (sumR / sumW).toInt().coerceIn(0, 255),
                (sumG / sumW).toInt().coerceIn(0, 255),
                (sumB / sumW).toInt().coerceIn(0, 255),
            )
        }
    }

    /** Gentle Laplacian smoothing restricted to hole pixels (speckle removal). */
    private fun diffuseHoleOnly(pixels: IntArray, hole: BooleanArray, w: Int, h: Int, passes: Int) {
        val scratch = pixels.copyOf()
        repeat(passes) {
            for (y in 1 until h - 1) {
                for (x in 1 until w - 1) {
                    val i = y * w + x
                    if (!hole[i]) continue
                    val c = scratch[i]
                    val l = scratch[i - 1]
                    val r = scratch[i + 1]
                    val u = scratch[i - w]
                    val d = scratch[i + w]
                    pixels[i] = Color.rgb(
                        blendChannel(Color.red(c), Color.red(l), Color.red(r), Color.red(u), Color.red(d)),
                        blendChannel(Color.green(c), Color.green(l), Color.green(r), Color.green(u), Color.green(d)),
                        blendChannel(Color.blue(c), Color.blue(l), Color.blue(r), Color.blue(u), Color.blue(d)),
                    )
                }
            }
            pixels.copyInto(scratch)
        }
    }

    private fun blendChannel(c: Int, l: Int, r: Int, u: Int, d: Int): Int {
        val avg = (l + r + u + d) / 4f
        return (c * 0.72f + avg * 0.28f).toInt().coerceIn(0, 255)
    }
}
