package com.ticketwatch.app

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifications.createChannels(this)
        val prefs = Prefs(this)
        goForeground(prefs.lastStatus.ifBlank { "Starting…" })

        when (intent?.action) {
            ACTION_STOP -> {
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
        if (checking) return
        checking = true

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
            }
            if (wl.isHeld) wl.release()
        }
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
            ctx.getSystemService(AlarmManager::class.java).cancel(alarmIntent(ctx))
        }
    }
}
