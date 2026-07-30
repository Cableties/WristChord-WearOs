package com.example.mobilewristchord.data

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File

private const val FILE_NAME = "saved_songs.json"

private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
private val listType = Types.newParameterizedType(List::class.java, SavedSong::class.java)
private val songListAdapter = moshi.adapter<List<SavedSong>>(listType)

/**
 * Local, on-device storage for the saved-songs list, kept in a plain JSON
 * file in the app's private files directory. This survives app process
 * restarts and phone reboots — normal local storage always would.
 *
 * What makes it survive an actual uninstall/reinstall is Android's Auto
 * Backup for Apps: with `android:allowBackup="true"` in the manifest
 * (already present), the OS automatically includes files in the app's
 * private storage — including this one — in a backup to the user's own
 * Google Drive account (hidden, app-specific storage, doesn't count
 * against their quota), and restores it automatically the next time the
 * app is installed on a device signed into the same Google account. No
 * server, no network code, no extra permissions needed for this to work.
 *
 * The one thing this can't do that a real backend could: restore onto a
 * *different* physical device, or recover if the user's Google account
 * backup is disabled. For a personal single-device use case, that's a
 * reasonable tradeoff for the much simpler setup.
 */
object LocalSavedSongsStore {
    fun load(context: Context): List<SavedSong> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        return try {
            songListAdapter.fromJson(file.readText()) ?: emptyList()
        } catch (e: Exception) {
            // Corrupt or unreadable file — safer to start fresh than crash.
            emptyList()
        }
    }

    fun save(context: Context, songs: List<SavedSong>) {
        val file = File(context.filesDir, FILE_NAME)
        file.writeText(songListAdapter.toJson(songs))
    }
}