/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.listenlater

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.kordex.LocalPlayerConnection
import app.kordex.R
import app.kordex.db.entities.ListenLaterEntity
import app.kordex.db.entities.Song
import app.kordex.extensions.toMediaItem
import app.kordex.extensions.togglePlayPause
import app.kordex.models.MediaMetadata
import app.kordex.playback.queues.ListQueue
import app.kordex.ui.component.IconButton
import app.kordex.ui.component.SongListItem
import app.kordex.ui.utils.backToMain

/** Route of the "Dengerin Nanti" (Listen Later) collection screen. */
const val ListenLaterRoute = "listen_later"

private const val ListenLaterQueueTitle = "Dengerin Nanti"

/**
 * The fixed "Dengerin Nanti" list: songs the user saved from a song menu
 * to listen to later, most recently added first. Not a playlist — there
 * is no name and nothing to share; it is one personal list.
 *
 * Playback uses the one path the library / local collection screens use
 * for mixed online + local songs: every entry becomes a
 * [app.kordex.db.entities.Song] (see [ListenLaterEntity.toSong]) and the
 * whole list is queued as a [ListQueue] of `Song.toMediaItem()` items —
 * local entries resolve through their local media id, YouTube entries
 * through their video id, both inside MusicService. Tapping a row starts
 * the queue at that row; "Putar Semua" starts at the top, "Acak" queues
 * a shuffled copy.
 *
 * A row can be removed by swiping it away (the [SwipeToDismissBox]
 * idiom of the favourite-lyric-lines screen) or via its close button,
 * and queued individually with its "play next" button
 * ([app.kordex.playback.PlayerConnection.playNext], the same call the
 * song menus use).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenLaterScreen(
    navController: NavController,
    viewModel: ListenLaterViewModel = hiltViewModel(),
) {
    val playerConnection = LocalPlayerConnection.current
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val mediaMetadata by playerConnection?.mediaMetadata?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf<MediaMetadata?>(null) }
    val isPlaying by playerConnection?.isPlaying?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(false) }

    val songs = remember(entries) { entries.map { it.toSong() } }

    val playAt: (Int) -> Unit =
        remember(playerConnection, songs) {
            { index ->
                val connection = playerConnection
                if (connection != null && songs.isNotEmpty()) {
                    connection.playQueue(
                        ListQueue(
                            title = ListenLaterQueueTitle,
                            items = songs.map { it.toMediaItem() },
                            startIndex = index.coerceIn(0, songs.lastIndex),
                        ),
                    )
                }
            }
        }

    val playAll: (Boolean) -> Unit =
        remember(playerConnection, songs) {
            { shuffled ->
                val connection = playerConnection
                if (connection != null && songs.isNotEmpty()) {
                    val items = songs.map { it.toMediaItem() }
                    connection.playQueue(
                        ListQueue(
                            title = ListenLaterQueueTitle,
                            items = if (shuffled) items.shuffled() else items,
                        ),
                    )
                }
            }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "Dengerin Nanti") },
                navigationIcon = {
                    IconButton(
                        onClick = navController::navigateUp,
                        onLongClick = navController::backToMain,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.arrow_back),
                            contentDescription = null,
                        )
                    }
                },
                actions = {
                    if (entries.isNotEmpty()) {
                        IconButton(
                            onClick = viewModel::clearAll,
                            onLongClick = viewModel::clearAll,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.delete),
                                contentDescription = null,
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (entries.isEmpty()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.history),
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Belum ada lagu di Dengerin Nanti",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Buka menu lagu (⋮), lalu ketuk \"Dengerin Nanti\" buat nyimpen lagu ke sini.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
        } else {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
            ) {
                item(key = "listen_later_actions") {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Button(
                            onClick = { playAll(false) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.play),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(text = "Putar Semua")
                        }
                        OutlinedButton(
                            onClick = { playAll(true) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.shuffle),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(text = "Acak")
                        }
                    }
                }

                itemsIndexed(
                    items = entries,
                    key = { _, entry -> entry.songId },
                ) { index, entry ->
                    ListenLaterRow(
                        song = songs[index],
                        isActive = entry.songId == mediaMetadata?.id,
                        isPlaying = isPlaying,
                        onClick = {
                            if (entry.songId == mediaMetadata?.id) {
                                playerConnection?.player?.togglePlayPause()
                            } else {
                                playAt(index)
                            }
                        },
                        onPlayNext = {
                            playerConnection?.playNext(songs[index].toMediaItem())
                        },
                        onRemove = { viewModel.remove(entry) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListenLaterRow(
    song: Song,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onRemove: () -> Unit,
) {
    val dismissState =
        rememberSwipeToDismissBoxState(
            positionalThreshold = { totalDistance -> totalDistance },
        )
    var processedDismiss by remember { mutableStateOf(false) }
    LaunchedEffect(dismissState.currentValue) {
        val value = dismissState.currentValue
        if (!processedDismiss &&
            (value == SwipeToDismissBoxValue.StartToEnd || value == SwipeToDismissBoxValue.EndToStart)
        ) {
            processedDismiss = true
            onRemove()
        }
        if (value == SwipeToDismissBoxValue.Settled) {
            processedDismiss = false
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    painter = painterResource(R.drawable.delete),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
    ) {
        SongListItem(
            song = song,
            // The outer SwipeToDismissBox owns the horizontal swipe here;
            // SongListItem's own swipe-to-queue gesture would fight it.
            isSwipeable = false,
            isActive = isActive,
            isPlaying = isPlaying,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .combinedClickable(onClick = onClick),
            trailingContent = {
                IconButton(
                    onClick = onPlayNext,
                    onLongClick = onPlayNext,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.skip_next),
                        contentDescription = null,
                    )
                }
                IconButton(
                    onClick = onRemove,
                    onLongClick = onRemove,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.close),
                        contentDescription = null,
                    )
                }
            },
        )
    }
}
