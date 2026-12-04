package app.kordex.videolyrics

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class VideoExportResult(
    val file: File,
    val durationMs: Long,
    val hasAudio: Boolean
)

/**
 * Hardware-accelerated MP4 (H.264 + AAC) Video Lyrics Exporter.
 * - Pass 1: Decodes [startMs..endMs] PCM audio, computes real per-frame RMS energy envelope
 *           for the visualizer dots & particle aura, and encodes AAC track into temp `.m4a`.
 * - Pass 2: Renders frames identically to the live Compose preview using [VideoLyricsCanvasRenderer]
 *           and [VideoLyricsParticleEngine], uploads frames via OpenGL ES 2.0 + EGL14 surface input
 *           to hardware H.264 MediaCodec, and muxes video + AAC audio cleanly into `.mp4`.
 */
object VideoLyricsMp4Exporter {

    private const val VIDEO_FPS = 30
    private const val TIMEOUT_US = 10_000L

    suspend fun exportMp4(
        context: Context,
        track: VideoLyricsSong,
        document: LyricsDocument,
        config: VideoLyricsConfig,
        audioSourceUri: String?,
        artworkBitmap: Bitmap?,
        palette: ArtworkPalette,
        syncOffsetMs: Long,
        onProgress: (Float, String) -> Unit
    ): Result<VideoExportResult> = withContext(Dispatchers.IO) {
        val exportDir = File(context.cacheDir, "lyric_videos").apply { mkdirs() }
        // Clean stale temporary exports older than 12 hours
        runCatching {
            val cutoff = System.currentTimeMillis() - 12L * 3600_000L
            exportDir.listFiles().orEmpty()
                .filter { it.isFile && it.lastModified() < cutoff }
                .forEach { it.delete() }
        }

        val timestamp = System.currentTimeMillis()
        val safeTitle = track.title.replace(Regex("[^A-Za-z0-9_-]"), "_").take(28).ifBlank { "Kordex" }
        val tempAudioFile = File(exportDir, "tmp_audio_$timestamp.m4a")
        val tempOutputFile = File(exportDir, "tmp_video_$timestamp.mp4")
        val finalOutputFile = File(exportDir, "Kordex_LyricVideo_${safeTitle}_$timestamp.mp4")

        val (rawW, rawH) = config.aspectRatio.resolution(config.resolution)
        val width = (rawW / 2) * 2
        val height = (rawH / 2) * 2
        val clipDurationMs = config.clipDurationMs
        val totalFrames = ((clipDurationMs / 1000.0) * VIDEO_FPS).roundToInt().coerceAtLeast(VIDEO_FPS * 2)

        try {
            currentCoroutineContext().ensureActive()
            onProgress(0.03f, "Menyiapkan trek audio & analisis ketukan...")

            val rmsEnvelope = FloatArray(totalFrames)
            var hasValidAudio = false

            if (!audioSourceUri.isNullOrBlank()) {
                val audioPassOk = runCatching {
                    extractAndEncodeAudioSlice(
                        context = context,
                        sourceUri = audioSourceUri,
                        startMs = config.startMs,
                        endMs = config.endMs,
                        audioFadeEnabled = config.audioFadeEnabled,
                        totalVideoFrames = totalFrames,
                        outAudioM4a = tempAudioFile,
                        outRmsEnvelope = rmsEnvelope,
                        onProgress = { audioFrac ->
                            onProgress(0.03f + audioFrac * 0.24f, "Memproses audio (${(audioFrac * 100).roundToInt()}%)...")
                        }
                    )
                }.getOrElse { false }
                hasValidAudio = audioPassOk && tempAudioFile.exists() && tempAudioFile.length() > 1024L
            }

            if (!hasValidAudio) {
                // Smooth fallback rhythmic pulse envelope when silent mode or fallback is used
                for (i in 0 until totalFrames) {
                    val tSec = i.toFloat() / VIDEO_FPS.toFloat()
                    rmsEnvelope[i] = (0.35f + 0.35f * abs(sin(tSec * 2.8f))).coerceIn(0.15f, 0.85f)
                }
            }

            currentCoroutineContext().ensureActive()
            onProgress(0.28f, "Merender frame video ${width}×${height}...")

            encodeVideoAndMux(
                context = context,
                track = track,
                document = document,
                config = config,
                artworkBitmap = artworkBitmap,
                palette = palette,
                syncOffsetMs = syncOffsetMs,
                width = width,
                height = height,
                totalFrames = totalFrames,
                rmsEnvelope = rmsEnvelope,
                audioM4aFile = if (hasValidAudio) tempAudioFile else null,
                outputMp4File = tempOutputFile,
                onProgress = { renderFrac ->
                    val pct = (renderFrac * 100f).roundToInt().coerceIn(0, 100)
                    onProgress(0.28f + renderFrac * 0.69f, "Merender video MP4 ($pct%)...")
                }
            )

            currentCoroutineContext().ensureActive()
            onProgress(0.98f, "Menyelesaikan file MP4...")
            if (finalOutputFile.exists()) finalOutputFile.delete()
            if (!tempOutputFile.renameTo(finalOutputFile)) {
                tempOutputFile.copyTo(finalOutputFile, overwrite = true)
                tempOutputFile.delete()
            }
            onProgress(1f, "Selesai!")
            Result.success(
                VideoExportResult(
                    file = finalOutputFile,
                    durationMs = clipDurationMs,
                    hasAudio = hasValidAudio
                )
            )
        } catch (t: Throwable) {
            tempOutputFile.delete()
            finalOutputFile.delete()
            Result.failure(t)
        } finally {
            tempAudioFile.delete()
            tempOutputFile.delete()
        }
    }

