package com.amazinorganization.soniq

import android.Manifest
import android.content.ComponentName
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.MoreExecutors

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
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFFB388FF),
                background = Color(0xFF090812),
                surface = Color(0xFF171322)
            )) {
                var query by remember { mutableStateOf("") }
                var playing by remember { mutableStateOf("Choose a song to start") }
                var artist by remember { mutableStateOf("SONIQ • Offline Player") }
                var artwork by remember { mutableStateOf<Bitmap?>(null) }
                var isPlaying by remember { mutableStateOf(false) }

                Column(Modifier.fillMaxSize().background(Color(0xFF090812)).padding(16.dp)) {
                    Text("SONIQ", style = MaterialTheme.typography.headlineLarge, color = Color(0xFFCEB1FF), fontWeight = FontWeight.Bold)
                    Text("Your offline music & video space", color = Color.LightGray)
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Search your library") },
                        singleLine = true
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(selectedTab == 0, { selectedTab = 0 }, label = { Text("Music") })
                        FilterChip(selectedTab == 1, { selectedTab = 1 }, label = { Text("Videos") })
                        TextButton(onClick = { requestMediaPermission() }) { Text("Rescan") }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF211A30))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("NOW PLAYING", color = Color(0xFFCEB1FF), style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(10.dp))
                            if (artwork != null) {
                                Image(
                                    bitmap = artwork!!.asImageBitmap(),
                                    contentDescription = "Album artwork",
                                    modifier = Modifier.size(176.dp).clip(RoundedCornerShape(18.dp)),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Box(
                                    Modifier.size(176.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF34264A)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("♫", color = Color(0xFFCEB1FF), style = MaterialTheme.typography.displayLarge)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(playing, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            Text(artist, color = Color.LightGray, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { controller?.seekToPreviousMediaItem() }) { Text("◀ Previous") }
                                Button(onClick = {
                                    if (controller?.isPlaying == true) controller?.pause() else controller?.play()
                                    isPlaying = controller?.isPlaying == true
                                }) { Text(if (isPlaying) "Ⅱ Pause" else "▶ Play") }
                                TextButton(onClick = { controller?.seekToNextMediaItem() }) { Text("Next ▶") }
                            }
                        }
                    }

                    Text(if (selectedTab == 0) "Your Music" else "Your Videos", color = Color(0xFFCEB1FF), style = MaterialTheme.typography.titleMedium)
                    LazyColumn(Modifier.weight(1f)) {
                        items(tracks.filter { it.video == (selectedTab == 1) && it.title.contains(query, true) }) { track ->
                            ListItem(
                                headlineContent = { Text(track.title, maxLines = 1) },
                                supportingContent = { Text(track.artist, maxLines = 1) },
                                colors = ListItemDefaults.colors(containerColor = Color(0xFF171322), headlineColor = Color.White, supportingColor = Color.LightGray),
                                modifier = Modifier.clickable {
                                    playing = track.title
                                    artist = track.artist
                                    artwork = if (track.video) null else getArtwork(track.uri)
                                    controller?.apply {
                                        setMediaItem(MediaItem.fromUri(track.uri))
                                        prepare()
                                        play()
                                    }
                                    isPlaying = true
                                }
                            )
                            HorizontalDivider(color = Color(0xFF393243))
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
            val projection = if (isVideo) arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.TITLE
            ) else arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.TITLE,
                MediaStore.Audio.Media.ARTIST
            )
            contentResolver.query(uri, projection, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.TITLE)
                val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol) ?: "Untitled"
                    val artistName = if (!isVideo && artistCol >= 0) cursor.getString(artistCol) ?: "Unknown artist" else "Video"
                    val contentUri = ContentUris.withAppendedId(uri, id)
                    tracks.add(Track(id, title, artistName, contentUri, isVideo))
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
