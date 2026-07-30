package com.example.wristchord.presentation.data

import android.content.Context
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

private const val SAVED_SONGS_PATH = "/saved_songs"
private const val KEY_SONGS_JSON = "songs_json"

private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
private val listType = Types.newParameterizedType(List::class.java, SavedSong::class.java)
private val songListAdapter = moshi.adapter<List<SavedSong>>(listType)

private fun parseDataMap(dataMap: com.google.android.gms.wearable.DataMap): List<SavedSong> {
    val json = dataMap.getString(KEY_SONGS_JSON) ?: return emptyList()
    return songListAdapter.fromJson(json) ?: emptyList()
}

/**
 * Read-only on the watch side: seeds the current saved-songs list from
 * whatever the phone already synced (so a fresh watch app launch shows the
 * right list immediately, not just future changes), then keeps emitting as
 * the phone pushes updates. Requires both devices to be paired/nearby —
 * there's no server involved.
 */
object SavedSongsSync {
    /**
     * One-shot fetch of whatever's currently stored, without subscribing to
     * future changes. Useful as a manual "refresh" — the live listener in
     * observe() only fires for changes that happen while the watch app is
     * actively running and subscribed; if a save happened while the watch
     * app was closed, this is how you'd pick it up without restarting.
     */
    suspend fun fetchCurrent(context: Context): List<SavedSong> {
        val dataClient = Wearable.getDataClient(context)
        val existing = dataClient.dataItems.await()
        val match = existing.firstOrNull { it.uri.path == SAVED_SONGS_PATH }
        val result = match?.let { parseDataMap(DataMapItem.fromDataItem(it).dataMap) } ?: emptyList()
        existing.release()
        return result
    }

    fun observe(context: Context): Flow<List<SavedSong>> = callbackFlow {
        val dataClient = Wearable.getDataClient(context)

        // Seed with whatever's already stored.
        trySend(fetchCurrent(context))

        val listener = DataClient.OnDataChangedListener { events ->
            for (event in events) {
                if (event.dataItem.uri.path == SAVED_SONGS_PATH) {
                    trySend(parseDataMap(DataMapItem.fromDataItem(event.dataItem).dataMap))
                }
            }
            events.release()
        }
        dataClient.addListener(listener)

        awaitClose { dataClient.removeListener(listener) }
    }
}