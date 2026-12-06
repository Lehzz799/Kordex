// Adapted from Auvalys 5.0.0 (GPLv3) by DAPZ.DEV — poster engine. See assets/licenses/auvalys-NOTICE.txt.
package app.kordex.photoposter.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The drawing helpers the poster engine needs, copied from the shared Gfx object (only the members the render
 * package uses). Everything here is plain software drawing.
 */
object PosterGfx {
    // ---- images --------------------------------------------------------------------------------------------------

    /** Draws [src] cropped to fill [dst] (like "center crop"). */
    fun drawCrop(c: Canvas, src: Bitmap, dst: RectF, paint: Paint? = null) {
        val scale = max(dst.width() / src.width, dst.height() / src.height)
        val sw = dst.width() / scale
        val sh = dst.height() / scale
        val l = (src.width - sw) / 2f
        val t = (src.height - sh) / 2f
        c.drawBitmap(src, android.graphics.Rect(l.roundToInt(), t.roundToInt(), (l + sw).roundToInt(), (t + sh).roundToInt()), dst, paint ?: Paint(Paint.FILTER_BITMAP_FLAG))
    }

    // ---- blur ----------------------------------------------------------------------------------------------------

    /**
     * A soft blur of about [radius] px (close to a gaussian): the picture is shrunk until the radius is a few pixels,
     * box-blurred three times and scaled back to the original size. Returns a new bitmap.
     */
    fun blurred(src: Bitmap, radius: Float, keepSize: Boolean = true): Bitmap {
        if (radius < 0.7f) return src.copy(Bitmap.Config.ARGB_8888, true)
        val factor = max(1f, radius / 4f)
        val sw = max(2, (src.width / factor).roundToInt())
        val sh = max(2, (src.height / factor).roundToInt())
        val small = if (sw == src.width && sh == src.height) src.copy(Bitmap.Config.ARGB_8888, true) else Bitmap.createScaledBitmap(src, sw, sh, true)
        val r = max(1, (radius / factor / 1.73f).roundToInt())
        blurInPlace(small, r)
        if (!keepSize) return small
        val out = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        if (out !== small) small.recycle()
        return out
    }

    /** Three box blurs of radius [r] px (a mutable bitmap). */
    fun blurInPlace(bmp: Bitmap, r: Int) {
        if (r < 1) return
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(px.size)
        repeat(3) {
            boxH(px, tmp, w, h, r)
            boxV(tmp, px, w, h, r)
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    fun boxH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var a = 0
            var rr = 0
            var g = 0
            var b = 0
            for (i in -r..r) {
                val c = src[row + i.coerceIn(0, w - 1)]
                a += c ushr 24
                rr += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val o = src[row + max(0, x - r)]
                val n = src[row + min(w - 1, x + r + 1)]
                a += (n ushr 24) - (o ushr 24)
                rr += ((n shr 16) and 0xFF) - ((o shr 16) and 0xFF)
                g += ((n shr 8) and 0xFF) - ((o shr 8) and 0xFF)
                b += (n and 0xFF) - (o and 0xFF)
            }
        }
    }

