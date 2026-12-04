/*
 * Kordex — Video Lirik (Vinyl Klasik)
 *
 * Artwork palette model + extractor, ported from Jane's Lyrvo
 * (com.example.domain.model.ArtworkPalette / com.example.data.remote.ArtworkPaletteExtractor).
 * Only the pieces the video lyrics renderer uses are kept (background/accent colours
 * plus the fast blurred-bitmap helper for the renderer's backdrop).
 */

package app.kordex.videolyrics

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ArtworkPalette(
    val sourceKey: String = "default",
    val dominantColor: Color = Color(0xFFE7E4DA),
    val secondaryColor: Color = Color(0xFFD6D2C5),
    val backgroundTop: Color = Color(0xFFF6F4EC),
    val backgroundMid: Color = Color(0xFFECE9DF),
    val backgroundBottom: Color = Color(0xFFDDD8CA),
    val accentColor: Color = Color(0xFF292A28),
    val onAccentColor: Color = Color(0xFFF8F7F2),
    val progressActive: Color = Color(0xFF292A28),
    val progressInactive: Color = Color(0x45292A28),
    val glassSurface: Color = Color(0xB8FFFFFF),
    val glassBorder: Color = Color(0x70FFFFFF),
    val onBackgroundPrimary: Color = Color(0xFF292A28),
    val onBackgroundSecondary: Color = Color(0xFF676660),
    val isDarkSurface: Boolean = false
) {
    companion object {
        val Default = ArtworkPalette()
    }
}

/**
 * Extracts a harmonious, readable dynamic color palette directly from song artwork bitmaps
 * and caches results in memory so repeated songs require zero recomputation.
 */
object VideoArtworkPaletteExtractor {

    private val paletteCache = LruCache<String, ArtworkPalette>(64)

    fun getCached(key: String): ArtworkPalette? = paletteCache.get(key)

    suspend fun extractPalette(key: String, bitmap: Bitmap): ArtworkPalette {
        paletteCache.get(key)?.let { return it }

        val palette = withContext(Dispatchers.Default) {
            computePaletteFromBitmap(key, bitmap)
        }
        paletteCache.put(key, palette)
        return palette
    }

