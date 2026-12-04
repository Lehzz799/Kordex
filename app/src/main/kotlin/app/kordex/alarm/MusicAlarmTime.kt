/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val IndonesianLocale = Locale.forLanguageTag("id-ID")
private val TimeFormatter = DateTimeFormatter.ofPattern("HH:mm", IndonesianLocale)
private val WeekdayFormatter = DateTimeFormatter.ofPattern("EEEE", IndonesianLocale)

/**
 * Menghitung waktu berbunyi berikutnya (LocalDateTime) untuk konfigurasi ini.
 *
 * - Tanpa hari dipilih (sekali saja): hari ini pada jam alarm bila masih di masa depan,
 *   kalau sudah lewat berarti besok.
 * - Dengan hari dipilih (berulang): tanggal terdekat (mulai hari ini, maksimal +7 hari)
 *   yang harinya aktif dan jamnya masih di masa depan.
 */
fun MusicAlarmConfig.nextOccurrence(now: LocalDateTime = LocalDateTime.now()): LocalDateTime {
    val todayAtAlarm = now.toLocalDate().atTime(hour, minute)
    val activeDays = days()
    if (activeDays.isEmpty()) {
        return if (todayAtAlarm.isAfter(now)) todayAtAlarm else todayAtAlarm.plusDays(1)
    }
    for (offset in 0..7) {
        val candidate = todayAtAlarm.plusDays(offset.toLong())
        if (candidate.dayOfWeek in activeDays && candidate.isAfter(now)) {
            return candidate
        }
    }
    // Tidak mungkin tercapai (selalu ada hari aktif dalam rentang 8 hari), fallback aman.
    return todayAtAlarm.plusDays(1)
}

fun MusicAlarmConfig.nextOccurrenceMillis(now: LocalDateTime = LocalDateTime.now()): Long =
    nextOccurrence(now)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

/**
 * Ringkasan ramah pengguna, contoh: "Hari ini, 06:30", "Besok, 06:30", "Senin, 06:30".
 */
fun MusicAlarmConfig.nextAlarmSummary(now: LocalDateTime = LocalDateTime.now()): String {
    val next = nextOccurrence(now)
    val time = next.format(TimeFormatter)
    return when (next.toLocalDate()) {
        now.toLocalDate() -> "Hari ini, $time"
        now.toLocalDate().plusDays(1) -> "Besok, $time"
        else -> "${next.format(WeekdayFormatter)}, $time"
    }
}

/** Format jam alarm tersimpan, contoh: "06:30". */
fun MusicAlarmConfig.formattedTime(): String = "%02d:%02d".format(hour, minute)
