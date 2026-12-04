/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.playback

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * A-B Loop (Item 8): repeat playback between two user-chosen positions of the
 * currently playing song.
 *
 * This file owns three things:
 *  1. [ABLoopState] / [ABLoopStateHolder] — the in-memory, process-wide state
 *     shared by the UI (PlayerMenu) and [MusicService]. Modelled on
 *     `app.kordex.overlay.KordexOverlayStateHolder`: a plain `object` with a
 *     [StateFlow] and small mutator functions, no Android dependencies.
 *  2. [ABLoopKeys] — the DataStore preference keys for persistence. They live
 *     here (not in `constants/PreferenceKeys.kt`) because that file is owned
 *     by another change.
 *  3. [ABLoopStore] — per-song persistence.
 *
 * Persistence deliberately uses its OWN preferences DataStore file
 * ("kordex_ab_loop", the same pattern as DriveBackupSettingsRepository's
 * "google_drive_backup" store) instead of the shared "settings" store:
 * `PreferenceSchemaMigration` strips every key from the "settings" store that
 * is not registered in `DeclaredPreferenceTypes`, and that registry can only
 * be extended from inside `PreferenceKeys.kt`. A key written to "settings"
 * from here would be silently deleted on the next cold start.
 *
 * Stored format: one string-set entry per song, `"<aMs>:<bMs>:<songId>"`.
 * The two numeric fields come first so a song id may itself contain ':' or
 * '=' (local songs use content:// URIs as ids) without breaking parsing —
 * decoding splits on ':' with a limit of 3 and treats the remainder as the id.
 */
data class ABLoopState(
    val songId: String? = null,
    val pointAMs: Long? = null,
    val pointBMs: Long? = null,
) {
    /** A loop only runs when both points exist and B is far enough after A. */
    val isActive: Boolean
        get() {
            val a = pointAMs ?: return false
            val b = pointBMs ?: return false
            return songId != null && b - a >= ABLoopStateHolder.MIN_LOOP_LENGTH_MS
        }

    val hasPointA: Boolean
        get() = songId != null && pointAMs != null
}

enum class SetPointBResult {
    /** B was accepted; the loop is now active. */
    SET,

    /** No A point for this song yet — the user must set A first. */
    NO_POINT_A,

    /** B was not more than [ABLoopStateHolder.MIN_LOOP_LENGTH_MS] after A; state unchanged. */
    TOO_CLOSE_TO_A,
}

object ABLoopStateHolder {
    /** Minimum distance between A and B; shorter loops are rejected as accidental taps. */
    const val MIN_LOOP_LENGTH_MS = 500L

    private val _state = MutableStateFlow(ABLoopState())
    val state: StateFlow<ABLoopState> = _state.asStateFlow()

    /**
     * Replaces the state for a newly current song. Called by [MusicService] on
     * every track change with the points restored from [ABLoopStore] for that
     * song (or nulls when the song has none), and by the menu after it mutates
     * points so the holder always mirrors what is persisted.
     */
    fun setForSong(
        songId: String?,
        pointAMs: Long?,
        pointBMs: Long?,
    ) {
        val validPair =
            if (pointAMs != null && pointBMs != null && pointBMs - pointAMs >= MIN_LOOP_LENGTH_MS) {
                pointAMs to pointBMs
            } else {
                null
            }
        _state.value =
            ABLoopState(
                songId = songId,
                pointAMs = validPair?.first ?: pointAMs,
                pointBMs = validPair?.second,
            )
    }

    /**
     * Sets A for [songId]. If an existing B would no longer be far enough
     * after the new A, B is dropped (the loop becomes inactive, A-only) and
     * the caller is told via the return value so it can remove the persisted
     * pair.
     *
     * @return true when a previously valid B had to be dropped.
     */
    fun setPointA(
        songId: String,
        positionMs: Long,
    ): Boolean {
        var droppedB = false
        _state.update { current ->
            val sameSong = current.songId == songId
            val existingB = if (sameSong) current.pointBMs else null
            val keepB = existingB != null && existingB - positionMs >= MIN_LOOP_LENGTH_MS
            droppedB = existingB != null && !keepB
            ABLoopState(
                songId = songId,
                pointAMs = positionMs.coerceAtLeast(0L),
                pointBMs = if (keepB) existingB else null,
            )
        }
        return droppedB
    }

    /** Sets B for [songId]; see [SetPointBResult] for the rejection cases. */
    fun setPointB(
        songId: String,
        positionMs: Long,
    ): SetPointBResult {
        var result = SetPointBResult.NO_POINT_A
        _state.update { current ->
            val a = if (current.songId == songId) current.pointAMs else null
            when {
                a == null -> {
                    result = SetPointBResult.NO_POINT_A
                    current
                }

                positionMs - a < MIN_LOOP_LENGTH_MS -> {
                    result = SetPointBResult.TOO_CLOSE_TO_A
                    current
                }

                else -> {
                    result = SetPointBResult.SET
                    current.copy(pointBMs = positionMs)
                }
            }
        }
        return result
    }

    /** Clears A and B. The song id is kept so the UI can still offer "Atur Titik A". */
    fun clear() {
        _state.update { current -> current.copy(pointAMs = null, pointBMs = null) }
    }
}

object ABLoopKeys {
    /** String set of `"<aMs>:<bMs>:<songId>"` entries, one per song. */
    val Points = stringSetPreferencesKey("ab_loop_points")
}

private val Context.abLoopDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kordex_ab_loop",
)

