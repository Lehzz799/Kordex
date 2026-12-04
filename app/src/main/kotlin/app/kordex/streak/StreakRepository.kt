/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.streak

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import app.kordex.db.MusicDatabase
import java.time.LocalDate
import javax.inject.Inject

/**
 * Feeds the listening streak from the existing listen-history `event` table.
 * No new tables and no new preferences: everything derives from the history
 * the app already records.
 *
 * Genuine-play definition (identical to History / ListeningStats): an `event`
 * row exists for the day. Rows are only inserted by MusicService after a play
 * passes the history duration threshold (`historyThresholdMs()`, the
 * user-configurable HistoryDuration preference, default 30 s, min 5 s), and
 * their `playTime` is then kept up to date via `updateEventPlayTime`. A day
 * therefore counts exactly when History would show a play on that day.
 */
class StreakRepository
    @Inject
    constructor(
        private val database: MusicDatabase,
    ) {
        /**
         * Live streak snapshot. Emits whenever the set of play days changes;
         * the reference day is the device-local [LocalDate.now] at collection
         * time, so a day rollover is picked up on the next collection /
         * recomposition of the Home card.
         */
        fun streakState(today: LocalDate = LocalDate.now()): Flow<StreakState> =
            database
                .streakPlayDays()
                .map { dayStrings -> StreakCalculator.compute(dayStrings.toPlayDays(), today) }
                .distinctUntilChanged()

        /** One-shot snapshot of the current streak. */
        suspend fun snapshot(today: LocalDate = LocalDate.now()): StreakState = streakState(today).first()

        private fun List<String>.toPlayDays(): Set<LocalDate> =
            mapNotNullTo(HashSet(size)) { dayString ->
                runCatching { LocalDate.parse(dayString) }.getOrNull()
            }
    }
