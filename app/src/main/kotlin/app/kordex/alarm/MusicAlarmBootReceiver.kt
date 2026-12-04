/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val bootScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * AlarmManager menghapus semua alarm saat perangkat mati/reboot, jadi alarm yang
 * aktif dijadwalkan ulang setelah BOOT_COMPLETED — memakai logika exact/inexact
 * yang sama dengan MusicAlarmScheduler.
 */
class MusicAlarmBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        bootScope.launch {
            try {
                val config = MusicAlarmRepository(appContext).get()
                if (config.enabled && config.hasSong) {
                    MusicAlarmScheduler.schedule(appContext, config)
                }
            } catch (error: Exception) {
                Log.e("MusicAlarmBootReceiver", "Gagal menjadwalkan ulang alarm setelah boot", error)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
