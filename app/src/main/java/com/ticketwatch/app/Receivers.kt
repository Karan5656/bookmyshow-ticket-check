package com.ticketwatch.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Fired by the 10-minute alarm. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WatchService.send(context, WatchService.ACTION_CHECK)
    }
}

/** Resumes watching after the phone restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Prefs(context).watching) WatchService.send(context, WatchService.ACTION_START)
    }
}
