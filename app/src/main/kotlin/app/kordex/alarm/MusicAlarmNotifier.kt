/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.kordex.MainActivity
import app.kordex.R

/**
 * Notifikasi kecil saat Alarm Lagu berbunyi: judul lagu + aksi "Berhenti"
 * (menjeda pemutaran lewat MusicAlarmStopReceiver). Channel dibuat di sini
 * dengan teks Bahasa Indonesia, mengikuti pola MusicRecognitionNotificationManager.
 */
object MusicAlarmNotifier {
    private const val CHANNEL_ID = "music_alarm_channel"
    private const val NOTIFICATION_ID = 0x4B42 // "KB"
    private const val STOP_REQUEST_CODE = 0x4B43

    fun showFiring(
        context: Context,
        config: MusicAlarmConfig,
    ) {
        createChannel(context)
        val openAppIntent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val contentIntent =
            PendingIntent.getActivity(
                context,
                0,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val stopIntent =
            Intent(MusicAlarmStopReceiver.ACTION_STOP).apply {
                setClass(context, MusicAlarmStopReceiver::class.java)
            }
        val stopPendingIntent =
            PendingIntent.getBroadcast(
                context,
                STOP_REQUEST_CODE,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val subtitle =
            if (config.songArtist.isNotBlank()) {
                "${config.songTitle} — ${config.songArtist}"
            } else {
                config.songTitle
            }
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.music_note)
                .setContentTitle("Alarm Lagu")
                .setContentText(subtitle.ifBlank { "Waktunya bangun!" })
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(R.drawable.pause, "Berhenti", stopPendingIntent)
                .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    fun dismiss(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    private fun createChannel(context: Context) {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Alarm Lagu",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Notifikasi saat Alarm Lagu berbunyi"
                setShowBadge(true)
            }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
