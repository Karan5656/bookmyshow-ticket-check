package com.ticketwatch.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.progressindicator.LinearProgressIndicator

/**
 * Shows the BookMyShow page. Shares cookies with the background checker, so if the site
 * ever asks "are you human", passing it here also unblocks the automatic checks.
 */
class BrowserActivity : AppCompatActivity() {

    private lateinit var web: WebView

    /** Last BookMyShow movie page you were on; handed back to the main screen. */
    private var lastMovieUrl: String? = null

    private fun track(url: String?) {
        if (url != null && PageChecker.linkForDate(url, "20000101") != null) lastMovieUrl = url
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        val progress = findViewById<LinearProgressIndicator>(R.id.progress)
        web = findViewById(R.id.webView)
        toolbar.setNavigationOnClickListener { finish() }

        PageChecker.configure(web)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val scheme = req.url.scheme ?: ""
                return scheme != "http" && scheme != "https" // keep app links / intents out
            }
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                progress.visibility = View.VISIBLE
            }
            // BookMyShow changes pages without full reloads; this still sees every new URL.
            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                track(url)
            }
            override fun onPageFinished(view: WebView, url: String) {
                track(url)
                progress.visibility = View.GONE
                toolbar.title = view.title?.takeIf { it.isNotBlank() } ?: "BookMyShow"
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
        web.loadUrl(intent.getStringExtra(EXTRA_URL) ?: "https://in.bookmyshow.com/")
    }

    /** Same movie page ignoring date and query, so just opening and closing changes nothing. */
    private fun key(url: String?): String? =
        url?.let { PageChecker.linkForDate(it.substringBefore('?').substringBefore('#'), "00000000") }

    override fun finish() {
        val last = lastMovieUrl
        if (last != null && key(last) != key(intent.getStringExtra(EXTRA_URL))) {
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_URL, last))
        }
        super.finish()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
    }
}
