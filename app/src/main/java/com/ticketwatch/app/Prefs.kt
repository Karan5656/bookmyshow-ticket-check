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

    var onlyDate: Boolean
        get() = sp.getBoolean("onlyDate", false)
        set(v) = sp.edit().putBoolean("onlyDate", v).apply()

    var watching: Boolean
        get() = sp.getBoolean("watching", false)
        set(v) = sp.edit().putBoolean("watching", v).apply()

    var lastStatus: String
        get() = sp.getString("lastStatus", "") ?: ""
        set(v) = sp.edit().putString("lastStatus", v).apply()

    var blockedStreak: Int
        get() = sp.getInt("blockedStreak", 0)
        set(v) = sp.edit().putInt("blockedStreak", v).apply()
}
