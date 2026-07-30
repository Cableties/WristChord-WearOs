package com.example.wristchord.presentation.data

import android.content.Context

private const val PREFS_NAME = "wristchord_speed_prefs"

/**
 * Remembers the auto-scroll speed you last set for a given song, purely
 * locally on the watch. Unlike transpose (a musical property of the song,
 * relevant on the phone too), scroll speed is a watch-side playback
 * preference — it doesn't need to go through the phone's Data Layer sync
 * at all, so this is deliberately simple local key-value storage rather
 * than extending the synced SavedSong data model.
 */
object SpeedPreferences {
    fun getSpeed(context: Context, tabId: Long): Float? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getFloat("speed_$tabId", -1f)
        return if (stored > 0f) stored else null
    }

    fun setSpeed(context: Context, tabId: Long, speed: Float) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putFloat("speed_$tabId", speed).apply()
    }
}