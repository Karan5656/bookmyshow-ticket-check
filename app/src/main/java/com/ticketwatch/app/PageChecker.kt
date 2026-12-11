package com.ticketwatch.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONTokener

sealed class CheckResult {
    /** The cinema is listed on the showtimes page: booking is open. */
    data class Open(val snippet: String, val finalUrl: String) : CheckResult()

    /** Page loaded fine but the cinema is not listed yet. [hints] are lines that look similar. */
    data class NotOpen(val reason: String, val hints: List<String>) : CheckResult()

    /** BookMyShow showed a bot check / access-denied page instead of showtimes. */
    data class Blocked(val detail: String) : CheckResult()

    data class Error(val detail: String) : CheckResult()
}

/**
 * Loads a BookMyShow page in an invisible WebView (a real browser engine, so the
 * site's JavaScript runs and cookies are kept) and looks for the cinema name.
 * Must be called on the main thread.
 */
class PageChecker(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    fun check(url: String, cinema: String, onlyDate: Boolean, callback: (CheckResult) -> Unit) {
        val web = WebView(context.applicationContext)
        configure(web)

        var done = false
        fun finish(result: CheckResult) {
            if (done) return
            done = true
            main.removeCallbacksAndMessages(web)
            web.stopLoading()
            web.destroy()
            callback(result)
        }

        // Give up if the page never finishes.
        main.postAtTime({ finish(CheckResult.Error("Page took too long to load")) }, web,
            android.os.SystemClock.uptimeMillis() + TIMEOUT_MS)

        var scheduledRead = false
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, loadedUrl: String) {
                if (scheduledRead || done) return
                scheduledRead = true
                // The showtimes list is drawn by JavaScript after the page loads; wait for it.
                main.postAtTime({ readPage(web, url, cinema, onlyDate, ::finish) }, web,
                    android.os.SystemClock.uptimeMillis() + RENDER_WAIT_MS)
            }
        }
        web.loadUrl(url)
    }

    private fun readPage(web: WebView, watchedUrl: String, cinema: String, onlyDate: Boolean, finish: (CheckResult) -> Unit) {
        val js = "(function(){return JSON.stringify({href: location.href, title: document.title, " +
            "text: document.body ? document.body.innerText : ''});})()"
        web.evaluateJavascript(js) { raw ->
            try {
                // evaluateJavascript returns a JSON-encoded string literal.
                val decoded = JSONTokener(raw).nextValue() as? String
                    ?: return@evaluateJavascript finish(CheckResult.Error("Could not read page"))
                val obj = JSONObject(decoded)
                finish(evaluate(watchedUrl, cinema, onlyDate, obj.optString("href"), obj.optString("title"), obj.optString("text")))
            } catch (e: Exception) {
                finish(CheckResult.Error("Could not read page: ${e.message}"))
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    companion object {
        private const val TIMEOUT_MS = 60_000L
        private const val RENDER_WAIT_MS = 8_000L

        fun configure(web: WebView) {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            // Look like regular mobile Chrome rather than an embedded WebView.
            web.settings.userAgentString = web.settings.userAgentString
                .replace("; wv", "")
                .replace(Regex("Version/\\d+\\.\\d+ "), "")
            android.webkit.CookieManager.getInstance().setAcceptCookie(true)
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        }

        fun normalize(s: String): String =
            s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        private val GENERIC_WORDS = setOf(
            "the", "theatre", "theater", "cinema", "cinemas", "mall", "multiplex", "screen", "and"
        )

        private val BLOCK_MARKERS = listOf(
            "just a moment", "verify you are human", "access denied", "are you a robot",
            "checking your browser", "request blocked", "captcha"
        )

        /** Pure decision logic, kept separate so it is easy to reason about. */
        fun evaluate(watchedUrl: String, cinema: String, onlyDate: Boolean, finalUrl: String, title: String, text: String): CheckResult {
            val nText = normalize(text)
            val nTitle = normalize(title)
            if (nText.length < 200 && BLOCK_MARKERS.any { nText.contains(it) || nTitle.contains(it) }) {
                return CheckResult.Blocked(title.ifBlank { text.take(120) })
            }
            if (BLOCK_MARKERS.take(4).any { nTitle.contains(it) }) {
                return CheckResult.Blocked(title)
            }
            if (nText.isBlank()) return CheckResult.Error("Page was empty")

            // If the watched link is for a specific date (…/20261218), BookMyShow redirects
            // to the nearest date that has shows. A different date means our date isn't open yet.
            val wantedDate = Regex("(20\\d{6})(?!\\d)").findAll(watchedUrl.substringBefore('?')).lastOrNull()?.value
            if (onlyDate && wantedDate != null && !finalUrl.contains(wantedDate)) {
                return CheckResult.NotOpen("Bookings for ${prettyDate(wantedDate)} are not open yet", emptyList())
            }

            val nCinema = normalize(cinema)
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (nCinema.isNotEmpty() && nText.contains(nCinema)) {
                val line = lines.firstOrNull { normalize(it).contains(nCinema) } ?: cinema
                return CheckResult.Open(line.take(140), finalUrl)
            }
            // Looser match: one line containing every distinctive word of the cinema name,
            // so "Palladium Mall IMAX Theatre" also matches e.g. "PVR: Palladium IMAX, Ahmedabad".
            val key = nCinema.split(" ").filter { it.length >= 3 && it !in GENERIC_WORDS }
            if (key.isNotEmpty()) {
                val line = lines.firstOrNull { l -> val n = " " + normalize(l) + " "; key.all { n.contains(" $it ") } }
                if (line != null && line.length < 160) return CheckResult.Open(line, finalUrl)
            }

            // Help the user get the exact cinema name right: show lines sharing a word with it.
            val words = nCinema.split(" ").filter { it.length >= 4 }
            val hints = lines.filter { l -> val n = normalize(l); words.any { n.contains(it) } && l.length < 120 }
                .distinct().take(6)
            return CheckResult.NotOpen("Cinema not listed yet", hints)
        }

        private fun prettyDate(d: String) = "${d.substring(6, 8)}/${d.substring(4, 6)}/${d.substring(0, 4)}"
    }
}
