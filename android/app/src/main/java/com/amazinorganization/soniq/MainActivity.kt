package com.amazinorganization.soniq

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import android.app.PictureInPictureParams
import android.util.Rational
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import android.media.AudioManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.MoreExecutors

data class Track(val id: Long, val title: String, val artist: String, val uri: android.net.Uri, val video: Boolean, val folder: String, val format: String)

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private var controller: MediaController? = null
    private var controllerState by mutableStateOf<MediaController?>(null)
    private val tracks = mutableStateListOf<Track>()
    private var selectedTab by mutableIntStateOf(0)
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { loadMedia() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get(); controllerState = controller }, MoreExecutors.directExecutor())
        requestMediaPermission()

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF8B7CFF),
                secondary = Color(0xFF4F8CFF),
                background = Color(0xFF0B0D14),
                surface = Color(0xFF151A2A),
                surfaceVariant = Color(0xFF1B2032)
            )) {
                var query by remember { mutableStateOf("") }
                var selectedScreen by remember { mutableIntStateOf(0) }
                var currentTrack by remember { mutableStateOf<Track?>(null) }
                var showPlayer by remember { mutableStateOf(false) }
                var isPlaying by remember { mutableStateOf(false) }
                var position by remember { mutableLongStateOf(0L) }
                var duration by remember { mutableLongStateOf(0L) }
                var speed by remember { mutableFloatStateOf(getSharedPreferences("soniq_playback", MODE_PRIVATE).getFloat("last_speed", 1f)) }
                var showSleepDialog by remember { mutableStateOf(false) }
                var sleepMinutes by remember { mutableIntStateOf(30) }
                var sleepDeadline by remember { mutableLongStateOf(0L) }
                var sleepRemaining by remember { mutableLongStateOf(0L) }
                var gestureHint by remember { mutableStateOf("") }
                var gestureHintVersion by remember { mutableIntStateOf(0) }
                var volumePercent by remember { mutableIntStateOf(50) }
                var showVolumeBar by remember { mutableStateOf(false) }
                var volumeHintVersion by remember { mutableIntStateOf(0) }
                var favoritesOnly by remember { mutableStateOf(false) }
                var favorites by remember { mutableStateOf(getSharedPreferences("soniq_library", MODE_PRIVATE).getStringSet("favorites", emptySet()) ?: emptySet()) }
                var sortByName by remember { mutableStateOf(false) }
                var gridView by remember { mutableStateOf(getSharedPreferences("soniq_library", MODE_PRIVATE).getBoolean("grid_view", false)) }
                var folderFilter by remember { mutableStateOf("All folders") }
                var formatFilter by remember { mutableStateOf("All formats") }
                var playlistFilter by remember { mutableStateOf("All tracks") }
                var playlistName by remember { mutableStateOf("") }
                var showPlaylistDialog by remember { mutableStateOf(false) }
                var playlists by remember { mutableStateOf(getSharedPreferences("soniq_playlists", MODE_PRIVATE).all.keys.toList().sorted()) }
                val scope = rememberCoroutineScope()
                val activeController = controllerState

                LaunchedEffect(sleepDeadline) {
                    if (sleepDeadline > 0L) {
                        while (true) {
                            val remaining = (sleepDeadline - System.currentTimeMillis()).coerceAtLeast(0L)
                            sleepRemaining = remaining
                            if (remaining == 0L) {
                                controllerState?.pause()
                                sleepDeadline = 0L
                                break
                            }
                            delay(1000L)
                        }
                    } else {
                        sleepRemaining = 0L
                    }
                }

                LaunchedEffect(showPlayer, activeController) {
                    while (showPlayer && activeController != null) {
                        val playingUri = activeController.currentMediaItem?.localConfiguration?.uri
                        if (playingUri != null) tracks.firstOrNull { it.uri == playingUri }?.let { currentTrack = it }
                        position = activeController.currentPosition.coerceAtLeast(0L)
                        if (activeController.currentMediaItem != null) getSharedPreferences("soniq_playback", MODE_PRIVATE).edit().putLong(activeController.currentMediaItem!!.localConfiguration!!.uri.toString(), position).putFloat("last_speed", activeController.playbackParameters.speed).apply()
                        duration = activeController.duration.coerceAtLeast(0L)
                        isPlaying = activeController.isPlaying
                        delay(500)
                    }
                }

                LaunchedEffect(gestureHintVersion) { if (gestureHint.isNotEmpty()) { delay(850L); gestureHint = "" } }
                LaunchedEffect(volumeHintVersion) {
                    if (showVolumeBar) {
                        delay(1200L)
                        showVolumeBar = false
                    }
                }

                BackHandler(enabled = showPlayer) { showPlayer = false }

                if (showPlaylistDialog) {
                    AlertDialog(
                        onDismissRequest = { showPlaylistDialog = false },
                        title = { Text("Create playlist") },
                        text = { OutlinedTextField(value = playlistName, onValueChange = { playlistName = it }, label = { Text("Playlist name") }, singleLine = true) },
                        confirmButton = { TextButton(onClick = {
                            val name = playlistName.trim()
                            val visible = tracks.filter { it.video == (selectedTab == 1) && it.title.contains(query, true) && (folderFilter == "All folders" || it.folder == folderFilter) && (formatFilter == "All formats" || it.format.equals(formatFilter, true)) }
                            if (name.isNotEmpty() && visible.isNotEmpty()) {
                                getSharedPreferences("soniq_playlists", MODE_PRIVATE).edit().putStringSet(name, visible.map { it.uri.toString() }.toSet()).apply()
                                playlists = getSharedPreferences("soniq_playlists", MODE_PRIVATE).all.keys.toList().sorted()
                                playlistFilter = name
                            }
                            playlistName = ""
                            showPlaylistDialog = false
                        }) { Text("Save") } },
                        dismissButton = { TextButton(onClick = { showPlaylistDialog = false }) { Text("Cancel") } }
                    )
                }

                if (showSleepDialog) {
                    AlertDialog(
                        onDismissRequest = { showSleepDialog = false },
                        title = { Text("Sleep timer") },
                        text = { Column { Text("Stop playback after $sleepMinutes minutes"); Slider(value = sleepMinutes.toFloat(), onValueChange = { sleepMinutes = it.toInt() }, valueRange = 5f..180f, steps = 34) } },
                        confirmButton = { TextButton(onClick = { sleepDeadline = System.currentTimeMillis() + sleepMinutes * 60_000L; showSleepDialog = false }) { Text("Start timer") } },
                        dismissButton = { TextButton(onClick = { showSleepDialog = false }) { Text("Cancel") } }
                    )
                }

                if (showPlayer && currentTrack != null) {
                    val track = currentTrack!!
                    Column(
                        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF11162A), Color(0xFF0B0D14), Color(0xFF080A11)))).padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { showPlayer = false }) { Text("‹ Library") }
                            Spacer(Modifier.weight(1f))
                            Text("SONIQ PLAYER", color = Color(0xFFA99BFF), fontWeight = FontWeight.Bold)
                        }

                        if (track.video) {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp))
                                    .pointerInput(track.uri) {
                                        detectTapGestures(onDoubleTap = { offset ->
                                            val p = activeController ?: return@detectTapGestures
                                            if (offset.x < size.width / 2f) p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                                            else p.seekTo((p.currentPosition + 10_000L).coerceAtMost(p.duration.coerceAtLeast(0L)))
                                        })
                                    }
                                    .pointerInput(track.uri) {
                                        detectDragGestures { change, drag ->
                                            change.consume()
                                            if (kotlin.math.abs(drag.x) > kotlin.math.abs(drag.y)) {
                                                val p = activeController ?: return@detectDragGestures
                                                val jump = (drag.x * 120L).toLong()
                                                p.seekTo((p.currentPosition + jump).coerceIn(0L, p.duration.coerceAtLeast(0L)))
                                            } else {
                                                val audio = getSystemService(AUDIO_SERVICE) as AudioManager
                                                if (change.position.x < size.width / 2f) {
                                                    val attrs = window.attributes
                                                    val current = if (attrs.screenBrightness < 0f) 0.5f else attrs.screenBrightness
                                                    val updated = (current - drag.y / size.height).coerceIn(0.05f, 1f)
                                                    attrs.screenBrightness = updated
                                                    window.attributes = attrs
                                                    gestureHint = "☀ Brightness ${(updated * 100).toInt()}%"
                                                } else {
                                                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                                    val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                                                    val delta = (-drag.y / size.height * max).toInt()
                                                    val updated = (current + delta).coerceIn(0, max)
                                                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, updated, 0)
                                                    gestureHint = "Volume ${(updated * 100 / max.coerceAtLeast(1))}%"
                                                }
                                                gestureHintVersion++
                                            }
                                        }
                                    }
                            ) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { context ->
                                        PlayerView(context).apply {
                                            player = activeController
                                            useController = true
                                            keepScreenOn = true
                                        }
                                    },
                                    update = { it.player = activeController }
                                )
                                if (gestureHint.isNotEmpty()) {
                                    Surface(color = Color(0xCC171322), shape = RoundedCornerShape(22.dp),
                                        modifier = Modifier.align(Alignment.Center)) {
                                        Text(gestureHint, color = Color.White, fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp))
                                    }
                                }
                            }
                            Text(track.title, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                            Text("Video playback • Double tap: ±10s • Swipe: seek / brightness / volume", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            if (sleepDeadline > 0L) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Sleep ${formatTime(sleepRemaining)}", color = Color(0xFFCEB1FF))
                                    TextButton(onClick = { sleepDeadline = 0L }) { Text("Cancel timer") }
                                }
                            }
                        } else {
                            Spacer(Modifier.height(28.dp))
                            val cover = remember(track.uri) { getArtwork(track.uri) }
                            val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
                            val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                            LaunchedEffect(track.uri) { volumePercent = currentVolume * 100 / maxVolume }
                            if (cover != null) {
                                Image(
                                    bitmap = cover.asImageBitmap(),
                                    contentDescription = "Album artwork",
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(26.dp)).pointerInput(track.uri) {
                                        var startY = 0f
                                        var startVolume = 0
                                        detectDragGestures(
                                        onDragStart = { startY = it.y; startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) },
                                        onDragEnd = { volumeHintVersion++ },
                                        onDragCancel = { volumeHintVersion++ }
                                    ) { change, _ ->
                                        change.consume()
                                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        val totalDrag = startY - change.position.y
                                        val delta = (totalDrag / size.height * max * 1.5f).toInt()
                                        val updated = (startVolume + delta).coerceIn(0, max)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, updated, 0)
                                        volumePercent = updated * 100 / max
                                        showVolumeBar = true
                                    } },
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Box(
                                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(26.dp)).background(Color(0xFF302342)).pointerInput(track.uri) {
                                        var startY = 0f
                                        var startVolume = 0
                                        detectDragGestures(
                                        onDragStart = { startY = it.y; startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) },
                                        onDragEnd = { volumeHintVersion++ },
                                        onDragCancel = { volumeHintVersion++ }
                                    ) { change, _ ->
                                        change.consume()
                                        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        val totalDrag = startY - change.position.y
                                        val delta = (totalDrag / size.height * max * 1.5f).toInt()
                                        val updated = (startVolume + delta).coerceIn(0, max)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, updated, 0)
                                        volumePercent = updated * 100 / max
                                        showVolumeBar = true
                                    } },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("♫", color = Color(0xFFCEB1FF), style = MaterialTheme.typography.displayLarge)
                                }
                            }
                            Spacer(Modifier.height(28.dp))
                            Text(track.title, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2)
                            Text(track.artist, color = Color.LightGray, style = MaterialTheme.typography.titleMedium)
                            if (showVolumeBar) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Text("🔊", color = Color.White, style = MaterialTheme.typography.titleLarge); Box(Modifier.width(12.dp).height(112.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x334C5674)), contentAlignment = Alignment.BottomCenter) { Box(Modifier.fillMaxWidth().fillMaxHeight(volumePercent / 100f).background(Color(0xFFB388FF))) }; Text("$volumePercent%", color = Color.White, fontWeight = FontWeight.Bold) } }
                            Spacer(Modifier.height(18.dp))
                            Slider(
                                value = if (duration > 0) position.toFloat().coerceIn(0f, duration.toFloat()) else 0f,
                                onValueChange = { position = it.toLong() },
                                onValueChangeFinished = { activeController?.seekTo(position) },
                                valueRange = 0f..(duration.coerceAtLeast(1L).toFloat())
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatTime(position), color = Color.LightGray)
                                Text(formatTime(duration), color = Color.LightGray)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                TextButton(onClick = {
                                    speed = when (speed) { 0.5f -> 0.75f; 0.75f -> 1f; 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; else -> 0.5f }
                                    activeController?.setPlaybackSpeed(speed)
                                }) { Text("Speed ${speed}x") }
                                TextButton(onClick = { showSleepDialog = true }) { Text(if (sleepDeadline > 0L) "Sleep ${formatTime(sleepRemaining)}" else "Sleep timer") }
                                if (sleepDeadline > 0L) TextButton(onClick = { sleepDeadline = 0L }) { Text("Cancel") }
                                TextButton(onClick = {
                                    val key = track.uri.toString()
                                    favorites = if (favorites.contains(key)) favorites - key else favorites + key
                                    getSharedPreferences("soniq_library", MODE_PRIVATE).edit().putStringSet("favorites", favorites).apply()
                                }) { Text(if (favorites.contains(track.uri.toString())) "♥ Saved" else "♡ Favorite") }
                            }
                            Spacer(Modifier.weight(1f))
                            PlayerButtons(
                                playing = isPlaying,
                                onPrevious = { activeController?.seekToPreviousMediaItem() },
                                onToggle = {
                                    if (activeController?.isPlaying == true) activeController.pause() else activeController?.play()
                                    isPlaying = activeController?.isPlaying == true
                                },
                                onNext = { activeController?.seekToNextMediaItem() }
                            )
                            Spacer(Modifier.height(30.dp))
                        }

                        if (track.video) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                TextButton(onClick = { activeController?.seekToPreviousMediaItem() }) { Text("Previous") }
                                TextButton(onClick = {
                                    if (controller?.isPlaying == true) controller?.pause() else controller?.play()
                                    isPlaying = controller?.isPlaying == true
                                }) { Text(if (isPlaying) "Pause" else "Play") }
                                TextButton(onClick = { activeController?.seekToNextMediaItem() }) { Text("Next") }
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF101426), Color(0xFF0B0D14), Color(0xFF090A10)))).padding(horizontal = 20.dp, vertical = 18.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("SONIQ", style = MaterialTheme.typography.headlineMedium, color = Color(0xFFE9E8FF), fontWeight = FontWeight.ExtraBold, letterSpacing = 1.8.sp)
                                Text("Your offline space", color = Color(0xFF9CA3B4), style = MaterialTheme.typography.bodyMedium)
                            }
                            TextButton(onClick = { startActivity(Intent(this@MainActivity, VaultActivity::class.java)) }) {
                                Text("🔒 Vault", color = Color(0xFFC6B8FF), fontWeight = FontWeight.SemiBold)
                            }
                            Surface(shape = RoundedCornerShape(16.dp), color = Color(0xFF171B2D), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x334F8CFF))) {
                                Text("♫", color = Color(0xFF9A8BFF), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp))
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Search songs, videos, artists…") },
                            singleLine = true,
                            shape = RoundedCornerShape(18.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color(0xFF7770E8), unfocusedBorderColor = Color(0x334C5674), focusedContainerColor = Color(0x66182032), unfocusedContainerColor = Color(0x55151A29))
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(selectedTab == 0, { selectedTab = 0; playlistFilter = "All tracks"; if (selectedScreen == 0) selectedScreen = 1 }, label = { Text("♫ Audio") })
                            FilterChip(selectedTab == 1, { selectedTab = 1; playlistFilter = "All tracks"; if (selectedScreen == 0) selectedScreen = 1 }, label = { Text("▣ Video") })
                            TextButton(onClick = { favoritesOnly = !favoritesOnly; selectedScreen = 1 }) { Text(if (favoritesOnly) "All" else "♥ Saved") }
                            TextButton(onClick = { sortByName = !sortByName; selectedScreen = 1 }) { Text(if (sortByName) "Newest" else "A–Z") }
                            TextButton(onClick = { gridView = !gridView; getSharedPreferences("soniq_library", MODE_PRIVATE).edit().putBoolean("grid_view", gridView).apply() }) { Text(if (gridView) "☷ List" else "▦ Grid") }
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            var folderMenu by remember { mutableStateOf(false) }
                            var formatMenu by remember { mutableStateOf(false) }
                            var playlistMenu by remember { mutableStateOf(false) }
                            Box {
                                TextButton(onClick = { folderMenu = true }) { Text("Folder ▾") }
                                DropdownMenu(expanded = folderMenu, onDismissRequest = { folderMenu = false }) {
                                    (listOf("All folders") + tracks.filter { it.video == (selectedTab == 1) }.map { it.folder }.distinct().sorted()).forEach { folder ->
                                        DropdownMenuItem(text = { Text(folder) }, onClick = { folderFilter = folder; folderMenu = false; playlistFilter = "All tracks" })
                                    }
                                }
                            }
                            Box {
                                TextButton(onClick = { formatMenu = true }) { Text("Format ▾") }
                                DropdownMenu(expanded = formatMenu, onDismissRequest = { formatMenu = false }) {
                                    (listOf("All formats") + tracks.filter { it.video == (selectedTab == 1) }.map { it.format }.distinct().sorted()).forEach { fmt ->
                                        DropdownMenuItem(text = { Text(fmt) }, onClick = { formatFilter = fmt; formatMenu = false; playlistFilter = "All tracks" })
                                    }
                                }
                            }
                            Box {
                                TextButton(onClick = { playlistMenu = true }) { Text("Playlist ▾") }
                                DropdownMenu(expanded = playlistMenu, onDismissRequest = { playlistMenu = false }) {
                                    DropdownMenuItem(text = { Text("All tracks") }, onClick = { playlistFilter = "All tracks"; playlistMenu = false })
                                    playlists.forEach { name -> DropdownMenuItem(text = { Text(name) }, onClick = { playlistFilter = name; playlistMenu = false }) }
                                }
                            }
                            TextButton(onClick = { showPlaylistDialog = true }) { Text("+ New") }
                            TextButton(onClick = { requestMediaPermission() }) { Text("↻") }
                        }
                        Text("$folderFilter  ·  $formatFilter", color = Color(0xFF858DA2), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
                        val savedUris = if (playlistFilter == "All tracks") emptySet() else getSharedPreferences("soniq_playlists", MODE_PRIVATE).getStringSet(playlistFilter, emptySet()) ?: emptySet()
                        val libraryTracks = tracks.filter { it.video == (selectedTab == 1) }
                        val visibleTracks = (if (sortByName) libraryTracks.sortedBy { it.title.lowercase() } else libraryTracks).filter { it.title.contains(query, true) && (folderFilter == "All folders" || it.folder == folderFilter) && (formatFilter == "All formats" || it.format.equals(formatFilter, true)) && (!favoritesOnly || favorites.contains(it.uri.toString())) && (playlistFilter == "All tracks" || savedUris.contains(it.uri.toString())) }
                        when (selectedScreen) {
                            2 -> {
                                Text("Your folders", color = Color(0xFFE6E8F2), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 12.dp))
                                LazyColumn(Modifier.weight(1f)) {
                                    items(libraryTracks.map { it.folder }.distinct().sorted()) { folder ->
                                        Surface(color = Color(0xAA171D2D), shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x224F8CFF)), modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp).clickable { folderFilter = folder; selectedScreen = 1 }) {
                                            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text("▱", color = Color(0xFFA99BFF), style = MaterialTheme.typography.titleLarge)
                                                Spacer(Modifier.width(14.dp))
                                                Column(Modifier.weight(1f)) { Text(folder, color = Color(0xFFF1F2F8), fontWeight = FontWeight.SemiBold); Text("${libraryTracks.count { it.folder == folder }} items", color = Color(0xFF9CA3B4), style = MaterialTheme.typography.bodySmall) }
                                                Text("›", color = Color(0xFF9CA3B4), style = MaterialTheme.typography.titleLarge)
                                            }
                                        }
                                    }
                                }
                            }
                            3 -> {
                                Text("Your playlists", color = Color(0xFFE6E8F2), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 12.dp))
                                LazyColumn(Modifier.weight(1f)) {
                                    item { Surface(color = Color(0xAA171D2D), shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp).clickable { playlistFilter = "All tracks"; selectedScreen = 1 }) { Text("All tracks", color = Color.White, modifier = Modifier.padding(18.dp)) } }
                                    items(playlists) { name ->
                                        val uris = getSharedPreferences("soniq_playlists", MODE_PRIVATE).getStringSet(name, emptySet()) ?: emptySet()
                                        Surface(color = Color(0xAA171D2D), shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x224F8CFF)), modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp).clickable { playlistFilter = name; selectedScreen = 1 }) {
                                            Column(Modifier.padding(18.dp)) { Text(name, color = Color(0xFFF1F2F8), fontWeight = FontWeight.SemiBold); Text("${uris.size} tracks", color = Color(0xFF9CA3B4), style = MaterialTheme.typography.bodySmall) }
                                        }
                                    }
                                }
                            }
                            4 -> {
                                Text("Browse formats", color = Color(0xFFE6E8F2), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 18.dp, bottom = 12.dp))
                                LazyColumn(Modifier.weight(1f)) {
                                    items(libraryTracks.map { it.format }.distinct().sorted()) { fmt ->
                                        Surface(color = Color(0xAA171D2D), shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x224F8CFF)), modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp).clickable { formatFilter = fmt; selectedScreen = 1 }) {
                                            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) { Text(fmt, color = Color(0xFFA99BFF), fontWeight = FontWeight.Bold); Spacer(Modifier.width(16.dp)); Text("${libraryTracks.count { it.format == fmt }} files", color = Color(0xFF9CA3B4)) }
                                        }
                                    }
                                }
                            }
                            else -> {
                                Text(if (selectedTab == 0) "Made for your listening" else "Your videos", color = Color(0xFFE6E8F2), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 3.dp, top = 18.dp, bottom = 10.dp))
                                if (gridView) {
                                    LazyVerticalGrid(
                                        columns = GridCells.Fixed(2),
                                        modifier = Modifier.weight(1f),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        gridItems(visibleTracks) { track ->
                                            var menuOpen by remember(track.uri) { mutableStateOf(false) }
                                            Surface(
                                                color = Color(0xAA171D2D),
                                                shape = RoundedCornerShape(18.dp),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x224F8CFF)),
                                                modifier = Modifier.fillMaxWidth().clickable {
                                                    currentTrack = track
                                                    showPlayer = true
                                                    controllerState?.apply {
                                                        val prefs = getSharedPreferences("soniq_playback", MODE_PRIVATE)
                                                        val resume = prefs.getLong(track.uri.toString(), 0L)
                                                        speed = prefs.getFloat("last_speed", 1f)
                                                        val queue = tracks.filter { it.video == track.video }
                                                        val startIndex = queue.indexOfFirst { it.uri == track.uri }.coerceAtLeast(0)
                                                        setMediaItems(queue.map { MediaItem.fromUri(it.uri) }, startIndex, resume)
                                                        prepare(); setPlaybackSpeed(speed); play()
                                                    }
                                                    isPlaying = true
                                                }
                                            ) {
                                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                        Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF24243B)) {
                                                            Text(if (track.video) "▶" else "♫", color = Color(0xFFA99BFF), modifier = Modifier.padding(12.dp))
                                                        }
                                                        Spacer(Modifier.weight(1f))
                                                        Box {
                                                            TextButton(onClick = { menuOpen = true }, contentPadding = PaddingValues(4.dp)) { Text("⋮", color = Color(0xFFB8BED0)) }
                                                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                                                DropdownMenuItem(text = { Text("Add to Vault") }, onClick = {
                                                                    menuOpen = false
                                                                    startActivity(Intent(this@MainActivity, VaultActivity::class.java)
                                                                        .putExtra("vault_add_uri", track.uri.toString())
                                                                        .putExtra("vault_add_name", track.title + "." + track.format.lowercase()))
                                                                })
                                                            }
                                                        }
                                                    }
                                                    Text(track.title, color = Color(0xFFF1F2F8), fontWeight = FontWeight.SemiBold, maxLines = 2)
                                                    Text("${track.artist} · ${track.format}", color = Color(0xFF9CA3B4), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    LazyColumn(Modifier.weight(1f)) {
                                        items(visibleTracks) { track ->
                                            ListItem(
                                                headlineContent = { Text(track.title, maxLines = 1, fontWeight = FontWeight.SemiBold) },
                                                supportingContent = { Text("${track.artist}  ·  ${track.format}", maxLines = 1) },
                                                leadingContent = { Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF24243B)) { Text(if (track.video) "▶" else "♫", color = Color(0xFFA99BFF), modifier = Modifier.padding(12.dp)) } },
                                                trailingContent = {
                                                    var menuOpen by remember(track.uri) { mutableStateOf(false) }
                                                    Box {
                                                        TextButton(onClick = { menuOpen = true }) { Text("⋮", color = Color(0xFFB8BED0)) }
                                                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                                            DropdownMenuItem(text = { Text("Add to Vault") }, onClick = {
                                                                menuOpen = false
                                                                startActivity(Intent(this@MainActivity, VaultActivity::class.java)
                                                                    .putExtra("vault_add_uri", track.uri.toString())
                                                                    .putExtra("vault_add_name", track.title + "." + track.format.lowercase()))
                                                            })
                                                        }
                                                    }
                                                },
                                                colors = ListItemDefaults.colors(containerColor = Color(0xAA171D2D), headlineColor = Color(0xFFF1F2F8), supportingColor = Color(0xFF9CA3B4)),
                                                modifier = Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(20.dp)).border(1.dp, Color(0x184F8CFF), RoundedCornerShape(20.dp)).clickable {
                                                    currentTrack = track
                                                    showPlayer = true
                                                    controllerState?.apply {
                                                        val prefs = getSharedPreferences("soniq_playback", MODE_PRIVATE)
                                                        val resume = prefs.getLong(track.uri.toString(), 0L)
                                                        speed = prefs.getFloat("last_speed", 1f)
                                                        val queue = tracks.filter { it.video == track.video }
                                                        val startIndex = queue.indexOfFirst { it.uri == track.uri }.coerceAtLeast(0)
                                                        setMediaItems(queue.map { MediaItem.fromUri(it.uri) }, startIndex, resume)
                                                        prepare(); setPlaybackSpeed(speed); play()
                                                    }
                                                    isPlaying = true
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Surface(color = Color(0xDD151A29), shape = RoundedCornerShape(24.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x224F8CFF)), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
                                listOf("Home", "Music", "Folders", "Playlists", "Formats").forEachIndexed { index, label ->
                                    val active = selectedScreen == index
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                                        selectedScreen = index
                                        if (index == 0 || index == 1) { selectedTab = 0; folderFilter = "All folders"; formatFilter = "All formats"; playlistFilter = "All tracks" }
                                        if (index == 2) { selectedTab = 0; folderFilter = "All folders" }
                                        if (index == 3) { selectedTab = 0 }
                                        if (index == 4) { selectedTab = 0; formatFilter = "All formats" }
                                    }.padding(horizontal = 7.dp, vertical = 5.dp)) {
                                        Text(listOf("⌂", "♫", "▱", "▤", "▦")[index], color = if (active) Color(0xFF9A8BFF) else Color(0xFF8C93A5), style = MaterialTheme.typography.titleMedium)
                                        Text(label, color = if (active) Color(0xFFE5E2FF) else Color(0xFF8C93A5), style = MaterialTheme.typography.labelSmall, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun getArtwork(uri: android.net.Uri): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, uri)
            retriever.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) { }
        }
    }

    private fun requestMediaPermission() {
        val permissions = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (permissions.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED })
            permissionLauncher.launch(permissions)
        else loadMedia()
    }

    private fun loadMedia() {
        tracks.clear()
        val collections = listOf(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to false,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true
        )
        collections.forEach { (uri, isVideo) ->
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.DISPLAY_NAME
            )
            contentResolver.query(uri, projection, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.TITLE)
                val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val folderCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val displayCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Untitled"
                    val artistName = if (!isVideo && artistCol >= 0) cursor.getString(artistCol) ?: "Unknown artist" else "Video"
                    val folder = if (folderCol >= 0) (cursor.getString(folderCol) ?: "Other").trimEnd('/') else "Other"
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                    val fileName = if (displayCol >= 0) cursor.getString(displayCol).orEmpty() else ""
                    val format = mime.substringAfter("/", "").takeIf { it.isNotBlank() }?.uppercase() ?: fileName.substringAfterLast('.', "FILE").uppercase()
                    val contentUri = ContentUris.withAppendedId(uri, id)
                    tracks.add(Track(id, title, artistName, contentUri, isVideo, folder, format))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val permissions = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            loadMedia()
        }
    }

    override fun onPause() {
        controller?.currentMediaItem?.localConfiguration?.uri?.let { uri ->
            getSharedPreferences("soniq_playback", MODE_PRIVATE).edit().putLong(uri.toString(), controller?.currentPosition ?: 0L).apply()
        }
        super.onPause()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val item = controller?.currentMediaItem
        val mimeType = item?.localConfiguration?.mimeType.orEmpty()
        if (controller?.isPlaying == true && mimeType.startsWith("video/") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onDestroy() {
        controller?.release()
        controller = null
        super.onDestroy()
    }
}

@Composable
private fun PlayerButtons(playing: Boolean, onPrevious: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onPrevious) { Text("◀ Previous") }
        Button(onClick = onToggle, modifier = Modifier.height(54.dp)) { Text(if (playing) "Ⅱ Pause" else "▶ Play") }
        TextButton(onClick = onNext) { Text("Next ▶") }
    }
}


private fun formatTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
