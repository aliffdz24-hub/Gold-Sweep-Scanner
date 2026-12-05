package com.example.engine

import com.example.data.Candle
import com.example.data.Mql5Feed
import com.example.data.ScannerSettings
import com.example.data.SignalStatus
import com.example.data.StrategyType
import com.example.data.SweepEvent
import com.example.data.SweepSignal
import com.example.data.TrendTag
import java.util.EnumMap
import java.util.Locale
import kotlin.math.abs

/**
 * ScalpStrategyEngine v3.0 — Runs all 6 modern gold scalping strategies independently
 * alongside the classic Dawn Sweep engine (SweepEngine):
 *
 *  1. GOLD_PRIME      : Liquidity sweep + RSI(14) divergence + EMA200 trend + CVD delta gate
 *  2. SESSION_ORB     : London (07:00-10:30 UTC) & NY (12:30-16:30 UTC) Opening Range Breakout
 *  3. TREND_PULLBACK  : M5 pullback to EMA21 / anchored daily VWAP aligned with M15/H1 trend
 *  4. ASIAN_SWEEP     : London/NY Killzone stop-hunt above/below Asian High/Low + 5M reclaim
 *  5. MEAN_REVERSION  : RSI(14) overbought/oversold at 24h Volume Profile VAH / VAL bounds
 *  6. SMC_SD          : 5M Break of Structure (BOS) + origin Order Block + 1M mitigation tap
 *
 * Every strategy tracks its own active signal & dual R (raw R + Breakeven-after-TP1 R).
 */
class ScalpStrategyEngine {

    private data class SmcZone(
        val isDemand: Boolean,
        val high: Double,
        val low: Double,
        val createdAtMs: Long,
        var mitigated: Boolean = false
    )

    private var settings = ScannerSettings()
    private var lastProcessed5mT: Long = -1L
    private var lastProcessed1mT: Long = -1L

    private val activeByStrategy = EnumMap<StrategyType, SweepSignal>(StrategyType::class.java)
    private val history = ArrayList<SweepSignal>()

    private val dailyCounts = HashMap<String, Int>() // "<strategy.code>-<dayIdx>"
    private val sessionLocks = HashSet<String>()     // "<strategy.code>-<dayIdx>-<LDN|NY>"
    private val lastEmitAt = EnumMap<StrategyType, Long>(StrategyType::class.java)
    private val smcZones = ArrayList<SmcZone>()

    // Live quantitative telemetry exposed to RadarScreen & StrategyAdvisor
    private var latestAsiaHigh: Double? = null
    private var latestAsiaLow: Double? = null
    private var latestTrendBiasAr: String = "—"
    private var latestRsi5m: Double? = null
    private var latestAtr15m: Double? = null
    private var latestVwap: Double? = null
    private var latestEma200: Double? = null
    private var latestCvdBiasAr: String = "—"
    private var latestProfile: TechnicalIndicators.VolumeProfile? = null
    private var latestRegimeAr: String = "جارٍ التحليل…"
    private var latestEfficiency: Double = 0.0

    @Synchronized
    fun configure(newSettings: ScannerSettings) {
        settings = newSettings.sanitized()
    }

