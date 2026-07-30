package com.example.wristchord.presentation.data

import com.squareup.moshi.JsonClass

/** A song the user has saved on the phone, synced to the watch via the Data Layer. */
@JsonClass(generateAdapter = true)
data class SavedSong(
    val id: Long,
    val title: String,
    val artist: String,
    val transposeSemitones: Int = 0
)