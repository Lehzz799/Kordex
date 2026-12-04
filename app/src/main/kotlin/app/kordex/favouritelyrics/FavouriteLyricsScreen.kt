/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package app.kordex.favouritelyrics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.kordex.LocalPlayerConnection
import app.kordex.R
import app.kordex.db.entities.FavouriteLyricLineEntity
import app.kordex.innertube.models.WatchEndpoint
import app.kordex.playback.queues.YouTubeQueue
import app.kordex.ui.component.IconButton
import app.kordex.ui.utils.backToMain

/** Route of the "Baris Lirik Favorit" collection screen. */
const val FavouriteLyricsRoute = "favourite_lyric_lines"

/**
 * Collection of every pinned lyric line, newest pin first.
 *
 * Tapping a line plays its song through the same
 * [app.kordex.playback.PlayerConnection.playQueue] + [YouTubeQueue] path the
 * charts / explore song grids use, then seeks to the pinned line; when the
 * song is already playing it only seeks. A line can be unpinned by swiping
 * it away (the [SwipeToDismissBox] idiom used by the playlist screens) or
 * by tapping its filled bookmark.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavouriteLyricsScreen(
    navController: NavController,
    viewModel: FavouriteLyricsViewModel = hiltViewModel(),
) {
    val playerConnection = LocalPlayerConnection.current
    val pinnedLines by viewModel.pinnedLines.collectAsStateWithLifecycle()

    val playLine: (FavouriteLyricLineEntity) -> Unit =
        remember(playerConnection) {
            { line ->
                val connection = playerConnection
                if (connection != null) {
                    if (connection.mediaMetadata.value?.id == line.songId) {
                        connection.player.seekTo(line.lineStartMs)
                    } else {
                        connection.playQueue(
                            YouTubeQueue(endpoint = WatchEndpoint(videoId = line.songId)),
                        )
                        connection.player.seekTo(line.lineStartMs)
                    }
                }
            }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = "Baris Lirik Favorit") },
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
            )
        },
    ) { innerPadding ->
        if (pinnedLines.isEmpty()) {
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
                    painter = painterResource(R.drawable.bookmark),
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Belum ada baris lirik favorit",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Buka lirik lagu, lalu ketuk ikon bookmark di baris yang sedang diputar untuk meminnya ke sini.",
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
                items(
                    items = pinnedLines,
                    key = { line -> line.id },
                ) { line ->
                    FavouriteLyricLineRow(
                        line = line,
                        onClick = { playLine(line) },
                        onUnpin = { viewModel.unpin(line) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavouriteLyricLineRow(
    line: FavouriteLyricLineEntity,
    onClick: () -> Unit,
    onUnpin: () -> Unit,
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
            onUnpin()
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
                    painter = painterResource(R.drawable.bookmark),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable(onClick = onClick)
                    .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = line.lineText,
                    style = MaterialTheme.typography.titleMedium,
                    fontStyle = FontStyle.Italic,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text =
                        listOf(line.songTitle, line.songArtist)
                            .filter { it.isNotBlank() }
                            .joinToString(separator = " — "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatLyricLineTime(line.lineStartMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = onUnpin,
                onLongClick = onUnpin,
            ) {
                Icon(
                    painter = painterResource(R.drawable.bookmark_filled),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private fun formatLyricLineTime(timeMs: Long): String {
    val totalSeconds = (timeMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = (totalSeconds % 60L).toString().padStart(2, '0')
    return "$minutes:$seconds"
}
