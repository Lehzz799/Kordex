/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * Penjadwalan Alarm Lagu dengan AlarmManager.
 *
 * Kebijakan exact/inexact:
 * - Bila izin alarm exact tersedia (API 31+: [AlarmManager.canScheduleExactAlarms]),
 *   pakai setExactAndAllowWhileIdle supaya alarm berbunyi tepat waktu walau Doze.
 * - Bila tidak tersedia (atau setExact melempar SecurityException), fallback ke
 *   setAndAllowWhileIdle (inexact) — alarm tetap berbunyi, hanya bisa bergeser
 *   mengikuti jendela Doze. UI menampilkan catatan + tombol ke pengaturan izin;
 *   izin TIDAK pernah diminta otomatis dari sini.
 */
object MusicAlarmScheduler {
    const val ACTION_FIRE = "app.kordex.alarm.ACTION_FIRE"

    private const val REQUEST_CODE = 0x4B41 // "KA"
    private const val TAG = "MusicAlarmScheduler"

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    /** Jadwalkan (atau jadwalkan ulang) alarm sesuai konfigurasi. No-op bila nonaktif / belum ada lagu. */
    fun schedule(
        context: Context,
        config: MusicAlarmConfig,
    ) {
        if (!config.enabled || !config.hasSong) {
            cancel(context)
            return
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAtMillis = config.nextOccurrenceMillis()
        val pendingIntent = firePendingIntent(context)
        val exactScheduled =
            if (canScheduleExactAlarms(context)) {
                runCatching {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAtMillis,
                        pendingIntent,
                    )
                    true
                }.getOrElse { error ->
                    Log.w(TAG, "setExactAndAllowWhileIdle gagal, fallback inexact", error)
                    false
                }
            } else {
                false
            }
        if (!exactScheduled) {
            runCatching {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent,
                )
            }.onFailure { error ->
                Log.e(TAG, "setAndAllowWhileIdle gagal", error)
            }
        }
    }

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { alarmManager.cancel(firePendingIntent(context)) }
    }

    private fun firePendingIntent(context: Context): PendingIntent {
        val intent =
            Intent(ACTION_FIRE).apply {
                setClass(context, MusicAlarmReceiver::class.java)
            }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