    private fun computePaletteFromBitmap(key: String, src: Bitmap): ArtworkPalette {
        // Downsample to lightweight 64x64 for low RAM and < 4ms extraction on low-end devices
        val targetSize = 64
        val scaled = if (src.width > targetSize || src.height > targetSize) {
            Bitmap.createScaledBitmap(src, targetSize, targetSize, true)
        } else {
            src
        }

        val width = scaled.width
        val height = scaled.height
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        if (scaled !== src) {
            scaled.recycle()
        }

        // 18 hue buckets (20 deg each) + 1 neutral bucket
        val bucketCount = 19
        val neutralBucket = 18
        val sumR = DoubleArray(bucketCount)
        val sumG = DoubleArray(bucketCount)
        val sumB = DoubleArray(bucketCount)
        val weights = DoubleArray(bucketCount)
        val counts = IntArray(bucketCount)

        var totalR = 0.0
        var totalG = 0.0
        var totalB = 0.0
        var totalCount = 0

        val hsv = FloatArray(3)
        for (px in pixels) {
            val a = AndroidColor.alpha(px)
            if (a < 180) continue
            val r = AndroidColor.red(px)
            val g = AndroidColor.green(px)
            val b = AndroidColor.blue(px)

            totalR += r
            totalG += g
            totalB += b
            totalCount++

            AndroidColor.RGBToHSV(r, g, b, hsv)
            val h = hsv[0]
            val s = hsv[1]
            val v = hsv[2]

            // Skip near-pure black/white noise slightly in weight, but still record in neutral bucket
            val isNeutral = s < 0.14f || v < 0.12f || v > 0.96f
            val bucket = if (isNeutral) neutralBucket else ((h / 20f).toInt().coerceIn(0, 17))
            val chromaWeight = if (isNeutral) {
                0.45
            } else {
                // Favor mid-bright, pleasant saturated pixels over extreme black/white
                val satBoost = 0.6 + (s.toDouble() * 1.4)
                val valBoost = 1.0 - abs(v.toDouble() - 0.55) * 0.6
                satBoost * valBoost
            }

            sumR[bucket] += r * chromaWeight
            sumG[bucket] += g * chromaWeight
            sumB[bucket] += b * chromaWeight
            weights[bucket] += chromaWeight
            counts[bucket]++
        }

        if (totalCount == 0) return ArtworkPalette.Default

        // Rank chromatic buckets first; fall back to neutral if artwork is monochrome
        val rankedChromatic = (0 until neutralBucket)
            .filter { weights[it] > 0.0 }
            .sortedByDescending { weights[it] }

        val dominantRgb: Int = if (rankedChromatic.isNotEmpty() && weights[rankedChromatic.first()] > weights[neutralBucket] * 0.25) {
            val bIdx = rankedChromatic.first()
            avgColor(sumR[bIdx], sumG[bIdx], sumB[bIdx], weights[bIdx])
        } else {
            AndroidColor.rgb(
                (totalR / totalCount).roundToInt().coerceIn(0, 255),
                (totalG / totalCount).roundToInt().coerceIn(0, 255),
                (totalB / totalCount).roundToInt().coerceIn(0, 255)
            )
        }

        // Secondary color: pick a distinct hue bucket >= 2 buckets away if available
        val domBucket = rankedChromatic.firstOrNull() ?: neutralBucket
        val secBucket = rankedChromatic.firstOrNull { idx ->
            val diff = abs(idx - domBucket)
            min(diff, 18 - diff) >= 2 && weights[idx] > weights[domBucket] * 0.18
        }
        val secondaryRgb: Int = if (secBucket != null) {
            avgColor(sumR[secBucket], sumG[secBucket], sumB[secBucket], weights[secBucket])
        } else {
            shiftHueAndLightness(dominantRgb, hueShift = 18f, satScale = 0.85f, valScale = 0.88f)
        }

        val domHsv = FloatArray(3)
        AndroidColor.colorToHSV(dominantRgb, domHsv)
        val secHsv = FloatArray(3)
        AndroidColor.colorToHSV(secondaryRgb, secHsv)

        // Build a refined, soft, glare-free palette rooted in the real artwork hue
        // Determine whether the artwork feels light/pastel or deep/moody
        val avgLuma = (0.299 * (totalR / totalCount) + 0.587 * (totalG / totalCount) + 0.114 * (totalB / totalCount)) / 255.0
        val useDeepBackdrop = avgLuma < 0.44

        val domColor = Color(dominantRgb)
        val secColor = Color(secondaryRgb)

        val bgTop: Color
        val bgMid: Color
        val bgBottom: Color
        val accent: Color
        val onAccent: Color
        val fgPrimary: Color
        val fgSecondary: Color
        val glassSurface: Color
        val glassBorder: Color

        if (useDeepBackdrop) {
            // Moody / rich artwork: silky deep tinted backdrop so bright crisp white text shines
            val deepSat = domHsv[1].coerceIn(0.18f, 0.52f)
            bgTop = hsvColor(domHsv[0], deepSat * 0.72f, 0.24f)
            bgMid = hsvColor(domHsv[0], deepSat * 0.88f, 0.18f)
            bgBottom = hsvColor(secHsv[0], secHsv[1].coerceIn(0.14f, 0.48f), 0.12f)

            // Soft luminous accent pulled from dominant hue
            accent = hsvColor(domHsv[0], domHsv[1].coerceIn(0.20f, 0.58f), 0.92f)
            onAccent = if (accent.luminance() > 0.5f) Color(0xFF1E1F1D) else Color(0xFFFDFCF9)
            fgPrimary = Color(0xFFF9F8F4)
            fgSecondary = Color(0xFFD5D3CB)
            glassSurface = hsvColor(domHsv[0], deepSat * 0.45f, 0.30f).copy(alpha = 0.42f)
            glassBorder = Color.White.copy(alpha = 0.22f)
        } else {
            // Bright / pastel / warm artwork (e.g., yellow, pink, sky blue, sage green):
            // Soft harmonious pastel-cream tinted backdrop (never harsh or blinding)
            val softSat = domHsv[1].coerceIn(0.12f, 0.36f)
            val secSat = secHsv[1].coerceIn(0.10f, 0.34f)
            bgTop = hsvColor(domHsv[0], softSat * 0.55f, 0.96f)
            bgMid = hsvColor(domHsv[0], softSat * 0.85f, 0.90f)
            bgBottom = hsvColor(secHsv[0], secSat * 0.95f, 0.84f)

            // Deep grounded accent in same hue family for crisp contrast
            accent = hsvColor(domHsv[0], domHsv[1].coerceIn(0.24f, 0.62f), 0.28f)
            onAccent = Color(0xFFFAF9F5)
            fgPrimary = hsvColor(domHsv[0], (domHsv[1] * 0.22f).coerceAtMost(0.16f), 0.16f)
            fgSecondary = hsvColor(domHsv[0], (domHsv[1] * 0.18f).coerceAtMost(0.14f), 0.38f)
            glassSurface = Color.White.copy(alpha = 0.62f)
            glassBorder = Color.White.copy(alpha = 0.78f)
        }

        return ArtworkPalette(
            sourceKey = key,
            dominantColor = domColor,
            secondaryColor = secColor,
            backgroundTop = bgTop,
            backgroundMid = bgMid,
            backgroundBottom = bgBottom,
            accentColor = accent,
            onAccentColor = onAccent,
            progressActive = fgPrimary,
            progressInactive = fgPrimary.copy(alpha = 0.24f),
            glassSurface = glassSurface,
            glassBorder = glassBorder,
            onBackgroundPrimary = fgPrimary,
            onBackgroundSecondary = fgSecondary,
            isDarkSurface = useDeepBackdrop
        )
    }

