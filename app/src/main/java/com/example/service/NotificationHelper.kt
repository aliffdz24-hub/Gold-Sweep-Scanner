package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import com.example.MainActivity
import com.example.R

object NotificationHelper {
    private const val TAG = "GoldSweepNotif"

    const val CHANNEL_ENGINE = "engine"
    const val CHANNEL_SIGNALS = "signals"
    const val CHANNEL_SIGNALS_SILENT = "signals_silent"
    const val CHANNEL_WATCHDOG = "watchdog"

    const val ENGINE_NOTIF_ID = 2001
    const val OUTAGE_NOTIF_ID = 920001
    const val RESTART_PROMPT_NOTIF_ID = 920002
    private const val SIGNAL_NOTIF_BASE = 930000
    private const val PAUSE_REQUEST = 8001
    private const val RESUME_REQUEST = 8002

    fun createEngineChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val ch = NotificationChannel(
            CHANNEL_ENGINE,
            ctx.getString(R.string.notif_channel_engine_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = ctx.getString(R.string.notif_channel_engine_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    fun createAllChannels(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        createEngineChannel(ctx)

        val signals = NotificationChannel(
            CHANNEL_SIGNALS,
            ctx.getString(R.string.notif_channel_signals_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = ctx.getString(R.string.notif_channel_signals_desc)
            enableVibration(true)
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        nm.createNotificationChannel(signals)

        val silent = NotificationChannel(
            CHANNEL_SIGNALS_SILENT,
            ctx.getString(R.string.notif_channel_silent_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = ctx.getString(R.string.notif_channel_silent_desc)
            enableVibration(true)
            setSound(null, null)
        }
        nm.createNotificationChannel(silent)

        val watchdog = NotificationChannel(
            CHANNEL_WATCHDOG,
            ctx.getString(R.string.notif_channel_watchdog_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = ctx.getString(R.string.notif_channel_watchdog_desc)
        }
        nm.createNotificationChannel(watchdog)
    }

    fun buildEngineNotification(ctx: Context, paused: Boolean, subtitle: String? = null): Notification {
        val openIntent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPi = PendingIntent.getActivity(ctx, 0, openIntent, piFlags)

        val title = if (paused) "ماسح كنس الذهب متوقف مؤقتاً" else "ماسح كنس الذهب يعمل"
        val body = subtitle ?: if (paused) {
            "لا إشارات جديدة — اضغط استئناف للمتابعة"
        } else {
            "مراقبة كنس فجر XAUUSD نشطة في الخلفية"
        }

        val builder = Notification.Builder(ctx, CHANNEL_ENGINE)
            .setSmallIcon(R.drawable.ic_stat_gs)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openPi)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)

        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }

        val toggleIntent = Intent(ctx, EngineService::class.java).apply {
            action = if (paused) EngineService.ACTION_RESUME else EngineService.ACTION_PAUSE
        }
        val togglePi = PendingIntent.getService(
            ctx,
            if (paused) RESUME_REQUEST else PAUSE_REQUEST,
            toggleIntent,
            piFlags
        )
        builder.addAction(
            Notification.Action.Builder(
                null,
                if (paused) "▶ استئناف" else "⏸ إيقاف مؤقت",
                togglePi
            ).build()
        )
        return builder.build()
    }

    /** Guaranteed non-null minimal fallback notification if the full builder ever fails. */
    fun buildFallbackEngineNotification(ctx: Context): Notification {
        return Notification.Builder(ctx, CHANNEL_ENGINE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("ماسح كنس الذهب يعمل")
            .setContentText("مراقبة XAUUSD نشطة")
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .build()
    }

    /** Unique ID per (signalId + eventType) so follow-ups don't silently overwrite earlier alerts. */
    fun signalNotifId(signalId: String, eventType: String): Int {
        val raw = "${signalId}_$eventType".hashCode()
        val positive = raw and 0x7FFFFFFF
        return SIGNAL_NOTIF_BASE + (positive % 40_000)
    }

    fun postAlert(ctx: Context, id: Int, channelId: String, title: String, body: String) {
        try {
            createAllChannels(ctx)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val openIntent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                ctx,
                id,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = Notification.Builder(ctx, channelId)
                .setSmallIcon(R.drawable.ic_stat_gs)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setWhen(System.currentTimeMillis())
                .build()
            nm.notify(id, n)
        } catch (e: Exception) {
            Log.w(TAG, "postAlert failed", e)
        }
    }

    /**
     * Android 12-17 fallback when background startForegroundService() is blocked by the OS:
     * tapping a notification grants user-initiated FGS launch exemption!
     */
    fun postRestartPrompt(ctx: Context, reason: String) {
        postAlert(
            ctx = ctx,
            id = RESTART_PROMPT_NOTIF_ID,
            channelId = CHANNEL_WATCHDOG,
            title = "⚠️ توقف ماسح كنس الذهب — اضغط لإعادة التشغيل",
            body = "منع النظام تشغيل الخدمة تلقائياً في الخلفية ($reason). اضغط هنا لإعادة التشغيل الفوري، وتأكد من تفعيل إعفاء البطارية."
        )
    }

    fun cancelRestartPrompt(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.cancel(RESTART_PROMPT_NOTIF_ID)
        } catch (_: Exception) {
        }
    }
}
