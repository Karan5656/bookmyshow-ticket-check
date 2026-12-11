package com.ticketwatch.app

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.snackbar.Snackbar
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.DateValidatorPointForward
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var urlLayout: TextInputLayout
    private lateinit var urlInput: TextInputEditText
    private lateinit var dateLayout: TextInputLayout
    private lateinit var dateInput: TextInputEditText
    private lateinit var cinemaLayout: TextInputLayout
    private lateinit var cinemaInput: TextInputEditText
    private lateinit var statusPill: View
    private lateinit var statusDot: ImageView
    private lateinit var statusLabel: TextView
    private lateinit var nextCheck: TextView
    private lateinit var movieTitle: TextView
    private lateinit var movieSub: TextView
    private lateinit var lastResult: TextView
    private lateinit var testButton: MaterialButton
    private lateinit var watchButton: MaterialButton
    private lateinit var historyList: LinearLayout
    private lateinit var historyEmpty: TextView
    private lateinit var historyCount: TextView

    private var manualChecking = false

    // The browser screen hands back the movie page you ended up on.
    private val browserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val url = res.data?.getStringExtra(BrowserActivity.EXTRA_URL) ?: return@registerForActivityResult
        val current = urlInput.text?.toString()?.trim().orEmpty()
        if (url == current) return@registerForActivityResult
        val root = findViewById<View>(android.R.id.content)
        if (prefs.watching) {
            Snackbar.make(root, "Stop watching to switch to the page you opened", Snackbar.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        urlInput.setText(url)
        urlLayout.error = null
        refresh()
        Snackbar.make(root, "Link updated from the page you opened", Snackbar.LENGTH_LONG)
            .setAction("Undo") { urlInput.setText(current); refresh() }
            .show()
    }

    // Kept as a field: SharedPreferences only holds listeners weakly.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        runOnUiThread { refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        Notifications.createChannels(this)

        urlLayout = findViewById(R.id.urlLayout)
        urlInput = findViewById(R.id.urlInput)
        dateLayout = findViewById(R.id.dateLayout)
        dateInput = findViewById(R.id.dateInput)
        cinemaLayout = findViewById(R.id.cinemaLayout)
        cinemaInput = findViewById(R.id.cinemaInput)
        statusPill = findViewById(R.id.statusPill)
        statusDot = findViewById(R.id.statusDot)
        statusLabel = findViewById(R.id.statusLabel)
        nextCheck = findViewById(R.id.nextCheck)
        movieTitle = findViewById(R.id.movieTitle)
        movieSub = findViewById(R.id.movieSub)
        lastResult = findViewById(R.id.lastResult)
        testButton = findViewById(R.id.testButton)
        watchButton = findViewById(R.id.watchButton)
        historyList = findViewById(R.id.historyList)
        historyEmpty = findViewById(R.id.historyEmpty)
        historyCount = findViewById(R.id.historyCount)

        urlInput.setText(prefs.url)
        cinemaInput.setText(prefs.cinema)
        handleShare(intent)

        dateInput.setOnClickListener { pickDate() }
        dateLayout.setStartIconOnClickListener { pickDate() }
        testButton.setOnClickListener { checkNow() }
        watchButton.setOnClickListener { toggleWatch() }
        findViewById<MaterialButton>(R.id.openPageButton).setOnClickListener { openPage() }
        findViewById<MaterialButton>(R.id.clearHistory).setOnClickListener { confirmClear() }

        findViewById<MaterialButton>(R.id.notifButton).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        findViewById<MaterialButton>(R.id.alarmButton).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 31) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
        }
        findViewById<MaterialButton>(R.id.batteryButton).setOnClickListener {
            // App info page; on Samsung: Battery › Unrestricted.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }

        refresh()
        if (Build.VERSION.SDK_INT >= 33 && !notificationsAllowed()) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        prefs.registerListener(prefsListener)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        prefs.unregisterListener(prefsListener)
    }

    // ---------- inputs ----------

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val link = Regex("https?://\\S+").find(text)?.value ?: return
        urlInput.setText(link)
    }

    private fun pickDate() {
        if (prefs.watching) return
        val utc = TimeZone.getTimeZone("UTC")
        val ymd = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = utc }
        // Today (local) expressed as UTC midnight, which is what the picker works in.
        val todayUtc = ymd.parse(SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()))!!.time
        val selected = if (prefs.date.length == 8) ymd.parse(prefs.date)!!.time else todayUtc

        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText("Which day do you want to watch?")
            .setSelection(selected)
            .setCalendarConstraints(
                CalendarConstraints.Builder()
                    .setStart(todayUtc)
                    .setValidator(DateValidatorPointForward.from(todayUtc))
                    .build()
            )
            .build()
        picker.addOnPositiveButtonClickListener { millis ->
            prefs.date = ymd.format(Date(millis))
            dateLayout.error = null
            refresh()
        }
        picker.show(supportFragmentManager, "date")
    }

    private fun saveInputs(): Boolean {
        val u = urlInput.text?.toString()?.trim().orEmpty()
        val c = cinemaInput.text?.toString()?.trim().orEmpty()
        var ok = true
        if (PageChecker.linkForDate(u, "20000101") == null) {
            urlLayout.error = "Paste a BookMyShow movie link (…/movies/<city>/<movie>/…/ET…)"
            ok = false
        } else urlLayout.error = null
        if (prefs.date.isBlank()) {
            dateLayout.error = "Pick a date"
            ok = false
        } else dateLayout.error = null
        if (!ok) return false
        prefs.url = u
        prefs.cinema = c
        return true
    }

    // ---------- actions ----------

    private fun checkNow() {
        if (manualChecking || !saveInputs()) return
        manualChecking = true
        refresh()
        val target = PageChecker.linkForDate(prefs.url, prefs.date) ?: prefs.url
        PageChecker(this).check(target, prefs.date, prefs.cinema) { r ->
            manualChecking = false
            val (kind, msg) = History.describe(r)
            prefs.lastCheckAt = System.currentTimeMillis()
            prefs.lastKind = kind.name
            prefs.lastStatus = msg
            History.add(this, kind, msg, true, prefs.date)
            refresh()
        }
    }

    private fun toggleWatch() {
        if (prefs.watching) {
            WatchService.send(this, WatchService.ACTION_STOP)
            prefs.watching = false
            History.add(this, Kind.INFO, "Stopped watching", true, prefs.date)
        } else {
            if (!saveInputs()) return
            prefs.watching = true
            prefs.blockedStreak = 0
            val where = if (prefs.cinema.isBlank()) "any cinema" else prefs.cinema
            History.add(this, Kind.INFO, "Started watching ${PageChecker.pretty(prefs.date)} at $where", true, prefs.date)
            WatchService.send(this, WatchService.ACTION_START)
        }
        refresh()
    }

    private fun openPage() {
        val u = urlInput.text?.toString()?.trim().orEmpty()
        val target = if (prefs.date.isNotBlank()) PageChecker.linkForDate(u, prefs.date) else null
        val url = target ?: u.ifBlank { "https://in.bookmyshow.com/" }
        browserLauncher.launch(Intent(this, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_URL, url))
    }

    private fun confirmClear() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear check history?")
            .setMessage("This only clears the list. Watching is not affected.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ -> History.clear(this); refresh() }
            .show()
    }

    // ---------- rendering ----------

    private fun color(id: Int) = ContextCompat.getColor(this, id)

    private fun kindColor(kind: Kind) = color(
        when (kind) {
            Kind.OPEN -> R.color.ok
            Kind.NOT_OPEN -> R.color.wait
            Kind.BLOCKED -> R.color.warn
            Kind.ERROR -> R.color.bad
            Kind.INFO -> R.color.info
        }
    )

    private fun refresh() {
        val watching = prefs.watching
        val lastKind = runCatching { Kind.valueOf(prefs.lastKind) }.getOrNull()

        // Status pill
        val (label, col) = when {
            manualChecking -> "CHECKING…" to color(R.color.info)
            lastKind == Kind.OPEN -> "ON SALE" to color(R.color.ok)
            watching -> "WATCHING" to color(R.color.ok)
            else -> "NOT WATCHING" to color(R.color.wait)
        }
        statusLabel.text = label
        statusLabel.setTextColor(col)
        statusDot.imageTintList = ColorStateList.valueOf(col)
        statusPill.backgroundTintList = ColorStateList.valueOf(col).withAlpha(36)

        val fmt = DateFormat.getTimeInstance(DateFormat.SHORT)
        val overdue = watching && prefs.nextCheckAt > 0 && System.currentTimeMillis() > prefs.nextCheckAt + 3 * 60_000L
        nextCheck.text = when {
            overdue -> "Check overdue: Android is holding it"
            watching && prefs.nextCheckAt > 0 -> "Next check ${fmt.format(Date(prefs.nextCheckAt))}"
            else -> ""
        }
        nextCheck.setTextColor(color(if (overdue) R.color.warn else R.color.text_secondary))

        // Headline: movie, city, date, cinema
        val link = urlInput.text?.toString().orEmpty().ifBlank { prefs.url }
        val m = Regex("/movies/([^/?#]+)/([^/?#]+)/").find(link)
        movieTitle.text = m?.groupValues?.get(2)?.let { titleCase(it) } ?: "Nothing set up yet"
        movieSub.text = if (m == null) "Paste a link and pick a date below" else buildString {
            append(titleCase(m.groupValues[1]))
            append(" · ")
            append(if (prefs.date.isBlank()) "pick a date" else longDate(prefs.date))
            append(" · ")
            append(cinemaInput.text?.toString()?.trim().orEmpty().ifBlank { "any cinema" })
        }
        dateInput.setText(if (prefs.date.isBlank()) "" else longDate(prefs.date))

        // Last result box
        if (prefs.lastStatus.isNotBlank() && prefs.lastCheckAt > 0) {
            lastResult.visibility = View.VISIBLE
            lastResult.text = "Last check ${fmt.format(Date(prefs.lastCheckAt))}: ${prefs.lastStatus}"
            lastResult.backgroundTintList = ColorStateList.valueOf(lastKind?.let { kindColor(it) } ?: color(R.color.wait)).withAlpha(28)
        } else lastResult.visibility = View.GONE

        // Buttons and field locking
        testButton.isEnabled = !manualChecking
        testButton.text = if (manualChecking) "Checking…" else "Check now"
        watchButton.text = if (watching) "Stop watching" else "Start watching"
        listOf(urlLayout, dateLayout, cinemaLayout).forEach { it.isEnabled = !watching }

        renderSetup()
        renderHistory()
    }

    private fun renderHistory() {
        val entries = History.load(this)
        historyCount.text = when (val n = entries.count { it.kind != Kind.INFO }) {
            0 -> ""
            1 -> "1 check"
            else -> "$n checks"
        }
        // Remove old rows, keep the empty-state text.
        while (historyList.childCount > 1) historyList.removeViewAt(1)
        historyEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE

        val showDate = entries.map { it.date }.distinct().size > 1
        val inflater = layoutInflater
        entries.take(200).forEachIndexed { i, e ->
            if (i > 0) {
                historyList.addView(View(this).apply {
                    setBackgroundColor(color(R.color.outline))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = (38 * resources.displayMetrics.density).toInt()
                    }
                })
            }
            val row = inflater.inflate(R.layout.item_history, historyList, false)
            row.findViewById<ImageView>(R.id.dot).imageTintList = ColorStateList.valueOf(kindColor(e.kind))
            row.findViewById<TextView>(R.id.time).text = whenText(e.time) +
                if (showDate && e.date.isNotBlank()) " · for ${PageChecker.pretty(e.date)}" else ""
            row.findViewById<TextView>(R.id.tag).visibility = if (e.manual && e.kind != Kind.INFO) View.VISIBLE else View.GONE
            row.findViewById<TextView>(R.id.message).text = e.message
            historyList.addView(row)
        }
    }

    private fun whenText(t: Long): String {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))
        return when {
            DateUtils.isToday(t) -> "Today, $time"
            DateUtils.isToday(t + DateUtils.DAY_IN_MILLIS) -> "Yesterday, $time"
            else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(t)) + ", $time"
        }
    }

    private fun longDate(d: String): String = try {
        val parsed = SimpleDateFormat("yyyyMMdd", Locale.US).parse(d)!!
        val sameYear = d.substring(0, 4) == Calendar.getInstance().get(Calendar.YEAR).toString()
        SimpleDateFormat(if (sameYear) "EEE, d MMM" else "EEE, d MMM yyyy", Locale.getDefault()).format(parsed)
    } catch (e: Exception) { d }

    private fun titleCase(slug: String) = slug.split('-', '_', ' ')
        .filter { it.isNotBlank() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    // ---------- setup ----------

    private fun notificationsAllowed() = Build.VERSION.SDK_INT < 33 ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun exactAlarmsAllowed() = Build.VERSION.SDK_INT < 31 ||
        getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun batteryUnrestricted() =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun renderSetup() {
        val n = notificationsAllowed()
        val a = exactAlarmsAllowed()
        val b = batteryUnrestricted()
        findViewById<View>(R.id.rowNotif).visibility = if (n) View.GONE else View.VISIBLE
        findViewById<View>(R.id.rowAlarm).visibility = if (a) View.GONE else View.VISIBLE
        findViewById<View>(R.id.rowBattery).visibility = if (b) View.GONE else View.VISIBLE
        findViewById<View>(R.id.setupCard).visibility = if (n && a && b) View.GONE else View.VISIBLE
    }
}
