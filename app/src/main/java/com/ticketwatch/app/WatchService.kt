package com.ticketwatch.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import java.text.DateFormat
import java.util.Date

/**
 * Foreground service that keeps the app alive while watching. A 10-minute exact alarm
 * (allowed to fire in Doze) wakes it up to run one check.
 */
class WatchService : Service() {

    private var checking = false
    private var checkStartedAt = 0L
    private var waitingForNetwork: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifications.createChannels(this)
        val prefs = Prefs(this)
        goForeground(prefs.lastStatus.ifBlank { "Starting…" })

        when (intent?.action) {
            ACTION_STOP -> {
                stopWaitingForNetwork()
                stopWatching(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, ACTION_CHECK, null -> {
                if (!prefs.watching || prefs.url.isBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                runCheck(prefs)
            }
        }
        return START_STICKY
    }

    private fun goForeground(text: String) {
        val n = Notifications.status(this, text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifications.ID_STATUS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notifications.ID_STATUS, n)
        }
    }

    private fun runCheck(prefs: Prefs) {
        // Always line up the next check first, so one failed check never stops the watch.
        scheduleNext(this, INTERVAL_MS)
        val now = System.currentTimeMillis()
        // A check normally finishes within ~70 s; never let a stuck one block later checks.
        if (checking && now - checkStartedAt < 2 * 60_000L) return
        checking = true
        checkStartedAt = now
        stopWaitingForNetwork()

        // Note in the history when Android held a check back for a long time.
        val last = prefs.lastAutoCheckAt
        if (last > 0 && now - last > INTERVAL_MS + 5 * 60_000L) {
            val mins = (now - last) / 60_000L
            History.add(this, Kind.BLOCKED, "No check for $mins min: Android paused the app to save battery. " +
                "Allow \"Alarms & reminders\" and set Battery to Unrestricted to avoid this.", false, prefs.date)
        }
        prefs.lastAutoCheckAt = now

        val wl = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TicketWatch:check")
        wl.acquire(90_000L)

        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(Date())
        if (prefs.date < today) {
            val msg = "${PageChecker.pretty(prefs.date)} has passed, stopped watching"
            History.add(this, Kind.INFO, msg, false, prefs.date)
            prefs.lastKind = Kind.INFO.name
            prefs.lastStatus = msg
            checking = false
            stopWatching(this)
            stopSelf()
            if (wl.isHeld) wl.release()
            return
        }
        val target = PageChecker.linkForDate(prefs.url, prefs.date) ?: prefs.url

        PageChecker(this).check(target, prefs.date, prefs.cinema) { result ->
            checking = false
            val (kind, msg) = History.describe(result)
            History.add(this, kind, msg, false, prefs.date)
            prefs.lastCheckAt = System.currentTimeMillis()
            prefs.lastKind = kind.name
            when (result) {
                is CheckResult.Open -> {
                    prefs.lastStatus = msg
                    prefs.blockedStreak = 0
                    Notifications.bookingOpen(this, PageChecker.pretty(prefs.date), prefs.cinema, result.summary, target)
                    stopWatching(this)
                    stopSelf()
                }
                is CheckResult.NotOpen -> {
                    prefs.blockedStreak = 0
                    setStatus(prefs, msg)
                }
                is CheckResult.Blocked -> {
                    prefs.blockedStreak = prefs.blockedStreak + 1
                    setStatus(prefs, "$msg. Will retry.")
                    if (prefs.blockedStreak == 3) {
                        Notifications.problem(this, "BookMyShow has blocked the last 3 checks. " +
                            "Open Ticket Watch, tap Open page and let the page load once; that usually fixes it.")
                    }
                }
                is CheckResult.Error -> setStatus(prefs, "$msg. Will retry.")
                CheckResult.Offline -> {
                    setStatus(prefs, "$msg. Will check again when you're back online.")
                    checkWhenOnline()
                }
            }
            if (wl.isHeld) wl.release()
        }
    }

    /** Runs a check as soon as the phone is online again, instead of waiting up to 10 min. */
    private fun checkWhenOnline() {
        if (waitingForNetwork != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                android.os.Handler(mainLooper).postDelayed({
                    if (waitingForNetwork === this && Prefs(this@WatchService).watching) {
                        stopWaitingForNetwork()
                        History.add(this@WatchService, Kind.INFO, "Back online, checking now", false, Prefs(this@WatchService).date)
                        send(this@WatchService, ACTION_CHECK)
                    }
                }, 5_000L) // give the connection a moment to settle
            }
        }
        waitingForNetwork = cb
        cm.registerDefaultNetworkCallback(cb)
    }

    private fun stopWaitingForNetwork() {
        val cb = waitingForNetwork ?: return
        waitingForNetwork = null
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) }
    }

    override fun onDestroy() {
        stopWaitingForNetwork()
        super.onDestroy()
    }

    private fun setStatus(prefs: Prefs, text: String) {
        prefs.lastStatus = text
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
        getSystemService(NotificationManager::class.java)
            .notify(Notifications.ID_STATUS, Notifications.status(this, "$time · $text"))
    }

    companion object {
        const val ACTION_START = "start"
        const val ACTION_CHECK = "check"
        const val ACTION_STOP = "stop"
        private const val INTERVAL_MS = 10 * 60 * 1000L

        fun send(ctx: Context, action: String) {
            ctx.startForegroundService(Intent(ctx, WatchService::class.java).setAction(action))
        }

        private fun alarmIntent(ctx: Context): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, 0, Intent(ctx, AlarmReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        fun scheduleNext(ctx: Context, delayMs: Long) {
            val am = ctx.getSystemService(AlarmManager::class.java)
            val at = SystemClock.elapsedRealtime() + delayMs
            Prefs(ctx).nextCheckAt = System.currentTimeMillis() + delayMs
            val canExact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(ctx))
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarmIntent(ctx))
            }
        }

        fun stopWatching(ctx: Context) {
            Prefs(ctx).watching = false
            Prefs(ctx).nextCheckAt = 0L
            Prefs(ctx).lastAutoCheckAt = 0L
            ctx.getSystemService(AlarmManager::class.java).cancel(alarmIntent(ctx))
        }
    }
}
