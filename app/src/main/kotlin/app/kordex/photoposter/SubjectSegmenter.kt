/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Subject segmentation via ML Kit Subject Segmentation (Play services,
 * unbundled model): artifact
 * `com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1`.
 *
 * The model is downloaded by Google Play services. Before every
 * segmentation call, [SubjectSegmenter] checks model availability via the
 * Play services ModuleInstall API — but that check is ADVISORY only: if
 * the module is missing it kicks off the download (deferredInstall) and
 * then attempts segmentation anyway, because the availability answer is
 * not always reliable (process() can still succeed, or fail for its own
 * reasons). [SegmentationErrorKind.MODEL_NOT_READY] is only surfaced when
 * process() itself fails with a model-missing error. There is still NO
 * fake fallback cutout in here — when segmentation genuinely fails, the
 * caller (the studio ViewModel) degrades honestly to a poster without a
 * subject cutout and tells the user so.
 *
 * For install-time download the app should declare
 *   <meta-data android:name="com.google.mlkit.vision.DEPENDENCIES"
 *              android:value="subject_segment" />
 * in AndroidManifest.xml (a manifest change is outside this core wave).
 */

package app.kordex.photoposter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/** Why a segmentation call failed, in terms the UI can present honestly. */
enum class SegmentationErrorKind {
    /** The Play services model has not been downloaded yet. Retry later. */
    MODEL_NOT_READY,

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
 * Thin suspend wrapper around ML Kit's `SubjectSegmenter`.
 *
 * Usage:
 * ```
 * val segmenter = SubjectSegmenter(context)
 * try {
 *     val result = segmenter.segment(photoBitmap)
 *     // result.cutoutBitmap, result.maskBitmap
 * } catch (e: SubjectSegmentationException) {
 *     // surface e.kind / e.message in the UI
 * } finally {
 *     segmenter.close()
 * }
 * ```
 *
 * Threading: ML Kit runs its own inference threads; the post-processing
 * (mask refinement) runs on [Dispatchers.Default].
 */
class SubjectSegmenter(
    private val context: Context,
) {

    private val segmenter by lazy {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .enableForegroundBitmap()
            .build()
        SubjectSegmentation.getClient(options)
    }

    /** Segments [bitmap] (rotation 0). See class docs for error semantics. */
    suspend fun segment(bitmap: Bitmap): SegmentationResult {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw SubjectSegmentationException(
                SegmentationErrorKind.INVALID_INPUT,
                "Foto kosong atau sudah tidak valid untuk segmentasi.",
            )
        }
        return segment(InputImage.fromBitmap(bitmap, 0), bitmap)
    }

    /**
     * Segments a pre-built [inputImage]. [sourceBitmap] must be the same
     * image the [InputImage] was built from — ML Kit only returns masks and
     * foreground bitmaps, and the refined cutout is rebuilt from the source
     * pixels so its colours are the photo's own, never re-encoded.
     */
    suspend fun segment(inputImage: InputImage, sourceBitmap: Bitmap): SegmentationResult {
        val raw = awaitSegmentation(inputImage)
        return withContext(Dispatchers.Default) { refine(sourceBitmap, raw) }
    }

    fun close() {
        runCatching { segmenter.close() }
    }

    private companion object {
        const val TAG: String = "PhotoPoster"
    }

    // -- ML Kit call -------------------------------------------------------

    private data class RawSegmentation(
        val foregroundBitmap: Bitmap?,
        /** Per-pixel foreground confidence 0f..1f, row-major, or null. */
        val confidence: FloatArray?,
        val width: Int,
        val height: Int,
    )

