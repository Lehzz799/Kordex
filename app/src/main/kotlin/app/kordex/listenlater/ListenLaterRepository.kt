/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.listenlater

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import app.kordex.db.MusicDatabase
import app.kordex.db.entities.ListenLaterEntity
import javax.inject.Inject

/**
 * Single access point for the "Dengerin Nanti" (Listen Later) list.
 *
 * The song menus (toggle entry), the collection screen and any future
 * consumer go through this repository instead of touching the DAO
 * directly — the same shape as
 * [app.kordex.favouritelyrics.FavouriteLyricsRepository].
 */
class ListenLaterRepository
    @Inject
    constructor(
        private val database: MusicDatabase,
    ) {
        /** Every saved song, most recently added first. */
        val entries: Flow<List<ListenLaterEntity>> = database.listenLaterEntries()

        /** Whether the given song is currently in the list. */
        fun isInList(songId: String): Flow<Boolean> = database.isInListenLater(songId)

        /**
         * Adds a song to the list. Adding a song that is already listed
         * moves it to the top (its `addedAt` is refreshed by the REPLACE
         * insert); it never creates a duplicate row.
         */
        suspend fun add(
            songId: String,
            title: String,
            artist: String,
            thumbnailUrl: String?,
            duration: Int,
            isLocal: Boolean,
        ) {
            database.insertListenLater(
                ListenLaterEntity(
                    songId = songId,
                    title = title,
                    artist = artist,
                    thumbnailUrl = thumbnailUrl,
                    duration = duration,
                    isLocal = isLocal,
                ),
            )
        }

        suspend fun remove(songId: String) {
            database.deleteListenLater(songId)
        }

        suspend fun clearAll() {
            database.clearListenLater()
        }

        /**
         * Toggles a song's membership of the list.
         *
         * @return true when the song is in the list after the call, false
         * when it was removed.
         */
        suspend fun toggle(
            songId: String,
            title: String,
            artist: String,
            thumbnailUrl: String?,
            duration: Int,
            isLocal: Boolean,
        ): Boolean =
            if (isInList(songId).first()) {
                remove(songId)
                false
            } else {
                add(
                    songId = songId,
                    title = title,
                    artist = artist,
                    thumbnailUrl = thumbnailUrl,
                    duration = duration,
                    isLocal = isLocal,
                )
                true
            }
    }
