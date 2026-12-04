/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One pinned ("favourite") lyric line — Kordex "Baris Lirik Favorit".
 *
 * A pin is identified by the song plus the line's start time, which is
 * exactly the timestamp the lyrics UI seeks to on tap, so the
 * (songId, lineStartMs) pair is unique: toggling a line can never create
 * duplicate rows for the same line.
 *
 * Song title/artist and the line text are denormalised onto the row so the
 * collection screen can render (and keep making sense) even when the song
 * itself is not in the local library.
 */
@Immutable
@Entity(
    tableName = "favourite_lyric_lines",
    indices = [
        Index(value = ["songId", "lineStartMs"], unique = true),
    ],
)
data class FavouriteLyricLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: String,
    val songTitle: String,
    val songArtist: String,
    val lineText: String,
    val lineStartMs: Long,
    val createdAt: Long = System.currentTimeMillis(),
)