object ABLoopStore {
    private fun encode(
        songId: String,
        pointAMs: Long,
        pointBMs: Long,
    ): String = "$pointAMs:$pointBMs:$songId"

    private fun decode(entry: String): Triple<String, Long, Long>? {
        val parts = entry.split(":", limit = 3)
        if (parts.size != 3) return null
        val a = parts[0].toLongOrNull() ?: return null
        val b = parts[1].toLongOrNull() ?: return null
        val songId = parts[2].takeIf { it.isNotEmpty() } ?: return null
        if (a < 0L || b - a < ABLoopStateHolder.MIN_LOOP_LENGTH_MS) return null
        return Triple(songId, a, b)
    }

    private fun Preferences.decodedPoints(): Map<String, Pair<Long, Long>> =
        this[ABLoopKeys.Points]
            .orEmpty()
            .mapNotNull(::decode)
            .associate { (songId, a, b) -> songId to (a to b) }

    /** All persisted points, keyed by song id. Collected by nothing yet; kept for debugging/future UI. */
    fun pointsFlow(context: Context): Flow<Map<String, Pair<Long, Long>>> =
        context.abLoopDataStore.data.map { preferences -> preferences.decodedPoints() }

    /** The persisted (A, B) pair for [songId], or null when the song has none. */
    suspend fun load(
        context: Context,
        songId: String,
    ): Pair<Long, Long>? = context.abLoopDataStore.data.first().decodedPoints()[songId]

    /** Persists (or replaces) the pair for [songId]. */
    suspend fun save(
        context: Context,
        songId: String,
        pointAMs: Long,
        pointBMs: Long,
    ) {
        context.abLoopDataStore.edit { preferences ->
            val kept =
                preferences[ABLoopKeys.Points]
                    .orEmpty()
                    .filterNot { entry -> decode(entry)?.first == songId }
            preferences[ABLoopKeys.Points] = (kept + encode(songId, pointAMs, pointBMs)).toSet()
        }
    }

    /** Removes the persisted pair for [songId], if any. */
    suspend fun remove(
        context: Context,
        songId: String,
    ) {
        context.abLoopDataStore.edit { preferences ->
            val current = preferences[ABLoopKeys.Points].orEmpty()
            val kept = current.filterNot { entry -> decode(entry)?.first == songId }
            if (kept.size != current.size) {
                preferences[ABLoopKeys.Points] = kept.toSet()
            }
        }
    }
}
