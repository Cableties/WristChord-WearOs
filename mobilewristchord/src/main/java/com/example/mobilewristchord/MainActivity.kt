package com.example.mobilewristchord

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MusicNote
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

private enum class PhoneScreen(val label: String) {
    SEARCH("Search"),
    SAVED("Saved"),
    CHORDS("Chords")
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

    var currentScreen by remember { mutableStateOf(PhoneScreen.SEARCH) }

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

    // Preview screen state — set when the user taps a search result, a
    // direct tab ID/URL, or an existing saved song to edit.
    var previewingItem by remember { mutableStateOf<SearchResultItem?>(null) }
    var previewTab by remember { mutableStateOf<TabResponse?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    // True when the preview was opened from the Saved screen to edit an
    // already-saved song, rather than from a fresh search result — changes
    // the Save button to stay enabled (so a new transpose can actually be
    // applied) and to update the existing entry instead of adding a duplicate.
    var editingExisting by remember { mutableStateOf(false) }
    var editingInitialTranspose by remember { mutableStateOf(0) }

    fun openPreview(item: SearchResultItem, isEditingExisting: Boolean = false, initialTranspose: Int = 0) {
        previewingItem = item
        editingExisting = isEditingExisting
        editingInitialTranspose = initialTranspose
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
            // actual fetched TabResponse says, and onSave below already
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
            isEditing = editingExisting,
            initialTransposeSemitones = editingInitialTranspose,
            onBack = { previewingItem = null },
            onSave = { transposeSemitones ->
                // Prefer the actually-fetched tab's title/artist over the
                // search result's — more reliable, and necessary for direct
                // tab ID/URL entries, which have no real search result to
                // draw a title/artist from at all.
                val title = previewTab?.title ?: currentPreviewItem.title
                val artist = previewTab?.artist ?: currentPreviewItem.artist
                val updated = if (editingExisting) {
                    // Preserve the original savedAtEpochMs — editing an
                    // existing song's transpose isn't "adding" it again, so
                    // it shouldn't jump to the top of a recency sort.
                    val existing = savedSongs.find { it.id == currentPreviewItem.id }
                    val newSong = SavedSong(currentPreviewItem.id, title, artist, transposeSemitones, savedAtEpochMs = existing?.savedAtEpochMs ?: System.currentTimeMillis())
                    savedSongs.map { if (it.id == currentPreviewItem.id) newSong else it }
                } else {
                    val newSong = SavedSong(currentPreviewItem.id, title, artist, transposeSemitones, savedAtEpochMs = System.currentTimeMillis())
                    savedSongs + newSong
                }
                syncToWatch(updated)
            }
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = currentScreen == PhoneScreen.SEARCH,
                    onClick = { currentScreen = PhoneScreen.SEARCH },
                    icon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    label = { Text(PhoneScreen.SEARCH.label) }
                )
                NavigationBarItem(
                    selected = currentScreen == PhoneScreen.SAVED,
                    onClick = { currentScreen = PhoneScreen.SAVED },
                    icon = { Icon(Icons.Filled.Favorite, contentDescription = null) },
                    label = { Text(PhoneScreen.SAVED.label) }
                )
                NavigationBarItem(
                    selected = currentScreen == PhoneScreen.CHORDS,
                    onClick = { currentScreen = PhoneScreen.CHORDS },
                    icon = { Icon(Icons.Filled.MusicNote, contentDescription = null) },
                    label = { Text(PhoneScreen.CHORDS.label) }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentScreen) {
                PhoneScreen.SEARCH -> SearchScreenContent(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = { runSearch() },
                    results = results,
                    loading = loading,
                    error = error,
                    savedSongs = savedSongs,
                    onResultClick = { item -> openPreview(item) },
                    onQuickSave = { item ->
                        val newSong = SavedSong(item.id, item.title, item.artist, savedAtEpochMs = System.currentTimeMillis())
                        syncToWatch(savedSongs + newSong)
                    }
                )
                PhoneScreen.SAVED -> SavedSongsScreenContent(
                    savedSongs = savedSongs,
                    syncStatus = syncStatus,
                    onForceSync = { forceSync() },
                    onSongClick = { song ->
                        openPreview(
                            SearchResultItem(id = song.id, title = song.title, artist = song.artist, type = "", rating = 0.0, votes = 0),
                            isEditingExisting = true,
                            initialTranspose = song.transposeSemitones
                        )
                    },
                    onDelete = { song ->
                        syncToWatch(savedSongs.filterNot { it.id == song.id })
                    }
                )
                PhoneScreen.CHORDS -> ChordsScreenContent()
            }
        }
    }
}

private enum class SearchSortOption(val label: String) {
    REVIEWS("Most reviews"),
    RATING("Highest rated"),
    TITLE("Title A-Z")
}

private enum class SearchTypeFilter(val label: String) {
    ALL("All types"),
    CHORDS("Chords"),
    UKULELE("Ukulele Chords")
}

