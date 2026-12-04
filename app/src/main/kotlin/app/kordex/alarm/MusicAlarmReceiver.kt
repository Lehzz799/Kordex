/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.kordex.playback.MusicService
import app.kordex.widget.WidgetServiceActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val alarmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private const val TAG = "MusicAlarmReceiver"

/**
 * Jalur mulai-putar yang dipakai Alarm Lagu: PERSIS jalur widget.
 *
 * MusicWidgetActions mengirim Intent ber-action WidgetServiceActions.PLAY_SONG
 * (+ extra EXTRA_MEDIA_ID berisi id lagu) ke MusicService lewat startService;
 * MusicService.onStartCommand meneruskannya ke playWidgetSong(), yang memutar
 * lagu dari database (lagu lokal sebagai antrean tunggal, lagu YouTube sebagai
 * radio). Alarm memakai ulang jalur ini tanpa mengubah MusicService sama sekali.
 *
 * Catatan perilaku bawaan jalur ini: bila lagu yang sama sedang menjadi item
 * aktif, PLAY_SONG berperilaku toggle play/pause (sama seperti ketukan widget).
 */
internal fun startAlarmSongPlayback(
    context: Context,
    songId: String,
) {
    val intent =
        Intent(WidgetServiceActions.PLAY_SONG).apply {
            setClass(context, MusicService::class.java)
            putExtra(WidgetServiceActions.EXTRA_MEDIA_ID, songId)
        }
    runCatching { context.startService(intent) }
        .onFailure { error -> Log.e(TAG, "Gagal memulai MusicService untuk alarm", error) }
}

/** Mengirim perintah toggle play/pause yang sama dengan widget (dipakai aksi "Berhenti"). */
internal fun sendAlarmPauseToggle(context: Context) {
    val intent =
        Intent(WidgetServiceActions.PLAY_PAUSE).apply {
            setClass(context, MusicService::class.java)
        }
    runCatching { context.startService(intent) }
        .onFailure { error -> Log.e(TAG, "Gagal mengirim perintah jeda alarm", error) }
}

/**
 * Penerima alarm dari AlarmManager. Urutan saat berbunyi:
 * 1. Baca konfigurasi; abaikan bila nonaktif / belum ada lagu.
 * 2. Mulai fade-in (bila aktif) SEBELUM playback, supaya volume sudah rendah
 *    saat lagu mulai terdengar.
 * 3. Putar lagu pilihan lewat jalur widget PLAY_SONG ke MusicService.
 * 4. Tampilkan notifikasi alarm (dengan aksi Berhenti).
 * 5. Jadwalkan ulang: berulang → kesempatan berikutnya; sekali saja → nonaktifkan.
 */
class MusicAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != MusicAlarmScheduler.ACTION_FIRE) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        alarmScope.launch {
            try {
                val repository = MusicAlarmRepository(appContext)
                val config = repository.get()
                if (!config.enabled || !config.hasSong) return@launch
                if (config.fadeInEnabled) {
                    MusicAlarmFadeService.startRamp(appContext, config.fadeDurationSeconds)
                }
                startAlarmSongPlayback(appContext, config.songId!!)
                MusicAlarmNotifier.showFiring(appContext, config)
                if (config.isRecurring) {
                    MusicAlarmScheduler.schedule(appContext, config)
                } else {
                    // Alarm sekali saja: matikan setelah berbunyi.
                    repository.setEnabled(false)
                }
            } catch (error: Exception) {
                Log.e(TAG, "Alarm Lagu gagal diproses", error)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Aksi "Berhenti" pada notifikasi alarm: hentikan fade (volume dikembalikan),
 * jeda pemutaran, lalu hilangkan notifikasi alarm.
 *
 * MusicService tidak menyediakan perintah "stop" khusus; perintah yang ada dan
 * dipakai widget adalah PLAY_PAUSE (toggle). Karena aksi ini hanya tampil saat
 * alarm baru berbunyi (lagu sedang diputar/dimuat), toggle di sini berarti jeda.
 */
class MusicAlarmStopReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != ACTION_STOP) return
        val appContext = context.applicationContext
        MusicAlarmFadeService.stopRamp(appContext)
        sendAlarmPauseToggle(appContext)
        MusicAlarmNotifier.dismiss(appContext)
    }

    companion object {
        const val ACTION_STOP = "app.kordex.alarm.ACTION_STOP"
    }
}
