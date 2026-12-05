/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Subject segmentation via ML Kit Selfie Segmentation with the model
 * BUNDLED in the APK: artifact
 * `com.google.mlkit:segmentation-selfie:16.0.0-beta6`.
 *
 * Why bundled: the previous engine (Play services Subject Segmentation)
 * needed its model downloaded by Google Play services as an optional
 * module, and on some devices (Jane's Redmi 8A Pro, Android 10) that
 * module never becomes ready, so every poster degraded to the no-cutout
 * fallback. The bundled model ships inside the APK and runs fully
 * on-device — no download, no readiness gate, no Play services
 * dependency. There is still NO fake fallback cutout in
 * here: when segmentation genuinely fails, the caller (the studio
 * ViewModel) degrades honestly to a poster without a subject cutout and
 * tells the user so.
 *
 * Mask semantics: in SINGLE_IMAGE_MODE the returned [SegmentationMask]
 * has the same dimensions as the input image, and its buffer holds one
 * byte per pixel — the foreground confidence as an unsigned value
 * 0..255. (If a future library version ever returns a float buffer, the
 * reader below detects the 4x size and reads floats instead.) The
 * confidence feeds the SAME edge-refinement pipeline as before: the
 * cutout is rebuilt from the SOURCE bitmap's pixels with the smoothed
 * confidence as alpha — feather blur plus the smoothstep 0.32..0.68
 * threshold curve — so edges stay neat and halo-free.
 */

package app.kordex.photoposter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.roundToInt

/** Why a segmentation call failed, in terms the UI can present honestly. */
enum class SegmentationErrorKind {
    /** Segmentation ran but found no foreground subject in the photo. */
    NO_SUBJECT_FOUND,

    /** The supplied image was empty/recycled/unusable. */
    INVALID_INPUT,

    /** Any other ML Kit failure (see [SubjectSegmentationException.cause]). */
    SEGMENTATION_FAILED,
}

class SubjectSegmentationException(
    val kind: SegmentationErrorKind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Result of a successful segmentation. All bitmaps are the same size as the
 * input photo and are owned by the caller (recycle when done).
 *
 * [cutoutBitmap] — the subject only, on transparency, with edge-refined
 * alpha (feathered + threshold-curved, see [SubjectSegmenter]).
 * [maskBitmap] — opaque grayscale mask, white = subject, black = background,
 * carrying the SAME refined alpha in its luminance, ready to hand to
 * [BackgroundInpainter.inpaint] as the hole to fill.
 */
data class SegmentationResult(
    val cutoutBitmap: Bitmap,
    val maskBitmap: Bitmap,
)

/**
 * Thin suspend wrapper around ML Kit's selfie `Segmenter`.
 *
 * Usage:
 * ```
 * val segmenter = SubjectSegmenter(context)
 * try {
 *     val result = segmenter.segment(photoBitmap)
 *     // result.cutoutBitmap, result.maskBitmap
 * } finally {
 *     segmenter.close()
 * }
 * ```
 *
 * Threading: ML Kit runs its own inference threads; the post-processing
 * (mask refinement) runs on [Dispatchers.Default].
 */
class SubjectSegmenter(
    // Kept for call-site compatibility with the studio ViewModel; the
    // bundled ML Kit client does not need a Context (the SDK initialises
    // itself via its own provider).
    @Suppress("unused")
    private val context: Context,
) {

    private val segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        Segmentation.getClient(options)
    }

    /** Segments [bitmap] (rotation 0). See class docs for error semantics. */
    suspend fun segment(bitmap: Bitmap): SegmentationResult {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw SubjectSegmentationException(
                SegmentationErrorKind.INVALID_INPUT,
                "Foto kosong atau sudah tidak valid untuk segmentasi.",
            )
        }
        val raw = awaitSegmentation(InputImage.fromBitmap(bitmap, 0))
        return withContext(Dispatchers.Default) { refine(bitmap, raw) }
    }

    fun close() {
        runCatching { segmenter.close() }
    }

    // -- ML Kit call -------------------------------------------------------

    private data class RawSegmentation(
        /** Per-pixel foreground confidence 0f..1f, row-major, at mask resolution. */
        val confidence: FloatArray,
        val width: Int,
        val height: Int,
    )

    private suspend fun awaitSegmentation(inputImage: InputImage): RawSegmentation {
        return try {
            suspendCancellableCoroutine { continuation ->
                segmenter.process(inputImage)
                    .addOnSuccessListener { mask ->
                        if (!continuation.isActive) return@addOnSuccessListener
                        try {
                            continuation.resume(mask.toRawSegmentation())
                        } catch (e: Exception) {
                            continuation.resumeWithException(mapFailure(e))
                        }
                    }
                    .addOnFailureListener { error ->
                        if (!continuation.isActive) return@addOnFailureListener
                        continuation.resumeWithException(mapFailure(error))
                    }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SubjectSegmentationException) {
            throw e
        } catch (e: Exception) {
            // Synchronous failures from getClient/process must never
            // escape unmapped.
            throw mapFailure(e)
        }
    }

    /**
     * Reads the mask's confidence buffer into a [RawSegmentation].
     *
     * Documented semantics (segmentation-selfie 16.0.0-beta6): one BYTE
     * per pixel, unsigned foreground confidence 0..255, buffer laid out
     * row-major at [SegmentationMask.getWidth] x [SegmentationMask.getHeight]
     * (== input size in SINGLE_IMAGE_MODE). Defensive branch: if the
     * buffer is exactly 4x the pixel count it is read as floats 0f..1f
     * instead, so a library semantics change degrades gracefully rather
     * than producing garbage masks.
     */
    private fun SegmentationMask.toRawSegmentation(): RawSegmentation {
        val maskWidth = width
        val maskHeight = height
        if (maskWidth <= 0 || maskHeight <= 0) {
            throw SubjectSegmentationException(
                SegmentationErrorKind.SEGMENTATION_FAILED,
                "Hasil segmentasi tidak valid.",
            )
        }
        val pixelCount = maskWidth * maskHeight
        val buffer = buffer.duplicate()
        val base = buffer.position()
        val remaining = buffer.remaining()
        val confidence = FloatArray(pixelCount)
        when {
            remaining >= pixelCount * 4 -> {
                val floats = buffer.asFloatBuffer()
                val n = min(pixelCount, floats.remaining())
                for (i in 0 until n) {
                    confidence[i] = floats.get(i).coerceIn(0f, 1f)
                }
            }
            remaining >= pixelCount -> {
                for (i in 0 until pixelCount) {
                    confidence[i] = (buffer.get(base + i).toInt() and 0xFF) / 255f
                }
            }
            else -> throw SubjectSegmentationException(
                SegmentationErrorKind.SEGMENTATION_FAILED,
                "Hasil segmentasi tidak valid.",
            )
        }
        return RawSegmentation(confidence, maskWidth, maskHeight)
    }

    private fun mapFailure(error: Exception): SubjectSegmentationException =
        // Never surface the raw (often English / NPE) message to the UI;
        // the original error stays attached as the cause for logging.
        SubjectSegmentationException(
            SegmentationErrorKind.SEGMENTATION_FAILED,
            "Segmentasi subjek gagal. Coba lagi dengan foto lain.",
            error,
        )

    // -- Edge refinement ---------------------------------------------------
    //
    // ML Kit's raw mask is effectively binary at display scale: pasted raw it
    // shows jaggies and a light halo of background pixels around hair/edges.
    // Refinement pipeline (unchanged from the subject-segmentation era):
    //   1. confidence -> alpha map 0..255 (scaled to source resolution
    //      first if the mask ever comes back at a different size)
    //   2. small box blur of the alpha map (feather, radius ~0.15% of width)
    //   3. alpha threshold curve: smoothstep between 0.32 and 0.68 pulls
    //      semi-transparent fringe pixels toward 0 or 1, killing the halo
    //      while keeping the feathered transition band ~2-3 px wide
    //   4. cutout = source RGB with refined alpha; mask = refined alpha as
    //      opaque grayscale

    private fun refine(source: Bitmap, raw: RawSegmentation): SegmentationResult {
        val w = source.width
        val h = source.height
        val pixelCount = w * h

        // Normalise the confidence map to the source resolution. In
        // SINGLE_IMAGE_MODE the mask already matches the input; the scale
        // path exists so a differently-sized mask can never corrupt the
        // pipeline (the confidence is rasterised into a grayscale bitmap
        // and bilinearly scaled, then read back).
        val confidence: FloatArray =
            if (raw.width == w && raw.height == h) {
                raw.confidence
            } else {
                val maskPixels = IntArray(raw.width * raw.height)
                for (i in maskPixels.indices) {
                    val a = (raw.confidence[i].coerceIn(0f, 1f) * 255f).roundToInt()
                    maskPixels[i] = Color.argb(a, a, a, a)
                }
                val small = Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.ARGB_8888)
                small.setPixels(maskPixels, 0, raw.width, 0, 0, raw.width, raw.height)
                val scaled = Bitmap.createScaledBitmap(small, w, h, true)
                small.recycle()
                val scaledPixels = IntArray(pixelCount)
                scaled.getPixels(scaledPixels, 0, w, 0, 0, w, h)
                scaled.recycle()
                FloatArray(pixelCount) { Color.alpha(scaledPixels[it]) / 255f }
            }

        val alpha = IntArray(pixelCount)
        var subjectPixels = 0
        for (i in 0 until pixelCount) {
            val c = confidence[i].coerceIn(0f, 1f)
            alpha[i] = (c * 255f).roundToInt()
            if (c > 0.5f) subjectPixels++
        }
        if (subjectPixels < pixelCount / 1000) {
            throw SubjectSegmentationException(
                SegmentationErrorKind.NO_SUBJECT_FOUND,
                "Tidak ada subjek yang terdeteksi di foto ini.",
            )
        }

        // Feather: blur the alpha map (stored in a grayscale bitmap so the
        // shared box blur can run on it).
        val alphaBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val alphaPixels = IntArray(pixelCount)
        for (i in 0 until pixelCount) {
            val a = alpha[i]
            alphaPixels[i] = Color.argb(a, a, a, a)
        }
        alphaBitmap.setPixels(alphaPixels, 0, w, 0, 0, w, h)
        val featherRadius = (w / 512).coerceIn(1, 4)
        val blurred = PhotoPosterBitmapUtils.boxBlur(alphaBitmap, featherRadius, iterations = 2)
        alphaBitmap.recycle()
        blurred.getPixels(alphaPixels, 0, w, 0, 0, w, h)
        blurred.recycle()

        // Threshold curve + compose outputs.
        val sourcePixels = IntArray(pixelCount)
        source.getPixels(sourcePixels, 0, w, 0, 0, w, h)
        val cutoutPixels = IntArray(pixelCount)
        val maskPixels = IntArray(pixelCount)
        for (i in 0 until pixelCount) {
            val blurredAlpha = Color.alpha(alphaPixels[i])
            val refined = thresholdCurve(blurredAlpha)
            val src = sourcePixels[i]
            cutoutPixels[i] = Color.argb(
                refined,
                Color.red(src),
                Color.green(src),
                Color.blue(src),
            )
            maskPixels[i] = Color.rgb(refined, refined, refined)
        }

        val cutout = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        cutout.setPixels(cutoutPixels, 0, w, 0, 0, w, h)
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        mask.setPixels(maskPixels, 0, w, 0, 0, w, h)
        return SegmentationResult(cutoutBitmap = cutout, maskBitmap = mask)
    }

    /** Smoothstep between 82 (~0.32*255) and 173 (~0.68*255), mapped back to 0..255. */
    private fun thresholdCurve(alpha: Int): Int {
        val low = 82f
        val high = 173f
        val t = ((alpha - low) / (high - low)).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return (smooth * 255f).roundToInt()
    }
}
