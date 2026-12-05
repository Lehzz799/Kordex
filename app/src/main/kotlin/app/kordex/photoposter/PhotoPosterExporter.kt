/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Exporters for the poster engine.
 *
 * Still: renders [PhotoPosterRenderer] at t=0 to 1080x1920 and writes a
 * PNG (default) or quality-100 JPEG. The renderer cover-crops the supplied
 * full-resolution background/cutout bitmaps, so export quality comes from
 * the user's ORIGINAL photo decoded at up to [PhotoPosterBitmapLoader.MAX_DECODE_DIMENSION]
 * px — the source file itself is never re-compressed or modified.
 *
 * Live: 5-8 s, 1080x1920, 30 fps, high-bitrate H.264 MP4 (video only, no
 * audio track — a poster has no audio). The encoder setup mirrors
 * `VideoLyricsMp4Exporter` in the videolyrics package: MediaCodec with a
 * Surface input fed by an OpenGL ES 2.0 / EGL14 bitmap blitter, frames
 * rendered by the same [PhotoPosterRenderer] with advancing timeMs.
 *
 * Outputs land in `cacheDir/photo_posters/` and the resulting [File] is
 * returned; use [saveStillToGallery] / [saveLiveToGallery] /
 * [createShareIntent] to move them out, mirroring the videolyrics helpers.
 */

package app.kordex.photoposter

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import androidx.core.content.FileProvider
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

enum class StillImageFormat(val extension: String, val mimeType: String) {
    PNG("png", "image/png"),
    JPEG("jpg", "image/jpeg"),
}

data class LiveExportResult(
    val file: File,
    val durationMs: Long,
    val frameCount: Int,
)

object PhotoPosterExporter {

    const val LIVE_FPS: Int = 30
    const val LIVE_BITRATE_BPS: Int = 12_000_000
    const val DEFAULT_LIVE_DURATION_MS: Long = 6_000L
    const val MIN_LIVE_DURATION_MS: Long = 5_000L
    const val MAX_LIVE_DURATION_MS: Long = 8_000L

    private const val TIMEOUT_US = 10_000L

    // -- Still ---------------------------------------------------------------

    /**
     * Renders the poster at t=0 and writes it as PNG/JPEG at
     * [PhotoPosterRenderer.POSTER_WIDTH]x[PhotoPosterRenderer.POSTER_HEIGHT].
     * Returns the written file in `cacheDir/photo_posters/`.
     */
    suspend fun exportStill(
        context: Context,
        project: PosterProject,
        assets: PhotoPosterRenderAssets,
        format: StillImageFormat = StillImageFormat.PNG,
    ): Result<File> = withContext(Dispatchers.Default) {
        runCatching {
            val renderer = PhotoPosterRenderer(context)
            try {
                val bitmap = renderer.renderToBitmap(project, assets, timeMs = 0L)
                try {
                    withContext(Dispatchers.IO) { writeStillFile(context, bitmap, format) }
                } finally {
                    bitmap.recycle()
                }
            } finally {
                renderer.release()
            }
        }
    }

    private fun writeStillFile(context: Context, bitmap: Bitmap, format: StillImageFormat): File {
        val dir = File(context.cacheDir, "photo_posters").apply { mkdirs() }
        val file = File(dir, "Kordex_Poster_${System.currentTimeMillis()}.${format.extension}")
        FileOutputStream(file).use { out ->
            val compressFormat = when (format) {
                StillImageFormat.PNG -> Bitmap.CompressFormat.PNG
                StillImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
            }
            check(bitmap.compress(compressFormat, 100, out)) { "Gagal menulis file poster." }
        }
        return file
    }

    // -- Live (MP4) --------------------------------------------------------------

