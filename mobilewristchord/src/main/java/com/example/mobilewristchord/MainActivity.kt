package com.example.mobilewristchord

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.mobilewristchord.data.ApiClient
import com.example.mobilewristchord.data.LocalSavedSongsStore
import com.example.mobilewristchord.data.SavedSong
import com.example.mobilewristchord.data.SavedSongsSync
import com.example.mobilewristchord.data.SearchResultItem
import com.example.mobilewristchord.data.TabResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * If the query is a bare numeric tab ID, or a pasted Ultimate Guitar URL
 * (which always ends with the numeric tab ID in its slug, e.g.
 * ".../jesse-welles/technopagans-chords-6014942"), extracts that ID
 * directly — letting you open a specific tab even when UG's search index
 * doesn't have it (the website's search and the private mobile API this
 * app talks to aren't always in sync; fetching by ID works regardless of
 * whether a song shows up in search). Returns null for an ordinary search
 * term, which falls through to a normal title search instead.
 */
private fun extractTabIdOrNull(query: String): Long? {
    val trimmed = query.trim()
    trimmed.toLongOrNull()?.let { return it }
    if (trimmed.contains("ultimate-guitar.com")) {
        val trailingDigits = Regex("""(\d+)\D*$""").find(trimmed)
        return trailingDigits?.groupValues?.get(1)?.toLongOrNull()
    }
    return null
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                // targetSdk 35+ forces edge-to-edge rendering — you can't opt
                // back out of it, the OS ignores attempts to disable it. The
                // correct fix is padding content away from the status/nav
                // bars rather than trying to stop them from being edge-to-edge
                // in the first place. safeDrawingPadding() handles the status
                // bar, navigation bar, and display cutouts (notches/punch
                // holes) all at once.
                Surface(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                    WristChordPhoneApp()
                }
            }
        }
    }
}

@Composable
fun WristChordPhoneApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Restored from a local file on launch — see LocalSavedSongsStore for
    // why this survives an actual uninstall/reinstall (Android's Auto
    // Backup) even though it's just plain local storage, no server involved.
    var savedSongs by remember { mutableStateOf<List<SavedSong>>(emptyList()) }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchResultItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var syncStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        savedSongs = withContext(Dispatchers.IO) { LocalSavedSongsStore.load(context) }
    }

    // Preview screen state — set when the user taps a search result.
    var previewingItem by remember { mutableStateOf<SearchResultItem?>(null) }
    var previewTab by remember { mutableStateOf<TabResponse?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }

    fun openPreview(item: SearchResultItem) {
        previewingItem = item
        previewTab = null
        previewError = null
        previewLoading = true
        scope.launch {
            try {
                previewTab = ApiClient.api.getTab(item.id)
            } catch (e: Exception) {
                previewError = "Couldn't load preview: ${e.message}"
            } finally {
                previewLoading = false
            }
        }
    }

    fun syncToWatch(updated: List<SavedSong>) {
        savedSongs = updated
        scope.launch {
            syncStatus = "Syncing…"
            try {
                withContext(Dispatchers.IO) { LocalSavedSongsStore.save(context, updated) }
                SavedSongsSync.push(context, updated)
                syncStatus = "Synced ✓"
            } catch (e: Exception) {
                syncStatus = null
                error = "Couldn't sync: ${e.message}"
            }
        }
    }

    fun forceSync() {
        scope.launch {
            syncStatus = "Syncing…"
            try {
                withContext(Dispatchers.IO) { LocalSavedSongsStore.save(context, savedSongs) }
                SavedSongsSync.push(context, savedSongs)
                syncStatus = "Synced ✓"
            } catch (e: Exception) {
                syncStatus = null
                error = "Couldn't sync: ${e.message}"
            }
        }
    }

    fun runSearch() {
        if (query.isBlank()) return

        val directId = extractTabIdOrNull(query)
        if (directId != null) {
            // A direct tab ID or pasted UG URL — skip search entirely and
            // open the preview straight away. Placeholder title/artist are
            // fine here since ChordPreviewScreen displays whatever the
            // actual fetched TabResponse says, and onSave above already
            // prefers that over these placeholders too.
            openPreview(SearchResultItem(id = directId, title = "", artist = "", type = "", rating = 0.0, votes = 0))
            return
        }

        scope.launch {
            loading = true
            error = null
            try {
                results = ApiClient.api.search(query).results
            } catch (e: Exception) {
                error = "Search failed: ${e.message}"
            } finally {
                loading = false
            }
        }
    }

    val currentPreviewItem = previewingItem
    if (currentPreviewItem != null) {
        BackHandler {
            previewingItem = null
        }
        ChordPreviewScreen(
            tab = previewTab,
            loading = previewLoading,
            error = previewError,
            alreadySaved = savedSongs.any { it.id == currentPreviewItem.id },
            onBack = { previewingItem = null },
            onSave = { transposeSemitones ->
                // Prefer the actually-fetched tab's title/artist over the
                // search result's — more reliable, and necessary for direct
                // tab ID/URL entries, which have no real search result to
                // draw a title/artist from at all.
                val title = previewTab?.title ?: currentPreviewItem.title
                val artist = previewTab?.artist ?: currentPreviewItem.artist
                val newSong = SavedSong(currentPreviewItem.id, title, artist, transposeSemitones)
                syncToWatch(savedSongs + newSong)
            }
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("WristChord", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Song, artist, tab ID, or UG URL") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            trailingIcon = {
                TextButton(onClick = { runSearch() }) { Text("Search") }
            }
        )

        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        if (loading) {
            Spacer(Modifier.height(16.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        if (results.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("Results", style = MaterialTheme.typography.titleMedium)
            LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                items(results) { item ->
                    val alreadySaved = savedSongs.any { it.id == item.id }
                    ListItem(
                        modifier = Modifier.clickable { openPreview(item) },
                        headlineContent = { Text(item.title) },
                        supportingContent = { Text("${item.artist} · ${item.votes} reviews") },
                        trailingContent = {
                            TextButton(
                                enabled = !alreadySaved,
                                onClick = {
                                    val newSong = SavedSong(item.id, item.title, item.artist)
                                    syncToWatch(savedSongs + newSong)
                                }
                            ) {
                                Text(if (alreadySaved) "Saved" else "Save")
                            }
                        }
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Saved songs (synced to watch)", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { forceSync() }) { Text("Force Sync") }
        }
        syncStatus?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(savedSongs, key = { it.id }) { song ->
                ListItem(
                    headlineContent = { Text(song.title) },
                    supportingContent = { Text(song.artist) },
                    trailingContent = {
                        IconButton(onClick = {
                            syncToWatch(savedSongs.filterNot { it.id == song.id })
                        }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Remove")
                        }
                    }
                )
            }
        }
    }
}