    @Synchronized
    fun onData(
        closed1m: List<Candle>,
        nowMs: Long,
        spread: Double = 0.0,
        allowEmit: Boolean = true
    ): List<SweepEvent> {
        if (closed1m.size < 60) return emptyList()
        val events = ArrayList<SweepEvent>()

        // 1) Track all active signals tick-by-tick on newly closed 1m candles + check 1m SMC mitigation
        val newlyClosed1m = ArrayList<Candle>()
        for (c in closed1m) {
            if (c.t <= lastProcessed1mT) continue
            lastProcessed1mT = c.t
            newlyClosed1m.add(c)
            val entries = activeByStrategy.entries.toList()
            for ((st, sig) in entries) {
                if (c.t >= sig.triggerAtMs) {
                    trackSignalCandle(sig, c, events) { activeByStrategy.remove(st) }
                }
            }
        }

        // Day-end closure if server day rolled over
        val curServerDay = dayIndexOf(nowMs)
        val lastCloseRaw = closed1m.last().c
        for ((st, sig) in activeByStrategy.entries.toList()) {
            if (curServerDay > sig.dayIdx) {
                resolveDayEnd(sig, lastCloseRaw, nowMs, events) { activeByStrategy.remove(st) }
            }
        }

        // 2) Aggregate closed M5, M15, H1 series
        val m5All = Mql5Feed.aggregate(closed1m, 5)
        if (m5All.size < 30) return events
        val cur5mBucket = nowMs - Math.floorMod(nowMs, 5 * MIN_MS)
        val m5Closed = if (m5All.last().t >= cur5mBucket) m5All.dropLast(1) else m5All
        if (m5Closed.size < 25) return events

        val m15 = Mql5Feed.aggregate(closed1m, 15)
        val h1 = Mql5Feed.aggregate(closed1m, 60)
        val rsiArr5m = TechnicalIndicators.rsiSeries(m5Closed, 14)
        val cvd = TechnicalIndicators.computeCvdState(m5Closed, 6)

        updateTelemetry(closed1m, m5Closed, m15, h1, rsiArr5m, cvd, nowMs)

        val atr15 = latestAtr15m
        val spreadOk = settings.maxSpread <= 0.0 || spread <= settings.maxSpread
        val h1Bias = computeH1Bias(h1, closed1m.last().c)

        // 3) Check SMC 1M mitigation tap on fresh 1m candles against previously detected 5m BOS Order Blocks
        if (allowEmit && spreadOk && settings.enableSmcSd && atr15 != null && atr15 > 0.15 && activeByStrategy[StrategyType.SMC_SD] == null) {
            val latest1m = newlyClosed1m.lastOrNull()
            if (latest1m != null && (nowMs - (latest1m.t + MIN_MS)) <= 4 * MIN_MS) {
                evaluateSmc1mTouch(latest1m, atr15, h1Bias, spread, events)
            }
        }

        // 4) Run 5M closed-bar evaluations once per new 5M bar
        val lastBar = m5Closed.last()
        if (lastBar.t <= lastProcessed5mT) return events
        lastProcessed5mT = lastBar.t

        // Always update 5m BOS Order Block zones so they're fresh when price taps on 1m
        if (atr15 != null && atr15 > 0.15) {
            detectSmc5mBosZone(m5Closed, atr15)
        }

        if (!allowEmit || (nowMs - (lastBar.t + 5 * MIN_MS)) > 12 * MIN_MS) return events
        if (!spreadOk || atr15 == null || atr15 <= 0.15) return events

        val utcTod = Math.floorMod(lastBar.t, DAY_MS)
        val serverTod = Math.floorMod(lastBar.t + settings.serverOffsetHours * HOUR_MS, DAY_MS)
        val isPrime = serverTod in (14 * HOUR_MS) until (18 * HOUR_MS)
        if (settings.primeOnly && !isPrime) return events

        if (settings.enableGoldPrime && activeByStrategy[StrategyType.GOLD_PRIME] == null) {
            evaluateGoldPrime(m5Closed, rsiArr5m, cvd, lastBar, atr15, utcTod, isPrime, h1Bias, spread, events)
        }
        if (settings.enableSessionOrb && activeByStrategy[StrategyType.SESSION_ORB] == null) {
            evaluateSessionOrb(closed1m, lastBar, atr15, utcTod, isPrime, h1Bias, spread, events)
        }
        if (settings.enableTrendPullback && activeByStrategy[StrategyType.TREND_PULLBACK] == null) {
            evaluateTrendPullback(m5Closed, m15, lastBar, atr15, utcTod, isPrime, h1Bias, spread, events)
        }
        if (settings.enableAsianSweep && activeByStrategy[StrategyType.ASIAN_SWEEP] == null) {
            evaluateAsianSweep(lastBar, atr15, utcTod, isPrime, h1Bias, spread, events)
        }
        if (settings.enableMeanReversion && activeByStrategy[StrategyType.MEAN_REVERSION] == null) {
            evaluateMeanReversion(m5Closed, lastBar, atr15, utcTod, isPrime, h1Bias, spread, events)
        }

        return events
    }

    /* ---------------- Telemetry ---------------- */

    private fun updateTelemetry(
        closed1m: List<Candle>,
        m5: List<Candle>,
        m15: List<Candle>,
        h1: List<Candle>,
        rsiArr5m: DoubleArray,
        cvd: TechnicalIndicators.CvdState,
        nowMs: Long
    ) {
        val utcDayStart = Math.floorDiv(nowMs, DAY_MS) * DAY_MS
        var aH = Double.NaN
        var aL = Double.NaN
        var count = 0
        for (c in closed1m) {
            if (c.t in utcDayStart until (utcDayStart + 7 * HOUR_MS)) {
                if (aH.isNaN() || c.h > aH) aH = c.h
                if (aL.isNaN() || c.l < aL) aL = c.l
                count++
            }
        }
        if (count >= 30 && aH.isFinite() && aL.isFinite() && aH > aL) {
            latestAsiaHigh = aH
            latestAsiaLow = aL
        }

        latestAtr15m = TechnicalIndicators.atr(m15, 14)
        latestRsi5m = rsiArr5m.lastOrNull()?.takeIf { it.isFinite() }
        latestVwap = TechnicalIndicators.sessionVwap(closed1m, nowMs)
        latestEma200 = TechnicalIndicators.ema(m5, minOf(200, m5.size).coerceAtLeast(50))
            .takeIf { m5.size >= 50 }
        latestCvdBiasAr = cvd.labelAr
        latestProfile = TechnicalIndicators.volumeProfile(closed1m, bins = 24, lookback = 1440)
        latestEfficiency = TechnicalIndicators.efficiencyRatio(m5, 20)

        val m15Bias = TechnicalIndicators.emaBias(m15, 21, 50)
        val h1Bias = computeH1Bias(h1, m5.last().c)
        latestTrendBiasAr = when {
            h1Bias > 0 && m15Bias >= 0 -> "صاعد ↗"
            h1Bias < 0 && m15Bias <= 0 -> "هابط ↘"
            else -> "متذبذب ↔"
        }

        latestRegimeAr = when {
            latestEfficiency >= 0.42 && (h1Bias != 0 && h1Bias == m15Bias) -> "اتجاهي قوي (Trending)"
            latestEfficiency <= 0.22 -> "عرضي / تذبذب (Ranging)"
            else -> "انتقالي / سيولة متوازنة"
        }
    }

    /* ---------------- 1. Gold Prime (Sweep + RSI Divergence + EMA200 + CVD) ---------------- */