    /**
     * Decodes audio range [startMs..endMs], builds per-frame RMS energy envelope,
     * and encodes directly into an AAC `.m4a` file with timestamps re-based to 0.
     */
    private suspend fun extractAndEncodeAudioSlice(
        context: Context,
        sourceUri: String,
        startMs: Long,
        endMs: Long,
        audioFadeEnabled: Boolean,
        totalVideoFrames: Int,
        outAudioM4a: File,
        outRmsEnvelope: FloatArray,
        onProgress: (Float) -> Unit
    ): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var audioMuxer: MediaMuxer? = null
        var muxerStarted = false
        var muxerTrackIdx = -1

        val startUs = (startMs * 1000L).coerceAtLeast(0L)
        val endUs = (endMs * 1000L).coerceAtLeast(startUs + 1_000_000L)
        val spanUs = (endUs - startUs).coerceAtLeast(1_000_000L)

        val rmsSumSq = DoubleArray(totalVideoFrames)
        val rmsCounts = IntArray(totalVideoFrames)

        try {
            if (sourceUri.startsWith("content://") || sourceUri.startsWith("file://")) {
                extractor.setDataSource(context, Uri.parse(sourceUri), null)
            } else {
                extractor.setDataSource(sourceUri)
            }

            var audioTrackIdx = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIdx = i
                    inputFormat = fmt
                    break
                }
            }
            if (audioTrackIdx < 0 || inputFormat == null) return false

            extractor.selectTrack(audioTrackIdx)
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            val inputMime = inputFormat.getString(MediaFormat.KEY_MIME) ?: return false
            decoder = MediaCodec.createDecoderByType(inputMime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            var sampleRate = inputFormat.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            var channelCount = inputFormat.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2).coerceIn(1, 2)

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var decInputDone = false
            var decOutputDone = false
            var encInputEosSent = false
            var encOutputDone = false
            var encodedSampleCount = 0

            val pendingPcm = java.io.ByteArrayOutputStream(32 * 1024)
            var nextEncodePtsUs = 0L

            fun ensureEncoderInitialized(sr: Int, ch: Int) {
                if (encoder != null) return
                sampleRate = sr
                channelCount = ch.coerceIn(1, 2)
                val aacFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    sampleRate,
                    channelCount
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                }
                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                    configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
                audioMuxer = MediaMuxer(outAudioM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            }

            fun drainEncoder(signalEos: Boolean) {
                val enc = encoder ?: return
                val pendingBytes = pendingPcm.toByteArray()
                var readOff = 0
                while (readOff < pendingBytes.size) {
                    val inIdx = enc.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx < 0) break
                    val buf = enc.getInputBuffer(inIdx) ?: break
                    buf.clear()
                    val chunk = min(buf.remaining(), pendingBytes.size - readOff)
                    buf.put(pendingBytes, readOff, chunk)
                    val ptsUs = nextEncodePtsUs
                    val samplesInChunk = chunk / (2 * channelCount)
                    nextEncodePtsUs += (samplesInChunk * 1_000_000L) / sampleRate.coerceAtLeast(8000)
                    enc.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0)
                    readOff += chunk
                }
                pendingPcm.reset()
                if (readOff < pendingBytes.size) {
                    pendingPcm.write(pendingBytes, readOff, pendingBytes.size - readOff)
                }

                if (signalEos && pendingPcm.size() == 0 && !encInputEosSent) {
                    val inIdx = enc.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        enc.queueInputBuffer(
                            inIdx,
                            0,
                            0,
                            nextEncodePtsUs,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                        )
                        encInputEosSent = true
                    }
                }

                while (!encOutputDone) {
                    val outIdx = enc.dequeueOutputBuffer(encInfo, 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val mux = audioMuxer
                            if (mux != null && !muxerStarted) {
                                muxerTrackIdx = mux.addTrack(enc.outputFormat)
                                mux.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = enc.getOutputBuffer(outIdx)
                            if (outBuf != null && encInfo.size > 0 &&
                                (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                muxerStarted && muxerTrackIdx >= 0
                            ) {
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                audioMuxer?.writeSampleData(muxerTrackIdx, outBuf, encInfo)
                                encodedSampleCount++
                            }
                            val eos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            enc.releaseOutputBuffer(outIdx, false)
                            if (eos) {
                                encOutputDone = true
                                break
                            }
                        }
                    }
                }
            }

            while (!encOutputDone) {
                currentCoroutineContext().ensureActive()

                if (!decInputDone) {
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val buf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(buf, 0)
                        val sampleTime = extractor.sampleTime
                        if (sampleSize < 0 || sampleTime > endUs + 500_000L) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            decInputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                if (!decOutputDone) {
                    val outIdx = decoder.dequeueOutputBuffer(decInfo, TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = decoder.outputFormat
                            val sr = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                            val ch = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount)
                            ensureEncoderInitialized(sr, ch)
                        }
                        outIdx >= 0 -> {
                            val outBuf = decoder.getOutputBuffer(outIdx)
                            val decFmt = runCatching { decoder.outputFormat }.getOrNull()
                            val rawSr = decFmt?.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate) ?: sampleRate
                            val rawCh = decFmt?.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channelCount) ?: channelCount

                            if (outBuf != null && decInfo.size > 0) {
                                ensureEncoderInitialized(rawSr, rawCh.coerceIn(1, 2))
                                val ptsUs = decInfo.presentationTimeUs
                                if (ptsUs >= startUs - 30_000L && ptsUs <= endUs) {
                                    outBuf.position(decInfo.offset)
                                    outBuf.limit(decInfo.offset + decInfo.size)
                                    val rawBytes = ByteArray(decInfo.size)
                                    outBuf.get(rawBytes)

                                    // Downmix >2ch audio cleanly to stereo if encountered
                                    val normalizedBytes = if (rawCh > 2) {
                                        downmixMultiChannelToStereo(rawBytes, rawCh)
                                    } else {
                                        rawBytes
                                    }

                                    // Compute RMS energy before fade so visualizer stays responsive at edges
                                    val relSec = ((ptsUs - startUs).coerceAtLeast(0L)) / 1_000_000.0
                                    val frameIdx = (relSec * VIDEO_FPS).toInt().coerceIn(0, totalVideoFrames - 1)
                                    val shorts = ByteBuffer.wrap(normalizedBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    var sumSq = 0.0
                                    val totalShorts = shorts.remaining()
                                    while (shorts.hasRemaining()) {
                                        val s = shorts.get().toDouble() / 32768.0
                                        sumSq += s * s
                                    }
                                    if (totalShorts > 0) {
                                        rmsSumSq[frameIdx] += sumSq
                                        rmsCounts[frameIdx] += totalShorts
                                    }

                                    val pcmToEncode = if (audioFadeEnabled) {
                                        applySmoothPcmFade(
                                            pcmBytes = normalizedBytes,
                                            ptsUs = ptsUs,
                                            startUs = startUs,
                                            endUs = endUs,
                                            sampleRate = rawSr,
                                            channels = rawCh.coerceIn(1, 2)
                                        )
                                    } else {
                                        normalizedBytes
                                    }
                                    pendingPcm.write(pcmToEncode)

                                    val frac = ((ptsUs - startUs).toFloat() / spanUs.toFloat()).coerceIn(0f, 1f)
                                    onProgress(frac)
                                }
                                if (ptsUs > endUs) {
                                    decOutputDone = true
                                    decInputDone = true
                                }
                            }
                            val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            decoder.releaseOutputBuffer(outIdx, false)
                            if (eos) decOutputDone = true
                        }
                    }
                }

                drainEncoder(signalEos = decOutputDone)
                if (decOutputDone && encoder == null) break
            }

            // Smooth RMS envelope across frames so visualizer pulses naturally
            var maxRms = 0.08f
            val rawRms = FloatArray(totalVideoFrames)
            for (i in 0 until totalVideoFrames) {
                if (rmsCounts[i] > 0) {
                    val rms = sqrt(rmsSumSq[i] / rmsCounts[i]).toFloat()
                    rawRms[i] = rms
                    if (rms > maxRms) maxRms = rms
                } else if (i > 0) {
                    rawRms[i] = rawRms[i - 1] * 0.88f
                }
            }
            var smoothed = 0f
            for (i in 0 until totalVideoFrames) {
                val target = (rawRms[i] / (maxRms * 0.78f)).coerceIn(0f, 1f)
                smoothed = if (target > smoothed) {
                    smoothed + (target - smoothed) * 0.55f
                } else {
                    smoothed + (target - smoothed) * 0.24f
                }
                outRmsEnvelope[i] = smoothed.coerceIn(0.05f, 1f)
            }

            return muxerStarted && encodedSampleCount > 0
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) runCatching { audioMuxer?.stop() }
            runCatching { audioMuxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun downmixMultiChannelToStereo(srcBytes: ByteArray, srcChannels: Int): ByteArray {
        val frameByteStride = srcChannels * 2
        val frameCount = srcBytes.size / frameByteStride
        val out = ByteArray(frameCount * 4)
        val inBuf = ByteBuffer.wrap(srcBytes).order(ByteOrder.LITTLE_ENDIAN)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (f in 0 until frameCount) {
            val l = inBuf.getShort(f * frameByteStride)
            val r = inBuf.getShort(f * frameByteStride + 2)
            outBuf.putShort(l)
            outBuf.putShort(r)
        }
        return out
    }

    internal fun applySmoothPcmFade(
        pcmBytes: ByteArray,
        ptsUs: Long,
        startUs: Long,
        endUs: Long,
        sampleRate: Int,
        channels: Int
    ): ByteArray {
        val clipSpanUs = (endUs - startUs).coerceAtLeast(1_000_000L)
        val fadeInUs = min(800_000L, clipSpanUs / 4L)
        val fadeOutUs = min(800_000L, clipSpanUs / 4L)
        val out = pcmBytes.copyOf()
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val bytesPerFrame = (channels.coerceIn(1, 2)) * 2
        val totalFrames = out.size / bytesPerFrame
        val safeRate = sampleRate.coerceAtLeast(8000)

        for (f in 0 until totalFrames) {
            val samplePtsUs = ptsUs + (f.toLong() * 1_000_000L) / safeRate
            val elapsedUs = samplePtsUs - startUs
            val remainUs = endUs - samplePtsUs
            val inGain = when {
                elapsedUs <= 0L -> 0f
                elapsedUs < fadeInUs -> (elapsedUs.toFloat() / fadeInUs.toFloat()).coerceIn(0f, 1f)
                else -> 1f
            }
            val outGain = when {
                remainUs <= 0L -> 0f
                remainUs < fadeOutUs -> (remainUs.toFloat() / fadeOutUs.toFloat()).coerceIn(0f, 1f)
                else -> 1f
            }
            val gain = min(inGain, outGain)
            if (gain < 0.999f) {
                for (c in 0 until channels.coerceIn(1, 2)) {
                    val byteOff = f * bytesPerFrame + c * 2
                    val s = buf.getShort(byteOff)
                    val scaled = (s * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    buf.putShort(byteOff, scaled)
                }
            }
        }
        return out
    }

    private suspend fun encodeVideoAndMux(
        context: Context,
        track: VideoLyricsSong,
        document: LyricsDocument,
        config: VideoLyricsConfig,
        artworkBitmap: Bitmap?,
        palette: ArtworkPalette,
        syncOffsetMs: Long,
        width: Int,
        height: Int,
        totalFrames: Int,
        rmsEnvelope: FloatArray,
        audioM4aFile: File?,
        outputMp4File: File,
        onProgress: (Float) -> Unit
    ) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, config.resolution.bitrateBps)
            setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var inputSurface: Surface? = null
        var eglBlitter: EglBitmapSurfaceBlitter? = null
        var finalMuxer: MediaMuxer? = null
        var muxerStarted = false
        var videoTrackIdx = -1
        var audioTrackIdx = -1
        var audioExtractor: MediaExtractor? = null
        var extractedAudioFormat: MediaFormat? = null

        val canvasRenderer = VideoLyricsCanvasRenderer(context)
        val particleEngine = VideoLyricsParticleEngine()
        particleEngine.reset(config.particlePreset)

        val frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)
        val videoInfo = MediaCodec.BufferInfo()

        try {
            if (audioM4aFile != null && audioM4aFile.exists()) {
                val ext = MediaExtractor()
                ext.setDataSource(audioM4aFile.absolutePath)
                for (i in 0 until ext.trackCount) {
                    val f = ext.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                        ext.selectTrack(i)
                        extractedAudioFormat = f
                        audioExtractor = ext
                        break
                    }
                }
                if (audioExtractor == null) {
                    runCatching { ext.release() }
                }
            }

            videoEncoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = videoEncoder.createInputSurface()
            videoEncoder.start()

            eglBlitter = EglBitmapSurfaceBlitter(inputSurface, width, height)
            finalMuxer = MediaMuxer(outputMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            fun drainVideoEncoder(endOfStream: Boolean) {
                if (endOfStream) {
                    videoEncoder.signalEndOfInputStream()
                }
                while (true) {
                    val outIdx = videoEncoder.dequeueOutputBuffer(videoInfo, if (endOfStream) TIMEOUT_US else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) break
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                videoTrackIdx = finalMuxer!!.addTrack(videoEncoder.outputFormat)
                                if (extractedAudioFormat != null) {
                                    audioTrackIdx = finalMuxer!!.addTrack(extractedAudioFormat!!)
                                }
                                finalMuxer!!.start()
                                muxerStarted = true
                            }
                        }
                        outIdx >= 0 -> {
                            val buf = videoEncoder.getOutputBuffer(outIdx)
                            if (buf != null && videoInfo.size > 0 &&
                                (videoInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                muxerStarted && videoTrackIdx >= 0
                            ) {
                                buf.position(videoInfo.offset)
                                buf.limit(videoInfo.offset + videoInfo.size)
                                finalMuxer!!.writeSampleData(videoTrackIdx, buf, videoInfo)
                            }
                            val eos = (videoInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            videoEncoder.releaseOutputBuffer(outIdx, false)
                            if (eos) break
                        }
                    }
                }
            }

            for (frameIdx in 0 until totalFrames) {
                currentCoroutineContext().ensureActive()
                val songPosMs = config.startMs + (frameIdx.toLong() * 1000L) / VIDEO_FPS
                val energy = rmsEnvelope.getOrElse(frameIdx) { 0.35f }

                particleEngine.step(
                    dtSec = 1f / VIDEO_FPS.toFloat(),
                    preset = config.particlePreset,
                    density = config.particleDensity,
                    audioEnergy = energy
                )

                canvasRenderer.renderFrame(
                    canvas = frameCanvas,
                    width = width,
                    height = height,
                    track = track,
                    document = document,
                    config = config,
                    artworkBitmap = artworkBitmap,
                    palette = palette,
                    particleEngine = particleEngine,
                    positionMs = songPosMs,
                    syncOffsetMs = syncOffsetMs,
                    audioEnergy = energy
                )

                val ptsNs = (frameIdx.toLong() * 1_000_000_000L) / VIDEO_FPS
                eglBlitter.blitBitmap(frameBitmap, ptsNs)
                drainVideoEncoder(endOfStream = false)

                if (frameIdx % 4 == 0 || frameIdx == totalFrames - 1) {
                    onProgress((frameIdx + 1).toFloat() / totalFrames.toFloat())
                }
            }

            drainVideoEncoder(endOfStream = true)

            // Copy encoded AAC slice packets directly into final muxer
            val aExt = audioExtractor
            if (muxerStarted && aExt != null && audioTrackIdx >= 0) {
                val maxAudioBuf = ByteBuffer.allocateDirect(256 * 1024)
                val aInfo = MediaCodec.BufferInfo()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    maxAudioBuf.clear()
                    val sampleSize = aExt.readSampleData(maxAudioBuf, 0)
                    if (sampleSize < 0) break
                    aInfo.offset = 0
                    aInfo.size = sampleSize
                    aInfo.presentationTimeUs = aExt.sampleTime
                    aInfo.flags = aExt.sampleFlags
                    finalMuxer?.writeSampleData(audioTrackIdx, maxAudioBuf, aInfo)
                    aExt.advance()
                }
            }
        } finally {
            canvasRenderer.release()
            if (!frameBitmap.isRecycled) frameBitmap.recycle()
            runCatching { eglBlitter?.release() }
            runCatching { videoEncoder.stop() }
            runCatching { videoEncoder.release() }
            runCatching { inputSurface?.release() }
            runCatching { audioExtractor?.release() }
            if (muxerStarted) runCatching { finalMuxer?.stop() }
            runCatching { finalMuxer?.release() }
        }
    }

    fun saveVideoToGallery(context: Context, mp4File: File): Uri? {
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
                mp4File.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    fun createShareVideoIntent(context: Context, mp4File: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.FileProvider",
            mp4File
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, defaultVal: Int): Int {
        return if (containsKey(key)) getInteger(key) else defaultVal
    }
}

/**
 * Lightweight OpenGL ES 2.0 + EGL14 wrapper that uploads an Android ARGB_8888 Bitmap texture
 * onto a MediaCodec hardware encoder input Surface with exact presentation timestamps.
 */
private class EglBitmapSurfaceBlitter(
    surface: Surface,
    private val width: Int,
    private val height: Int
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
            EGL14.EGL_NONE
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

        // Fullscreen triangle strip; UV Y flipped from Android top-down Bitmap coordinates
        val vertices = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )
        val uvs = floatArrayOf(
            0f, 1f,
            1f, 1f,
            0f, 0f,
            1f, 0f
        )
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

    private fun compileShader(type: Int, src: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
        }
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
