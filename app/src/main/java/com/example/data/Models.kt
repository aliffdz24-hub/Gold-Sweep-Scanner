package com.example.data

import java.util.Locale

data class Candle(
    val t: Long,
    val o: Double,
    val h: Double = o,
    val l: Double = o,
    val c: Double = o,
    val v: Long = 1L
)

data class Quote(
    val last: Double,
    val bid: Double,
    val ask: Double
)

data class TelegramSubscriber(
    val chatId: String,
    val displayName: String = "",
    val username: String = "",
    val chatType: String = "private",
    val subscribedAt: Long = System.currentTimeMillis()
)

enum class TrendTag(val code: String, val labelAr: String) {
    WITH_TREND("WITH", "مع الاتجاه (H1)"),
    COUNTER_TREND("COUNTER", "عكس الاتجاه (H1)"),
    UNKNOWN("NA", "غير محدد");

    companion object {
        fun fromCode(code: String): TrendTag =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

enum class SignalStatus(val code: String) {
    ACTIVE("ACTIVE"),
    TP2("TP2"),
    SL("SL"),
    DAY_END("DAY_END");

    companion object {
        fun fromCode(code: String): SignalStatus =
            entries.firstOrNull { it.code == code } ?: ACTIVE
    }
}

enum class SignalFilter(val labelAr: String) {
    ALL("الكل"),
    ACTIVE("نشطة"),
    WINS("فائزة"),
    LOSSES("خاسرة"),
    PRIME("⭐ ذروة")
}

data class SweepSignal(
    val id: String,
    val dayIdx: Long,
    val dateStr: String,
    val isLong: Boolean,
    // Raw (un-offset) levels used internally for exact SL/TP tracking
    val rawEntry: Double,
    val rawSl: Double,
    val rawTp1: Double,
    val rawTp2: Double,
    val brokerOffsetAtSignal: Double,
    val risk: Double,
    val sweepDepth: Double,
    val sweptExtreme: Double,
    val refLevel: Double,
    val prime: Boolean,
    val triggerAtMs: Long,
    val triggerCandleT: Long,
    val spreadAtSignal: Double = 0.0,
    val trendTag: TrendTag = TrendTag.UNKNOWN,
    var tp1Hit: Boolean = false,
    var status: SignalStatus = SignalStatus.ACTIVE,
    var rawExitPrice: Double = Double.NaN,
    var resultR: Double = Double.NaN,
    // A/B tracking: result if SL moved to Breakeven right after TP1 hit
    var beStatus: String = "ACTIVE",
    var beResultR: Double = Double.NaN,
    var beHit: Boolean = false,
    var resolvedAtMs: Long = 0L
) {
    val entry: Double get() = rawEntry + brokerOffsetAtSignal
    val sl: Double get() = rawSl + brokerOffsetAtSignal
    val tp1: Double get() = rawTp1 + brokerOffsetAtSignal
    val tp2: Double get() = rawTp2 + brokerOffsetAtSignal
    val exitPrice: Double get() = if (rawExitPrice.isNaN()) Double.NaN else rawExitPrice + brokerOffsetAtSignal

    fun unrealizedR(liveRawBid: Double): Double? {
        if (status != SignalStatus.ACTIVE || !liveRawBid.isFinite() || liveRawBid <= 0.0 || risk <= 0.0) {
            return null
        }
        return if (isLong) (liveRawBid - rawEntry) / risk else (rawEntry - liveRawBid) / risk
    }
}

data class SweepEvent(
    val type: String,
    val signal: SweepSignal
)

data class ScannerSettings(
    val enabled: Boolean = true,
    val soundEnabled: Boolean = true,
    val telegramEnabled: Boolean = false,
    val telegramAutoSubscribe: Boolean = true,
    val brokerOffset: Double = 0.0,
    val serverOffsetHours: Int = 2,
    val pollIntervalSec: Int = 2,
    val minSweepAtrMult: Double = 0.0,
    val maxSpread: Double = 0.0,
    val primeOnly: Boolean = false,
    val manualPdh: Double? = null,
    val manualPdl: Double? = null,
    val manualDayIdx: Long? = null,
    val telegramBotToken: String = "",
    val telegramChatId: String = ""
) {
    fun sanitized(): ScannerSettings = copy(
        brokerOffset = if (brokerOffset.isFinite()) brokerOffset.coerceIn(-1000.0, 1000.0) else 0.0,
        serverOffsetHours = serverOffsetHours.coerceIn(-12, 14),
        pollIntervalSec = pollIntervalSec.coerceIn(1, 5),
        minSweepAtrMult = if (minSweepAtrMult.isFinite()) minSweepAtrMult.coerceIn(0.0, 2.0) else 0.0,
        maxSpread = if (maxSpread.isFinite()) maxSpread.coerceIn(0.0, 50.0) else 0.0,
        manualPdh = manualPdh?.takeIf { it.isFinite() && it > 0.0 },
        manualPdl = manualPdl?.takeIf { it.isFinite() && it > 0.0 },
        telegramBotToken = telegramBotToken.trim(),
        telegramChatId = telegramChatId.trim()
    )
}

data class FetchDiag(
    val at: Long = 0L,
    val lastOkAt: Long = 0L,
    val status: Int = 0,
    val error: String = "",
    val lastPrice: Double = 0.0,
    val ask: Double = 0.0,
    val spread: Double = 0.0,
    val closedCandles: Int = 0,
    val latestCandleT: Long = 0L,
    val bytesRead: Long = 0L,
    val marketClosedWeekend: Boolean = false,
    val staleQuote: Boolean = false
)

data class JournalStats(
    val signals: Int = 0,
    val resolved: Int = 0,
    val wins: Int = 0,
    val winRate: Double = 0.0,
    val totalR: Double = 0.0,
    val totalBeR: Double = 0.0,
    val maxDrawdownR: Double = 0.0,
    val primeCount: Int = 0,
    val primeR: Double = 0.0,
    val nonPrimeCount: Int = 0,
    val nonPrimeR: Double = 0.0,
    val longCount: Int = 0,
    val longR: Double = 0.0,
    val shortCount: Int = 0,
    val shortR: Double = 0.0
)

data class SweepSnapshot(
    val updatedAt: Long = 0L,
    val connected: Boolean = false,
    val paused: Boolean = false,
    val marketClosedWeekend: Boolean = false,
    val price: Double = 0.0,
    val ask: Double = 0.0,
    val spread: Double = 0.0,
    val serverOffsetHours: Int = 2,
    val brokerOffset: Double = 0.0,
    val closedCandles: Int = 0,
    val latestCandleT: Long = 0L,
    val feedOutage: Boolean = false,
    val formingCandle: Candle? = null,
    val phase: String = "NO_DATA",
    val armed: Boolean = false,
    val manualBootstrapActive: Boolean = false,
    val dateStr: String = "",
    val earlyHigh: Double? = null,
    val earlyLow: Double? = null,
    val earlyBars: Int = 0,
    val pdh: Double? = null,
    val pdl: Double? = null,
    val prevDayBars: Int = 0,
    val sweepDown: Boolean = false,
    val sweepUp: Boolean = false,
    val sweepDepth: Double = 0.0,
    val skipReason: String = "",
    val activeSignal: SweepSignal? = null,
    val history: List<SweepSignal> = emptyList(),
    val stats: JournalStats = JournalStats()
)

object Formatters {
    fun price(v: Double?): String {
        if (v == null || !v.isFinite() || v <= 0.0) return "—"
        return String.format(Locale.US, "%.2f", v)
    }

    fun rValue(v: Double?): String {
        if (v == null || !v.isFinite()) return "—"
        return String.format(Locale.US, "%+.2fR", v)
    }

    /** Formats epoch ms in true UTC-based server time (fixes double-offset bug!). */
    fun serverClock(epochUtcMs: Long, offsetHours: Int, withSeconds: Boolean = true): String {
        if (epochUtcMs <= 0L) return "—"
        val serverMs = epochUtcMs + offsetHours * 3_600_000L
        val tod = Math.floorMod(serverMs, 86_400_000L)
        val hh = tod / 3_600_000L
        val mm = (tod % 3_600_000L) / 60_000L
        val ss = (tod % 60_000L) / 1_000L
        return if (withSeconds) {
            String.format(Locale.US, "%02d:%02d:%02d", hh, mm, ss)
        } else {
            String.format(Locale.US, "%02d:%02d", hh, mm)
        }
    }

    fun countdown5m(nowUtcMs: Long): String {
        val bucketMs = 5 * 60_000L
        val remMs = bucketMs - Math.floorMod(nowUtcMs, bucketMs)
        val totalSec = (remMs / 1000L).coerceIn(0L, 300L)
        val mm = totalSec / 60L
        val ss = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mm, ss)
    }

    fun kb(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    }
}
