/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.favouritelyrics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import app.kordex.db.entities.FavouriteLyricLineEntity
import javax.inject.Inject

@HiltViewModel
class FavouriteLyricsViewModel
    @Inject
    constructor(
        private val repository: FavouriteLyricsRepository,
    ) : ViewModel() {
        /** Every pinned line, newest pin first. */
        val pinnedLines: StateFlow<List<FavouriteLyricLineEntity>> =
            repository.pinnedLines.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

        fun togglePin(
            songId: String,
            songTitle: String,
            songArtist: String,
            lineText: String,
            lineStartMs: Long,
        ) {
            viewModelScope.launch {
                repository.toggle(
                    songId = songId,
                    songTitle = songTitle,
                    songArtist = songArtist,
                    lineText = lineText,
                    lineStartMs = lineStartMs,
                )
            }
        }

        fun unpin(line: FavouriteLyricLineEntity) {
            viewModelScope.launch {
                repository.unpinById(line.id)
            }
        }
    }
