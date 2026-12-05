package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        try {
            EngineService.scheduleWatchdog(context)
            if (EngineService.isEnabled(context) && !EngineService.running) {
                Log.d(TAG, "Watchdog — engine enabled but stopped, restarting")
                EngineService.start(context, fromBackground = true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "watchdog receiver failed", e)
        }
    }

    companion object {
        private const val TAG = "GoldSweepWatchdog"
    }
}
