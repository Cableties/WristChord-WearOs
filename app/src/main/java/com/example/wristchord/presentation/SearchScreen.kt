package com.example.wristchord.presentation.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.example.wristchord.presentation.data.ApiClient
import com.example.wristchord.presentation.data.SearchResultItem

/**
 * Typing on a watch is miserable, so search is voice-driven: tap the
 * button, speak a song name, and results stream in below it. Tapping a
 * result navigates to the chord screen for that tab id.
 */
@Composable
fun SearchScreen(onTabSelected: (Long) -> Unit) {
    var query by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<SearchResultItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val listState = rememberScalingLazyListState()

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                query = spoken
            }
        }
    }

    // Re-run the search whenever a new query comes back from voice input.
    LaunchedEffect(query) {
        val q = query ?: return@LaunchedEffect
        loading = true
        error = null
        try {
            val response = ApiClient.api.search(q)
            results = response.results
        } catch (e: Exception) {
            error = "Search failed: ${e.message}"
        } finally {
            loading = false
        }
    }

    fun launchVoiceSearch() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Song or artist")
        }
        voiceLauncher.launch(intent)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(vertical = 24.dp)
        ) {
            item {
                Button(
                    onClick = { launchVoiceSearch() },
                    label = { Text(if (query == null) "Search by voice" else query!!) },
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }

            if (loading) {
                item {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }

            error?.let { msg ->
                item { Text(msg, color = MaterialTheme.colorScheme.error) }
            }

            items(results.size) { index ->
                val item = results[index]
                Button(
                    onClick = { onTabSelected(item.id) },
                    label = { Text(item.title, maxLines = 1) },
                    secondaryLabel = {
                        Text(
                            "${item.artist} · ${item.votes} reviews",
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
    }
}