    fun boxV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var a = 0
            var rr = 0
            var g = 0
            var b = 0
            for (i in -r..r) {
                val c = src[i.coerceIn(0, h - 1) * w + x]
                a += c ushr 24
                rr += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = ((a / div) shl 24) or ((rr / div) shl 16) or ((g / div) shl 8) or (b / div)
                val o = src[max(0, y - r) * w + x]
                val n = src[min(h - 1, y + r + 1) * w + x]
                a += (n ushr 24) - (o ushr 24)
                rr += ((n shr 16) and 0xFF) - ((o shr 16) and 0xFF)
                g += ((n shr 8) and 0xFF) - ((o shr 8) and 0xFF)
                b += (n and 0xFF) - (o and 0xFF)
            }
        }
    }

    // ---- colours -------------------------------------------------------------------------------------------------

    fun hsl(h: Float, s: Float, l: Float): Int = ColorUtils.HSLToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f)))

    fun toHsl(c: Int): FloatArray = FloatArray(3).also { ColorUtils.colorToHSL(c, it) }

    fun mix(a: Int, b: Int, t: Float): Int = ColorUtils.blendARGB(a, b, t.coerceIn(0f, 1f))

    fun withAlpha(c: Int, a: Float): Int = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    /** A small RGB sample of a picture (for colour analysis). */
    fun sample(bmp: Bitmap, n: Int = 32): IntArray {
        val s = Bitmap.createScaledBitmap(bmp, n, n, true)
        val px = IntArray(n * n)
        s.getPixels(px, 0, n, 0, 0, n, n)
        if (s !== bmp) s.recycle()
        return px
    }

    /** The most "alive" colour of a picture: saturated mid tones weighted up; null for colourless pictures. */
    fun vibrant(bmp: Bitmap?): Int? {
        if (bmp == null) return null
        val px = sample(bmp, 24)
        val hsl = FloatArray(3)
        val bins = FloatArray(36)
        val rs = FloatArray(36)
        val gs = FloatArray(36)
        val bs = FloatArray(36)
        for (c in px) {
            ColorUtils.colorToHSL(c, hsl)
            if (hsl[1] < 0.18f || hsl[2] < 0.12f || hsl[2] > 0.9f) continue
            val w = hsl[1] * (1f - kotlin.math.abs(hsl[2] - 0.5f) * 1.4f).coerceAtLeast(0.05f)
            val b = (hsl[0] / 10f).toInt().coerceIn(0, 35)
            bins[b] += w
            rs[b] += Color.red(c) * w
            gs[b] += Color.green(c) * w
            bs[b] += Color.blue(c) * w
        }
        var best = -1
        for (i in 0 until 36) if (best < 0 || bins[i] > bins[best]) best = i
        if (best < 0 || bins[best] < 0.5f) return null
        val w = bins[best]
        return Color.rgb((rs[best] / w).roundToInt(), (gs[best] / w).roundToInt(), (bs[best] / w).roundToInt())
    }

    /** The average colour of a picture. */
    fun mean(bmp: Bitmap): Int {
        val px = sample(bmp, 16)
        var r = 0L
        var g = 0L
        var b = 0L
        for (c in px) {
            r += Color.red(c)
            g += Color.green(c)
            b += Color.blue(c)
        }
        val n = px.size
        return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    // ---- the wave glyph on the cards ------------------------------------------------------------------------------

    /**
     * The wave glyph drawn on the cards (an open arc over three sound bars) in [ink], scaled into [box]: its box
     * (402 x 373 grid units) fills about 96 % of the box's smaller side, centred. The original drew this through a
     * Compose component Kordex does not ship, so the same geometry is drawn here with plain Canvas paths on the
     * original 512 grid: an arc band around (256, 248) with radii 155 to 201, its ends cut along the radius 29
     * degrees below the horizontal, over three bars 46 wide with 7-unit corners at x 154 / 233 / 312, bottoms at
     * y 420, heights 158 / 240 / 184. [sunTop] and [sunBottom] are no longer used (the glyph is one flat colour);
     * the parameters stay for the poster engine's calls.
     */
    @Suppress("UNUSED_PARAMETER")
    fun drawLogo(c: Canvas, box: RectF, sunTop: Int, sunBottom: Int, ink: Int) {
        val s = min(box.width(), box.height()) / 420f
        if (s <= 0f) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.FILL }
        c.save()
        // the middle of the glyph's box on the grid, (256, 233.5), lands on the middle of [box]
        c.translate(box.centerX() - 256f * s, box.centerY() - 233.5f * s)
        c.scale(s, s)
        val outer = RectF(256f - 201f, 248f - 201f, 256f + 201f, 248f + 201f)
        val inner = RectF(256f - 155f, 248f - 155f, 256f + 155f, 248f + 155f)
        val arc = Path()
        arc.arcTo(outer, 151f, 238f, true)
        val end = Math.toRadians(151.0 + 238.0)
        arc.lineTo(256f + 155f * cos(end).toFloat(), 248f + 155f * sin(end).toFloat())
        arc.arcTo(inner, 151f + 238f, -238f, false)
        arc.close()
        c.drawPath(arc, paint)
        val bars = Path()
        val lefts = floatArrayOf(154f, 233f, 312f)
        val heights = floatArrayOf(158f, 240f, 184f)
        for (i in 0..2) {
            bars.addRoundRect(RectF(lefts[i], 420f - heights[i], lefts[i] + 46f, 420f), 7f, 7f, Path.Direction.CW)
        }
        c.drawPath(bars, paint)
        c.restore()
    }
}