    private fun avgColor(sumR: Double, sumG: Double, sumB: Double, weight: Double): Int {
        if (weight <= 0.0) return AndroidColor.rgb(232, 229, 220)
        return AndroidColor.rgb(
            (sumR / weight).roundToInt().coerceIn(0, 255),
            (sumG / weight).roundToInt().coerceIn(0, 255),
            (sumB / weight).roundToInt().coerceIn(0, 255)
        )
    }

    private fun shiftHueAndLightness(rgb: Int, hueShift: Float, satScale: Float, valScale: Float): Int {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(rgb, hsv)
        hsv[0] = (hsv[0] + hueShift + 360f) % 360f
        hsv[1] = (hsv[1] * satScale).coerceIn(0f, 1f)
        hsv[2] = (hsv[2] * valScale).coerceIn(0f, 1f)
        return AndroidColor.HSVToColor(hsv)
    }

    private fun hsvColor(h: Float, s: Float, v: Float): Color {
        return Color(AndroidColor.HSVToColor(floatArrayOf(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))))
    }

    /**
     * Lightweight fast box blur for progressive blur fallback on Android 7-11 (API 24-30),
     * operating on a small downscaled bitmap to keep RAM & CPU usage minimal.
     */
    fun createFastBlurredBitmap(src: Bitmap, targetWidth: Int = 180, radius: Int = 10): Bitmap {
        val aspect = if (src.width > 0) src.height.toFloat() / src.width.toFloat() else 1f
        val w = targetWidth.coerceIn(32, 240)
        val h = (w * aspect).roundToInt().coerceIn(32, 240)
        val bmp = Bitmap.createScaledBitmap(src, w, h, true).copy(Bitmap.Config.ARGB_8888, true)

        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val temp = IntArray(w * h)
        val r = radius.coerceIn(1, 24)

        // Two-pass separable box blur (approximates smooth Gaussian blur fast)
        repeat(2) {
            // Horizontal pass
            for (y in 0 until h) {
                var sr = 0
                var sg = 0
                var sb = 0
                val rowOffset = y * w
                for (dx in -r..r) {
                    val x = dx.coerceIn(0, w - 1)
                    val p = pixels[rowOffset + x]
                    sr += (p shr 16) and 0xFF
                    sg += (p shr 8) and 0xFF
                    sb += p and 0xFF
                }
                val div = 2 * r + 1
                for (x in 0 until w) {
                    temp[rowOffset + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                    val addX = min(w - 1, x + r + 1)
                    val remX = max(0, x - r)
                    val pAdd = pixels[rowOffset + addX]
                    val pRem = pixels[rowOffset + remX]
                    sr += ((pAdd shr 16) and 0xFF) - ((pRem shr 16) and 0xFF)
                    sg += ((pAdd shr 8) and 0xFF) - ((pRem shr 8) and 0xFF)
                    sb += (pAdd and 0xFF) - (pRem and 0xFF)
                }
            }
            // Vertical pass
            for (x in 0 until w) {
                var sr = 0
                var sg = 0
                var sb = 0
                for (dy in -r..r) {
                    val y = dy.coerceIn(0, h - 1)
                    val p = temp[y * w + x]
                    sr += (p shr 16) and 0xFF
                    sg += (p shr 8) and 0xFF
                    sb += p and 0xFF
                }
                val div = 2 * r + 1
                for (y in 0 until h) {
                    pixels[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                    val addY = min(h - 1, y + r + 1)
                    val remY = max(0, y - r)
                    val pAdd = temp[addY * w + x]
                    val pRem = temp[remY * w + x]
                    sr += ((pAdd shr 16) and 0xFF) - ((pRem shr 16) and 0xFF)
                    sg += ((pAdd shr 8) and 0xFF) - ((pRem shr 8) and 0xFF)
                    sb += (pAdd and 0xFF) - (pRem and 0xFF)
                }
            }
        }

        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return bmp
    }
}
