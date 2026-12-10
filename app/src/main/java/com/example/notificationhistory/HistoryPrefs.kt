package com.example.notificationhistory

import android.content.Context

class HistoryPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("history_settings", Context.MODE_PRIVATE)
    init {
        if (!prefs.contains("since")) prefs.edit().putLong("since", System.currentTimeMillis()).apply()
    }
    val recording: Boolean get() = prefs.getBoolean("recording", true)
    val since: Long get() = prefs.getLong("since", Long.MAX_VALUE)
    fun setRecording(enabled: Boolean) {
        prefs.edit().putBoolean("recording", enabled).apply {
            if (enabled && !recording) putLong("since", System.currentTimeMillis())
        }.apply()
    }
    fun advanceSince(now: Long) { prefs.edit().putLong("since", now).apply() }
}