    private fun evaluateGoldPrime(
        m5: List<Candle>,
        rsiArr: DoubleArray,
        cvd: TechnicalIndicators.CvdState,
        bar: Candle,
        atr15: Double,
        utcTod: Long,
        isPrime: Boolean,
        h1Bias: Int,
        spread: Double,
        events: MutableList<SweepEvent>
    ) {
        if (m5.size < 65) return
        if (utcTod < 6 * HOUR_MS || utcTod >= 19 * HOUR_MS) return
        val dayIdx = dayIndexOf(bar.t)
        if (!canEmit(StrategyType.GOLD_PRIME, dayIdx, bar.t, maxPerDay = 2, cooldownMs = 45 * MIN_MS)) return

        val ema200 = latestEma200 ?: return
        val curRsi = rsiArr.lastOrNull()?.takeIf { it.isFinite() } ?: return
        val n = m5.size
        // Compare latest 5m sweep against prior swing extreme (6..24 bars ago)
        var priorLow = Double.POSITIVE_INFINITY
        var priorLowIdx = -1
        var priorHigh = Double.NEGATIVE_INFINITY
        var priorHighIdx = -1
        val fromIdx = (n - 25).coerceAtLeast(15)
        val toIdx = n - 5
        for (i in fromIdx until toIdx) {
            if (m5[i].l < priorLow) { priorLow = m5[i].l; priorLowIdx = i }
            if (m5[i].h > priorHigh) { priorHigh = m5[i].h; priorHighIdx = i }
        }
        if (priorLowIdx < 0 || priorHighIdx < 0) return

        val priorLowRsi = rsiArr[priorLowIdx]
        val priorHighRsi = rsiArr[priorHighIdx]
        if (!priorLowRsi.isFinite() || !priorHighRsi.isFinite()) return

        val bullSweep = bar.l < priorLow && bar.c > priorLow && bar.c > bar.o
        val bullDiv = curRsi > priorLowRsi + 2.0 && priorLowRsi <= 46.0
        val bullEma = bar.c >= ema200 - 0.35 * atr15
        val bullCvd = cvd.slopeBullish

        val bearSweep = bar.h > priorHigh && bar.c < priorHigh && bar.c < bar.o
        val bearDiv = curRsi < priorHighRsi - 2.0 && priorHighRsi >= 54.0
        val bearEma = bar.c <= ema200 + 0.35 * atr15
        val bearCvd = cvd.slopeBearish

        val isLong = when {
            bullSweep && bullDiv && bullEma && bullCvd -> true
            bearSweep && bearDiv && bearEma && bearCvd -> false
            else -> return
        }

        val extreme = if (isLong) bar.l else bar.h
        val ref = if (isLong) priorLow else priorHigh
        val rawEntry = bar.c
        val rawSl = if (isLong) extreme - 0.45 * atr15 else extreme + 0.45 * atr15
        val risk = abs(rawEntry - rawSl)
        if (risk < 0.25 * atr15 || risk > 2.8 * atr15) return

        val rawTp1 = if (isLong) rawEntry + 1.5 * risk else rawEntry - 1.5 * risk
        val rawTp2 = if (isLong) rawEntry + 2.5 * risk else rawEntry - 2.5 * risk
        val depth = abs(extreme - ref)

        var score = 74
        if (isPrime) score += 10
        if ((isLong && h1Bias > 0) || (!isLong && h1Bias < 0)) score += 8
        if (abs(curRsi - (if (isLong) priorLowRsi else priorHighRsi)) >= 6.0) score += 5
        val quality = score.coerceIn(10, 99)

        emitSignal(
            strategy = StrategyType.GOLD_PRIME,
            id = "GP-$dayIdx-${bar.t / MIN_MS}",
            dayIdx = dayIdx,
            isLong = isLong,
            rawEntry = rawEntry,
            rawSl = rawSl,
            rawTp1 = rawTp1,
            rawTp2 = rawTp2,
            risk = risk,
            sweepDepth = depth,
            sweptExtreme = extreme,
            refLevel = ref,
            prime = isPrime,
            triggerCandleT = bar.t,
            triggerAtMs = bar.t + 5 * MIN_MS,
            spread = spread,
            h1Bias = h1Bias,
            qualityScore = quality,
            reasonAr = "صيد سيولة + تباعد RSI + EMA200 + بوابة CVD (${cvd.labelAr})",
            events = events
        )
    }

    /* ---------------- 2. Session ORB (London & NY Opening Range Breakout) ---------------- */

