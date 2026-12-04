/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Komponen kecil khusus fade-in Alarm Lagu.
 *
 * Kenapa service terpisah: BroadcastReceiver tidak bisa hidup selama durasi fade
 * (maksimal 120 detik), sedangkan volume yang dikontrol UI pemutar adalah volume
 * stream musik perangkat (AudioManager.STREAM_MUSIC — sama seperti
 * DeviceMusicVolumeController di Player.kt). Service ini:
 *
 * 1. Menyimpan volume musik pengguna saat alarm berbunyi.
 * 2. Menurunkan volume ke minimum, lalu menaikkannya kembali secara halus
 *    ke volume tersimpan selama durasi fade.
 * 3. Mengembalikan volume ke nilai tersimpan bila fade dihentikan di tengah
 *    (aksi "Berhenti" pada notifikasi) atau service dihancurkan saat ramp berjalan.
 *
 * Service ini BUKAN foreground service dan tidak memutar audio; ia hanya mengatur
 * volume selama MusicService memutar lagu alarm. Bila startService gagal (batasan
 * background), tidak ada volume yang diubah — lagu tetap berbunyi dengan volume normal.
 */
class MusicAlarmFadeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var rampJob: Job? = null

    @Volatile
    private var targetVolume: Int = NO_TARGET

    @Volatile
    private var ramping: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_START_RAMP -> {
                val durationSeconds =
                    intent.getIntExtra(EXTRA_DURATION_SECONDS, MusicAlarmConfig.DEFAULT_FADE_DURATION_SECONDS)
                startRamp(durationSeconds)
            }

            ACTION_STOP_RAMP -> {
                rampJob?.cancel()
                rampJob = null
                restoreTargetVolume()
                stopSelf()
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Jangan biarkan volume tertinggal di posisi rendah bila service mati di tengah ramp.
        if (ramping) restoreTargetVolume()
        rampJob?.cancel()
        super.onDestroy()
    }

    private fun startRamp(durationSeconds: Int) {
        val audioManager = getSystemService<AudioManager>() ?: run {
            stopSelf()
            return
        }
        val minVolume = minStreamVolume(audioManager)
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (currentVolume <= minVolume) {
            // Volume sudah minimum/nol: tidak ada yang perlu di-fade.
            stopSelf()
            return
        }
        targetVolume = currentVolume
        ramping = true
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, minVolume, 0)
        }
        rampJob?.cancel()
        rampJob =
            scope.launch {
                val durationMillis = durationSeconds.coerceAtLeast(1) * 1000L
                val stepMillis = 250L
                var elapsed = 0L
                while (elapsed < durationMillis) {
                    delay(stepMillis)
                    elapsed += stepMillis
                    val fraction = (elapsed.toFloat() / durationMillis.toFloat()).coerceIn(0f, 1f)
                    val volume =
                        (minVolume + (targetVolume - minVolume) * fraction)
                            .roundToInt()
                            .coerceIn(minVolume, targetVolume)
                    runCatching {
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
                    }
                }
                restoreTargetVolume()
                ramping = false
                stopSelf()
            }
    }

    private fun restoreTargetVolume() {
        val target = targetVolume
        if (target == NO_TARGET) return
        targetVolume = NO_TARGET
        val audioManager = getSystemService<AudioManager>() ?: return
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    private fun minStreamVolume(audioManager: AudioManager): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audioManager.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        } else {
            0
        }

    companion object {
        const val ACTION_START_RAMP = "app.kordex.alarm.ACTION_START_FADE_RAMP"
        const val ACTION_STOP_RAMP = "app.kordex.alarm.ACTION_STOP_FADE_RAMP"

        private const val EXTRA_DURATION_SECONDS = "app.kordex.alarm.extra.FADE_DURATION_SECONDS"
        private const val NO_TARGET = -1
        private const val TAG = "MusicAlarmFadeService"

        /** Minta fade-in dimulai. Kegagalan start diabaikan: playback tetap berjalan normal. */
        fun startRamp(
            context: Context,
            durationSeconds: Int,
        ) {
            val intent =
                Intent(ACTION_START_RAMP).apply {
                    setClass(context, MusicAlarmFadeService::class.java)
                    putExtra(EXTRA_DURATION_SECONDS, durationSeconds)
                }
            runCatching { context.startService(intent) }
                .onFailure { error -> Log.w(TAG, "Fade service tidak bisa dimulai", error) }
        }

        /** Hentikan fade dan kembalikan volume pengguna. Aman dipanggil walau service tidak berjalan. */
        fun stopRamp(context: Context) {
            val intent =
                Intent(ACTION_STOP_RAMP).apply {
                    setClass(context, MusicAlarmFadeService::class.java)
                }
            // Bila service belum berjalan, startService akan membuatnya lalu ia langsung
            // berhenti sendiri tanpa menyentuh volume (tidak ada target tersimpan).
            runCatching { context.startService(intent) }
                .onFailure { error -> Log.w(TAG, "Fade service tidak bisa dihentikan", error) }
        }
    }
}