@Composable
private fun SearchScreenContent(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    results: List<SearchResultItem>,
    loading: Boolean,
    error: String?,
    savedSongs: List<SavedSong>,
    onResultClick: (SearchResultItem) -> Unit,
    onQuickSave: (SearchResultItem) -> Unit
) {
    var sortOption by remember { mutableStateOf(SearchSortOption.REVIEWS) }
    var typeFilter by remember { mutableStateOf(SearchTypeFilter.ALL) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var filterMenuExpanded by remember { mutableStateOf(false) }

    val displayedResults = remember(results, sortOption, typeFilter) {
        val filtered = when (typeFilter) {
            SearchTypeFilter.ALL -> results
            SearchTypeFilter.CHORDS -> results.filter { it.type == "Chords" }
            SearchTypeFilter.UKULELE -> results.filter { it.type == "Ukulele Chords" }
        }
        when (sortOption) {
            SearchSortOption.REVIEWS -> filtered.sortedByDescending { it.votes }
            SearchSortOption.RATING -> filtered.sortedByDescending { it.rating }
            SearchSortOption.TITLE -> filtered.sortedBy { it.title.lowercase() }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("WristChord", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Song, artist, tab ID, or UG URL") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            trailingIcon = {
                TextButton(onClick = onSearch) { Text("Search") }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box {
                    OutlinedButton(onClick = { sortMenuExpanded = true }) {
                        Text("Sort: ${sortOption.label}")
                    }
                    DropdownMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                        SearchSortOption.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = { sortOption = option; sortMenuExpanded = false }
                            )
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { filterMenuExpanded = true }) {
                        Text("Filter: ${typeFilter.label}")
                    }
                    DropdownMenu(expanded = filterMenuExpanded, onDismissRequest = { filterMenuExpanded = false }) {
                        SearchTypeFilter.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                onClick = { typeFilter = option; filterMenuExpanded = false }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Results (${displayedResults.size})", style = MaterialTheme.typography.titleMedium)
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(displayedResults) { item ->
                    val alreadySaved = savedSongs.any { it.id == item.id }
                    ListItem(
                        modifier = Modifier.clickable { onResultClick(item) },
                        headlineContent = { Text(item.title) },
                        supportingContent = { Text("${item.artist} · ${item.type} · ${item.votes} reviews") },
                        trailingContent = {
                            TextButton(
                                enabled = !alreadySaved,
                                onClick = { onQuickSave(item) }
                            ) {
                                Text(if (alreadySaved) "Saved" else "Save")
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChordsScreenContent(
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Chord library", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(4.dp))
        Text(
            "Tap any chord's diagram to cycle through alternate fingerings, moving further up the neck each tap.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
        )
        Spacer(Modifier.height(16.dp))

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(ALL_CHORD_ROOTS) { root ->
                Text(
                    root,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                LazyRow {
                    items(CHORD_QUALITY_LABELS) { (suffix, _) ->
                        UkuleleChordDiagram(
                            label = "$root$suffix",
                            modifier = Modifier.width(60.dp).padding(horizontal = 4.dp)
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

private val ALL_CHORD_ROOTS = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

// Every quality ukuleleShapeFor supports, paired with a short display
// label — kept in one place so the library and any future chord-quality
// UI stay in sync with what the algorithm actually covers.
private val CHORD_QUALITY_LABELS = listOf(
    "" to "Major",
    "m" to "Minor",
    "7" to "7th",
    "m7" to "Min7",
    "maj7" to "Maj7",
    "sus4" to "Sus4",
    "7sus4" to "7Sus4",
    "sus2" to "Sus2",
    "add9" to "Add9",
    "dim" to "Dim"
)

private enum class SavedSortOption(val label: String) {
    TITLE("Title A-Z"),
    ARTIST("Artist A-Z"),
    RECENT("Recently added")
}

@Composable
private fun SavedSongsScreenContent(
    savedSongs: List<SavedSong>,
    syncStatus: String?,
    onForceSync: () -> Unit,
    onSongClick: (SavedSong) -> Unit,
    onDelete: (SavedSong) -> Unit
) {
    var sortOption by remember { mutableStateOf(SavedSortOption.TITLE) }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    val sortedSongs = remember(savedSongs, sortOption) {
        when (sortOption) {
            SavedSortOption.TITLE -> savedSongs.sortedBy { it.title.lowercase() }
            SavedSortOption.ARTIST -> savedSongs.sortedBy { it.artist.lowercase() }
            SavedSortOption.RECENT -> savedSongs.sortedByDescending { it.savedAtEpochMs }
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Saved songs (synced to watch)", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onForceSync) { Text("Force Sync") }
        }
        syncStatus?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(8.dp))

        if (savedSongs.isEmpty()) {
            Text(
                "No saved songs yet — find one on the Search tab.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
        } else {
            Box {
                OutlinedButton(onClick = { sortMenuExpanded = true }) {
                    Text("Sort: ${sortOption.label}")
                }
                DropdownMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                    SavedSortOption.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = { sortOption = option; sortMenuExpanded = false }
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(sortedSongs, key = { it.id }) { song ->
                ListItem(
                    modifier = Modifier.clickable { onSongClick(song) },
                    headlineContent = { Text(song.title) },
                    supportingContent = {
                        val transposeSuffix = when {
                            song.transposeSemitones > 0 -> " · +${song.transposeSemitones}"
                            song.transposeSemitones < 0 -> " · ${song.transposeSemitones}"
                            else -> ""
                        }
                        Text("${song.artist}$transposeSuffix")
                    },
                    trailingContent = {
                        IconButton(onClick = { onDelete(song) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Remove")
                        }
                    }
                )
            }
        }
    }
}