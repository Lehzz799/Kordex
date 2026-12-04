/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.listenlater

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import app.kordex.db.entities.ListenLaterEntity
import javax.inject.Inject

@HiltViewModel
class ListenLaterViewModel
    @Inject
    constructor(
        private val repository: ListenLaterRepository,
    ) : ViewModel() {
        /** Every saved song, most recently added first. */
        val entries: StateFlow<List<ListenLaterEntity>> =
            repository.entries.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList(),
            )

        fun remove(entry: ListenLaterEntity) {
            viewModelScope.launch {
                repository.remove(entry.songId)
            }
        }

        fun clearAll() {
            viewModelScope.launch {
                repository.clearAll()
            }
        }
    }