    private fun evaluateSessionOrb(
        closed1m: List<Candle>,
        bar: Candle,
        atr15: Double,
        utcTod: Long,
        isPrime: Boolean,
        h1Bias: Int,
        spread: Double,
        events: MutableList<SweepEvent>
    ) {
        val sessionTag: String
        val rangeStartOffset: Long
        val rangeEndOffset: Long
        when {
            utcTod in (7 * HOUR_MS) until (10 * HOUR_MS + 30 * MIN_MS) -> {
                sessionTag = "LDN"
                rangeStartOffset = 0L
                rangeEndOffset = 7 * HOUR_MS
            }
            utcTod in (12 * HOUR_MS + 30 * MIN_MS) until (16 * HOUR_MS + 30 * MIN_MS) -> {
                sessionTag = "NY"
                rangeStartOffset = 7 * HOUR_MS
                rangeEndOffset = 12 * HOUR_MS
            }
            else -> return
        }

        val dayIdx = dayIndexOf(bar.t)
        val lockKey = "ORB-$dayIdx-$sessionTag"
        if (lockKey in sessionLocks) return

        val utcDayStart = Math.floorDiv(bar.t, DAY_MS) * DAY_MS
        var rH = Double.NaN
        var rL = Double.NaN
        var count = 0
        for (c in closed1m) {
            if (c.t in (utcDayStart + rangeStartOffset) until (utcDayStart + rangeEndOffset)) {
                if (rH.isNaN() || c.h > rH) rH = c.h
                if (rL.isNaN() || c.l < rL) rL = c.l
                count++
            }
        }
        if (count < 40 || !rH.isFinite() || !rL.isFinite() || rH <= rL) return

        val barRange = bar.h - bar.l
        if (barRange <= 0.1) return
        val bodyRatio = abs(bar.c - bar.o) / barRange
        if (bodyRatio < 0.52) return

        val breakUp = bar.c > rH && bar.o <= rH + 0.3 * atr15 && bar.c > bar.o && h1Bias >= 0
        val breakDown = bar.c < rL && bar.o >= rL - 0.3 * atr15 && bar.c < bar.o && h1Bias <= 0
        if (!breakUp && !breakDown) return

        val isLong = breakUp
        val rawEntry = bar.c
        val rawSl = if (isLong) bar.l - 0.40 * atr15 else bar.h + 0.40 * atr15
        val risk = abs(rawEntry - rawSl)
        if (risk < 0.25 * atr15 || risk > 2.6 * atr15) return

        val rawTp1 = if (isLong) rawEntry + 1.5 * risk else rawEntry - 1.5 * risk
        val rawTp2 = if (isLong) rawEntry + 2.5 * risk else rawEntry - 2.5 * risk
        val ref = if (isLong) rH else rL

        var score = 66
        if (isPrime) score += 10
        if (bodyRatio >= 0.70) score += 8
        if ((isLong && h1Bias > 0) || (!isLong && h1Bias < 0)) score += 10
        if (latestEfficiency >= 0.35) score += 4

        val emitted = emitSignal(
            strategy = StrategyType.SESSION_ORB,
            id = "ORB-$dayIdx-$sessionTag",
            dayIdx = dayIdx,
            isLong = isLong,
            rawEntry = rawEntry,
            rawSl = rawSl,
            rawTp1 = rawTp1,
            rawTp2 = rawTp2,
            risk = risk,
            sweepDepth = abs(bar.c - ref),
            sweptExtreme = if (isLong) bar.h else bar.l,
            refLevel = ref,
            prime = isPrime,
            triggerCandleT = bar.t,
            triggerAtMs = bar.t + 5 * MIN_MS,
            spread = spread,
            h1Bias = h1Bias,
            qualityScore = score.coerceIn(10, 99),
            reasonAr = "اختراق نطاق ${if (sessionTag == "LDN") "لندن" else "نيويورك"} بشمعة جسمها ${(bodyRatio * 100).toInt()}%",
            events = events
        )
        if (emitted) sessionLocks.add(lockKey)
    }

    /* ---------------- 3. Trend Pullback (EMA21 / VWAP with 5m trend) ---------------- */

    private fun evaluateTrendPullback(
        m5: List<Candle>,
        m15: List<Candle>,
        bar: Candle,
        atr15: Double,
        utcTod: Long,
        isPrime: Boolean,
        h1Bias: Int,
        spread: Double,
        events: MutableList<SweepEvent>
    ) {
        if (utcTod < 7 * HOUR_MS || utcTod >= 17 * HOUR_MS + 30 * MIN_MS) return
        val dayIdx = dayIndexOf(bar.t)
        if (!canEmit(StrategyType.TREND_PULLBACK, dayIdx, bar.t, maxPerDay = 3, cooldownMs = 45 * MIN_MS)) return

        val ema21 = TechnicalIndicators.ema(m5, 21) ?: return
        val ema50 = TechnicalIndicators.ema(m5, 50) ?: return
        val vwap = latestVwap ?: ema21
        val m15Bias = TechnicalIndicators.emaBias(m15, 21, 50)
        val rsi = latestRsi5m ?: return
        val barRange = bar.h - bar.l
        if (barRange <= 0.1) return

        val tol = 0.25 * atr15
        val upTrend = ema21 > ema50 && m15Bias >= 0 && h1Bias >= 0 && bar.c >= vwap - tol
        val downTrend = ema21 < ema50 && m15Bias <= 0 && h1Bias <= 0 && bar.c <= vwap + tol

        val touchedBull = bar.l <= maxOf(ema21, vwap) + tol && bar.c > ema21 && bar.c > bar.o && rsi in 38.0..60.0
        val touchedBear = bar.h >= minOf(ema21, vwap) - tol && bar.c < ema21 && bar.c < bar.o && rsi in 40.0..62.0

        val isLong = when {
            upTrend && touchedBull -> true
            downTrend && touchedBear -> false
            else -> return
        }

        val swingBars = m5.takeLast(4)
        val swingExt = if (isLong) swingBars.minOf { it.l } else swingBars.maxOf { it.h }
        val rawEntry = bar.c
        val rawSl = if (isLong) swingExt - 0.45 * atr15 else swingExt + 0.45 * atr15
        val risk = abs(rawEntry - rawSl)
        if (risk < 0.25 * atr15 || risk > 2.2 * atr15) return

        val rawTp1 = if (isLong) rawEntry + 1.2 * risk else rawEntry - 1.2 * risk
        val rawTp2 = if (isLong) rawEntry + 2.0 * risk else rawEntry - 2.0 * risk
        val vwapConfluence = abs(ema21 - vwap) <= 0.6 * atr15

        var score = 64
        if (vwapConfluence) score += 10
        if (isPrime) score += 10
        if ((isLong && h1Bias > 0 && m15Bias > 0) || (!isLong && h1Bias < 0 && m15Bias < 0)) score += 10

        emitSignal(
            strategy = StrategyType.TREND_PULLBACK,
            id = "PB-$dayIdx-${bar.t / MIN_MS}",
            dayIdx = dayIdx,
            isLong = isLong,
            rawEntry = rawEntry,
            rawSl = rawSl,
            rawTp1 = rawTp1,
            rawTp2 = rawTp2,
            risk = risk,
            sweepDepth = abs(if (isLong) ema21 - bar.l else bar.h - ema21),
            sweptExtreme = swingExt,
            refLevel = ema21,
            prime = isPrime,
            triggerCandleT = bar.t,
            triggerAtMs = bar.t + 5 * MIN_MS,
            spread = spread,
            h1Bias = h1Bias,
            qualityScore = score.coerceIn(10, 99),
            reasonAr = if (vwapConfluence) "ارتداد EMA21 + توافق VWAP مع اتجاه 5m" else "ارتداد EMA21 مع اتجاه 5m (RSI ${String.format(Locale.US, "%.0f", rsi)})",
            events = events
        )
    }

