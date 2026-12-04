/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One song saved to the "Dengerin Nanti" (Listen Later) list — Kordex
 * item 10.
 *
 * [songId] is the primary key, so a song can only ever appear once:
 * re-adding an already listed song is a REPLACE insert that refreshes
 * [addedAt], i.e. it moves the song back to the top of the list instead
 * of creating a duplicate.
 *
 * Ordering is by [addedAt] only (newest first on the screen, the same
 * convention as [FavouriteLyricLineEntity.createdAt]); there is no manual
 * reordering, so no explicit position column is needed.
 *
 * Title/artist/thumbnail/duration are denormalised onto the row — the
 * same call [FavouriteLyricLineEntity] made — so the collection screen
 * can render and play the entry even when the song itself is not (or no
 * longer) present in the `song` table, e.g. an online song that was
 * saved straight from search results and never added to the library.
 * [isLocal] is kept so playback metadata stays truthful for local files.
 *
 * This is deliberately NOT backed by a playlist: no [PlaylistEntity],
 * no name, no [PlaylistSongMap] — it is a single fixed list.
 */
@Immutable
@Entity(
    tableName = "listen_later",
)
data class ListenLaterEntity(
    @PrimaryKey val songId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String? = null,
    val duration: Int = -1, // in seconds, -1 when unknown (SongEntity convention)
    val isLocal: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
) {
    /**
     * Rebuilds the [Song] the existing song UI components (SongListItem,
     * Song.toMediaItem) consume, from the denormalised columns. The
     * artist string is kept as a single synthetic artist row: the
     * original artist ids are not stored, and every consumer only reads
     * artist names for display / media metadata.
     */
    fun toSong(): Song =
        Song(
            song =
                SongEntity(
                    id = songId,
                    title = title,
                    duration = duration,
                    thumbnailUrl = thumbnailUrl,
                    isLocal = isLocal,
                ),
            artists =
                if (artist.isBlank()) {
                    emptyList()
                } else {
                    listOf(ArtistEntity(id = "", name = artist))
                },
        )
}
