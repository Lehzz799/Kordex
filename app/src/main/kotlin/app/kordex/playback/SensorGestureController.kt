/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import kotlin.math.sqrt

internal class SensorGestureController(
    context: Context,
    private val onShakeToSkip: () -> Unit,
    private val onFlipToPause: () -> Unit,
) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var shakeEnabled = false
    private var flipEnabled = false
    private var isPlaybackActive = false
    private var registered = false

    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var lastShakeTimestampMs = 0L

    private var wasFaceUp = true
    private var faceDownStartMs = 0L
    private var flipTriggeredThisFaceDown = false

    fun configure(
        shakeToSkip: Boolean,
        flipToPause: Boolean,
        playbackActive: Boolean,
    ) {
        shakeEnabled = shakeToSkip
        flipEnabled = flipToPause
        isPlaybackActive = playbackActive

        val shouldListen = accelerometer != null && playbackActive && (shakeEnabled || flipEnabled)
        if (shouldListen && !registered) {
            val registeredOk = sensorManager?.registerListener(
                this,
                accelerometer,
                SensorManager.SENSOR_DELAY_UI,
            ) == true
            registered = registeredOk
            faceDownStartMs = 0L
            flipTriggeredThisFaceDown = false
        } else if (!shouldListen && registered) {
            release()
        }
    }

    fun release() {
        if (registered) {
            runCatching { sensorManager?.unregisterListener(this) }
            registered = false
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER || !isPlaybackActive) return

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        val alpha = 0.8f
        gravityX = alpha * gravityX + (1f - alpha) * x
        gravityY = alpha * gravityY + (1f - alpha) * y
        gravityZ = alpha * gravityZ + (1f - alpha) * z

        val linearX = x - gravityX
        val linearY = y - gravityY
        val linearZ = z - gravityZ
        val linearMag = sqrt(linearX * linearX + linearY * linearY + linearZ * linearZ)

        val now = SystemClock.elapsedRealtime()
        if (shakeEnabled && linearMag > SHAKE_THRESHOLD && now - lastShakeTimestampMs > SHAKE_COOLDOWN_MS) {
            lastShakeTimestampMs = now
            onShakeToSkip()
        }

        if (flipEnabled) {
            if (z > FACE_UP_Z_THRESHOLD) {
                wasFaceUp = true
                faceDownStartMs = 0L
                flipTriggeredThisFaceDown = false
            } else if (wasFaceUp && z < FACE_DOWN_Z_THRESHOLD) {
                if (faceDownStartMs == 0L) {
                    faceDownStartMs = now
                } else if (!flipTriggeredThisFaceDown && now - faceDownStartMs >= FACE_DOWN_HOLD_MS) {
                    flipTriggeredThisFaceDown = true
                    wasFaceUp = false
                    onFlipToPause()
                }
            } else {
                faceDownStartMs = 0L
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        private const val SHAKE_THRESHOLD = 14.5f
        private const val SHAKE_COOLDOWN_MS = 1_600L
        private const val FACE_UP_Z_THRESHOLD = 5.5f
        private const val FACE_DOWN_Z_THRESHOLD = -7.5f
        private const val FACE_DOWN_HOLD_MS = 450L
    }
}
