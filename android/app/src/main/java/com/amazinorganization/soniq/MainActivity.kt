package com.amazinorganization.soniq

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.MoreExecutors
import android.content.ComponentName

data class Track(val id: Long, val title: String, val artist: String, val uri: android.net.Uri, val video: Boolean)

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private var controller: MediaController? = null
    private val tracks = mutableStateListOf<Track>()
    private var selectedTab by mutableIntStateOf(0)
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { loadMedia() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener({ controller = future.get() }, MoreExecutors.directExecutor())
        requestMediaPermission()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFB388FF), background = Color(0xFF090812), surface = Color(0xFF171322))) {
                var query by remember { mutableStateOf("") }
                var playing by remember { mutableStateOf("Choose a song to start") }
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Text("SONIQ", style = MaterialTheme.typography.headlineLarge, color = Color(0xFFCEB1FF))
                    Text("Your offline music & video space", color = Color.LightGray)
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search your library") }, singleLine = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selectedTab == 0, { selectedTab = 0 }, label = { Text("Music") })
                        FilterChip(selectedTab == 1, { selectedTab = 1 }, label = { Text("Videos") })
                        TextButton(onClick = { requestMediaPermission() }) { Text("Rescan") }
                    }
                    Text(playing, color = Color(0xFFCEB1FF), modifier = Modifier.padding(vertical = 10.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        items(tracks.filter { it.video == (selectedTab == 1) && it.title.contains(query, true) }) { track ->
                            ListItem(
                                headlineContent = { Text(track.title, maxLines = 1) },
                                supportingContent = { Text(track.artist, maxLines = 1) },
                                modifier = Modifier.clickable {
                                    playing = track.title
                                    controller?.apply {
                                        setMediaItem(MediaItem.fromUri(track.uri))
                                        prepare()
                                        play()
                                    }
                                }
                            )
                            HorizontalDivider()
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = { controller?.seekToPreviousMediaItem() }) { Text("Previous") }
                        TextButton(onClick = { if (controller?.isPlaying == true) controller?.pause() else controller?.play() }) { Text("Play / Pause") }
                        TextButton(onClick = { controller?.seekToNextMediaItem() }) { Text("Next") }
                    }
                }
            }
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
            val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.TITLE)
            contentResolver.query(uri, projection, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.TITLE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Untitled"
                    val contentUri = android.content.ContentUris.withAppendedId(uri, id)
                    tracks.add(Track(id, title, if (isVideo) "Video" else "Audio", contentUri, isVideo))
                }
            }
        }
    }

    override fun onDestroy() {
        controller?.release()
        controller = null
        super.onDestroy()
    }
}
