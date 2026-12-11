package com.ticketwatch.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONTokener

/** One show found on the page. */
data class Show(val venue: String, val date: String, val time: String, val avail: String)

sealed class CheckResult {
    /** Shows exist for the wanted date (and cinema, if one was given). */
    data class Open(val summary: String) : CheckResult()

    /** Page read fine, but nothing is on sale for the wanted date yet. */
    data class NotOpen(val reason: String, val hints: List<String>) : CheckResult()

    /** BookMyShow showed a bot check / access-denied page instead of showtimes. */
    data class Blocked(val detail: String) : CheckResult()

    data class Error(val detail: String) : CheckResult()

    /** Phone had no internet, so nothing was loaded. */
    object Offline : CheckResult()
}

/**
 * Loads a BookMyShow showtimes page in an invisible WebView (a real browser engine, so
 * the site's scripts and cookies work) and reads the show list from the page's data.
 *
 * Why not just look at the URL or date strip: when a date is not on sale yet, BookMyShow
 * silently shows the nearest date that is, while keeping your date in the URL. The only
 * reliable signal is the `showDateCode` carried by each individual show.
 *
 * Must be called on the main thread.
 */
class PageChecker(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())

    fun check(url: String, date: String, cinema: String, callback: (CheckResult) -> Unit) {
        if (!isOnline(context)) {
            callback(CheckResult.Offline)
            return
        }
        val web = WebView(context.applicationContext)
        configure(web)

        var done = false
        fun finish(result: CheckResult) {
            if (done) return
            done = true
            main.removeCallbacksAndMessages(web)
            web.stopLoading()
            web.destroy()
            CookieManager.getInstance().flush()
            callback(result)
        }

        main.postAtTime({ finish(CheckResult.Error("Page took too long to load")) }, web,
            SystemClock.uptimeMillis() + TIMEOUT_MS)

        var attempts = 0
        fun read() {
            if (done) return
            attempts++
            web.evaluateJavascript(EXTRACT_JS) { raw ->
                val result = parse(raw, date, cinema)
                // A bot check usually clears itself after a few seconds; give it a chance.
                val retry = (result is CheckResult.Blocked || result is CheckResult.Error) && attempts < 4
                if (retry) main.postAtTime({ read() }, web, SystemClock.uptimeMillis() + 5_000L)
                else finish(result)
            }
        }

        var started = false
        web.webViewClient = object : WebViewClient() {
            // The page itself failed to load (connection dropped, DNS failure, …): report it now
            // instead of waiting for the timeout.
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                finish(if (!isOnline(context)) CheckResult.Offline
                       else CheckResult.Error("Couldn't load the page (${error.description})"))
            }
            override fun onPageFinished(view: WebView, loadedUrl: String) {
                if (started || done) return
                started = true
                main.postAtTime({ read() }, web, SystemClock.uptimeMillis() + 4_000L)
            }
        }
        web.loadUrl(url)
    }

    private fun parse(raw: String?, date: String, cinema: String): CheckResult = try {
        // evaluateJavascript hands back a JSON-encoded string literal.
        val decoded = JSONTokener(raw ?: "null").nextValue() as? String
            ?: throw IllegalStateException("no data")
        val obj = JSONObject(decoded)
        val arr = obj.optJSONArray("shows")
        val shows = (0 until (arr?.length() ?: 0)).map { i ->
            val s = arr!!.getJSONObject(i)
            Show(s.optString("v"), s.optString("d"), s.optString("t"), s.optString("a"))
        }
        evaluate(date, cinema, obj.optBoolean("hasState"), obj.optString("title"), obj.optString("text"), shows)
    } catch (e: Exception) {
        CheckResult.Error("Could not read the page")
    }

    companion object {
        private const val TIMEOUT_MS = 70_000L

        fun isOnline(ctx: Context): Boolean {
            val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return true
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

        @SuppressLint("SetJavaScriptEnabled")
        fun configure(web: WebView) {
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            // Look like regular mobile Chrome rather than an embedded WebView.
            web.settings.userAgentString = web.settings.userAgentString
                .replace("; wv", "")
                .replace(Regex("Version/\\d+\\.\\d+ "), "")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        }

        /**
         * Runs inside the page. Walks window.__INITIAL_STATE__ for "venue-card" entries and the
         * shows under them; falls back to scanning the page source if the object isn't there.
         */
        private val EXTRACT_JS = """
            (function(){
              var shows = [];
              function walk(o, venue, depth){
                if (!o || typeof o !== 'object' || depth > 60) return;
                if (Array.isArray(o)) { for (var i=0;i<o.length;i++) walk(o[i], venue, depth+1); return; }
                var ad = o.additionalData;
                if (o.type === 'venue-card' && ad && ad.venueName) venue = ad.venueName;
                if (ad && ad.showDateCode) {
                  shows.push({v: venue || '', d: String(ad.showDateCode), t: ad.showTime || o.title || '', a: String(ad.availStatus || '')});
                }
                for (var k in o) { if (k !== 'additionalData') walk(o[k], venue, depth+1); }
              }
              var hasState = false;
              try { if (window.__INITIAL_STATE__) { hasState = true; walk(window.__INITIAL_STATE__, '', 0); } } catch(e) {}
              if (!shows.length) {
                var html = document.documentElement.innerHTML;
                if (html.indexOf('__INITIAL_STATE__') >= 0 || html.indexOf('showtimesSections') >= 0) hasState = true;
                var venueRe = /"venueName":"([^"]*)"/g, showRe = /"availStatus":"(\d*)"[^{}]*?"showDateCode":"(\d{8})"[^{}]*?"showTime":"([^"]*)"/g;
                var marks = [], m;
                while ((m = venueRe.exec(html))) marks.push([m.index, m[1]]);
                while ((m = showRe.exec(html))) {
                  var v = ''; for (var j=0;j<marks.length && marks[j][0] < m.index;j++) v = marks[j][1];
                  shows.push({v: v, d: m[2], t: m[3], a: m[1]});
                }
              }
              var text = document.body ? document.body.innerText.slice(0, 600) : '';
              return JSON.stringify({hasState: hasState, title: document.title, text: text, shows: shows});
            })()
        """.trimIndent()

        fun normalize(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

        private val GENERIC_WORDS = setOf(
            "the", "theatre", "theater", "cinema", "cinemas", "mall", "multiplex", "screen", "and"
        )

        private val BLOCK_MARKERS = listOf(
            "just a moment", "verify you are human", "access denied", "are you a robot",
            "checking your browser", "request blocked", "attention required"
        )

        /** True if the BookMyShow venue name is the cinema the user typed. */
        fun venueMatches(venue: String, cinema: String): Boolean {
            val v = normalize(venue)
            val c = normalize(cinema)
            if (c.isEmpty()) return true
            if (v.contains(c) || (v.isNotEmpty() && c.contains(v))) return true
            // Every distinctive word typed must appear: "Palladium Mall IMAX Theatre" matches
            // "Cinepolis: Palladium IMAX, Ahmedabad".
            val key = c.split(" ").filter { it.length >= 3 && it !in GENERIC_WORDS }
            val padded = " $v "
            return key.isNotEmpty() && key.all { padded.contains(" $it ") }
        }

        fun evaluate(
            date: String, cinema: String, hasState: Boolean, title: String, text: String, shows: List<Show>
        ): CheckResult {
            if (shows.isEmpty()) {
                val t = normalize("$title $text")
                if (BLOCK_MARKERS.any { t.contains(it) }) return CheckResult.Blocked(title.ifBlank { "bot check" })
                // A page we don't recognise is an error, never "not open": we'd rather retry
                // than tell you nothing is on sale when we simply couldn't read it.
                if (!hasState) return CheckResult.Error("Didn't recognise the page (is it a BookMyShow showtimes link?)")
                return CheckResult.NotOpen("No shows on sale yet for this movie", emptyList())
            }

            val onDate = shows.filter { it.date == date }
            val matching = onDate.filter { venueMatches(it.venue, cinema) }
            if (matching.isNotEmpty()) {
                val venues = matching.map { it.venue }.filter { it.isNotBlank() }.distinct()
                val first = matching.first()
                val summary = buildString {
                    append("${matching.size} show${if (matching.size == 1) "" else "s"} on ${pretty(date)}")
                    if (venues.isNotEmpty()) append(" at ${venues.size} cinema${if (venues.size == 1) "" else "s"}")
                    append(". First: ${first.time}")
                    if (first.venue.isNotBlank()) append(", ${first.venue}")
                }
                return CheckResult.Open(summary)
            }

            val openDates = shows.map { it.date }.distinct().sorted().joinToString(", ") { pretty(it) }
            if (onDate.isNotEmpty()) {
                // The date is open, just not at the chosen cinema.
                val names = onDate.map { it.venue }.filter { it.isNotBlank() }.distinct().take(8)
                return CheckResult.NotOpen("${pretty(date)} is on sale, but not at \"$cinema\" yet", names)
            }
            return CheckResult.NotOpen("${pretty(date)} not on sale yet (on sale now: $openDates)", emptyList())
        }

        private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        fun pretty(d: String): String = try {
            "${d.substring(6, 8).toInt()} ${MONTHS[d.substring(4, 6).toInt() - 1]}"
        } catch (e: Exception) { d }

        /**
         * Turns any BookMyShow movie link into the showtimes link for [date] (yyyyMMdd).
         * Handles both …/buytickets/ET123/20261211?… and the movie info page …/ET123.
         */
        fun linkForDate(link: String, date: String): String? {
            val m = Regex("^(https?://[^/]*bookmyshow\\.com/movies/[^/?#]+/[^/?#]+)/(?:buytickets/)?(ET\\d+)(?:/\\d{8})?/?([?#].*)?$")
                .find(link.trim()) ?: return null
            val (base, code, rest) = m.destructured
            return "$base/buytickets/$code/$date$rest"
        }
    }
}
