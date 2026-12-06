/*
 * Kordex — Poster Foto (Photo Poster)
 *
 * Bridges Kordex's song models to the poster engine's [PosterSong]
 * (adapted from Auvalys, GPLv3) and holds the studio flow's song-count
 * rules. The studio is opened from a playlist and needs 3..5 songs —
 * Jane's rule for Kordex posters (the engine itself allows 1..5).
 */

package app.kordex.photoposter

import app.kordex.db.entities.Song
import app.kordex.models.MediaMetadata

/** Minimum songs a Kordex poster project may hold (picker + editor rule). */
const val POSTER_MIN_SONGS: Int = 3

/** Maximum songs a Kordex poster project may hold (the engine's [MAX_SONGS]). */
const val POSTER_MAX_SONGS: Int = MAX_SONGS

/** Builds a poster [PosterSong] from the Room-backed [Song] relation model. */
fun Song.toPosterSong(): PosterSong =
    PosterSong(
        id = song.id,
        title = song.title,
        artist = artists.joinToString { it.name },
        coverUrl = song.thumbnailUrl,
        durationSec = song.duration.takeIf { it > 0 },
    )

/** Builds a poster [PosterSong] from the Now Playing metadata model. */
fun MediaMetadata.toPosterSong(): PosterSong =
    PosterSong(
        id = id,
        title = title,
        artist = artists.joinToString { it.name },
        coverUrl = thumbnailUrl,
        durationSec = duration.takeIf { it > 0 },
    )
