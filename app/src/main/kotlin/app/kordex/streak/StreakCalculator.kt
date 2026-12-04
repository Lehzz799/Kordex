/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.streak

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Visual state of the streak fire mascot on the Home streak card.
 */
enum class StreakMascotState {
    /** Listened today: full colour, gentle bob + slight scale flicker. */
    BURNING,

    /** Not yet listened today but the streak is still alive: desaturated + dimmed, slower/smaller bob. */
    DIM,

    /** Listened today and the current streak landed exactly on a milestone (7 / 30 / 100 days). */
    CELEBRATING,

    /** No current streak: grayscale, faded, no motion. */
    OUT,
}

/**
 * One day of the current week (Monday-start) on the streak card.
 */
data class StreakDay(
    val date: LocalDate,
    val listened: Boolean,
    val isToday: Boolean,
) {
    val dayOfWeek: DayOfWeek
        get() = date.dayOfWeek
}

/**
 * Immutable snapshot of everything the Home streak card renders.
 */
data class StreakState(
    val currentStreak: Int,
    val bestStreak: Int,
    val listenedToday: Boolean,
    /** The 7 days of the current week, Monday first. */
    val week: List<StreakDay>,
    val mascotState: StreakMascotState,
)

/**
 * Pure streak maths over the set of local calendar days that contain at least
 * one genuine listen-history play (see StreakRepository for the play
 * definition). Kept free of Android/Room types so the semantics are easy to
 * audit:
 *
 * - A streak is a run of consecutive local days each with >= 1 genuine play.
 * - The current streak ends today when today has a play; otherwise it ends
 *   yesterday when yesterday has a play (today is still pending and must not
 *   zero the streak); otherwise the current streak is 0.
 * - The best streak is the longest run over all recorded days.
 * - The week row is the Monday-start week containing today, matching the
 *   History screen's week definition (HistoryViewModel: `today.with(MONDAY)`).
 */
object StreakCalculator {
    /** Current-streak values that trigger the CELEBRATING mascot state on the day they are reached. */
    val MILESTONE_DAYS: Set<Int> = setOf(7, 30, 100)

    fun compute(
        playDays: Set<LocalDate>,
        today: LocalDate,
    ): StreakState {
        val listenedToday = today in playDays

        val currentStreak = computeCurrentStreak(playDays, today, listenedToday)
        val bestStreak = computeBestStreak(playDays)

        val monday = today.with(DayOfWeek.MONDAY)
        val week =
            (0..6).map { offset ->
                val date = monday.plusDays(offset.toLong())
                StreakDay(
                    date = date,
                    listened = date in playDays,
                    isToday = date == today,
                )
            }

        val mascotState =
            when {
                currentStreak == 0 -> StreakMascotState.OUT
                listenedToday && currentStreak in MILESTONE_DAYS -> StreakMascotState.CELEBRATING
                listenedToday -> StreakMascotState.BURNING
                else -> StreakMascotState.DIM
            }

        return StreakState(
            currentStreak = currentStreak,
            bestStreak = bestStreak,
            listenedToday = listenedToday,
            week = week,
            mascotState = mascotState,
        )
    }

    private fun computeCurrentStreak(
        playDays: Set<LocalDate>,
        today: LocalDate,
        listenedToday: Boolean,
    ): Int {
        var cursor =
            when {
                listenedToday -> today
                today.minusDays(1) in playDays -> today.minusDays(1)
                else -> return 0
            }
        var streak = 0
        while (cursor in playDays) {
            streak++
            cursor = cursor.minusDays(1)
        }
        return streak
    }

    private fun computeBestStreak(playDays: Set<LocalDate>): Int {
        var best = 0
        var run = 0
        var previous: LocalDate? = null
        for (day in playDays.sorted()) {
            run =
                if (previous?.plusDays(1) == day) {
                    run + 1
                } else {
                    1
                }
            if (run > best) best = run
            previous = day
        }
        return best
    }
}
