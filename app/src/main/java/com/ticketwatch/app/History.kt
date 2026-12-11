package com.ticketwatch.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What a check found, used for the colour of each history row. */
enum class Kind { OPEN, NOT_OPEN, BLOCKED, ERROR, INFO }

data class HistoryEntry(
    val time: Long,
    val kind: Kind,
    val message: String,
    val manual: Boolean,
    val date: String,
)

/** Log of every check, newest first, stored as a small JSON file. Keeps the latest 500. */
object History {
    private const val MAX = 500
    private const val FILE = "history.json"
    private val lock = Any()

    fun add(ctx: Context, kind: Kind, message: String, manual: Boolean, date: String) = synchronized(lock) {
        val list = load(ctx).toMutableList()
        list.add(0, HistoryEntry(System.currentTimeMillis(), kind, message, manual, date))
        save(ctx, list.take(MAX))
        // Bumping this pref lets an open screen refresh itself.
        Prefs(ctx).historyVersion = System.currentTimeMillis()
    }

    fun load(ctx: Context): List<HistoryEntry> = synchronized(lock) {
        val f = File(ctx.filesDir, FILE)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                HistoryEntry(
                    o.getLong("t"),
                    runCatching { Kind.valueOf(o.getString("k")) }.getOrDefault(Kind.INFO),
                    o.optString("m"),
                    o.optBoolean("manual"),
                    o.optString("d"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun clear(ctx: Context) = synchronized(lock) {
        File(ctx.filesDir, FILE).delete()
        Prefs(ctx).historyVersion = System.currentTimeMillis()
    }

    private fun save(ctx: Context, list: List<HistoryEntry>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("t", it.time).put("k", it.kind.name).put("m", it.message)
                .put("manual", it.manual).put("d", it.date))
        }
        val f = File(ctx.filesDir, FILE)
        val tmp = File(ctx.filesDir, "$FILE.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(f)
    }

    /** Converts a check result into a history row (and a short line for the status card). */
    fun describe(result: CheckResult): Pair<Kind, String> = when (result) {
        is CheckResult.Open -> Kind.OPEN to "On sale! ${result.summary}"
        is CheckResult.NotOpen -> Kind.NOT_OPEN to (result.reason +
            if (result.hints.isNotEmpty()) ". Cinemas that day: " + result.hints.joinToString(" · ") else "")
        is CheckResult.Blocked -> Kind.BLOCKED to "BookMyShow showed a bot check"
        is CheckResult.Error -> Kind.ERROR to result.detail
        CheckResult.Offline -> Kind.ERROR to "No internet connection"
    }
}
