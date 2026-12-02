package com.raijin.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.raijin.app.media.LibraryTrack
import com.raijin.app.media.LocalMusicProvider
import com.raijin.app.media.PlaylistStore
import com.raijin.app.media.RaijinPlayerService
import com.raijin.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Built-in Raijin Music Player UI: Now Playing, Queue, Shuffle, Repeat, Playlists & Local Library.
 */
@Composable
fun MusicPlayerSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playerState by RaijinPlayerService.uiState.collectAsState()
    var library by remember { mutableStateOf<List<LibraryTrack>>(emptyList()) }
    var playlists by remember { mutableStateOf(PlaylistStore.list(context)) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showLibrary by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val tracks = withContext(Dispatchers.IO) { LocalMusicProvider.index(context).all() }
        library = tracks
    }

    val repeatLabel = when (playerState.repeatMode) {
        Player.REPEAT_MODE_ALL -> "REPEAT ALL"
        Player.REPEAT_MODE_ONE -> "REPEAT 1"
        else -> "REPEAT OFF"
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = RaijinSurface,
        border = BorderStroke(1.dp, RaijinBorderDim),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("MUSIC PLAYER", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = RaijinBlueLight)
                Text("${library.size} local tracks", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = RaijinTextDim)
            }

            // Now Playing
            val now = playerState.nowPlaying
            Text(
                text = now?.title ?: "Nothing playing",
                color = RaijinWhite,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
            if (!now?.artist.isNullOrBlank()) {
                Text(now!!.artist, color = RaijinTextDim, fontSize = 11.sp)
            }

            // Transport Controls
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { RaijinPlayerService.previous(context) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) { Text("PREV", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = RaijinWhite) }

                Button(
                    onClick = {
                        if (playerState.queue.isEmpty() && library.isNotEmpty()) {
                            RaijinPlayerService.playQueue(context, library.take(80), 0)
                        } else {
                            RaijinPlayerService.togglePlayPause(context)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                    modifier = Modifier.weight(1.3f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) { Text(if (playerState.isPlaying) "PAUSE" else "PLAY", fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold) }

                OutlinedButton(
                    onClick = { RaijinPlayerService.next(context) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) { Text("NEXT", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = RaijinWhite) }
            }

            // Shuffle & Repeat
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { RaijinPlayerService.toggleShuffle(context) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    Text(
                        if (playerState.shuffleEnabled) "SHUFFLE ON" else "SHUFFLE OFF",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = if (playerState.shuffleEnabled) RaijinGreen else RaijinTextDim,
                    )
                }
                OutlinedButton(
                    onClick = { RaijinPlayerService.toggleRepeat(context) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    Text(
                        repeatLabel,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = if (playerState.repeatMode != Player.REPEAT_MODE_OFF) RaijinGreen else RaijinTextDim,
                    )
                }
            }

            // Queue
            if (playerState.queue.isNotEmpty()) {
                Text("QUEUE (${playerState.queue.size})", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = RaijinBlueLight, fontWeight = FontWeight.Bold)
                playerState.queue.take(6).forEachIndexed { idx, item ->
                    val isCurrent = idx == playerState.currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { RaijinPlayerService.jumpTo(context, idx) }
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${if (isCurrent) "▶ " else "${idx + 1}. "}${item.title}",
                            color = if (isCurrent) RaijinGreen else RaijinText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Playlists
            Text("PLAYLISTS", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = RaijinBlueLight, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("New playlist (uses current queue)", fontSize = 10.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        if (newPlaylistName.isNotBlank()) {
                            val uris = playerState.queue.map { it.uri }.ifEmpty { library.take(15).map { it.contentUri } }
                            PlaylistStore.create(context, newPlaylistName.trim(), uris)
                            playlists = PlaylistStore.list(context)
                            newPlaylistName = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RaijinBlue, contentColor = RaijinBlack),
                ) { Text("SAVE", fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            }
            playlists.forEach { pl ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${pl.name} (${pl.trackUris.size})", color = RaijinWhite, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val byUri = library.associateBy { it.contentUri }
                        val tracks = pl.trackUris.mapNotNull { byUri[it] }
                        if (tracks.isNotEmpty()) RaijinPlayerService.playQueue(context, tracks, 0)
                    }) { Text("PLAY", color = RaijinGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp) }
                    TextButton(onClick = {
                        playlists = PlaylistStore.delete(context, pl.id)
                    }) { Text("DEL", color = RaijinRed, fontFamily = FontFamily.Monospace, fontSize = 10.sp) }
                }
            }

            // Browse Local Library toggle
            TextButton(onClick = {
                showLibrary = !showLibrary
                if (showLibrary && library.isEmpty()) {
                    scope.launch(Dispatchers.IO) {
                        LocalMusicProvider.invalidate()
                        val tracks = LocalMusicProvider.index(context).all()
                        withContext(Dispatchers.Main) { library = tracks }
                    }
                }
            }) {
                Text(
                    if (showLibrary) "HIDE LIBRARY" else "BROWSE LOCAL LIBRARY (${library.size})",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = RaijinBlueLight,
                )
            }
            if (showLibrary) {
                library.take(12).forEachIndexed { idx, tr ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr.title, color = RaijinText, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
                        TextButton(onClick = { RaijinPlayerService.playQueue(context, library.take(80), idx) }) {
                            Text("PLAY", color = RaijinBlueLight, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        }
                        TextButton(onClick = { RaijinPlayerService.enqueueTrack(context, tr) }) {
                            Text("+Q", color = RaijinGold, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}
