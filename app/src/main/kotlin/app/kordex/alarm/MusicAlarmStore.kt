/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek

/**
 * Konfigurasi Alarm Lagu (satu alarm saja).
 *
 * [daysMask] adalah bitmask hari aktif: bit (DayOfWeek.value - 1), jadi Senin = bit 0
 * sampai Minggu = bit 6. Nilai 0 artinya alarm SEKALI saja (tidak berulang): berbunyi
 * pada kesempatan berikutnya lalu otomatis nonaktif.
 */
data class MusicAlarmConfig(
    val enabled: Boolean = false,
    val hour: Int = 6,
    val minute: Int = 30,
    val daysMask: Int = 0,
    val songId: String? = null,
    val songTitle: String = "",
    val songArtist: String = "",
    val fadeInEnabled: Boolean = true,
    val fadeDurationSeconds: Int = DEFAULT_FADE_DURATION_SECONDS,
) {
    val isRecurring: Boolean
        get() = daysMask != 0

    val hasSong: Boolean
        get() = !songId.isNullOrBlank()

    fun days(): Set<DayOfWeek> =
        DayOfWeek.entries
            .filter { day -> daysMask and (1 shl (day.value - 1)) != 0 }
            .toSet()

    fun withDayToggled(
        day: DayOfWeek,
        selected: Boolean,
    ): MusicAlarmConfig {
        val bit = 1 shl (day.value - 1)
        return copy(daysMask = if (selected) daysMask or bit else daysMask and bit.inv())
    }

    companion object {
        const val DEFAULT_FADE_DURATION_SECONDS = 30
    }
}

/*
 * PENTING: Alarm Lagu memakai file DataStore SENDIRI ("music_alarm"), mengikuti pola
 * DriveBackupSettingsRepository ("google_drive_backup"). Key alarm TIDAK boleh disimpan
 * di DataStore utama ("settings"): PreferenceSchemaMigration menghapus semua key yang
 * tidak terdaftar di constants/PreferenceKeys.kt, jadi konfigurasi alarm akan hilang
 * setiap aplikasi dimulai ulang bila memakai store utama.
 */
private val Context.musicAlarmDataStore by preferencesDataStore(name = "music_alarm")

/**
 * Penyimpanan konfigurasi Alarm Lagu. Sengaja dibuat tanpa Hilt (cukup Context)
 * supaya bisa dipakai dari BroadcastReceiver dan Service tanpa entry point khusus.
 */
class MusicAlarmRepository(context: Context) {
    private val appContext = context.applicationContext
    private val store = appContext.musicAlarmDataStore

    val config: Flow<MusicAlarmConfig> =
        store.data.map { preferences ->
            MusicAlarmConfig(
                enabled = preferences[ENABLED] ?: false,
                hour = (preferences[HOUR] ?: 6).coerceIn(0, 23),
                minute = (preferences[MINUTE] ?: 30).coerceIn(0, 59),
                daysMask = (preferences[DAYS_MASK] ?: 0) and ALL_DAYS_MASK,
                songId = preferences[SONG_ID]?.takeIf { it.isNotBlank() },
                songTitle = preferences[SONG_TITLE].orEmpty(),
                songArtist = preferences[SONG_ARTIST].orEmpty(),
                fadeInEnabled = preferences[FADE_IN_ENABLED] ?: true,
                fadeDurationSeconds =
                    (preferences[FADE_DURATION_SECONDS] ?: MusicAlarmConfig.DEFAULT_FADE_DURATION_SECONDS)
                        .coerceIn(MIN_FADE_DURATION_SECONDS, MAX_FADE_DURATION_SECONDS),
            )
        }

    suspend fun get(): MusicAlarmConfig = config.first()

    suspend fun save(config: MusicAlarmConfig) {
        store.edit { preferences ->
            preferences[ENABLED] = config.enabled
            preferences[HOUR] = config.hour.coerceIn(0, 23)
            preferences[MINUTE] = config.minute.coerceIn(0, 59)
            preferences[DAYS_MASK] = config.daysMask and ALL_DAYS_MASK
            val songId = config.songId?.takeIf { it.isNotBlank() }
            if (songId != null) {
                preferences[SONG_ID] = songId
                preferences[SONG_TITLE] = config.songTitle
                preferences[SONG_ARTIST] = config.songArtist
            } else {
                preferences.remove(SONG_ID)
                preferences.remove(SONG_TITLE)
                preferences.remove(SONG_ARTIST)
            }
            preferences[FADE_IN_ENABLED] = config.fadeInEnabled
            preferences[FADE_DURATION_SECONDS] =
                config.fadeDurationSeconds.coerceIn(MIN_FADE_DURATION_SECONDS, MAX_FADE_DURATION_SECONDS)
        }
    }

    suspend fun setEnabled(enabled: Boolean) {
        store.edit { preferences ->
            preferences[ENABLED] = enabled
        }
    }

    companion object {
        const val MIN_FADE_DURATION_SECONDS = 5
        const val MAX_FADE_DURATION_SECONDS = 120
        private const val ALL_DAYS_MASK = 0b1111111

        private val ENABLED = booleanPreferencesKey("music_alarm_enabled")
        private val HOUR = intPreferencesKey("music_alarm_hour")
        private val MINUTE = intPreferencesKey("music_alarm_minute")
        private val DAYS_MASK = intPreferencesKey("music_alarm_days_mask")
        private val SONG_ID = stringPreferencesKey("music_alarm_song_id")
        private val SONG_TITLE = stringPreferencesKey("music_alarm_song_title")
        private val SONG_ARTIST = stringPreferencesKey("music_alarm_song_artist")
        private val FADE_IN_ENABLED = booleanPreferencesKey("music_alarm_fade_in_enabled")
        private val FADE_DURATION_SECONDS = intPreferencesKey("music_alarm_fade_duration_seconds")
    }
}
