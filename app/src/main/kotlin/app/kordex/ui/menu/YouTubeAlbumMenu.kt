/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.kordex.ui.menu

import android.annotation.SuppressLint
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadService
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.kordex.LocalDatabase
import app.kordex.LocalDownloadUtil
import app.kordex.LocalPlayerConnection
import app.kordex.R
import app.kordex.constants.ArtistSeparatorsKey
import app.kordex.constants.ListItemHeight
import app.kordex.constants.ListThumbnailSize
import app.kordex.constants.SpeedDialSongIdsKey
import app.kordex.db.entities.Song
import app.kordex.extensions.toMediaItem
import app.kordex.innertube.YouTube
import app.kordex.innertube.models.AlbumItem
import app.kordex.playback.ExoDownloadService
import app.kordex.playback.queues.YouTubeAlbumRadio
import app.kordex.ui.component.ListDialog
import app.kordex.ui.component.MenuAction
import app.kordex.ui.component.MenuArtworkStyle
import app.kordex.ui.component.MenuFavoriteToggle
import app.kordex.ui.component.MenuHero
import app.kordex.ui.component.MenuPrimaryActions
import app.kordex.ui.component.MenuQuickActions
import app.kordex.ui.component.MenuSection
import app.kordex.ui.component.MenuSheetLayout
import app.kordex.ui.component.SongListItem
import app.kordex.ui.component.downloadAction
import app.kordex.ui.utils.HeaderDownloadItem
import app.kordex.ui.utils.navigateToArtist
import app.kordex.ui.utils.sendAddMissingDownloads
import app.kordex.utils.SpeedDialPin
import app.kordex.utils.SpeedDialPinType
import app.kordex.utils.joinByBullet
import app.kordex.utils.parseSpeedDialPins
import app.kordex.utils.rememberPreference
import app.kordex.utils.reportException
import app.kordex.utils.serializeSpeedDialPins
import app.kordex.utils.toggleSpeedDialPin

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("MutableCollectionMutableState")
@Composable
fun YouTubeAlbumMenu(
    albumItem: AlbumItem,
    navController: NavController,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val downloadUtil = LocalDownloadUtil.current
    val playerConnection = LocalPlayerConnection.current ?: return
    val album by database.albumWithSongs(albumItem.id).collectAsState(initial = null)
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        database.album(albumItem.id).collect { album ->
            if (album == null) {
                YouTube
                    .album(albumItem.id)
                    .onSuccess { albumPage ->
                        database.transaction {
                            insert(albumPage)
                        }
                    }.onFailure {
                        reportException(it)
                    }
            }
        }
    }

    var downloadState by remember {
        mutableIntStateOf(Download.STATE_STOPPED)
    }

    LaunchedEffect(album) {
        val songs = album?.songs?.map { it.id } ?: return@LaunchedEffect
        downloadUtil.downloads.collect { downloads ->
            downloadState =
                if (songs.all { downloads[it]?.state == Download.STATE_COMPLETED }) {
                    Download.STATE_COMPLETED
                } else if (songs.all {
                        downloads[it]?.state == Download.STATE_QUEUED ||
                            downloads[it]?.state == Download.STATE_DOWNLOADING ||
                            downloads[it]?.state == Download.STATE_COMPLETED
                    }
                ) {
                    Download.STATE_DOWNLOADING
                } else {
                    Download.STATE_STOPPED
                }
        }
    }

    val (artistSeparators) = rememberPreference(ArtistSeparatorsKey, defaultValue = ",;/&")
    val (speedDialSongIds, onSpeedDialSongIdsChange) = rememberPreference(SpeedDialSongIdsKey, "")
    val speedDialPins = remember(speedDialSongIds) { parseSpeedDialPins(speedDialSongIds) }
    val albumPin = remember(albumItem.id) { SpeedDialPin(type = SpeedDialPinType.ALBUM, id = albumItem.id) }
    val isInSpeedDial =
        remember(speedDialPins, albumPin) {
            speedDialPins.any { it.type == albumPin.type && it.id == albumPin.id }
        }

    // Split artists by configured separators
    data class SplitArtist(
        val name: String,
        val originalArtist: app.kordex.db.entities.ArtistEntity?,
    )

    val splitArtists =
        remember(album?.artists, artistSeparators) {
            val artists = album?.artists ?: emptyList()
            if (artistSeparators.isEmpty()) {
                artists.map { SplitArtist(it.name, it) }
            } else {
                val separatorRegex = "[${Regex.escape(artistSeparators)}]".toRegex()
                artists.flatMap { artist ->
                    val parts =
                        artist.name
                            .split(separatorRegex)
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                    if (parts.size > 1) {
                        parts.mapIndexed { index, name ->
                            SplitArtist(name, if (index == 0) artist else null)
                        }
                    } else {
                        listOf(SplitArtist(artist.name, artist))
                    }
                }
            }
        }

    var showChoosePlaylistDialog by rememberSaveable {
        mutableStateOf(false)
    }

    var showErrorPlaylistAddDialog by rememberSaveable {
        mutableStateOf(false)
    }

    val notAddedList by remember {
        mutableStateOf(mutableListOf<Song>())
    }

    AddToPlaylistDialog(
        isVisible = showChoosePlaylistDialog,
        onGetSong = {
            album?.songs?.map { it.id }.orEmpty()
        },
        onDismiss = { showChoosePlaylistDialog = false },
        onAddComplete = { songCount, playlistNames ->
            val message =
                when {
                    songCount == 1 && playlistNames.size == 1 -> {
                        context.getString(R.string.added_to_playlist, playlistNames.first())
                    }

                    songCount > 1 && playlistNames.size == 1 -> {
                        context.getString(
                            R.string.added_n_songs_to_playlist,
                            songCount,
                            playlistNames.first(),
                        )
                    }

                    songCount == 1 -> {
                        context.getString(R.string.added_to_n_playlists, playlistNames.size)
                    }

                    else -> {
                        context.getString(R.string.added_n_songs_to_n_playlists, songCount, playlistNames.size)
                    }
                }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        },
    )

    if (showErrorPlaylistAddDialog) {
        ListDialog(
            onDismiss = {
                showErrorPlaylistAddDialog = false
                onDismiss()
            },
        ) {
            item {
                ListItem(
                    headlineContent = { Text(text = stringResource(R.string.already_in_playlist)) },
                    leadingContent = {
                        Image(
                            painter = painterResource(R.drawable.close),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onBackground),
                            modifier = Modifier.size(ListThumbnailSize),
                        )
                    },
                    modifier = Modifier.clickable { showErrorPlaylistAddDialog = false },
                )
            }

            items(notAddedList) { song ->
                SongListItem(song = song)
            }
        }
    }

    var showSelectArtistDialog by rememberSaveable {
        mutableStateOf(false)
    }

    if (showSelectArtistDialog) {
        ListDialog(
            onDismiss = { showSelectArtistDialog = false },
        ) {
            items(
                items = splitArtists.distinctBy { it.name },
                key = { it.name },
            ) { splitArtist ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .height(ListItemHeight)
                            .clickable {
                                splitArtist.originalArtist?.let { artist ->
                                    navController.navigateToArtist(artist.id)
                                    showSelectArtistDialog = false
                                    onDismiss()
                                }
                            }.padding(horizontal = 12.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier =
                            Modifier
                                .fillParentMaxWidth()
                                .height(ListItemHeight)
                                .padding(horizontal = 24.dp),
                    ) {
                        Text(
                            text = splitArtist.name,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    val albumThumbnails = remember(albumItem.thumbnail) { listOf(albumItem.thumbnail) }
    val heroSubtitle = remember(albumItem.artists) { albumItem.artists?.joinToString { it.name } }
    val loadedSongs = album?.songs
    val hasSongs = !loadedSongs.isNullOrEmpty()
    val heroMeta =
        joinByBullet(
            albumItem.year?.toString(),
            loadedSongs?.size?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.n_song, it, it) },
        )

    val primaryActions =
        listOf(
            MenuAction(
                label = stringResource(R.string.play),
                icon = R.drawable.play,
                enabled = hasSongs,
                onClick = {
                    onDismiss()
                    playerConnection.playQueue(YouTubeAlbumRadio(albumItem.playlistId))
                },
            ),
            MenuAction(
                label = stringResource(R.string.shuffle),
                icon = R.drawable.shuffle,
                enabled = hasSongs,
                onClick = {
                    onDismiss()
                    playerConnection.playQueue(YouTubeAlbumRadio(albumItem.playlistId))
                },
            ),
            MenuAction(
                label = stringResource(R.string.share),
                icon = R.drawable.share,
                onClick = {
                    onDismiss()
                    val intent =
                        Intent().apply {
                            action = Intent.ACTION_SEND
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, albumItem.shareLink)
                        }
                    context.startActivity(Intent.createChooser(intent, null))
                },
            ),
        )

    val quickActions =
        listOf(
            MenuAction(
                label = stringResource(R.string.play_next),
                icon = R.drawable.playlist_play,
                enabled = hasSongs,
                onClick = {
                    album
                        ?.songs
                        ?.map { it.toMediaItem() }
                        ?.let(playerConnection::playNext)
                    onDismiss()
                },
            ),
            MenuAction(
                label = stringResource(R.string.add_to_queue),
                icon = R.drawable.queue_music,
                enabled = hasSongs,
                onClick = {
                    album
                        ?.songs
                        ?.map { it.toMediaItem() }
                        ?.let(playerConnection::addToQueue)
                    onDismiss()
                },
            ),
            MenuAction(
                label = stringResource(R.string.add_to_playlist),
                icon = R.drawable.playlist_add,
                enabled = hasSongs,
                onClick = { showChoosePlaylistDialog = true },
            ),
            MenuAction(
                label = stringResource(if (isInSpeedDial) R.string.remove_from_speed_dial else R.string.pin_to_speed_dial),
                icon = if (isInSpeedDial) R.drawable.bookmark_filled else R.drawable.bookmark,
                active = isInSpeedDial,
                onClick = {
                    coroutineScope.launch {
                        val shouldTogglePin =
                            if (isInSpeedDial) {
                                true
                            } else {
                                withContext(Dispatchers.IO) {
                                    if (album != null) {
                                        true
                                    } else {
                                        val result = YouTube.album(albumItem.id)
                                        result
                                            .onSuccess { albumPage ->
                                                database.transaction {
                                                    insert(albumPage)
                                                }
                                            }.onFailure(::reportException)
                                        result.isSuccess
                                    }
                                }
                            }

                        if (!shouldTogglePin) return@launch

                        val updatedPins = toggleSpeedDialPin(speedDialPins, albumPin)
                        onSpeedDialSongIdsChange(serializeSpeedDialPins(updatedPins))
                        onDismiss()
                    }
                },
            ),
        )

    MenuSheetLayout(
        hero = {
            MenuHero(
                title = albumItem.title,
                style = MenuArtworkStyle.Album,
                thumbnails = albumThumbnails,
                placeholderIcon = R.drawable.album,
                overline = stringResource(R.string.menu_type_album),
                subtitle = heroSubtitle,
                meta = heroMeta,
                trailing = {
                    MenuFavoriteToggle(
                        checked = album?.album?.bookmarkedAt != null,
                        enabled = album != null,
                        onCheckedChange = {
                            database.query {
                                album?.album?.toggleLike()?.let(::update)
                            }
                        },
                    )
                },
            )
        },
        leadingContent = {
            MenuPrimaryActions(actions = primaryActions)
            MenuQuickActions(actions = quickActions)
        },
    ) {
        if (loadedSongs != null) {
            MenuSection(title = stringResource(R.string.menu_section_offline)) {
                downloadAction(
                    state = downloadState,
                    onDownload = {
                        sendAddMissingDownloads(
                            context = context,
                            songs =
                                loadedSongs.map { song ->
                                    HeaderDownloadItem(
                                        id = song.id,
                                        title = song.song.title,
                                    )
                                },
                            downloads = downloadUtil.downloads.value,
                        )
                    },
                    onRemove = {
                        loadedSongs.forEach { song ->
                            DownloadService.sendRemoveDownload(
                                context,
                                ExoDownloadService::class.java,
                                song.id,
                                false,
                            )
                        }
                    },
                )
            }
        }

        if (albumItem.artists != null) {
            MenuSection(title = stringResource(R.string.menu_section_go_to)) {
                action(
                    title = stringResource(R.string.view_artist),
                    icon = R.drawable.artist,
                    navigates = true,
                    onClick = {
                        if (splitArtists.size == 1 && splitArtists[0].originalArtist != null) {
                            navController.navigateToArtist(splitArtists[0].originalArtist!!.id)
                            onDismiss()
                        } else {
                            showSelectArtistDialog = true
                        }
                    },
                )
            }
        }
    }
}