    /**
     * Renders [durationMs] (clamped to 5-8 s) of the poster at 30 fps into a
     * high-bitrate H.264 MP4. [onProgress] receives (fraction 0..1, stage
     * text) like the videolyrics exporter. Cancellation is cooperative.
     */
    suspend fun exportLive(
        context: Context,
        project: PosterProject,
        assets: PhotoPosterRenderAssets,
        durationMs: Long = DEFAULT_LIVE_DURATION_MS,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Result<LiveExportResult> = withContext(Dispatchers.Default) {
        val clampedDuration = durationMs.coerceIn(MIN_LIVE_DURATION_MS, MAX_LIVE_DURATION_MS)
        val exportDir = File(context.cacheDir, "photo_posters").apply { mkdirs() }
        val timestamp = System.currentTimeMillis()
        val tempFile = File(exportDir, "tmp_poster_live_$timestamp.mp4")
        val finalFile = File(exportDir, "Kordex_PosterLive_$timestamp.mp4")
        val width = PhotoPosterRenderer.POSTER_WIDTH
        val height = PhotoPosterRenderer.POSTER_HEIGHT
        val totalFrames = ((clampedDuration / 1000.0) * LIVE_FPS).roundToInt().coerceAtLeast(LIVE_FPS)

        val renderer = PhotoPosterRenderer(context)
        val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)

        var encoder: MediaCodec? = null
        var inputSurface: Surface? = null
        var blitter: PhotoPosterEglBlitter? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var videoTrackIdx = -1

        try {
            onProgress(0.02f, "Menyiapkan encoder video...")
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, LIVE_BITRATE_BPS)
                setInteger(MediaFormat.KEY_FRAME_RATE, LIVE_FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = codec
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            inputSurface = surface
            codec.start()
            val eglBlitter = PhotoPosterEglBlitter(surface, width, height)
            blitter = eglBlitter
            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val videoInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                val enc = encoder ?: return
                if (endOfStream) enc.signalEndOfInputStream()
                while (true) {
                    val outIdx = enc.dequeueOutputBuffer(videoInfo, if (endOfStream) TIMEOUT_US else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                videoTrackIdx = muxer!!.addTrack(enc.outputFormat)
                                muxer!!.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val buf = enc.getOutputBuffer(outIdx)
                            if (buf != null && videoInfo.size > 0 &&
                                (videoInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                muxerStarted && videoTrackIdx >= 0
                            ) {
                                buf.position(videoInfo.offset)
                                buf.limit(videoInfo.offset + videoInfo.size)
                                muxer!!.writeSampleData(videoTrackIdx, buf, videoInfo)
                            }
                            val eos = (videoInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            enc.releaseOutputBuffer(outIdx, false)
                            if (eos) break
                        }
                    }
                }
            }

            for (frameIdx in 0 until totalFrames) {
                currentCoroutineContext().ensureActive()
                val timeMs = (frameIdx.toLong() * 1000L) / LIVE_FPS
                renderer.render(frameCanvas, width, height, project, assets, timeMs)
                val ptsNs = (frameIdx.toLong() * 1_000_000_000L) / LIVE_FPS
                eglBlitter.blitBitmap(frameBitmap, ptsNs)
                drainEncoder(endOfStream = false)
                if (frameIdx % 4 == 0 || frameIdx == totalFrames - 1) {
                    val frac = (frameIdx + 1).toFloat() / totalFrames.toFloat()
                    onProgress(0.05f + frac * 0.93f, "Merender poster live (${(frac * 100).roundToInt()}%)...")
                }
            }
            drainEncoder(endOfStream = true)

            onProgress(0.99f, "Menyelesaikan file MP4...")
            check(muxerStarted && tempFile.exists() && tempFile.length() > 0L) {
                "Encoder tidak menghasilkan video."
            }
            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(1f, "Selesai!")
            Result.success(
                LiveExportResult(
                    file = finalFile,
                    durationMs = clampedDuration,
                    frameCount = totalFrames,
                ),
            )
        } catch (t: Throwable) {
            tempFile.delete()
            finalFile.delete()
            Result.failure(t)
        } finally {
            renderer.release()
            if (!frameBitmap.isRecycled) frameBitmap.recycle()
            runCatching { blitter?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { inputSurface?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            tempFile.delete()
        }
    }

    // -- Gallery / share helpers (mirror VideoLyricsMp4Exporter) -----------------

    fun saveStillToGallery(context: Context, imageFile: File, format: StillImageFormat): Uri? {
        if (!imageFile.exists() || imageFile.length() <= 0L) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, imageFile.name)
                put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Kordex")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                imageFile.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    fun saveLiveToGallery(context: Context, mp4File: File): Uri? {
        if (!mp4File.exists() || mp4File.length() <= 0L) return null
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, mp4File.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Kordex")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                mp4File.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    fun createShareIntent(context: Context, file: File, mimeType: String): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

/**
 * Bitmap loading for the poster pipeline, following the app's existing
 * patterns (Coil 3 for artwork, exactly like
 * `VideoLyricsViewModel.loadArtworkBitmap`; sampled BitmapFactory decode
 * with EXIF orientation for the user's photo).
 */
object PhotoPosterBitmapLoader {

    /** Decode cap for the user's photo: plenty for a 1080x1920 poster + parallax headroom. */
    const val MAX_DECODE_DIMENSION: Int = 2560

    /**
     * Decodes the photo at [uriString] (`content://`, `file://` or a plain
     * path) at the largest size up to [maxDimension] px on the long edge,
     * honouring EXIF orientation. The source file is only READ. Returns null
     * if the image cannot be decoded.
     */
    suspend fun decodePhoto(
        context: Context,
        uriString: String,
        maxDimension: Int = MAX_DECODE_DIMENSION,
    ): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val uri = uriString.toPhotoUri()

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openPhotoStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDimension) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = openPhotoStream(context, uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return@runCatching null

            val rotation = readExifRotation(context, uri)
            if (rotation == 0f) {
                decoded
            } else {
                val matrix = Matrix().apply { postRotate(rotation) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated !== decoded) decoded.recycle()
                rotated
            }
        }.getOrNull()
    }

    /**
     * Loads a card's artwork bitmap from its [PosterSong.artworkRef] via
     * Coil 3 (software bitmap, 800 px — the same request the videolyrics
     * studio uses). Returns null when there is no artwork or loading fails.
     */
    suspend fun loadArtwork(context: Context, artworkRef: String?): Bitmap? {
        if (artworkRef.isNullOrBlank()) return null
        return runCatching {
            val request = ImageRequest.Builder(context)
                .data(artworkRef)
                .allowHardware(false)
                .size(800)
                .build()
            context.imageLoader.execute(request).image?.toBitmap()
        }.getOrNull()
    }

    /** Loads artwork for every card in [project], keyed by [PosterSong.id]. */
    suspend fun loadArtworkMap(context: Context, project: PosterProject): Map<String, Bitmap?> =
        project.cards.associate { card -> card.song.id to loadArtwork(context, card.song.artworkRef) }

    private fun String.toPhotoUri(): Uri =
        when {
            startsWith("content://") || startsWith("file://") || startsWith("android.resource://") ->
                Uri.parse(this)
            startsWith("/") -> Uri.fromFile(File(this))
            else -> Uri.parse(this)
        }

    private fun openPhotoStream(context: Context, uri: Uri): InputStream? {
        return if (uri.scheme == "file") {
            File(uri.path ?: return null).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }
    }

    private fun readExifRotation(context: Context, uri: Uri): Float {
        return runCatching {
            val stream = openPhotoStream(context, uri) ?: return 0f
            stream.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        }.getOrDefault(0f)
    }
}

/**
 * OpenGL ES 2.0 + EGL14 bitmap-to-encoder-surface blitter.
 * A deliberate copy of the (private) `EglBitmapSurfaceBlitter` in
 * `VideoLyricsExporter.kt`, kept in this package so the poster engine does
 * not depend on videolyrics internals.
 */
private class PhotoPosterEglBlitter(
    surface: Surface,
    private val width: Int,
    private val height: Int,
) {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programId: Int = 0
    private var textureId: Int = 0
    private var texAllocated = false

    private val vertexData: FloatBuffer
    private val uvData: FloatBuffer

    init {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
        val config = configs[0] ?: throw IllegalStateException("EGL config tidak tersedia untuk encoder")

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surface, surfAttribs, 0)
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

        val vertices = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val uvs = floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
        vertexData = ByteBuffer.allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(vertices)
                position(0)
            }
        uvData = ByteBuffer.allocateDirect(uvs.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(uvs)
                position(0)
            }

