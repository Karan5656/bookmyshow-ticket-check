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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var urlInput: EditText
    private lateinit var cinemaInput: EditText
    private lateinit var onlyDate: CheckBox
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
        onlyDate = findViewById(R.id.onlyDate)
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
                if (url.contains("bookmyshow.com")) urlInput.setText(url)
            }
        }

        urlInput.setText(prefs.url)
        cinemaInput.setText(prefs.cinema)
        onlyDate.isChecked = prefs.onlyDate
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
        if (c.length < 3) { status.text = "Type the cinema name first."; return false }
        prefs.url = u
        prefs.cinema = c
        prefs.onlyDate = onlyDate.isChecked
        return true
    }

    private fun checkNow() {
        if (!saveInputs()) return
        status.text = "Checking… (takes about 10 seconds)"
        PageChecker(this).check(prefs.url, prefs.cinema, prefs.onlyDate) { r ->
            status.text = when (r) {
                is CheckResult.Open -> "Booking is OPEN. Found: \"${r.snippet}\""
                is CheckResult.NotOpen -> buildString {
                    append("Not open: ${r.reason}.")
                    if (r.hints.isNotEmpty()) {
                        append("\nSimilar names on the page (copy the exact one if it's your cinema):\n• ")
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
            prefs.lastStatus = "Watching \"${prefs.cinema}\". First check running now."
            WatchService.send(this, WatchService.ACTION_START)
        }
        refresh()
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