    /* ---------------- 4. Asian Sweep (Killzone stop-hunt of Asian High/Low) ---------------- */

    private fun evaluateAsianSweep(
        bar: Candle,
        atr15: Double,
        utcTod: Long,
        isPrime: Boolean,
        h1Bias: Int,
        spread: Double,
        events: MutableList<SweepEvent>
    ) {
        val kzTag = when {
            utcTod in (7 * HOUR_MS) until (10 * HOUR_MS) -> "LDN"
            utcTod in (12 * HOUR_MS) until (15 * HOUR_MS) -> "NY"
            else -> return
        }
        val aH = latestAsiaHigh ?: return
        val aL = latestAsiaLow ?: return
        if (aH <= aL) return

        val dayIdx = dayIndexOf(bar.t)
        val lockKey = "ASW-$dayIdx-$kzTag"
        if (lockKey in sessionLocks) return

        val sweepLowReclaim = bar.l < aL && bar.c > aL && bar.c > bar.o
        val sweepHighReclaim = bar.h > aH && bar.c < aH && bar.c < bar.o
        if (!sweepLowReclaim && !sweepHighReclaim) return

        val isLong = sweepLowReclaim
        val ref = if (isLong) aL else aH
        val extreme = if (isLong) bar.l else bar.h
        val rawEntry = bar.c
        val rawSl = if (isLong) extreme - 0.40 * atr15 else extreme + 0.40 * atr15
        val risk = abs(rawEntry - rawSl)
        if (risk < 0.25 * atr15 || risk > 2.5 * atr15) return

        val rawTp1 = if (isLong) rawEntry + 1.5 * risk else rawEntry - 1.5 * risk
        val rawTp2 = if (isLong) rawEntry + 2.5 * risk else rawEntry - 2.5 * risk

        var score = 70
        if (isPrime) score += 10
        if ((isLong && h1Bias > 0) || (!isLong && h1Bias < 0)) score += 10
        if (abs(extreme - ref) >= 0.2 * atr15) score += 5

        val emitted = emitSignal(
            strategy = StrategyType.ASIAN_SWEEP,
            id = "ASW-$dayIdx-$kzTag",
            dayIdx = dayIdx,
            isLong = isLong,
            rawEntry = rawEntry,
            rawSl = rawSl,
            rawTp1 = rawTp1,
            rawTp2 = rawTp2,
            risk = risk,
            sweepDepth = abs(extreme - ref),
            sweptExtreme = extreme,
            refLevel = ref,
            prime = isPrime,
            triggerCandleT = bar.t,
            triggerAtMs = bar.t + 5 * MIN_MS,
            spread = spread,
            h1Bias = h1Bias,
            qualityScore = score.coerceIn(10, 99),
            reasonAr = "ضرب ${if (isLong) "قاع" else "قمة"} آسيا ثم إغلاق داخل النطاق (كيل زون ${if (kzTag == "LDN") "لندن" else "نيويورك"})",
            events = events
        )
        if (emitted) sessionLocks.add(lockKey)
    }

    /* ---------------- 5. Mean Reversion (RSI extreme at Volume Profile VAH/VAL) ---------------- */

