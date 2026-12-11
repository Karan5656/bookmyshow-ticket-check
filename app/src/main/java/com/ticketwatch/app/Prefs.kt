package com.ticketwatch.app

import android.content.Context

/** Small wrapper around SharedPreferences for what we are watching. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("watch", Context.MODE_PRIVATE)

    var url: String
        get() = sp.getString("url", "") ?: ""
        set(v) = sp.edit().putString("url", v).apply()

    var cinema: String
        get() = sp.getString("cinema", "") ?: ""
        set(v) = sp.edit().putString("cinema", v).apply()

    /** Show date to watch, yyyyMMdd. */
    var date: String
        get() = sp.getString("date", "") ?: ""
        set(v) = sp.edit().putString("date", v).apply()

    var watching: Boolean
        get() = sp.getBoolean("watching", false)
        set(v) = sp.edit().putBoolean("watching", v).apply()

    var lastStatus: String
        get() = sp.getString("lastStatus", "") ?: ""
        set(v) = sp.edit().putString("lastStatus", v).apply()

    var lastKind: String
        get() = sp.getString("lastKind", "") ?: ""
        set(v) = sp.edit().putString("lastKind", v).apply()

    var lastCheckAt: Long
        get() = sp.getLong("lastCheckAt", 0L)
        set(v) = sp.edit().putLong("lastCheckAt", v).apply()

    var nextCheckAt: Long
        get() = sp.getLong("nextCheckAt", 0L)
        set(v) = sp.edit().putLong("nextCheckAt", v).apply()

    /** When the last automatic check started; used to spot checks Android delayed. */
    var lastAutoCheckAt: Long
        get() = sp.getLong("lastAutoCheckAt", 0L)
        set(v) = sp.edit().putLong("lastAutoCheckAt", v).apply()

    var historyVersion: Long
        get() = sp.getLong("historyVersion", 0L)
        set(v) = sp.edit().putLong("historyVersion", v).apply()

    fun registerListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener) =
        sp.registerOnSharedPreferenceChangeListener(l)

    fun unregisterListener(l: android.content.SharedPreferences.OnSharedPreferenceChangeListener) =
        sp.unregisterOnSharedPreferenceChangeListener(l)

    var blockedStreak: Int
        get() = sp.getInt("blockedStreak", 0)
        set(v) = sp.edit().putInt("blockedStreak", v).apply()
}
