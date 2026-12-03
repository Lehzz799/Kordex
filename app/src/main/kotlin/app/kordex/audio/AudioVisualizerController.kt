/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

object AudioVisualizerController {
    private const val BAND_COUNT = 12
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _bands = MutableStateFlow(FloatArray(BAND_COUNT) { 0f })
    val bands: StateFlow<FloatArray> = _bands.asStateFlow()

    private val _bassEnergy = MutableStateFlow(0f)
    val bassEnergy: StateFlow<Float> = _bassEnergy.asStateFlow()

    private var visualizer: Visualizer? = null
    private var attachedSessionId: Int = -1
    private var isPlayingState: Boolean = false
    private var fallbackJob: Job? = null

    private val smoothedBands = FloatArray(BAND_COUNT) { 0f }

    @Synchronized
    fun updatePlayback(
        context: Context,
        audioSessionId: Int,
        isPlaying: Boolean,
    ) {
        isPlayingState = isPlaying
        val hasPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        if (isPlaying && hasPermission && audioSessionId > 0) {
            stopFallbackLoop()
            attachVisualizer(audioSessionId)
        } else {
            releaseVisualizer()
            if (isPlaying) {
                startFallbackLoop()
            } else {
                stopFallbackLoop()
                decayToZero()
            }
        }
    }

    @Synchronized
    fun release() {
        isPlayingState = false
        stopFallbackLoop()
        releaseVisualizer()
        _bands.value = FloatArray(BAND_COUNT) { 0f }
        _bassEnergy.value = 0f
    }

    private fun attachVisualizer(sessionId: Int) {
        if (visualizer != null && attachedSessionId == sessionId) {
            runCatching { visualizer?.enabled = true }
            return
        }
        releaseVisualizer()
        runCatching {
            val captureSizeRange = Visualizer.getCaptureSizeRange()
            val targetCaptureSize = captureSizeRange.getOrElse(1) { 1024 }.coerceIn(256, 1024)
            val maxRate = Visualizer.getMaxCaptureRate().coerceAtLeast(10_000)
            val vis = Visualizer(sessionId).apply {
                captureSize = targetCaptureSize
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            visualizer: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int,
                        ) = Unit

                        override fun onFftDataCapture(
                            visualizer: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int,
                        ) {
                            if (fft == null || fft.size < 4 || !isPlayingState) return
                            processFft(fft)
                        }
                    },
                    (maxRate / 2).coerceAtLeast(10_000),
                    false,
                    true,
                )
                enabled = true
            }
            visualizer = vis
            attachedSessionId = sessionId
        }.onFailure {
            releaseVisualizer()
            if (isPlayingState) startFallbackLoop()
        }
    }

    private fun releaseVisualizer() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
        attachedSessionId = -1
    }

    private fun processFft(fft: ByteArray) {
        val bins = fft.size / 2
        if (bins <= 1) return
        val next = FloatArray(BAND_COUNT)
        val step = (bins / BAND_COUNT).coerceAtLeast(1)
        var bassSum = 0f
        for (band in 0 until BAND_COUNT) {
            val start = (band * step).coerceIn(1, bins - 1)
            val end = ((band + 1) * step).coerceIn(start + 1, bins)
            var magSum = 0f
            for (k in start until end) {
                val re = fft[2 * k].toFloat()
                val im = fft[2 * k + 1].toFloat()
                magSum += hypot(re, im)
            }
            val avg = magSum / (end - start).coerceAtLeast(1)
            val normalized = (avg / 64f).coerceIn(0.04f, 1f)
            val smoothed = smoothedBands[band] * 0.52f + normalized * 0.48f
            smoothedBands[band] = smoothed
            next[band] = smoothed
            if (band < 3) bassSum += smoothed
        }
        _bands.value = next
        _bassEnergy.value = (bassSum / 3f).coerceIn(0f, 1f)
    }

    private fun startFallbackLoop() {
        if (fallbackJob?.isActive == true) return
        fallbackJob = scope.launch {
            var phase = 0f
            while (isActive && isPlayingState) {
                val next = FloatArray(BAND_COUNT)
                var bassSum = 0f
                for (i in 0 until BAND_COUNT) {
                    val waveA = (sin((phase + i * 0.55f).toDouble()) * 0.5 + 0.5).toFloat()
                    val waveB = (sin((phase * 1.7f - i * 0.35f).toDouble()) * 0.5 + 0.5).toFloat()
                    val target = (0.16f + waveA * 0.52f + waveB * 0.24f).coerceIn(0.08f, 0.96f)
                    val smoothed = smoothedBands[i] * 0.55f + target * 0.45f
                    smoothedBands[i] = smoothed
                    next[i] = smoothed
                    if (i < 3) bassSum += smoothed
                }
                _bands.value = next
                _bassEnergy.value = (bassSum / 3f).coerceIn(0f, 1f)
                phase += 0.28f
                delay(65L)
            }
        }
    }

    private fun stopFallbackLoop() {
        fallbackJob?.cancel()
        fallbackJob = null
    }

    private fun decayToZero() {
        scope.launch {
            repeat(8) {
                if (isPlayingState) return@launch
                val next = FloatArray(BAND_COUNT)
                var anyNonZero = false
                for (i in 0 until BAND_COUNT) {
                    smoothedBands[i] = (smoothedBands[i] * 0.58f).let { if (it < 0.015f) 0f else it }
                    next[i] = smoothedBands[i]
                    if (next[i] > 0f) anyNonZero = true
                }
                _bands.value = next
                _bassEnergy.value = next.take(3).average().toFloat()
                if (!anyNonZero) return@launch
                delay(45L)
            }
        }
    }
}
