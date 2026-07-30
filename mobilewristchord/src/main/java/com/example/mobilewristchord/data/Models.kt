package com.example.mobilewristchord.data

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class SavedSong(
    val id: Long,
    val title: String,
    val artist: String,
    val transposeSemitones: Int = 0,
    val bpm: Int = 0, // 0 = not set; used to calibrate auto-scroll baseline speed
    val savedAtEpochMs: Long = 0 // 0 = unknown (e.g. saved before this field existed); set once when first added, preserved across later edits
)

@JsonClass(generateAdapter = true)
data class SearchResultItem(
    val id: Long,
    val title: String,
    val artist: String,
    val type: String,
    val rating: Double,
    val votes: Long
)

@JsonClass(generateAdapter = true)
data class SearchResponse(
    val results: List<SearchResultItem>
)

@JsonClass(generateAdapter = true)
data class ChordPosition(
    val symbol: String,
    val offset: Int
)

@JsonClass(generateAdapter = true)
data class ChordLine(
    val lyrics: String,
    val chords: List<ChordPosition>
)

@JsonClass(generateAdapter = true)
data class TabResponse(
    val id: Long,
    val title: String,
    val artist: String,
    val key: String,
    val capo: Int,
    val lines: List<ChordLine>
)