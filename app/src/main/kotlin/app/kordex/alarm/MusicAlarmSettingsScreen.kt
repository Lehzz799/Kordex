/*
 * Kordex (2026)
 * GPL-3.0 License
 */

package app.kordex.alarm

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import app.kordex.LocalDatabase
import app.kordex.R
import app.kordex.db.entities.Song
import app.kordex.ui.component.PreferenceEntry
import app.kordex.ui.component.PreferenceGroup
import app.kordex.ui.component.SongListItem
import app.kordex.ui.component.SwitchPreference
import kotlinx.coroutines.launch
import java.time.DayOfWeek

private val WeekdayOrder =
    listOf(
        DayOfWeek.MONDAY to "Sen",
        DayOfWeek.TUESDAY to "Sel",
        DayOfWeek.WEDNESDAY to "Rab",
        DayOfWeek.THURSDAY to "Kam",
        DayOfWeek.FRIDAY to "Jum",
        DayOfWeek.SATURDAY to "Sab",
        DayOfWeek.SUNDAY to "Min",
    )

private val FadeDurationOptions = listOf(15, 30, 45, 60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicAlarmSettings(navController: NavController) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val repository = remember { MusicAlarmRepository(appContext) }
    val config by repository.config.collectAsStateWithLifecycle(initialValue = MusicAlarmConfig())
    val scope = rememberCoroutineScope()

    var exactAlarmPermitted by remember {
        mutableStateOf(MusicAlarmScheduler.canScheduleExactAlarms(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    exactAlarmPermitted = MusicAlarmScheduler.canScheduleExactAlarms(context)
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showTimePicker by remember { mutableStateOf(false) }
    var showSongPicker by remember { mutableStateOf(false) }

    fun update(newConfig: MusicAlarmConfig) {
        scope.launch {
            repository.save(newConfig)
            if (newConfig.enabled) {
                MusicAlarmScheduler.schedule(appContext, newConfig)
            } else {
                MusicAlarmScheduler.cancel(appContext)
            }
        }
    }

    if (showTimePicker) {
        MusicAlarmTimePickerDialog(
            initialHour = config.hour,
            initialMinute = config.minute,
            onDismiss = { showTimePicker = false },
            onConfirm = { hour, minute ->
                showTimePicker = false
                update(config.copy(hour = hour, minute = minute))
            },
        )
    }

    if (showSongPicker) {
        MusicAlarmSongPickerDialog(
            onDismiss = { showSongPicker = false },
            onSongSelected = { song ->
                showSongPicker = false
                update(
                    config.copy(
                        songId = song.song.id,
                        songTitle = song.song.title,
                        songArtist = song.artists.joinToString { it.name },
                    ),
                )
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Alarm Lagu") },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(
                            painter = painterResource(R.drawable.arrow_back),
                            contentDescription = "Kembali",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
        ) {
            PreferenceGroup {
                item {
                    SwitchPreference(
                        title = { Text("Alarm Aktif") },
                        description =
                            when {
                                !config.enabled -> "Alarm nonaktif"
                                !config.hasSong -> "Pilih lagu dulu supaya alarm bisa berbunyi"
                                else -> "Alarm berikutnya: ${config.nextAlarmSummary()}"
                            },
                        checked = config.enabled,
                        onCheckedChange = { enabled -> update(config.copy(enabled = enabled)) },
                    )
                }
                item {
                    PreferenceEntry(
                        title = { Text("Waktu") },
                        description = config.formattedTime(),
                        icon = {
                            Icon(painter = painterResource(R.drawable.timer), contentDescription = null)
                        },
                        onClick = { showTimePicker = true },
                    )
                }
            }

            PreferenceGroup(title = "Hari") {
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val activeDays = config.days()
                            WeekdayOrder.forEach { (day, label) ->
                                FilterChip(
                                    selected = day in activeDays,
                                    onClick = {
                                        update(config.withDayToggled(day, day !in activeDays))
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text =
                                if (config.isRecurring) {
                                    "Alarm berulang di hari yang dipilih."
                                } else {
                                    "Tidak ada hari dipilih: alarm hanya berbunyi sekali, lalu otomatis nonaktif."
                                },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            PreferenceGroup(title = "Lagu") {
                item {
                    PreferenceEntry(
                        title = {
                            Text(if (config.hasSong) config.songTitle else "Pilih Lagu")
                        },
                        description =
                            if (config.hasSong) {
                                config.songArtist.ifBlank { "Ketuk untuk mengganti lagu" }
                            } else {
                                "Belum ada lagu dipilih"
                            },
                        icon = {
                            Icon(painter = painterResource(R.drawable.music_note), contentDescription = null)
                        },
                        onClick = { showSongPicker = true },
                    )
                }
            }

            PreferenceGroup(title = "Fade-in") {
                item {
                    SwitchPreference(
                        title = { Text("Fade-in Volume") },
                        description = "Volume naik perlahan dari pelan sampai volume normalmu",
                        checked = config.fadeInEnabled,
                        onCheckedChange = { enabled -> update(config.copy(fadeInEnabled = enabled)) },
                    )
                }
                if (config.fadeInEnabled) {
                    item {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(
                                text = "Durasi fade-in",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FadeDurationOptions.forEach { seconds ->
                                    FilterChip(
                                        selected = config.fadeDurationSeconds == seconds,
                                        onClick = {
                                            update(config.copy(fadeDurationSeconds = seconds))
                                        },
                                        label = { Text("$seconds detik") },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (config.enabled && !exactAlarmPermitted) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.large,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Izin alarm exact belum aktif",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text =
                                "Tanpa izin \"Alarm & pengingat\", alarm tetap berbunyi tetapi " +
                                    "waktunya bisa bergeser beberapa menit mengikuti mode hemat baterai.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                                Uri.parse("package:${context.packageName}"),
                                            ),
                                        )
                                    }
                                }
                            },
                        ) {
                            Text("Buka Pengaturan Izin")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MusicAlarmTimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
) {
    val state =
        rememberTimePickerState(
            initialHour = initialHour,
            initialMinute = initialMinute,
            is24Hour = true,
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pilih Waktu Alarm") },
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour, state.minute) }) {
                Text("Simpan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal")
            }
        },
    )
}

@Composable
private fun MusicAlarmSongPickerDialog(
    onDismiss: () -> Unit,
    onSongSelected: (Song) -> Unit,
) {
    val database = LocalDatabase.current
    var query by remember { mutableStateOf("") }
    val songs by database.songsByNameAsc().collectAsState(initial = emptyList())
    val filteredSongs =
        remember(songs, query) {
            if (query.isBlank()) {
                songs
            } else {
                songs.filter { song ->
                    song.song.title.contains(query, ignoreCase = true) ||
                        song.artists.any { artist -> artist.name.contains(query, ignoreCase = true) }
                }
            }
        }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Cari lagu di perpustakaan…") },
                    singleLine = true,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                )
                if (filteredSongs.isEmpty()) {
                    Text(
                        text =
                            if (songs.isEmpty()) {
                                "Perpustakaanmu masih kosong. Tambahkan lagu dulu, lalu kembali ke sini."
                            } else {
                                "Tidak ada lagu yang cocok dengan pencarian."
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(
                            items = filteredSongs,
                            key = { song -> song.song.id },
                        ) { song ->
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable { onSongSelected(song) },
                            ) {
                                SongListItem(
                                    song = song,
                                    isSwipeable = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