    private fun evaluateMeanReversion(
        m5: List<Candle>,
        bar: Candle,
        atr15: Double,
        utcTod: Long,
        isPrime: Boolean,
        h1Bias: Int,
        spread: Double,
        events: MutableList<SweepEvent>
    ) {
        if (utcTod < 1 * HOUR_MS || utcTod >= 20 * HOUR_MS) return
        // Avoid fighting extreme runaway trend
        if (latestEfficiency > 0.58) return
        val dayIdx = dayIndexOf(bar.t)
        if (!canEmit(StrategyType.MEAN_REVERSION, dayIdx, bar.t, maxPerDay = 3, cooldownMs = 40 * MIN_MS)) return

        val profile = latestProfile ?: return
        val rsi = latestRsi5m ?: return
        val prev = m5[m5.size - 2]

        val atValOversold = (bar.l <= profile.valLevel || prev.l <= profile.valLevel) && rsi <= 30.0 && bar.c > bar.o
        val atVahOverbought = (bar.h >= profile.vah || prev.h >= profile.vah) && rsi >= 70.0 && bar.c < bar.o
        if (!atValOversold && !atVahOverbought) return

        val isLong = atValOversold
        val ref = if (isLong) profile.valLevel else profile.vah
        val extreme = if (isLong) minOf(bar.l, prev.l) else maxOf(bar.h, prev.h)
        val rawEntry = bar.c
        val rawSl = if (isLong) extreme - 0.50 * atr15 else extreme + 0.50 * atr15
        val risk = abs(rawEntry - rawSl)
        if (risk < 0.25 * atr15 || risk > 2.4 * atr15) return

        val rawTp1 = if (isLong) rawEntry + 1.2 * risk else rawEntry - 1.2 * risk
        val rawTp2 = if (isLong) rawEntry + 2.0 * risk else rawEntry - 2.0 * risk

        var score = 65
        if (latestEfficiency <= 0.25) score += 12 // strong ranging bonus
        if (rsi <= 25.0 || rsi >= 75.0) score += 8
        if ((isLong && h1Bias > 0) || (!isLong && h1Bias < 0)) score += 6

        emitSignal(
            strategy = StrategyType.MEAN_REVERSION,
            id = "MR-$dayIdx-${bar.t / MIN_MS}",
            dayIdx = dayIdx,
            isLong = isLong,
            rawEntry = rawEntry,
            rawSl = rawSl,
            rawTp1 = rawTp1,
            rawTp2 = rawTp2,
            risk = risk,
            sweepDepth = abs(extreme - ref),
            sweptExtreme = extreme,
            refLevel = ref,
            prime = isPrime,
            triggerCandleT = bar.t,
            triggerAtMs = bar.t + 5 * MIN_MS,
            spread = spread,
            h1Bias = h1Bias,
            qualityScore = score.coerceIn(10, 99),
            reasonAr = "تشبع RSI (${String.format(Locale.US, "%.0f", rsi)}) عند ${if (isLong) "VAL" else "VAH"} (هدف POC ${String.format(Locale.US, "%.1f", profile.poc + settings.brokerOffset)})",
            events = events
        )
    }

    /* ---------------- 6. SMC Supply & Demand (5m BOS + Order Block + 1m Touch) ---------------- */

    private fun detectSmc5mBosZone(m5: List<Candle>, atr15: Double) {
        if (m5.size < 18) return
        val cur = m5.last()
        val body = abs(cur.c - cur.o)
        if (body < 0.45 * atr15) return

        val lookback = m5.subList(m5.size - 14, m5.size - 2)
        val swingHigh = lookback.maxOf { it.h }
        val swingLow = lookback.minOf { it.l }

        // Expire old zones (> 6 hours)
        val cutoff = cur.t - 6 * HOUR_MS
        smcZones.removeAll { it.mitigated || it.createdAtMs < cutoff }

        if (cur.c > swingHigh && cur.c > cur.o) {
            // Find last bearish candle before displacement as Demand Order Block
            val ob = m5.subList(m5.size - 7, m5.size - 1).lastOrNull { it.c < it.o } ?: m5[m5.size - 2]
            if (smcZones.none { it.isDemand && abs(it.low - ob.l) < 0.3 * atr15 }) {
                smcZones.add(SmcZone(isDemand = true, high = ob.h, low = ob.l, createdAtMs = cur.t))
            }
        } else if (cur.c < swingLow && cur.c < cur.o) {
            // Find last bullish candle before displacement as Supply Order Block
            val ob = m5.subList(m5.size - 7, m5.size - 1).lastOrNull { it.c > it.o } ?: m5[m5.size - 2]
            if (smcZones.none { !it.isDemand && abs(it.high - ob.h) < 0.3 * atr15 }) {
                smcZones.add(SmcZone(isDemand = false, high = ob.h, low = ob.l, createdAtMs = cur.t))
            }
        }
        while (smcZones.size > 8) smcZones.removeAt(0)
    }

