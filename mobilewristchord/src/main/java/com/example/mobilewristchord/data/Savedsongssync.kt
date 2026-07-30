package com.example.mobilewristchord.data

import android.content.Context
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.tasks.await

private const val SAVED_SONGS_PATH = "/saved_songs"
private const val KEY_SONGS_JSON = "songs_json"

private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
private val listType = Types.newParameterizedType(List::class.java, SavedSong::class.java)
private val songListAdapter = moshi.adapter<List<SavedSong>>(listType)

/**
 * Write-only on the phone side: pushes the full saved-songs list as one
 * JSON blob to a single Data Layer path. The watch reads this same path.
 * Requires both devices paired via the Wear OS companion app — there's no
 * server involved, so this won't work if the phone and watch aren't
 * currently connected to each other (WiFi/Bluetooth relay, or the watch
 * just isn't paired to this phone).
 */
object SavedSongsSync {
    suspend fun push(context: Context, songs: List<SavedSong>) {
        val dataClient = Wearable.getDataClient(context)
        val request = PutDataMapRequest.create(SAVED_SONGS_PATH).apply {
            dataMap.putString(KEY_SONGS_JSON, songListAdapter.toJson(songs))
            // Included so the DataItem is considered "changed" even if the
            // song list content is identical to before (e.g. re-adding the
            // same song after removing it) — otherwise the platform may
            // dedupe an identical payload and the watch never gets notified.
            dataMap.putLong("updated_at", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()

        dataClient.putDataItem(request).await()
    }
}