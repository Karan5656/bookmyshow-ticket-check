package com.ticketwatch.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.app.DatePickerDialog
import android.widget.EditText
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var urlInput: EditText
    private lateinit var cinemaInput: EditText
    private lateinit var dateButton: Button
    private lateinit var status: TextView
    private lateinit var watchButton: Button
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        Notifications.createChannels(this)

        urlInput = findViewById(R.id.urlInput)
        cinemaInput = findViewById(R.id.cinemaInput)
        dateButton = findViewById(R.id.dateButton)
        status = findViewById(R.id.statusText)
        watchButton = findViewById(R.id.watchButton)
        web = findViewById(R.id.webView)

        PageChecker.configure(web)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val scheme = req.url.scheme ?: ""
                return scheme != "http" && scheme != "https" // keep app-links / intents out
            }
            override fun onPageFinished(view: WebView, url: String) {
                // Keep the box in step with the page you browsed to, so "Watch" watches it.
                if (url.contains("bookmyshow.com/movies/")) urlInput.setText(url)
            }
        }

        urlInput.setText(prefs.url)
        cinemaInput.setText(prefs.cinema)
        showDate()
        dateButton.setOnClickListener { pickDate() }
        handleShare(intent)

        findViewById<Button>(R.id.goButton).setOnClickListener { openTyped() }
        urlInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO) { openTyped(); true } else false
        }
        findViewById<Button>(R.id.testButton).setOnClickListener { checkNow() }
        watchButton.setOnClickListener { toggleWatch() }

        web.loadUrl(prefs.url.ifBlank { "https://in.bookmyshow.com/" })
        askPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && web.canGoBack()) { web.goBack(); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val link = Regex("https?://\\S+").find(text)?.value ?: return
        urlInput.setText(link)
        web.loadUrl(link)
    }

    private fun openTyped() {
        var u = urlInput.text.toString().trim()
        if (u.isEmpty()) return
        if (!u.startsWith("http")) u = "https://$u"
        web.loadUrl(u)
    }

    private fun saveInputs(): Boolean {
        val u = urlInput.text.toString().trim()
        val c = cinemaInput.text.toString().trim()
        if (!u.contains("bookmyshow.com")) { status.text = "Paste or open a BookMyShow link first."; return false }
        if (PageChecker.linkForDate(u, "20000101") == null) {
            status.text = "That doesn't look like a BookMyShow movie link (it should contain /movies/<city>/<movie>/…/ET…)."
            return false
        }
        if (prefs.date.isBlank()) { status.text = "Pick the date you want to watch first."; pickDate(); return false }
        prefs.url = u
        prefs.cinema = c
        return true
    }

    private fun checkNow() {
        if (!saveInputs()) return
        status.text = "Checking… (takes about 10 seconds)"
        val target = PageChecker.linkForDate(prefs.url, prefs.date) ?: prefs.url
        web.loadUrl(target)
        PageChecker(this).check(target, prefs.date, prefs.cinema) { r ->
            status.text = when (r) {
                is CheckResult.Open -> "ON SALE now: ${r.summary}"
                is CheckResult.NotOpen -> buildString {
                    append("Not yet: ${r.reason}.")
                    if (r.hints.isNotEmpty()) {
                        append("\nCinemas showing that day (copy the exact name if yours is listed):\n• ")
                        append(r.hints.joinToString("\n• "))
                    }
                }
                is CheckResult.Blocked -> "BookMyShow showed a bot check (\"${r.detail}\"). " +
                    "Complete it in the browser below, then tap Check now again."
                is CheckResult.Error -> "Couldn't check: ${r.detail}"
            }
        }
    }

    private fun toggleWatch() {
        if (prefs.watching) {
            WatchService.send(this, WatchService.ACTION_STOP)
            prefs.watching = false
            prefs.lastStatus = "Stopped."
        } else {
            if (!saveInputs()) return
            prefs.watching = true
            prefs.blockedStreak = 0
            val where = if (prefs.cinema.isBlank()) "any cinema" else "\"${prefs.cinema}\""
            prefs.lastStatus = "Watching ${PageChecker.pretty(prefs.date)} at $where. First check running now."
            WatchService.send(this, WatchService.ACTION_START)
        }
        refresh()
    }

    private fun showDate() {
        dateButton.text = if (prefs.date.isBlank()) "Pick date" else PageChecker.pretty(prefs.date) + " " + prefs.date.substring(0, 4)
    }

    private fun pickDate() {
        val cal = java.util.Calendar.getInstance()
        if (prefs.date.length == 8) {
            cal.set(prefs.date.substring(0, 4).toInt(), prefs.date.substring(4, 6).toInt() - 1, prefs.date.substring(6, 8).toInt())
        }
        val dlg = DatePickerDialog(this, { _, y, m, d ->
            prefs.date = String.format(java.util.Locale.US, "%04d%02d%02d", y, m + 1, d)
            showDate()
        }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH))
        dlg.datePicker.minDate = System.currentTimeMillis() - 1000
        dlg.show()
    }

    private fun refresh() {
        watchButton.text = if (prefs.watching) "Stop watching" else "Watch every 10 min"
        if (prefs.lastStatus.isNotBlank()) status.text = prefs.lastStatus
    }

    @SuppressLint("BatteryLife")
    private fun askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Without this, Android may delay checks to save battery.
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        }
    }
}