    private fun evaluateSmc1mTouch(
        c1m: Candle,
        atr15: Double,
        h1Bias: Int,
        spread: Double,
        events: MutableList<SweepEvent>
    ) {
        val utcTod = Math.floorMod(c1m.t, DAY_MS)
        if (utcTod < 6 * HOUR_MS || utcTod >= 19 * HOUR_MS) return
        val dayIdx = dayIndexOf(c1m.t)
        if (!canEmit(StrategyType.SMC_SD, dayIdx, c1m.t, maxPerDay = 3, cooldownMs = 30 * MIN_MS)) return

        val serverTod = Math.floorMod(c1m.t + settings.serverOffsetHours * HOUR_MS, DAY_MS)
        val isPrime = serverTod in (14 * HOUR_MS) until (18 * HOUR_MS)
        if (settings.primeOnly && !isPrime) return

        for (zone in smcZones) {
            if (zone.mitigated || c1m.t < zone.createdAtMs + 5 * MIN_MS) continue
            if (zone.isDemand) {
                if (c1m.l <= zone.high && c1m.c >= zone.low && c1m.c > c1m.o) {
                    val rawEntry = c1m.c
                    val rawSl = zone.low - 0.35 * atr15
                    val risk = rawEntry - rawSl
                    if (risk >= 0.2 * atr15 && risk <= 2.2 * atr15) {
                        var score = 68
                        if (isPrime) score += 10
                        if (h1Bias > 0) score += 10
                        val ok = emitSignal(
                            strategy = StrategyType.SMC_SD,
                            id = "SMC-$dayIdx-${c1m.t / MIN_MS}",
                            dayIdx = dayIdx,
                            isLong = true,
                            rawEntry = rawEntry,
                            rawSl = rawSl,
                            rawTp1 = rawEntry + 1.5 * risk,
                            rawTp2 = rawEntry + 3.0 * risk,
                            risk = risk,
                            sweepDepth = (zone.high - c1m.l).coerceAtLeast(0.0),
                            sweptExtreme = c1m.l,
                            refLevel = zone.high,
                            prime = isPrime,
                            triggerCandleT = c1m.t,
                            triggerAtMs = c1m.t + MIN_MS,
                            spread = spread,
                            h1Bias = h1Bias,
                            qualityScore = score.coerceIn(10, 99),
                            reasonAr = "لمس 1m لمنطقة طلب Order Block بعد كسر هيكل BOS 5m",
                            events = events
                        )
                        if (ok) {
                            zone.mitigated = true
                            return
                        }
                    }
                }
            } else {
                if (c1m.h >= zone.low && c1m.c <= zone.high && c1m.c < c1m.o) {
                    val rawEntry = c1m.c
                    val rawSl = zone.high + 0.35 * atr15
                    val risk = rawSl - rawEntry
                    if (risk >= 0.2 * atr15 && risk <= 2.2 * atr15) {
                        var score = 68
                        if (isPrime) score += 10
                        if (h1Bias < 0) score += 10
                        val ok = emitSignal(
                            strategy = StrategyType.SMC_SD,
                            id = "SMC-$dayIdx-${c1m.t / MIN_MS}",
                            dayIdx = dayIdx,
                            isLong = false,
                            rawEntry = rawEntry,
                            rawSl = rawSl,
                            rawTp1 = rawEntry - 1.5 * risk,
                            rawTp2 = rawEntry - 3.0 * risk,
                            risk = risk,
                            sweepDepth = (c1m.h - zone.low).coerceAtLeast(0.0),
                            sweptExtreme = c1m.h,
                            refLevel = zone.low,
                            prime = isPrime,
                            triggerCandleT = c1m.t,
                            triggerAtMs = c1m.t + MIN_MS,
                            spread = spread,
                            h1Bias = h1Bias,
                            qualityScore = score.coerceIn(10, 99),
                            reasonAr = "لمس 1m لمنطقة عرض Order Block بعد كسر هيكل BOS 5m",
                            events = events
                        )
                        if (ok) {
                            zone.mitigated = true
                            return
                        }
                    }
                }
            }
        }
    }

    /* ---------------- Helpers & Dual-R Tracking ---------------- */

    private fun canEmit(st: StrategyType, dayIdx: Long, candleT: Long, maxPerDay: Int, cooldownMs: Long): Boolean {
        val count = dailyCounts["${st.code}-$dayIdx"] ?: 0
        if (count >= maxPerDay) return false
        val last = lastEmitAt[st] ?: 0L
        return (candleT - last) >= cooldownMs
    }

    private fun emitSignal(
        strategy: StrategyType,
        id: String,
        dayIdx: Long,
        isLong: Boolean,
        rawEntry: Double,
        rawSl: Double,
        rawTp1: Double,
        rawTp2: Double,
        risk: Double,
        sweepDepth: Double,
        sweptExtreme: Double,
        refLevel: Double,
        prime: Boolean,
        triggerCandleT: Long,
        triggerAtMs: Long,
        spread: Double,
        h1Bias: Int,
        qualityScore: Int,
        reasonAr: String,
        events: MutableList<SweepEvent>
    ): Boolean {
        if (settings.minQualityScore > 0 && qualityScore < settings.minQualityScore) return false
        val trendTag = when {
            h1Bias == 0 -> TrendTag.UNKNOWN
            (isLong && h1Bias > 0) || (!isLong && h1Bias < 0) -> TrendTag.WITH_TREND
            else -> TrendTag.COUNTER_TREND
        }
        val sig = SweepSignal(
            id = id,
            dayIdx = dayIdx,
            dateStr = SweepEngine.dateStrOf(dayIdx),
            isLong = isLong,
            rawEntry = rawEntry,
            rawSl = rawSl,
            rawTp1 = rawTp1,
            rawTp2 = rawTp2,
            brokerOffsetAtSignal = settings.brokerOffset,
            risk = risk,
            sweepDepth = sweepDepth,
            sweptExtreme = sweptExtreme,
            refLevel = refLevel,
            prime = prime,
            triggerAtMs = triggerAtMs,
            triggerCandleT = triggerCandleT,
            spreadAtSignal = spread,
            trendTag = trendTag,
            strategy = strategy,
            qualityScore = qualityScore,
            reasonAr = reasonAr
        )
        activeByStrategy[strategy] = sig
        history.add(sig)
        while (history.size > 400) history.removeAt(0)
        val key = "${strategy.code}-$dayIdx"
        dailyCounts[key] = (dailyCounts[key] ?: 0) + 1
        lastEmitAt[strategy] = triggerCandleT
        events.add(SweepEvent(SweepEngine.EV_SIGNAL, sig))
        return true
    }

