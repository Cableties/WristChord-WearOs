package com.example.wristchord.presentation.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.example.wristchord.presentation.data.SavedSong
import com.example.wristchord.presentation.data.SavedSongsSync
import kotlinx.coroutines.launch

/**
 * The watch's home screen: songs saved from the phone, synced live via the
 * Data Layer. `onSearchInstead` routes to the existing voice-search flow
 * for one-off lookups that don't need saving.
 */
@Composable
fun SavedSongsScreen(
    onSongSelected: (id: Long, transposeSemitones: Int) -> Unit,
    onSearchInstead: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var songs by remember { mutableStateOf<List<SavedSong>>(emptyList()) }
    var refreshing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        SavedSongsSync.observe(context).collect { songs = it }
    }

    fun manualRefresh() {
        scope.launch {
            refreshing = true
            songs = SavedSongsSync.fetchCurrent(context)
            refreshing = false
        }
    }

    val listState = rememberScalingLazyListState()
    // Wear doesn't have a natural dropdown-menu component in common use
    // elsewhere in this app, so this cycles through sort modes on each tap
    // — same pattern as the speed-preset cycling used earlier in the
    // project, rather than introducing a new UI pattern for one small
    // control.
    var sortMode by remember { mutableStateOf(0) } // 0=Title, 1=Artist, 2=Recently added
    val sortedSongs = remember(songs, sortMode) {
        when (sortMode) {
            1 -> songs.sortedBy { it.artist.lowercase() }
            2 -> songs.sortedByDescending { it.savedAtEpochMs }
            else -> songs.sortedBy { it.title.lowercase() }
        }
    }
    val sortLabel = when (sortMode) {
        1 -> "Sort: Artist"
        2 -> "Sort: Recent"
        else -> "Sort: Title"
    }

    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(vertical = 24.dp)
    ) {
        item {
            Button(
                onClick = onSearchInstead,
                label = { Text("Search instead") },
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }

        item {
            Button(
                onClick = { manualRefresh() },
                label = { Text(if (refreshing) "Refreshing…" else "Refresh") },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }

        if (songs.isNotEmpty()) {
            item {
                Button(
                    onClick = { sortMode = (sortMode + 1) % 3 },
                    label = { Text(sortLabel) },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }

        if (refreshing) {
            item {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        if (songs.isEmpty() && !refreshing) {
            item {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No saved songs yet — save some from the phone app, then tap Refresh",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }

        items(sortedSongs.size) { index ->
            val song = sortedSongs[index]
            Button(
                onClick = { onSongSelected(song.id, song.transposeSemitones) },
                label = { Text(song.title, maxLines = 1) },
                secondaryLabel = {
                    val transposeSuffix = when {
                        song.transposeSemitones > 0 -> " (+${song.transposeSemitones})"
                        song.transposeSemitones < 0 -> " (${song.transposeSemitones})"
                        else -> ""
                    }
                    Text("${song.artist}$transposeSuffix", maxLines = 1)
                },
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}