package com.example.ui

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppStore
import com.example.data.Candle
import com.example.data.FetchDiag
import com.example.data.MarketFeedManager
import com.example.data.ScannerSettings
import com.example.data.SignalFilter
import com.example.data.StrategyType
import com.example.data.SweepSnapshot
import com.example.data.TelegramClient
import com.example.data.TelegramSubscriber
import com.example.engine.AdvisorReport
import com.example.engine.LocalQuantitativeAdvisor
import com.example.engine.ScalpStrategyEngine
import com.example.engine.StrategyAdvisor
import com.example.engine.SweepEngine
import com.example.service.EngineService
import com.example.service.ScannerRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class DiagnosticsUi(
    val serviceRunning: Boolean = false,
    val batteryExempt: Boolean = false,
    val svcError: String = "",
    val svcLogLines: List<String> = emptyList()
)

data class MainUiState(
    val selectedTab: Int = 0,
    val nowUtcMs: Long = System.currentTimeMillis(),
    val chartTfMinutes: Int = 5,
    val chartExpanded: Boolean = false,
    val signalFilter: SignalFilter = SignalFilter.ALL,
    val snapshot: SweepSnapshot = SweepSnapshot(),
    val fetchDiag: FetchDiag = FetchDiag(),
    val candles1m: List<Candle> = emptyList(),
    val settings: ScannerSettings = ScannerSettings(),
    val subscribers: List<TelegramSubscriber> = emptyList(),
    val diagnostics: DiagnosticsUi = DiagnosticsUi(),
    val telegramStatus: String = "",
    val telegramBusy: Boolean = false,
    val saveBannerMessage: String = ""
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val appCtx: Context = application.applicationContext
    private val store = AppStore(appCtx)
    private val strategyAdvisor: StrategyAdvisor = LocalQuantitativeAdvisor()

    private val _uiState = MutableStateFlow(
        MainUiState(
            settings = store.loadSettings(),
            subscribers = store.loadSubscribers(),
            fetchDiag = store.loadFetchDiag(),
            diagnostics = readDiagnostics()
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        // Observe live in-process StateFlows pushed by EngineService
        viewModelScope.launch {
            ScannerRuntime.snapshot.collect { snap ->
                _uiState.update { it.copy(snapshot = snap) }
            }
        }
        viewModelScope.launch {
            ScannerRuntime.fetchDiag.collect { diag ->
                _uiState.update { it.copy(fetchDiag = diag) }
            }
        }
        viewModelScope.launch {
            ScannerRuntime.candles1m.collect { list ->
                _uiState.update { it.copy(candles1m = list) }
            }
        }
        viewModelScope.launch {
            ScannerRuntime.serviceRunning.collect { running ->
                _uiState.update { it.copy(diagnostics = readDiagnostics(running)) }
            }
        }
        viewModelScope.launch {
            ScannerRuntime.subscribers.collect { subs ->
                _uiState.update { it.copy(subscribers = subs) }
            }
        }
        ScannerRuntime.updateSubscribers(store.loadSubscribers())

        // Seed persisted history on IO thread before first service cycle finishes
        viewModelScope.launch(Dispatchers.IO) {
            val savedCandles = MarketFeedManager(appCtx.filesDir).cachedSeries1m()
            if (savedCandles.isNotEmpty() && ScannerRuntime.candles1m.value.isEmpty()) {
                ScannerRuntime.updateCandles1m(savedCandles)
            }
            val jFile = File(appCtx.filesDir, EngineService.JOURNAL_FILE)
            val sFile = File(appCtx.filesDir, EngineService.SCALP_JOURNAL_FILE)
            if ((jFile.exists() || sFile.exists()) && ScannerRuntime.snapshot.value.history.isEmpty()) {
                val st = store.loadSettings()
                val engine = SweepEngine().apply {
                    configure(st)
                    if (jFile.exists()) journalFromText(jFile.readText())
                }
                val scalpEngine = ScalpStrategyEngine().apply {
                    configure(st)
                    if (sFile.exists()) journalFromText(sFile.readText())
                }
                val activeList = listOfNotNull(engine.activeSignal()) + scalpEngine.activeSignals()
                val merged = (engine.history() + scalpEngine.history()).sortedByDescending { it.triggerAtMs }
                val curSnap = ScannerRuntime.snapshot.value
                ScannerRuntime.updateSnapshot(
                    curSnap.copy(
                        activeSignals = activeList,
                        activeSignal = activeList.firstOrNull(),
                        history = merged,
                        stats = SweepEngine.computeCombinedStats(merged)
                    )
                )
            }
        }

        // 1-second UI clock for live server time & 5M candle-close countdown
        viewModelScope.launch {
            var ticks = 0
            while (isActive) {
                ticks++
                val diagUpdate = if (ticks % 3 == 0) readDiagnostics() else null
                _uiState.update { state ->
                    state.copy(
                        nowUtcMs = System.currentTimeMillis(),
                        diagnostics = diagUpdate ?: state.diagnostics
                    )
                }
                delay(1_000L)
            }
        }
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index.coerceIn(0, 2)) }
        if (index == 2) refreshDiagnostics()
    }

    fun setChartTf(tfMinutes: Int) {
        _uiState.update { it.copy(chartTfMinutes = tfMinutes) }
    }

    fun toggleChartExpanded() {
        _uiState.update { it.copy(chartExpanded = !it.chartExpanded) }
    }

    fun setSignalFilter(filter: SignalFilter) {
        _uiState.update { it.copy(signalFilter = filter) }
    }

    fun refreshDiagnostics() {
        _uiState.update {
            it.copy(
                diagnostics = readDiagnostics(),
                fetchDiag = store.loadFetchDiag()
            )
        }
    }

    fun restartEngine() {
        store.setEngineEnabled(true)
        EngineService.start(appCtx, fromBackground = false)
        viewModelScope.launch {
            delay(800L)
            refreshDiagnostics()
        }
    }

    fun togglePause() {
        val nextPaused = !store.isPaused()
        store.setPaused(nextPaused)
        // Sync persistent notification text immediately!
        EngineService.sendControlAction(
            appCtx,
            if (nextPaused) EngineService.ACTION_PAUSE else EngineService.ACTION_RESUME
        )
        _uiState.update { it.copy(snapshot = it.snapshot.copy(paused = nextPaused)) }
    }

    fun saveSettings(newSettings: ScannerSettings) {
        val saved = store.saveSettings(newSettings)
        _uiState.update {
            it.copy(
                settings = saved,
                saveBannerMessage = "تم حفظ جميع الإعدادات ✓"
            )
        }
        if (saved.enabled) {
            if (EngineService.running) {
                EngineService.sendControlAction(appCtx, EngineService.ACTION_REFRESH_CONFIG)
            } else {
                EngineService.start(appCtx, fromBackground = false)
            }
        } else {
            EngineService.stop(appCtx)
        }
        viewModelScope.launch {
            delay(2_800L)
            _uiState.update { it.copy(saveBannerMessage = "") }
        }
        refreshDiagnostics()
    }

    fun clearManualPdhPdl() {
        val updated = _uiState.value.settings.copy(
            manualPdh = null,
            manualPdl = null,
            manualDayIdx = null
        )
        saveSettings(updated)
    }

    fun analyzeStrategiesNow(): AdvisorReport =
        strategyAdvisor.analyze(_uiState.value.snapshot, _uiState.value.nowUtcMs)

    fun applyRecommendedStrategies(selected: Set<StrategyType>, label: String = "تم تفعيل الاستراتيجيات المختارة ✓") {
        val updated = _uiState.value.settings.withEnabledStrategies(selected)
        val saved = store.saveSettings(updated)
        _uiState.update {
            it.copy(
                settings = saved,
                saveBannerMessage = label
            )
        }
        if (saved.enabled && EngineService.running) {
            EngineService.sendControlAction(appCtx, EngineService.ACTION_REFRESH_CONFIG)
        }
        viewModelScope.launch {
            delay(2_800L)
            _uiState.update { it.copy(saveBannerMessage = "") }
        }
    }

    fun syncTelegramChatId(currentDraft: ScannerSettings, onSynced: (String) -> Unit) {
        val clean = store.saveSettings(currentDraft)
        _uiState.update {
            it.copy(
                settings = clean,
                telegramBusy = true,
                telegramStatus = "جارٍ المزامنة مع تيليجرام…"
            )
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                TelegramClient.syncChatId(clean.telegramBotToken)
            }
            if (res.ok && !res.chatId.isNullOrEmpty()) {
                val updated = store.saveSettings(clean.copy(telegramChatId = res.chatId))
                _uiState.update {
                    it.copy(
                        settings = updated,
                        telegramBusy = false,
                        telegramStatus = res.message
                    )
                }
                onSynced(res.chatId)
            } else {
                _uiState.update {
                    it.copy(telegramBusy = false, telegramStatus = res.message)
                }
            }
        }
    }

    fun testTelegram(currentDraft: ScannerSettings) {
        val clean = store.saveSettings(currentDraft)
        _uiState.update {
            it.copy(
                settings = clean,
                telegramBusy = true,
                telegramStatus = "جارٍ إرسال رسالة الاختبار…"
            )
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val subs = store.loadSubscribers()
                if (clean.telegramChatId.isEmpty() && (!clean.telegramAutoSubscribe || subs.isEmpty())) {
                    return@withContext "أدخل Chat ID الخاص بك أو أرسل /start للبوت أولاً."
                }
                val br = TelegramClient.broadcastHtml(
                    token = clean.telegramBotToken,
                    primaryChatId = clean.telegramChatId,
                    subscribers = subs,
                    includeSubscribers = clean.telegramAutoSubscribe,
                    html = "✅ <b>ماسح كنس الذهب v2.0</b> متصل بنجاح.\nستصلك إشارات كنس الفجر ومتابعات TP1 / TP2 / SL وإغلاق نهاية اليوم هنا."
                )
                if (br.blockedChatIds.isNotEmpty()) {
                    store.removeSubscribers(br.blockedChatIds)
                    ScannerRuntime.updateSubscribers(store.loadSubscribers())
                }
                if (br.sent > 0) {
                    "وصلت رسالة الاختبار ✓ (إلى ${br.sent} محادثة" +
                        if (br.failed > 0) " · فشل ${br.failed})" else ")"
                } else {
                    "فشل الإرسال — تحقق من Bot Token و Chat ID."
                }
            }
            _uiState.update {
                it.copy(telegramBusy = false, telegramStatus = res)
            }
        }
    }

    fun refreshSubscribersNow(currentDraft: ScannerSettings) {
        val clean = store.saveSettings(currentDraft)
        if (clean.telegramBotToken.isEmpty()) {
            _uiState.update { it.copy(telegramStatus = "الصق Bot Token أولاً.") }
            return
        }
        _uiState.update {
            it.copy(
                settings = clean,
                telegramBusy = true,
                telegramStatus = "جارٍ فحص المشتركين الجدد (/start)…"
            )
        }
        viewModelScope.launch {
            val msg = withContext(Dispatchers.IO) {
                val offset = store.getTelegramUpdateOffset()
                val upd = TelegramClient.pollBotUpdates(clean.telegramBotToken, offset)
                if (!upd.ok) return@withContext "فشل الفحص: ${upd.error}"
                if (upd.nextOffset != offset) store.setTelegramUpdateOffset(upd.nextOffset)
                var added = 0
                for (sub in upd.started) {
                    if (store.addSubscriber(sub)) added++
                    TelegramClient.sendHtml(
                        clean.telegramBotToken,
                        sub.chatId,
                        "✅ <b>تم اشتراكك في ماسح كنس الذهب (XAUUSD)</b>\nستصلك إشارات كنس الفجر تلقائياً.\nأرسل /status للحالة الحالية أو /stop لإلغاء الاشتراك."
                    )
                }
                if (upd.stoppedChatIds.isNotEmpty()) {
                    store.removeSubscribers(upd.stoppedChatIds)
                }
                val latest = store.loadSubscribers()
                ScannerRuntime.updateSubscribers(latest)
                "تم التحديث ✓ المشتركون النشطون: ${latest.size}" +
                    (if (added > 0) " (جديد: +$added)" else "") +
                    (if (upd.stoppedChatIds.isNotEmpty()) " (أُلغي: ${upd.stoppedChatIds.size})" else "")
            }
            _uiState.update { it.copy(telegramBusy = false, telegramStatus = msg) }
        }
    }

    fun removeSubscriber(chatId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.removeSubscribers(listOf(chatId))
            ScannerRuntime.updateSubscribers(store.loadSubscribers())
        }
    }

    suspend fun createExportFile(asJson: Boolean): File? = withContext(Dispatchers.IO) {
        val signals = _uiState.value.snapshot.history.reversed()
        if (signals.isEmpty()) return@withContext null
        val dir = File(appCtx.cacheDir, "exports").apply { mkdirs() }
        val ext = if (asJson) "json" else "csv"
        val file = File(dir, "gold_sweep_journal.$ext")
        val content = if (asJson) SweepEngine.exportJson(signals) else SweepEngine.exportCsv(signals)
        file.writeText(content)
        file
    }

    private fun readDiagnostics(runningOverride: Boolean? = null): DiagnosticsUi {
        val exempt = try {
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(appCtx.packageName) == true
        } catch (_: Exception) {
            false
        }
        return DiagnosticsUi(
            serviceRunning = runningOverride ?: EngineService.running,
            batteryExempt = exempt,
            svcError = store.getSvcError(),
            svcLogLines = store.getSvcLogLines()
        )
    }
}