        programId = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    fun blitBitmap(bitmap: Bitmap, ptsNs: Long) {
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        if (!texAllocated) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            texAllocated = true
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        }

        val posLoc = GLES20.glGetAttribLocation(programId, "aPos")
        val uvLoc = GLES20.glGetAttribLocation(programId, "aTex")
        val texLoc = GLES20.glGetUniformLocation(programId, "uTex")

        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, vertexData)
        GLES20.glEnableVertexAttribArray(uvLoc)
        GLES20.glVertexAttribPointer(uvLoc, 2, GLES20.GL_FLOAT, false, 0, uvData)
        GLES20.glUniform1i(texLoc, 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(uvLoc)

        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    fun release() {
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
            textureId = 0
        }
        if (programId != 0) {
            GLES20.glDeleteProgram(programId)
            programId = 0
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }

    private fun buildProgram(vs: String, fs: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        return GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vShader)
            GLES20.glAttachShader(prog, fShader)
            GLES20.glLinkProgram(prog)
            GLES20.glDeleteShader(vShader)
            GLES20.glDeleteShader(fShader)
        }
    }

    private fun compileShader(type: Int, src: String): Int =
        GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
        }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val VERTEX_SHADER = """
            attribute vec2 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vTex = aTex;
            }
        """
        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D uTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """
    }
}
