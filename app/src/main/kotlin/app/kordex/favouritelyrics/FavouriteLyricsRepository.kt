/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.favouritelyrics

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import app.kordex.db.MusicDatabase
import app.kordex.db.entities.FavouriteLyricLineEntity
import javax.inject.Inject

/**
 * Single access point for pinned lyric lines ("Baris Lirik Favorit").
 *
 * The lyrics UI (pin/unpin + pinned indicators), the collection screen and
 * any future consumer — e.g. the Video Lyrics studio offering pinned lines
 * as a starting selection — all go through this repository instead of
 * touching the DAO directly.
 */
class FavouriteLyricsRepository
    @Inject
    constructor(
        private val database: MusicDatabase,
    ) {
        /** Every pinned line, newest pin first. */
        val pinnedLines: Flow<List<FavouriteLyricLineEntity>> = database.favouriteLyricLines()

        /** Pinned lines of one song, in song order. */
        fun pinnedLinesForSong(songId: String): Flow<List<FavouriteLyricLineEntity>> =
            database.favouriteLyricLinesForSong(songId)

        /** Whether the given line of the given song is currently pinned. */
        fun isPinned(
            songId: String,
            lineStartMs: Long,
        ): Flow<Boolean> = database.isFavouriteLyricLinePinned(songId, lineStartMs)

        suspend fun pin(
            songId: String,
            songTitle: String,
            songArtist: String,
            lineText: String,
            lineStartMs: Long,
        ) {
            database.insertFavouriteLyricLine(
                FavouriteLyricLineEntity(
                    songId = songId,
                    songTitle = songTitle,
                    songArtist = songArtist,
                    lineText = lineText,
                    lineStartMs = lineStartMs,
                ),
            )
        }

        suspend fun unpin(
            songId: String,
            lineStartMs: Long,
        ) {
            database.deleteFavouriteLyricLine(songId, lineStartMs)
        }

        suspend fun unpinById(id: Long) {
            database.deleteFavouriteLyricLineById(id)
        }

        /**
         * Toggles the pin for a line.
         *
         * @return true when the line is pinned after the call, false when it
         * was unpinned.
         */
        suspend fun toggle(
            songId: String,
            songTitle: String,
            songArtist: String,
            lineText: String,
            lineStartMs: Long,
        ): Boolean =
            if (isPinned(songId, lineStartMs).first()) {
                unpin(songId, lineStartMs)
                false
            } else {
                pin(songId, songTitle, songArtist, lineText, lineStartMs)
                true
            }
    }
