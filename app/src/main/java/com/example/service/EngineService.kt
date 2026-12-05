package com.example.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.example.data.AppStore
import com.example.data.Candle
import com.example.data.Formatters
import com.example.data.MarketFeedManager
import com.example.data.Mql5Feed
import com.example.data.ScannerSettings
import com.example.data.SweepEvent
import com.example.data.SweepSnapshot
import com.example.data.TelegramClient
import com.example.engine.ScalpStrategyEngine
import com.example.engine.SweepEngine
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * EngineService v2.0 - Hardened foreground service (type specialUse).
 *
 * Preserves all v1.0.1 diagnostics (gs_svc_log, gs_svc_error) and fixes:
 *  - `running` is set to true ONLY when startForeground() actually succeeds.
 *  - Guaranteed non-null fallback notification.
 *  - Posts a tap-to-restart notification if Android 12-17 throws
 *    ForegroundServiceStartNotAllowedException from background receivers.
 *  - Syncs persistent notification text on pause/resume from UI or notification action.
 *  - Auto-renews partial WakeLock so it never expires silently after 12h.
 *  - Atomic file persistence for journal & frozen PDH/PDL across restarts.
 */
class EngineService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var telegramBotJob: Job? = null

    private lateinit var store: AppStore
    private lateinit var feedManager: MarketFeedManager
    private val sweep = SweepEngine()
    private val scalp = ScalpStrategyEngine()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastWakeLockRenewAt = 0L

    private var foregroundActive = false
    private var lastPollOkAt = 0L
    private var outageNotified = false
    private var lastSavedPrevDay = ""
    private var lastNotifUpdateAt = 0L

    @Volatile private var lastActiveSourceLabel: String = "جارٍ الاختيار…"
    @Volatile private var lastBid: Double = 0.0
    @Volatile private var lastAsk: Double = 0.0
    @Volatile private var lastSpread: Double = 0.0
    @Volatile private var lastClosedCount: Int = 0
    @Volatile private var lastLatestCandleT: Long = 0L
    @Volatile private var lastFormingCandle: Candle? = null

    override fun onCreate() {
        super.onCreate()
        store = AppStore(this)
        store.svcLog("onCreate entered")

        // 1) Engine notification channel & startForeground FIRST before any other init.
        try {
            NotificationHelper.createEngineChannel(this)
        } catch (e: Exception) {
            store.svcError("createEngineChannel", e)
        }

        foregroundActive = goForeground()
        setRunning(foregroundActive)

        if (foregroundActive) {
            NotificationHelper.cancelRestartPrompt(this)
        }

        try {
            NotificationHelper.createAllChannels(this)
        } catch (e: Exception) {
            store.svcError("createAllChannels", e)
        }

        try {
            feedManager = MarketFeedManager(filesDir)
            feedManager.ensureLoaded()
        } catch (e: Exception) {
            store.svcError("MarketFeedManager init", e)
        }

        try {
            loadPersistedEngineState()
        } catch (e: Exception) {
            store.svcError("engine state load", e)
        }

        ScannerRuntime.updateSubscribers(store.loadSubscribers())
        lastPollOkAt = System.currentTimeMillis()
        startPollLoop()
        startTelegramBotLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                store.setPaused(true)
                store.svcLog("paused by user")
            }
            ACTION_RESUME -> {
                store.setPaused(false)
                store.svcLog("resumed by user")
            }
            ACTION_REFRESH_CONFIG -> {
                val st = store.loadSettings()
                sweep.configure(st)
                scalp.configure(st)
                publishSnapshot(
                    connected = ScannerRuntime.snapshot.value.connected,
                    marketClosed = ScannerRuntime.snapshot.value.marketClosedWeekend,
                    st = st
                )
            }
        }

        val fgOk = goForeground()
        foregroundActive = fgOk
        setRunning(fgOk)
        if (fgOk) {
            NotificationHelper.cancelRestartPrompt(this)
            renewWakeLockIfNeeded(force = true)
        }
        scheduleWatchdog(this)
        return START_STICKY
    }

    private fun goForeground(subtitle: String? = null): Boolean {
        val paused = try { store.isPaused() } catch (_: Exception) { false }
        val notification = try {
            NotificationHelper.buildEngineNotification(this, paused, subtitle)
        } catch (e: Exception) {
            store.svcError("buildNotification", e)
            NotificationHelper.buildFallbackEngineNotification(this)
        }

        if (Build.VERSION.SDK_INT >= 34) {
            try {
                startForeground(
                    NotificationHelper.ENGINE_NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
                store.svcLog("startForeground OK (3-arg specialUse)")
                store.svcClearError()
                return true
            } catch (e: Exception) {
                store.svcError("startForeground 3-arg", e)
            }
        }

        return try {
            startForeground(NotificationHelper.ENGINE_NOTIF_ID, notification)
            store.svcLog("startForeground OK (2-arg)")
            store.svcClearError()
            true
        } catch (e: Exception) {
            store.svcError("startForeground 2-arg", e)
            Log.w(TAG, "startForeground failed (both variants)", e)
            false
        }
    }

    private fun updateOngoingNotification(paused: Boolean, price: Double, weekend: Boolean, sourceLabel: String) {
        if (!foregroundActive) return
        val now = System.currentTimeMillis()
        if (now - lastNotifUpdateAt < 10_000L) return
        lastNotifUpdateAt = now
        try {
            val subtitle = when {
                paused -> "متوقف مؤقتاً — اضغط استئناف للمتابعة"
                weekend -> "السوق مغلق (عطلة نهاية الأسبوع) — يستأنف الأحد 22:00 UTC"
                price > 0.0 -> "XAU: ${Formatters.price(price)} · $sourceLabel"
                else -> "مراقبة الذهب متعددة الاستراتيجيات نشطة"
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(
                NotificationHelper.ENGINE_NOTIF_ID,
                NotificationHelper.buildEngineNotification(this, paused, subtitle)
            )
        } catch (_: Exception) {
        }
    }

    private fun startPollLoop() {
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            store.svcLog("fetch loop started (multi-source)")
            // Seed initial UI snapshot immediately from disk history
            val initSettings = store.loadSettings()
            sweep.configure(initSettings)
            scalp.configure(initSettings)
            if (::feedManager.isInitialized) {
                val cached = feedManager.cachedSeries1m()
                if (cached.isNotEmpty()) {
                    val lastPrice = cached.last().c
                    lastBid = lastPrice
                    lastAsk = lastPrice
                    lastClosedCount = cached.size
                    lastLatestCandleT = cached.last().t
                    val now = System.currentTimeMillis()
                    sweep.onData(
                        closed1m = cached,
                        lastPrice = lastPrice,
                        nowMs = now,
                        spread = 0.0,
                        allowHistoricalTriggerEmit = false
                    )
                    scalp.onData(
                        closed1m = cached,
                        nowMs = now,
                        spread = 0.0,
                        allowEmit = false
                    )
                    ScannerRuntime.updateCandles1m(cached)
                }
            }
            publishSnapshot(
                connected = false,
                marketClosed = Mql5Feed.isWeekendClosedUtc(System.currentTimeMillis()),
                st = initSettings
            )

            while (isActive) {
                renewWakeLockIfNeeded(force = false)
                val st = store.loadSettings()
                val paused = store.isPaused()

                if (!st.enabled || paused || !::feedManager.isInitialized) {
                    publishSnapshot(
                        connected = ScannerRuntime.snapshot.value.connected,
                        marketClosed = Mql5Feed.isWeekendClosedUtc(System.currentTimeMillis()),
                        st = st
                    )
                    delay(2_000L)
                    continue
                }

                val cycleStart = SystemClock.elapsedRealtime()
                val nowMs = System.currentTimeMillis()
                val outcome = try {
                    feedManager.poll(st.feedSource, st.customFeedUrl, nowMs)
                } catch (e: Exception) {
                    Log.w(TAG, "feedManager.poll exception", e)
                    delay(1_000L)
                    continue
                }

                lastActiveSourceLabel = outcome.activeSourceLabel
                if (outcome.bid.isFinite() && outcome.bid > 0.0) lastBid = outcome.bid
                if (outcome.ask.isFinite() && outcome.ask > 0.0) lastAsk = outcome.ask
                if (outcome.spread.isFinite() && outcome.spread >= 0.0) lastSpread = outcome.spread
                lastClosedCount = outcome.closed1m.size
                lastLatestCandleT = outcome.closed1m.lastOrNull()?.t ?: lastLatestCandleT
                lastFormingCandle = outcome.formingCandle

                store.saveFetchDiag(outcome.diag)
                ScannerRuntime.updateFetchDiag(outcome.diag)
                handleOutageTracking(outcome.ok, outcome.marketClosedWeekend, outcome.activeSourceLabel, st)

                sweep.configure(st)
                scalp.configure(st)

                outcome.dailyRef?.let { ref ->
                    sweep.applyAutoDailyRef(ref.prevDayHigh, ref.prevDayLow)
                }

                val sweepEvents = if (outcome.closed1m.isNotEmpty()) {
                    sweep.onData(
                        closed1m = outcome.closed1m,
                        lastPrice = if (outcome.bid.isFinite()) outcome.bid else lastBid,
                        nowMs = nowMs,
                        spread = outcome.spread,
                        allowHistoricalTriggerEmit = false
                    )
                } else emptyList()

                val scalpEvents = if (outcome.closed1m.isNotEmpty()) {
                    scalp.onData(
                        closed1m = outcome.closed1m,
                        nowMs = nowMs,
                        spread = outcome.spread,
                        allowEmit = true
                    )
                } else emptyList()

                savePrevDayIfChanged()
                if (sweepEvents.isNotEmpty()) {
                    saveSweepJournalAtomic()
                }
                if (scalpEvents.isNotEmpty()) {
                    saveScalpJournalAtomic()
                }
                val allEvents = sweepEvents + scalpEvents
                for (ev in allEvents) {
                    handleEvent(ev, st)
                }

                if (outcome.all1m.isNotEmpty()) {
                    ScannerRuntime.updateCandles1m(outcome.all1m)
                }
                publishSnapshot(connected = outcome.ok, marketClosed = outcome.marketClosedWeekend, st = st)
                val displayPrice = if (lastBid > 0.0) lastBid + st.brokerOffset else 0.0
                updateOngoingNotification(
                    paused = false,
                    price = displayPrice,
                    weekend = outcome.marketClosedWeekend,
                    sourceLabel = outcome.activeSourceLabel
                )

                // Latency-compensated fixed cadence for maximum tick accuracy
                val elapsed = SystemClock.elapsedRealtime() - cycleStart
                val targetDelay = if (outcome.backoffMs > 0L) outcome.backoffMs else st.pollIntervalSec * 1000L
                val sleepMs = (targetDelay - elapsed).coerceAtLeast(350L)
                delay(sleepMs)
            }
        }
    }

    private fun publishSnapshot(connected: Boolean, marketClosed: Boolean, st: ScannerSettings) {
        val activeList = listOfNotNull(sweep.activeSignal()) + scalp.activeSignals()
        val mergedHistory = (sweep.history() + scalp.history()).sortedByDescending { it.triggerAtMs }
        val combinedStats = SweepEngine.computeCombinedStats(mergedHistory)

        val curDay = sweep.curDay()
        val snap = SweepSnapshot(
            updatedAt = System.currentTimeMillis(),
            connected = connected,
            paused = store.isPaused(),
            marketClosedWeekend = marketClosed,
            activeSourceLabel = lastActiveSourceLabel,
            price = lastBid,
            ask = lastAsk,
            spread = lastSpread,
            serverOffsetHours = st.serverOffsetHours,
            brokerOffset = st.brokerOffset,
            closedCandles = lastClosedCount,
            latestCandleT = lastLatestCandleT,
            feedOutage = store.isFeedOutage(),
            formingCandle = lastFormingCandle,
            phase = if (activeList.isNotEmpty()) "ACTIVE" else sweep.phase(marketClosed),
            armed = sweep.armed(),
            manualBootstrapActive = sweep.isManualBootstrapActive(),
            autoHistoryPdhPdl = sweep.isAutoHistoryPdhPdl(),
            dateStr = if (curDay == Long.MIN_VALUE) "" else SweepEngine.dateStrOf(curDay),
            earlyHigh = sweep.earlyHigh(),
            earlyLow = sweep.earlyLow(),
            earlyBars = sweep.earlyBars(),
            pdh = sweep.pdh(),
            pdl = sweep.pdl(),
            prevDayBars = sweep.prevDayBars(),
            asiaHigh = scalp.asiaHigh(),
            asiaLow = scalp.asiaLow(),
            trendBiasAr = scalp.trendBiasAr(),
            rsi5m = scalp.rsi5m(),
            atr15m = scalp.atr15m(),
            vwap = scalp.vwap(),
            ema200 = scalp.ema200(),
            cvdBiasAr = scalp.cvdBiasAr(),
            profilePoc = scalp.profilePoc(),
            profileVah = scalp.profileVah(),
            profileVal = scalp.profileVal(),
            marketRegimeAr = scalp.marketRegimeAr(),
            trendEfficiency = scalp.trendEfficiency(),
            sweepDown = sweep.sweepDown(),
            sweepUp = sweep.sweepUp(),
            sweepDepth = sweep.sweepDepth(),
            skipReason = sweep.skipReason(),
            activeSignals = activeList,
            activeSignal = activeList.firstOrNull(),
            history = mergedHistory,
            stats = combinedStats
        )
        ScannerRuntime.updateSnapshot(snap)
    }

    /* ---------------- Persistence (Atomic) ---------------- */

    private fun loadPersistedEngineState() {
        val prevFile = File(filesDir, PREV_DAY_FILE)
        if (prevFile.exists()) {
            val txt = prevFile.readText()
            sweep.prevDayFromText(txt)
            lastSavedPrevDay = txt.trim()
        }
        val jFile = File(filesDir, JOURNAL_FILE)
        if (jFile.exists()) {
            sweep.journalFromText(jFile.readText())
        }
        val sFile = File(filesDir, SCALP_JOURNAL_FILE)
        if (sFile.exists()) {
            scalp.journalFromText(sFile.readText())
        }
    }

    private fun savePrevDayIfChanged() {
        val txt = sweep.prevDayToText()
        if (txt.isEmpty() || txt == lastSavedPrevDay) return
        writeAtomic(File(filesDir, PREV_DAY_FILE), txt)
        lastSavedPrevDay = txt
    }

    private fun saveSweepJournalAtomic() {
        writeAtomic(File(filesDir, JOURNAL_FILE), sweep.journalToText())
    }

    private fun saveScalpJournalAtomic() {
        writeAtomic(File(filesDir, SCALP_JOURNAL_FILE), scalp.journalToText())
    }

    private fun writeAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            Log.w(TAG, "writeAtomic failed for ${target.name}", e)
        }
    }

    /* ---------------- Signal & Outage Events ---------------- */

    private fun handleEvent(ev: SweepEvent, st: ScannerSettings) {
        val s = ev.signal
        val dirAr = if (s.isLong) "🟢 شراء LONG" else "🔴 بيع SHORT"
        val stratTitle = "${s.strategy.emoji} ${s.strategy.labelAr}"
        val tp1Mult = if (s.risk > 0.0) String.format(Locale.US, "%.1fR", abs(s.rawTp1 - s.rawEntry) / s.risk) else "TP1"
        val tp2Mult = if (s.risk > 0.0) String.format(Locale.US, "%.1fR", abs(s.rawTp2 - s.rawEntry) / s.risk) else "TP2"
        val channel = if (st.soundEnabled) NotificationHelper.CHANNEL_SIGNALS else NotificationHelper.CHANNEL_SIGNALS_SILENT

        val title: String
        val body: String
        val tg: String

        when (ev.type) {
            SweepEngine.EV_SIGNAL -> {
                title = "$stratTitle — ${if (s.isLong) "شراء" else "بيع"} (⭐ ${s.qualityScore}/100)"
                body = "$dirAr · دخول ${fmt(s.entry)} · SL ${fmt(s.sl)} · TP1 ${fmt(s.tp1)} · TP2 ${fmt(s.tp2)}" +
                    if (s.prime) " · ذروة" else ""
                tg = buildString {
                    appendLine("$stratTitle — <b>إشارة جديدة</b>")
                    append("$dirAr · ⭐ جودة <b>${s.qualityScore}/100</b>")
                    if (s.prime) append(" · <b>وقت الذروة</b>")
                    appendLine()
                    appendLine("الدخول: <b>${fmt(s.entry)}</b>")
                    appendLine("وقف الخسارة SL: ${fmt(s.sl)}")
                    appendLine("الهدف الأول TP1: ${fmt(s.tp1)} ($tp1Mult)")
                    appendLine("الهدف الثاني TP2: ${fmt(s.tp2)} ($tp2Mult)")
                    if (s.reasonAr.isNotBlank()) {
                        appendLine("السبب: ${s.reasonAr}")
                    }
                    appendLine("الاتجاه (H1): ${s.trendTag.labelAr}")
                    appendLine("المصدر: $lastActiveSourceLabel · التاريخ: ${s.dateStr}")
                    append("<i>إشارة تحليل فقط — للاختبار على حساب تجريبي.</i>")
                }
            }
            SweepEngine.EV_TP1 -> {
                title = "TP1 تحقق — $stratTitle 🎯"
                body = "$dirAr · وصل السعر إلى TP1 ${fmt(s.tp1)} (+$tp1Mult) — مستمرة نحو TP2/SL"
                tg = "🎯 <b>$stratTitle — تحقق TP1</b>\n$dirAr · دخول ${fmt(s.entry)} · TP1 ${fmt(s.tp1)} (+$tp1Mult)\nالمتابعة مستمرة نحو TP2 ${fmt(s.tp2)} أو SL ${fmt(s.sl)}."
            }
            SweepEngine.EV_TP2 -> {
                title = "TP2 تحقق — $stratTitle 🏆"
                body = "$dirAr · إغلاق عند TP2 ${fmt(s.tp2)} (${fmtR(s.resultR)})"
                tg = "🏆 <b>$stratTitle — تحقق TP2</b>\n$dirAr · دخول ${fmt(s.entry)} · إغلاق ${fmt(s.exitPrice)}\nالنتيجة: <b>${fmtR(s.resultR)}</b> · (نظام BE: ${fmtR(s.beResultR)})"
            }
            SweepEngine.EV_SL -> {
                title = "SL — أُغلقت إشارة $stratTitle"
                body = "$dirAr · ضرب وقف الخسارة ${fmt(s.sl)} (−1.00R)"
                tg = "🛑 <b>$stratTitle — وقف الخسارة SL</b>\n$dirAr · دخول ${fmt(s.entry)} · إغلاق ${fmt(s.exitPrice)}\nالنتيجة: <b>−1.00R</b> · (نظام BE: ${fmtR(s.beResultR)})"
            }
            SweepEngine.EV_DAY_END -> {
                title = "إغلاق نهاية اليوم — $stratTitle"
                body = "$dirAr · إغلاق ${fmt(s.exitPrice)} (${fmtR(s.resultR)})"
                tg = "🌙 <b>$stratTitle — إغلاق نهاية اليوم</b>\n$dirAr · دخول ${fmt(s.entry)} · إغلاق ${fmt(s.exitPrice)}\nالنتيجة: <b>${fmtR(s.resultR)}</b> · (نظام BE: ${fmtR(s.beResultR)})"
            }
            else -> return
        }

        val nid = NotificationHelper.signalNotifId(s.id, ev.type)
        NotificationHelper.postAlert(this, nid, channel, title, body)
        broadcastSignalTelegram(st, tg)
    }

    private fun handleOutageTracking(ok: Boolean, weekendClosed: Boolean, sourceLabel: String, st: ScannerSettings) {
        if (weekendClosed) {
            store.setFeedOutage(false)
            lastPollOkAt = System.currentTimeMillis()
            return
        }
        val now = System.currentTimeMillis()
        if (ok) {
            lastPollOkAt = now
            if (outageNotified) {
                outageNotified = false
                store.setFeedOutage(false)
                val title = "✅ عاد مصدر البيانات ($sourceLabel)"
                val body = "نجح جلب أسعار الذهب من جديد — الماسح عاد للتحليل ومراقبة الاستراتيجيات."
                NotificationHelper.postAlert(this, NotificationHelper.OUTAGE_NOTIF_ID, NotificationHelper.CHANNEL_SIGNALS, title, body)
                sendOwnerTelegram(st, "✅ <b>ماسح كنس الذهب — عاد مصدر البيانات</b>\nالمصدر النشط: $sourceLabel.")
            } else {
                store.setFeedOutage(false)
            }
            return
        }
        if (now - lastPollOkAt > OUTAGE_MS) {
            store.setFeedOutage(true)
            if (!outageNotified) {
                outageNotified = true
                val title = "⚠️ انقطاع مصدر البيانات"
                val body = "فشل جلب أسعار الذهب منذ أكثر من 3 دقائق ($sourceLabel). غياب الإشارات الآن سببه البيانات وليس السوق."
                NotificationHelper.postAlert(this, NotificationHelper.OUTAGE_NOTIF_ID, NotificationHelper.CHANNEL_SIGNALS, title, body)
                sendOwnerTelegram(st, "⚠️ <b>ماسح كنس الذهب — انقطاع مصدر البيانات</b>\nفشل جلب أسعار الذهب منذ أكثر من 3 دقائق ($sourceLabel).")
            }
        }
    }

    /** Sends technical outage/recovery alerts ONLY to the owner's primary Chat ID. */
    private fun sendOwnerTelegram(st: ScannerSettings, html: String) {
        if (!st.telegramEnabled) return
        if (st.telegramBotToken.isEmpty() || st.telegramChatId.isEmpty()) return
        serviceScope.launch {
            TelegramClient.sendHtml(st.telegramBotToken, st.telegramChatId, html)
        }
    }

    /** Broadcasts trade signals & TP/SL follow-ups to the owner + every /start subscriber. */
    private fun broadcastSignalTelegram(st: ScannerSettings, html: String) {
        if (!st.telegramEnabled || st.telegramBotToken.isEmpty()) return
        serviceScope.launch {
            val subs = store.loadSubscribers()
            val res = TelegramClient.broadcastHtml(
                token = st.telegramBotToken,
                primaryChatId = st.telegramChatId,
                subscribers = subs,
                includeSubscribers = st.telegramAutoSubscribe,
                html = html
            )
            if (res.blockedChatIds.isNotEmpty()) {
                store.removeSubscribers(res.blockedChatIds)
                ScannerRuntime.updateSubscribers(store.loadSubscribers())
            }
            store.svcLog("TG broadcast: sent=${res.sent} fail=${res.failed}")
        }
    }

    /** Background listener for /start, /stop, and /status commands on the Telegram bot. */
    private fun startTelegramBotLoop() {
        telegramBotJob?.cancel()
        telegramBotJob = serviceScope.launch {
            while (isActive) {
                val st = store.loadSettings()
                if (!st.telegramEnabled || st.telegramBotToken.isEmpty()) {
                    delay(5_000L)
                    continue
                }
                if (st.telegramAutoSubscribe) {
                    try {
                        val offset = store.getTelegramUpdateOffset()
                        val upd = TelegramClient.pollBotUpdates(st.telegramBotToken, offset)
                        if (upd.ok) {
                            if (upd.nextOffset != offset) {
                                store.setTelegramUpdateOffset(upd.nextOffset)
                            }
                            var changed = false
                            for (sub in upd.started) {
                                val isNew = store.addSubscriber(sub)
                                changed = true
                                val welcome = if (isNew) {
                                    "✅ <b>تم اشتراكك في ماسح كنس الذهب (XAUUSD)</b>\n" +
                                        "ستصلك إشارات كنس الفجر ومتابعات TP1 / TP2 / SL وإغلاق نهاية اليوم تلقائياً.\n\n" +
                                        "• لعرض السعر وحالة اليوم أرسل: /status\n" +
                                        "• لإلغاء الاشتراك في أي وقت أرسل: /stop\n" +
                                        "<i>إشارات تحليل فقط — للتجربة على حساب تجريبي.</i>"
                                } else {
                                    "✅ اشتراكك مفعّل بالفعل في <b>ماسح كنس الذهب (XAUUSD)</b>.\n" +
                                        "أرسل /status للحالة الحالية أو /stop لإلغاء الاشتراك."
                                }
                                TelegramClient.sendHtml(st.telegramBotToken, sub.chatId, welcome)
                                store.svcLog("TG /start: ${sub.chatId} (${sub.displayName})")
                            }
                            if (upd.stoppedChatIds.isNotEmpty()) {
                                store.removeSubscribers(upd.stoppedChatIds)
                                changed = true
                                for (cid in upd.stoppedChatIds) {
                                    TelegramClient.sendHtml(
                                        st.telegramBotToken,
                                        cid,
                                        "🔕 تم إلغاء اشتراكك في تنبيهات ماسح كنس الذهب.\nللعودة مجدداً أرسل /start."
                                    )
                                }
                            }
                            if (changed) {
                                ScannerRuntime.updateSubscribers(store.loadSubscribers())
                            }
                            for (cid in upd.statusRequestedChatIds) {
                                TelegramClient.sendHtml(st.telegramBotToken, cid, buildStatusReplyHtml(st))
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "telegram bot poll error", e)
                    }
                }
                delay(4_000L)
            }
        }
    }

    private fun buildStatusReplyHtml(st: ScannerSettings): String {
        val snap = ScannerRuntime.snapshot.value
        val displayPrice = if (snap.price > 0.0) fmt(snap.price + st.brokerOffset) else "—"
        val pdh = snap.pdh?.let { fmt(it + st.brokerOffset) } ?: "—"
        val pdl = snap.pdl?.let { fmt(it + st.brokerOffset) } ?: "—"
        val rsi = snap.rsi5m?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
        val atr = snap.atr15m?.let { "\$${fmt(it)}" } ?: "—"
        val pdTag = when {
            snap.manualBootstrapActive -> " (يدوي)"
            snap.autoHistoryPdhPdl -> " (تلقائي ✓)"
            else -> ""
        }
        return buildString {
            appendLine("🕯️ <b>حالة ماسح الذهب — XAUUSD</b>")
            appendLine("المصدر: ${snap.activeSourceLabel}")
            appendLine("السعر الحالي: <b>$displayPrice</b>")
            appendLine("الاتجاه: ${snap.trendBiasAr} · RSI(5M): $rsi · ATR(15M): $atr")
            appendLine("PDH: $pdh · PDL: $pdl$pdTag")
            appendLine("كنس الفجر: ${if (snap.armed) "مسلّح ✓" else "تجميع بيانات (${snap.prevDayBars}/${SweepEngine.MIN_PREV_DAY_BARS})"}")
            if (snap.activeSignals.isNotEmpty()) {
                appendLine()
                appendLine("<b>الإشارات النشطة (${snap.activeSignals.size}):</b>")
                for (act in snap.activeSignals) {
                    val dir = if (act.isLong) "🟢 شراء" else "🔴 بيع"
                    appendLine("${act.strategy.emoji} ${act.strategy.labelAr}: $dir (⭐ ${act.qualityScore})")
                    appendLine("دخول ${fmt(act.entry)} · SL ${fmt(act.sl)} · TP1 ${fmt(act.tp1)} · TP2 ${fmt(act.tp2)}")
                }
            } else {
                append("لا توجد إشارات نشطة حالياً.")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun renewWakeLockIfNeeded(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastWakeLockRenewAt < WAKELOCK_RENEW_INTERVAL_MS && wakeLock?.isHeld == true) {
            return
        }
        try {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager
            if (pm != null) {
                if (wakeLock == null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "goldsweepscanner:engine").apply {
                        setReferenceCounted(false)
                    }
                }
                wakeLock?.acquire(WAKELOCK_TIMEOUT_MS)
            }
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                if (wifiLock == null) {
                    val mode = if (Build.VERSION.SDK_INT >= 29) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = wm.createWifiLock(mode, "goldsweepscanner:wifi").apply {
                        setReferenceCounted(false)
                    }
                }
                if (wifiLock?.isHeld != true) wifiLock?.acquire()
            }
            lastWakeLockRenewAt = now
        } catch (e: Exception) {
            Log.w(TAG, "lock renew failed", e)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (isEnabled(this)) {
            scheduleQuickRestart(this)
            start(this, fromBackground = true)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        setRunning(false)
        foregroundActive = false
        pollJob?.cancel()
        telegramBotJob?.cancel()
        serviceScope.cancel()
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        if (isEnabled(this)) {
            scheduleQuickRestart(this)
        }
        scheduleWatchdog(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun fmtR(v: Double): String = if (v.isFinite()) String.format(Locale.US, "%+.2fR", v) else "—"

    companion object {
        private const val TAG = "GoldSweepEngine"
        @Volatile
        var running: Boolean = false
            private set

        const val ACTION_PAUSE = "com.example.goldsweep.ACTION_PAUSE"
        const val ACTION_RESUME = "com.example.goldsweep.ACTION_RESUME"
        const val ACTION_REFRESH_CONFIG = "com.example.goldsweep.ACTION_REFRESH_CONFIG"

        const val JOURNAL_FILE = "sweep_journal.txt"
        const val SCALP_JOURNAL_FILE = "scalp_journal.txt"
        const val PREV_DAY_FILE = "prev_day_state.txt"

        private const val WATCHDOG_REQUEST = 7001
        private const val QUICK_RESTART_REQUEST = 7002
        private const val FAST_WATCHDOG_REQUEST = 7003
        private const val OUTAGE_MS = 180_000L
        private const val WAKELOCK_TIMEOUT_MS = 30 * 60 * 1000L // 30-min rolling window
        private const val WAKELOCK_RENEW_INTERVAL_MS = 10 * 60 * 1000L // renewed every 10 min

        private fun setRunning(value: Boolean) {
            running = value
            ScannerRuntime.setServiceRunning(value)
        }

        fun isEnabled(ctx: Context): Boolean = AppStore(ctx).isEngineEnabled()

        fun start(ctx: Context, fromBackground: Boolean = false, action: String? = null) {
            val store = AppStore(ctx)
            store.svcLog(if (fromBackground) "bg start requested" else "fg start requested")
            val intent = Intent(ctx, EngineService::class.java).apply {
                if (action != null) this.action = action
            }
            try {
                ctx.startForegroundService(intent)
            } catch (e: Exception) {
                Log.w(TAG, "service start failed", e)
                store.svcError(if (fromBackground) "bgStart" else "fgStart", e)
                setRunning(false)
                // On Android 12-17, background FGS launches can be blocked unless battery-exempt.
                // Post a normal high-priority notification so tapping it restarts the service!
                if (fromBackground) {
                    NotificationHelper.postRestartPrompt(ctx, e.javaClass.simpleName)
                }
            }
        }

        fun sendControlAction(ctx: Context, action: String) {
            if (!running) return
            try {
                val intent = Intent(ctx, EngineService::class.java).apply { this.action = action }
                ctx.startService(intent)
            } catch (_: Exception) {
                start(ctx, fromBackground = false, action = action)
            }
        }

        fun stop(ctx: Context) {
            AppStore(ctx).setEngineEnabled(false)
            try {
                ctx.stopService(Intent(ctx, EngineService::class.java))
            } catch (_: Exception) {
            }
            setRunning(false)
        }

        fun scheduleWatchdog(ctx: Context) {
            try {
                val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val i = Intent(ctx, WatchdogReceiver::class.java)
                val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                // 1) Self-rescheduling 5-min Doze-aware alarm for rapid recovery
                val fastPi = PendingIntent.getBroadcast(ctx, FAST_WATCHDOG_REQUEST, i, piFlags)
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 5 * 60 * 1000L,
                    fastPi
                )
                // 2) Backup 15-min repeating alarm
                val pi = PendingIntent.getBroadcast(ctx, WATCHDOG_REQUEST, i, piFlags)
                am.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 15 * 60 * 1000L,
                    15 * 60 * 1000L,
                    pi
                )
            } catch (e: Exception) {
                Log.w(TAG, "scheduleWatchdog failed", e)
            }
        }

        fun scheduleQuickRestart(ctx: Context) {
            try {
                val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val i = Intent(ctx, WatchdogReceiver::class.java)
                val pi = PendingIntent.getBroadcast(
                    ctx,
                    QUICK_RESTART_REQUEST,
                    i,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val at = SystemClock.elapsedRealtime() + 5_000L
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            } catch (e: Exception) {
                Log.w(TAG, "scheduleQuickRestart failed", e)
            }
        }
    }
}