    private suspend fun awaitSegmentation(inputImage: InputImage): RawSegmentation {
        ensureModelReady()
        return try {
            suspendCancellableCoroutine { continuation ->
                segmenter.process(inputImage)
                    .addOnSuccessListener { result ->
                        if (!continuation.isActive) return@addOnSuccessListener
                        val confidence = result.foregroundConfidenceMask?.let { buffer ->
                            val floats = FloatArray(buffer.remaining())
                            buffer.duplicate().get(floats)
                            floats
                        }
                        continuation.resume(
                            RawSegmentation(
                                foregroundBitmap = result.foregroundBitmap,
                                confidence = confidence,
                                width = inputImage.width,
                                height = inputImage.height,
                            ),
                        )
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
            // Synchronous failures from getClient/process (e.g. the raw NPE
            // the beta library throws when its model is missing) must never
            // escape unmapped.
            throw mapFailure(e)
        }
    }

    /**
     * Advisory model-readiness check. The ML Kit client implements
     * OptionalModuleApi, so Play services can report/install its model
     * module explicitly. If the module is missing we kick off the download
     * via deferredInstall — but we do NOT block on it: segmentation is
     * attempted anyway, because the availability answer is not always
     * reliable (process() can still succeed, and when it can't, its own
     * failure is mapped to MODEL_NOT_READY by [mapFailure]). Any failure
     * of this check itself is logged and ignored: it is a hint, never a
     * gate, so it can never be the reason a poster fails completely.
     */
    private suspend fun ensureModelReady() {
        try {
            val moduleInstallClient = ModuleInstall.getClient(context)
            val available =
                awaitTask(moduleInstallClient.areModulesAvailable(segmenter)).areModulesAvailable()
            if (available) return
            Log.i(TAG, "Segmentation model not installed yet; starting download, trying anyway")
            // Fire-and-forget: deferredInstall starts the module download in
            // the background; we then fall through and let process() try
            // regardless. On this play-services-base version, deferredInstall
            // takes the OptionalModuleApi directly (no requestInstall/
            // ModuleInstallRequest consumer exists in ModuleInstallClient yet).
            runCatching { moduleInstallClient.deferredInstall(segmenter) }
                .onFailure { Log.w(TAG, "deferredInstall failed (advisory only)", it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Model availability check failed (advisory only), continuing", e)
        }
    }

    /** Suspend bridge for Play services Tasks, same style as the ML Kit call above. */
    private suspend fun <T> awaitTask(task: Task<T>): T =
        suspendCancellableCoroutine { continuation ->
            task.addOnSuccessListener { result ->
                if (continuation.isActive) continuation.resume(result)
            }
            task.addOnFailureListener { error ->
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }

    private fun mapFailure(error: Exception): SubjectSegmentationException {
        val text = (error.message ?: "").lowercase()
        val looksLikeModelMissing = (error is MlKitException && error.errorCode == MlKitException.UNAVAILABLE) ||
            text.contains("download") ||
            text.contains("not available") ||
            text.contains("unavailable") ||
            text.contains("no model") ||
            text.contains("model") && text.contains("not")
        return if (looksLikeModelMissing) {
            SubjectSegmentationException(
                SegmentationErrorKind.MODEL_NOT_READY,
                "Model segmentasi belum siap di perangkat ini. Coba lagi sebentar lagi.",
                error,
            )
        } else {
            // Never surface the raw (often English / NPE) message to the UI;
            // the original error stays attached as the cause for logging.
            SubjectSegmentationException(
                SegmentationErrorKind.SEGMENTATION_FAILED,
                "Segmentasi subjek gagal. Coba lagi dengan foto lain.",
                error,
            )
        }
    }

    // -- Edge refinement ---------------------------------------------------
    //
    // ML Kit's raw mask is effectively binary at display scale: pasted raw it
    // shows jaggies and a light halo of background pixels around hair/edges.
    // Refinement pipeline:
    //   1. confidence (or foreground-bitmap alpha) -> alpha map 0..255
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

        val confidence = raw.confidence
        val alpha = IntArray(pixelCount)
        if (confidence != null && confidence.size == pixelCount) {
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
        } else {
            // Fall back to the foreground bitmap's own alpha channel.
            val fg = raw.foregroundBitmap
                ?: throw SubjectSegmentationException(
                    SegmentationErrorKind.SEGMENTATION_FAILED,
                    "Hasil segmentasi tidak berisi mask maupun bitmap subjek.",
                )
            val scaledFg = if (fg.width == w && fg.height == h) {
                fg
            } else {
                Bitmap.createScaledBitmap(fg, w, h, true)
            }
            val fgPixels = IntArray(pixelCount)
            scaledFg.getPixels(fgPixels, 0, w, 0, 0, w, h)
            var subjectPixels = 0
            for (i in 0 until pixelCount) {
                val a = Color.alpha(fgPixels[i])
                alpha[i] = a
                if (a > 127) subjectPixels++
            }
            if (scaledFg !== fg) scaledFg.recycle()
            if (subjectPixels < pixelCount / 1000) {
                throw SubjectSegmentationException(
                    SegmentationErrorKind.NO_SUBJECT_FOUND,
                    "Tidak ada subjek yang terdeteksi di foto ini.",
                )
            }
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