    private fun trackSignalCandle(
        s: SweepSignal,
        c: Candle,
        events: MutableList<SweepEvent>,
        clearActive: () -> Unit
    ) {
        val tp2R = if (s.risk > 0.0) abs(s.rawTp2 - s.rawEntry) / s.risk else 2.0
        val hitSl = if (s.isLong) c.l <= s.rawSl else c.h >= s.rawSl
        val hitTp2 = if (s.isLong) c.h >= s.rawTp2 else c.l <= s.rawTp2
        val hitTp1 = if (s.isLong) c.h >= s.rawTp1 else c.l <= s.rawTp1
        val hitBe = if (s.isLong) c.l <= s.rawEntry else c.h >= s.rawEntry

        if (s.tp1Hit && !s.beHit && hitBe) {
            s.beHit = true
            s.beStatus = "BE"
            s.beResultR = 0.0
        }
        if (hitSl && hitTp2) {
            resolve(s, SignalStatus.SL, s.rawSl, -1.0, c.t, events, clearActive)
            return
        }
        if (hitTp2) {
            val rounded = Math.round(tp2R * 100.0) / 100.0
            if (!s.beHit) {
                s.beStatus = "TP2"
                s.beResultR = rounded
            }
            resolve(s, SignalStatus.TP2, s.rawTp2, rounded, c.t, events, clearActive)
            return
        }
        if (hitSl) {
            resolve(s, SignalStatus.SL, s.rawSl, -1.0, c.t, events, clearActive)
            return
        }
        if (hitTp1 && !s.tp1Hit) {
            s.tp1Hit = true
            events.add(SweepEvent(SweepEngine.EV_TP1, s))
        }
    }

    private fun resolve(
        s: SweepSignal,
        status: SignalStatus,
        rawExit: Double,
        r: Double,
        atMs: Long,
        events: MutableList<SweepEvent>,
        clearActive: () -> Unit
    ) {
        s.status = status
        s.rawExitPrice = rawExit
        s.resultR = r
        if (!s.beHit) {
            s.beStatus = status.code
            s.beResultR = r
        }
        s.resolvedAtMs = atMs
        clearActive()
        events.add(SweepEvent(status.code, s))
    }

    private fun resolveDayEnd(
        s: SweepSignal,
        lastCloseRaw: Double,
        atMs: Long,
        events: MutableList<SweepEvent>,
        clearActive: () -> Unit
    ) {
        val r = if (s.isLong) (lastCloseRaw - s.rawEntry) / s.risk else (s.rawEntry - lastCloseRaw) / s.risk
        resolve(s, SignalStatus.DAY_END, lastCloseRaw, Math.round(r * 100.0) / 100.0, atMs, events, clearActive)
    }

    private fun computeH1Bias(h1: List<Candle>, livePrice: Double): Int {
        if (h1.size < 12) return 0
        val ema = TechnicalIndicators.ema(h1, minOf(50, h1.size)) ?: return 0
        return if (livePrice >= ema) 1 else -1
    }

    private fun dayIndexOf(epochMs: Long): Long =
        Math.floorDiv(epochMs + settings.serverOffsetHours * HOUR_MS, DAY_MS)

    @Synchronized fun activeSignals(): List<SweepSignal> = activeByStrategy.values.map { it.copy() }
    @Synchronized fun history(): List<SweepSignal> = history.map { it.copy() }
    @Synchronized fun asiaHigh(): Double? = latestAsiaHigh
    @Synchronized fun asiaLow(): Double? = latestAsiaLow
    @Synchronized fun trendBiasAr(): String = latestTrendBiasAr
    @Synchronized fun rsi5m(): Double? = latestRsi5m
    @Synchronized fun atr15m(): Double? = latestAtr15m
    @Synchronized fun vwap(): Double? = latestVwap
    @Synchronized fun ema200(): Double? = latestEma200
    @Synchronized fun cvdBiasAr(): String = latestCvdBiasAr
    @Synchronized fun profilePoc(): Double? = latestProfile?.poc
    @Synchronized fun profileVah(): Double? = latestProfile?.vah
    @Synchronized fun profileVal(): Double? = latestProfile?.valLevel
    @Synchronized fun marketRegimeAr(): String = latestRegimeAr
    @Synchronized fun trendEfficiency(): Double = latestEfficiency

    @Synchronized
    fun journalToText(): String = SweepEngine.serializeSignals(history)

    @Synchronized
    fun journalFromText(text: String?) {
        val loaded = SweepEngine.deserializeSignals(text)
        history.clear()
        activeByStrategy.clear()
        dailyCounts.clear()
        sessionLocks.clear()
        lastEmitAt.clear()
        for (s in loaded) {
            history.add(s)
            val key = "${s.strategy.code}-${s.dayIdx}"
            dailyCounts[key] = (dailyCounts[key] ?: 0) + 1
            val prevT = lastEmitAt[s.strategy] ?: 0L
            if (s.triggerCandleT > prevT) lastEmitAt[s.strategy] = s.triggerCandleT
            if (s.strategy == StrategyType.SESSION_ORB || s.strategy == StrategyType.ASIAN_SWEEP) {
                val p = s.id.split("-")
                if (p.size >= 3) sessionLocks.add("${p[0]}-${p[1]}-${p[2]}")
            }
            if (s.status == SignalStatus.ACTIVE) {
                activeByStrategy[s.strategy] = s
            }
        }
    }

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val HOUR_MS = 3_600_000L
        private const val MIN_MS = 60_000L
    }
}
