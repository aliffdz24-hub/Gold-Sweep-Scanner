package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        try {
            if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
            EngineService.scheduleWatchdog(context)
            if (EngineService.isEnabled(context) && !EngineService.running) {
                Log.d(TAG, "BOOT_COMPLETED — restarting engine")
                EngineService.start(context, fromBackground = true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "boot receiver failed", e)
        }
    }

    companion object {
        private const val TAG = "GoldSweepBoot"
    }
}
