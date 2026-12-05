package com.example.engine

import com.example.data.Candle
import com.example.data.JournalStats
import com.example.data.Mql5Feed
import com.example.data.ScannerSettings
import com.example.data.SignalStatus
import com.example.data.StrategyStat
import com.example.data.StrategyType
import com.example.data.SweepEvent
import com.example.data.SweepSignal
import com.example.data.TrendTag
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/**
 * SweepEngine v2.0 - Dawn Sweep Pattern Scanner for XAUUSD (Analysis Only).
 *
 * Key fixes over v1.0.1:
 *  1. Raw price storage + per-signal snapshot brokerOffset -> updating brokerOffset mid-trade
 *     NEVER shifts SL/TP tracking or corrupts resultR.
 *  2. Automatic candle replay when serverOffsetHours changes (e.g. DST +2 <-> +3).
 *  3. Strict post-06:00 trigger: checks todOf(b5Start) >= 06:00 so the 05:55-06:00 candle
 *     (formed inside the early window) cannot trigger prematurely.
 *  4. Fixed candle processing order: evaluateTrigger() runs BEFORE trackCandle(), so the
 *     1m candle closing the 5M trigger bucket (e.g. 10:05) IS tracked immediately.
 *  5. Weekend candle immunity: skips flat weekend days from overwriting Friday's PDH/PDL.
 *  6. Frozen PDH/PDL persistence + optional manual PDH/PDL Day-1 bootstrap.
 *  7. Dual R A/B tracking: tracks standard R alongside Breakeven-after-TP1 R.
 *  8. Optional forward-testing filters (minSweepAtrMult, maxSpread, primeOnly) + H1 EMA(50) trend tag.
 */
class SweepEngine {

    private var offsetHours: Int = 2
    private var brokerOffset: Double = 0.0
    private var enableDawnSweep: Boolean = true
    private var minQualityScore: Int = 0
    private var minSweepAtrMult: Double = 0.0
    private var maxSpread: Double = 0.0
    private var primeOnly: Boolean = false
    private var manualPdh: Double? = null
    private var manualPdl: Double? = null
    private var manualDayIdx: Long? = null

    private var curDay: Long = Long.MIN_VALUE
    private var dayHigh: Double = Double.NaN
    private var dayLow: Double = Double.NaN
    private var dayBars: Int = 0
    private var earlyHigh: Double = Double.NaN
    private var earlyLow: Double = Double.NaN
    private var earlyBars: Int = 0

    private var pdh: Double = Double.NaN
    private var pdl: Double = Double.NaN
    private var prevDayBars: Int = 0
    private var prevDayIdx: Long = Long.MIN_VALUE
    private var manualBootstrapActive: Boolean = false
    private var autoHistoryPdhPdl: Boolean = false

    private var sweepDown: Boolean = false
    private var sweepUp: Boolean = false
    private var sweepDownExtreme: Double = Double.NaN
    private var sweepUpExtreme: Double = Double.NaN
    private var sweepDownAt: Long = 0L
    private var sweepUpAt: Long = 0L
    private var signalToday: Boolean = false
    private var lastClose: Double = Double.NaN
    private var lastNowMs: Long = 0L
    private var lastSpread: Double = 0.0
    private var skipReason: String = ""

    private var bucket5Start: Long = -1L
    private var bucket5Close: Double = Double.NaN

    private val recent = ArrayList<Candle>(3400)
    private var active: SweepSignal? = null
    private val history = ArrayList<SweepSignal>()
    private val signalDays = HashSet<Long>()

    @Synchronized
    fun configure(settings: ScannerSettings) {
        val clean = settings.sanitized()
        val offsetChanged = clean.serverOffsetHours != offsetHours
        offsetHours = clean.serverOffsetHours
        brokerOffset = clean.brokerOffset
        enableDawnSweep = clean.enableDawnSweep
        minQualityScore = clean.minQualityScore
        minSweepAtrMult = clean.minSweepAtrMult
        maxSpread = clean.maxSpread
        primeOnly = clean.primeOnly
        manualPdh = clean.manualPdh
        manualPdl = clean.manualPdl
        manualDayIdx = clean.manualDayIdx

        if (offsetChanged && recent.isNotEmpty()) {
            replayRecentUnderNewOffset()
        }
        applyManualBootstrapIfNeeded()
    }

    @Synchronized
    fun configure(
        offsetHours: Int,
        brokerOffset: Double,
        minSweepAtrMult: Double = 0.0,
        maxSpread: Double = 0.0,
        primeOnly: Boolean = false
    ) {
        configure(
            ScannerSettings(
                serverOffsetHours = offsetHours,
                brokerOffset = brokerOffset,
                minSweepAtrMult = minSweepAtrMult,
                maxSpread = maxSpread,
                primeOnly = primeOnly,
                manualPdh = this.manualPdh,
                manualPdl = this.manualPdl,
                manualDayIdx = this.manualDayIdx
            )
        )
    }

    private fun replayRecentUnderNewOffset() {
        val snapshot = ArrayList(recent)
        resetRollingState(preserveFrozenPrevDay = false)
        val silentEvents = ArrayList<SweepEvent>()
        for (c in snapshot) {
            processCandle(c, silentEvents, emitSignals = false)
        }
    }

    private fun resetRollingState(preserveFrozenPrevDay: Boolean) {
        curDay = Long.MIN_VALUE
        dayHigh = Double.NaN
        dayLow = Double.NaN
        dayBars = 0
        earlyHigh = Double.NaN
        earlyLow = Double.NaN
        earlyBars = 0
        if (!preserveFrozenPrevDay) {
            pdh = Double.NaN
            pdl = Double.NaN
            prevDayBars = 0
            prevDayIdx = Long.MIN_VALUE
        }
        manualBootstrapActive = false
        autoHistoryPdhPdl = false
        sweepDown = false
        sweepUp = false
        sweepDownExtreme = Double.NaN
        sweepUpExtreme = Double.NaN
        sweepDownAt = 0L
        sweepUpAt = 0L
        signalToday = false
        bucket5Start = -1L
        bucket5Close = Double.NaN
        skipReason = ""
    }

    /**
     * Auto-populates PDH/PDL from an instant Day1 kline fetched by MarketFeedManager
     * whenever fewer than MIN_PREV_DAY_BARS of local 1m history exist and no manual override is active.
     */
    @Synchronized
    fun applyAutoDailyRef(high: Double, low: Double) {
        if (!high.isFinite() || !low.isFinite() || high <= low) return
        if (prevDayBars >= MIN_PREV_DAY_BARS || manualBootstrapActive) return
        val changed = pdh != high || pdl != low || !autoHistoryPdhPdl
        pdh = high
        pdl = low
        autoHistoryPdhPdl = true
        if (changed && curDay != Long.MIN_VALUE && recent.isNotEmpty()) {
            // Re-scan today's 00:00–06:00 server candles against the newly received PDH/PDL
            sweepDown = false
            sweepUp = false
            sweepDownExtreme = Double.NaN
            sweepUpExtreme = Double.NaN
            sweepDownAt = 0L
            sweepUpAt = 0L
            for (c in recent) {
                if (dayIndexOf(c.t) != curDay) continue
                if (todOf(c.t) >= 6 * HOUR_MS) break
                if (c.l < pdl) {
                    if (!sweepDown) {
                        sweepDown = true
                        sweepDownAt = c.t
                        sweepDownExtreme = c.l
                    } else if (c.l < sweepDownExtreme) {
                        sweepDownExtreme = c.l
                    }
                }
                if (c.h > pdh) {
                    if (!sweepUp) {
                        sweepUp = true
                        sweepUpAt = c.t
                        sweepUpExtreme = c.h
                    } else if (c.h > sweepUpExtreme) {
                        sweepUpExtreme = c.h
                    }
                }
            }
        }
    }

    private fun applyManualBootstrapIfNeeded() {
        val mH = manualPdh
        val mL = manualPdl
        val mDay = manualDayIdx
        if (mH == null || mL == null || mH <= mL) {
            if (manualBootstrapActive && prevDayBars < MIN_PREV_DAY_BARS) {
                manualBootstrapActive = false
            }
            return
        }
        // Only apply manual PDH/PDL when real previous day data is not yet full
        // and the manual levels were entered for today (or general bootstrap with null day)
        val dayMatches = mDay == null || curDay == Long.MIN_VALUE || mDay == curDay
        if (prevDayBars < MIN_PREV_DAY_BARS && dayMatches) {
            pdh = mH
            pdl = mL
            manualBootstrapActive = true
            autoHistoryPdhPdl = false
        } else if (prevDayBars >= MIN_PREV_DAY_BARS) {
            manualBootstrapActive = false
            autoHistoryPdhPdl = false
        }
    }

    private fun serverMs(epochMs: Long): Long = epochMs + offsetHours * HOUR_MS
    fun dayIndexOf(epochMs: Long): Long = Math.floorDiv(serverMs(epochMs), DAY_MS)
    private fun todOf(epochMs: Long): Long = Math.floorMod(serverMs(epochMs), DAY_MS)

    @Synchronized
    fun onData(
        closed1m: List<Candle>?,
        lastPrice: Double,
        nowMs: Long,
        spread: Double = 0.0,
        allowHistoricalTriggerEmit: Boolean = true
    ): List<SweepEvent> {
        val events = ArrayList<SweepEvent>()
        lastNowMs = nowMs
        lastSpread = if (spread.isFinite() && spread >= 0.0) spread else 0.0

        if (closed1m != null) {
            val isInitialBulkLoad = recent.isEmpty() && closed1m.size > 5
            for (c in closed1m) {
                if (recent.isNotEmpty() && c.t <= recent[recent.size - 1].t) continue
                recent.add(c)
                while (recent.size > 3400) recent.removeAt(0)
                val isRecentCandle = !isInitialBulkLoad || allowHistoricalTriggerEmit || (nowMs - c.t <= 10 * MIN_MS)
                processCandle(c, events, emitSignals = isRecentCandle)
            }
        }

        // Day-end wall-clock resolution (covers case where new day's first candle hasn't arrived yet)
        val act = active
        if (act != null && dayIndexOf(nowMs) > act.dayIdx && !lastClose.isNaN()) {
            resolveDayEnd(events, lastClose, nowMs)
        }
        return events
    }

    private fun processCandle(c: Candle, events: MutableList<SweepEvent>, emitSignals: Boolean) {
        val d = dayIndexOf(c.t)
        if (curDay == Long.MIN_VALUE) {
            startDay(d)
        } else if (d != curDay) {
            val act = active
            if (act != null && act.dayIdx == curDay && !lastClose.isNaN()) {
                resolveDayEnd(events, lastClose, c.t)
            }
            // Freeze ended day ONLY if it has real movement & sufficient bars (protects Friday PDH/PDL over weekend!)
            val hasRange = !dayHigh.isNaN() && !dayLow.isNaN() && (dayHigh - dayLow) > 0.01
            if (dayBars >= MIN_PREV_DAY_BARS && hasRange) {
                pdh = dayHigh
                pdl = dayLow
                prevDayBars = dayBars
                prevDayIdx = curDay
                manualBootstrapActive = false
                autoHistoryPdhPdl = false
            } else if (prevDayIdx < curDay - 4 && !autoHistoryPdhPdl) {
                // Only update partial count if we don't already hold a fresher full day
                pdh = dayHigh
                pdl = dayLow
                prevDayBars = dayBars
                prevDayIdx = curDay
            }
            startDay(d)
        }

        if (dayHigh.isNaN() || c.h > dayHigh) dayHigh = c.h
        if (dayLow.isNaN() || c.l < dayLow) dayLow = c.l
        dayBars++
        lastClose = c.c

        applyManualBootstrapIfNeeded()

        val tod = todOf(c.t)
        if (tod < 6 * HOUR_MS) {
            if (earlyHigh.isNaN() || c.h > earlyHigh) earlyHigh = c.h
            if (earlyLow.isNaN() || c.l < earlyLow) earlyLow = c.l
            earlyBars++
            if (isArmed()) {
                if (c.l < pdl) {
                    if (!sweepDown) {
                        sweepDown = true
                        sweepDownAt = c.t
                        sweepDownExtreme = c.l
                    } else if (c.l < sweepDownExtreme) {
                        sweepDownExtreme = c.l
                    }
                }
                if (c.h > pdh) {
                    if (!sweepUp) {
                        sweepUp = true
                        sweepUpAt = c.t
                        sweepUpExtreme = c.h
                    } else if (c.h > sweepUpExtreme) {
                        sweepUpExtreme = c.h
                    }
                }
            }
        }

        // 1) Roll 5M bucket & evaluate trigger FIRST so `c` (e.g. 10:05) is tracked immediately below!
        val b5 = Math.floorDiv(c.t, 5 * MIN_MS) * 5 * MIN_MS
        if (bucket5Start < 0L) {
            bucket5Start = b5
            bucket5Close = c.c
        } else if (b5 != bucket5Start) {
            if (emitSignals) {
                evaluateTrigger(bucket5Start, bucket5Close, events)
            }
            bucket5Start = b5
            bucket5Close = c.c
        } else {
            bucket5Close = c.c
        }

        // 2) Outcome tracking for active signal (now includes the trigger-closing 1m candle!)
        val act = active
        if (act != null && c.t >= act.triggerAtMs) {
            trackCandle(c, events)
        }
    }

    private fun startDay(d: Long) {
        curDay = d
        dayHigh = Double.NaN
        dayLow = Double.NaN
        dayBars = 0
        earlyHigh = Double.NaN
        earlyLow = Double.NaN
        earlyBars = 0
        sweepDown = false
        sweepUp = false
        sweepDownExtreme = Double.NaN
        sweepUpExtreme = Double.NaN
        sweepDownAt = 0L
        sweepUpAt = 0L
        skipReason = ""
        signalToday = signalDays.contains(d)
        applyManualBootstrapIfNeeded()
    }

    private fun isArmed(): Boolean {
        val validLevels = !pdh.isNaN() && !pdl.isNaN() && pdh > pdl
        return validLevels && (prevDayBars >= MIN_PREV_DAY_BARS || manualBootstrapActive || autoHistoryPdhPdl)
    }

    /* ---------------- Trigger Evaluation ---------------- */

    private fun evaluateTrigger(b5Start: Long, b5Close: Double, events: MutableList<SweepEvent>) {
        if (!enableDawnSweep) return
        if (active != null || signalToday || !isArmed()) return
        if (dayIndexOf(b5Start) != curDay) return

        // Strict fix: the 5M trigger candle must START at or after 06:00 server (excludes 05:55-06:00!)
        val startTod = todOf(b5Start)
        val closeTod = startTod + 5 * MIN_MS
        if (startTod < 6 * HOUR_MS || closeTod >= 20 * HOUR_MS) return

        val longOk = sweepDown && b5Close > pdl
        val shortOk = sweepUp && b5Close < pdh
        if (!longOk && !shortOk) return

        val isLong = longOk && (!shortOk || sweepDownAt >= sweepUpAt)
        val isPrime = closeTod >= 14 * HOUR_MS && closeTod < 18 * HOUR_MS

        if (primeOnly && !isPrime) {
            skipReason = "مستبعد بفلتر الذروة فقط (خارج 14:00–18:00)"
            return
        }

        if (maxSpread > 0.0 && lastSpread > maxSpread) {
            skipReason = String.format(Locale.US, "مستبعد بسبب اتساع السبريد (%.2f > %.2f)", lastSpread, maxSpread)
            return
        }

        val atr = atr15(b5Start)
        if (atr.isNaN() || atr <= 0.0) {
            skipReason = "بانتظار اكتمال ATR(14) على M15"
            return
        }

        val depth = if (isLong) pdl - sweepDownExtreme else sweepUpExtreme - pdh
        if (minSweepAtrMult > 0.0 && depth < minSweepAtrMult * atr) {
            skipReason = String.format(
                Locale.US,
                "عمق الكنس $%.2f أقل من الحد (%.2f×ATR = $%.2f)",
                depth,
                minSweepAtrMult,
                minSweepAtrMult * atr
            )
            return
        }

        val rawEntry = b5Close
        val rawSl: Double
        val risk: Double
        val rawTp1: Double
        val rawTp2: Double
        val extreme: Double
        val ref: Double

        if (isLong) {
            extreme = sweepDownExtreme
            ref = pdl
            rawSl = sweepDownExtreme - 0.5 * atr
            risk = rawEntry - rawSl
            if (risk <= 0.0) return
            rawTp1 = rawEntry + 1.5 * risk
            rawTp2 = rawEntry + 2.0 * risk
        } else {
            extreme = sweepUpExtreme
            ref = pdh
            rawSl = sweepUpExtreme + 0.5 * atr
            risk = rawSl - rawEntry
            if (risk <= 0.0) return
            rawTp1 = rawEntry - 1.5 * risk
            rawTp2 = rawEntry - 2.0 * risk
        }

        val trend = computeH1TrendTag(b5Start, rawEntry, isLong)
        val depthRatio = (depth / atr).coerceIn(0.0, 2.0)
        var score = 62
        if (isPrime) score += 14
        if (trend == TrendTag.WITH_TREND) score += 12
        score += (depthRatio * 5.0).toInt().coerceIn(0, 10)
        if (lastSpread > 0.0 && lastSpread <= 0.45) score += 2
        val quality = score.coerceIn(10, 99)

        if (minQualityScore > 0 && quality < minQualityScore) {
            skipReason = "مستبعد بفلتر الجودة ($quality < $minQualityScore)"
            return
        }

        val reason = String.format(
            Locale.US,
            "كنس %s اليوم السابق (%.2f) بعمق $%.2f ثم استرداد M5",
            if (isLong) "قاع" else "قمة",
            ref + brokerOffset,
            depth
        )

        val sig = SweepSignal(
            id = "${curDay}-${if (isLong) "L" else "S"}",
            dayIdx = curDay,
            dateStr = dateStrOf(curDay),
            isLong = isLong,
            rawEntry = rawEntry,
            rawSl = rawSl,
            rawTp1 = rawTp1,
            rawTp2 = rawTp2,
            brokerOffsetAtSignal = brokerOffset,
            risk = risk,
            sweepDepth = depth,
            sweptExtreme = extreme,
            refLevel = ref,
            prime = isPrime,
            triggerAtMs = b5Start + 5 * MIN_MS,
            triggerCandleT = b5Start,
            spreadAtSignal = lastSpread,
            trendTag = trend,
            strategy = StrategyType.DAWN_SWEEP,
            qualityScore = quality,
            reasonAr = reason
        )

        skipReason = ""
        active = sig
        signalToday = true
        signalDays.add(curDay)
        history.add(sig)
        while (history.size > 300) history.removeAt(0)
        events.add(SweepEvent(EV_SIGNAL, sig))
    }

    /** ATR(14) over closed M15 candles ending at or before uptoMs. */
    private fun atr15(uptoMs: Long): Double {
        val m15 = Mql5Feed.aggregate(recent, 15)
        val trs = ArrayList<Double>(m15.size)
        var prevClose = Double.NaN
        for (c in m15) {
            if (c.t > uptoMs) break
            if (!prevClose.isNaN()) {
                val tr = maxOf(
                    c.h - c.l,
                    maxOf(abs(c.h - prevClose), abs(c.l - prevClose))
                )
                trs.add(tr)
            }
            prevClose = c.c
        }
        if (trs.size < 14) return Double.NaN
        var sum = 0.0
        for (i in trs.size - 14 until trs.size) sum += trs[i]
        return sum / 14.0
    }

    /** Non-blocking H1 EMA(20/50) trend tag for forward-test analytics. */
    private fun computeH1TrendTag(uptoMs: Long, price: Double, isLong: Boolean): TrendTag {
        val h1 = Mql5Feed.aggregate(recent, 60).filter { it.t <= uptoMs }
        if (h1.size < 20) return TrendTag.UNKNOWN
        val period = minOf(50, h1.size)
        val k = 2.0 / (period + 1.0)
        var ema = h1[0].c
        for (i in 1 until h1.size) {
            ema = h1[i].c * k + ema * (1.0 - k)
        }
        val bullishBias = price >= ema
        return if (isLong == bullishBias) TrendTag.WITH_TREND else TrendTag.COUNTER_TREND
    }

    /* ---------------- Dual R Outcome Tracking (Raw + BE-after-TP1) ---------------- */

    private fun trackCandle(c: Candle, events: MutableList<SweepEvent>) {
        val s = active ?: return
        // Compare strictly in RAW price space so changing brokerOffset never corrupts tracking!
        if (s.isLong) {
            val hitSl = c.l <= s.rawSl
            val hitTp2 = c.h >= s.rawTp2
            val hitTp1 = c.h >= s.rawTp1

            // Track simulated Breakeven stop after TP1 was hit on an earlier candle
            if (s.tp1Hit && !s.beHit && c.l <= s.rawEntry) {
                s.beHit = true
                s.beStatus = "BE"
                s.beResultR = 0.0
            }

            if (hitSl && hitTp2) {
                resolve(events, s, SignalStatus.SL, s.rawSl, -1.0, c.t)
                return
            }
            if (hitTp2) {
                if (!s.beHit) {
                    s.beStatus = "TP2"
                    s.beResultR = 2.0
                }
                resolve(events, s, SignalStatus.TP2, s.rawTp2, 2.0, c.t)
                return
            }
            if (hitSl) {
                resolve(events, s, SignalStatus.SL, s.rawSl, -1.0, c.t)
                return
            }
            if (hitTp1 && !s.tp1Hit) {
                s.tp1Hit = true
                events.add(SweepEvent(EV_TP1, s))
            }
        } else {
            val hitSl = c.h >= s.rawSl
            val hitTp2 = c.l <= s.rawTp2
            val hitTp1 = c.l <= s.rawTp1

            if (s.tp1Hit && !s.beHit && c.h >= s.rawEntry) {
                s.beHit = true
                s.beStatus = "BE"
                s.beResultR = 0.0
            }

            if (hitSl && hitTp2) {
                resolve(events, s, SignalStatus.SL, s.rawSl, -1.0, c.t)
                return
            }
            if (hitTp2) {
                if (!s.beHit) {
                    s.beStatus = "TP2"
                    s.beResultR = 2.0
                }
                resolve(events, s, SignalStatus.TP2, s.rawTp2, 2.0, c.t)
                return
            }
            if (hitSl) {
                resolve(events, s, SignalStatus.SL, s.rawSl, -1.0, c.t)
                return
            }
            if (hitTp1 && !s.tp1Hit) {
                s.tp1Hit = true
                events.add(SweepEvent(EV_TP1, s))
            }
        }
    }

    private fun resolve(
        events: MutableList<SweepEvent>,
        s: SweepSignal,
        status: SignalStatus,
        rawExit: Double,
        r: Double,
        atMs: Long
    ) {
        s.status = status
        s.rawExitPrice = rawExit
        s.resultR = r
        if (!s.beHit) {
            s.beStatus = status.code
            s.beResultR = r
        }
        s.resolvedAtMs = atMs
        active = null
        events.add(SweepEvent(status.code, s))
    }

    private fun resolveDayEnd(events: MutableList<SweepEvent>, lastCloseRaw: Double, atMs: Long) {
        val s = active ?: return
        val r = if (s.isLong) (lastCloseRaw - s.rawEntry) / s.risk else (s.rawEntry - lastCloseRaw) / s.risk
        resolve(events, s, SignalStatus.DAY_END, lastCloseRaw, r, atMs)
    }

    /* ---------------- Accessors ---------------- */

    @Synchronized fun activeSignal(): SweepSignal? = active?.copy()
    @Synchronized fun history(): List<SweepSignal> = history.map { it.copy() }
    @Synchronized fun curDay(): Long = curDay
    @Synchronized fun earlyHigh(): Double? = earlyHigh.takeIf { it.isFinite() }
    @Synchronized fun earlyLow(): Double? = earlyLow.takeIf { it.isFinite() }
    @Synchronized fun earlyBars(): Int = earlyBars
    @Synchronized fun pdh(): Double? = pdh.takeIf { it.isFinite() }
    @Synchronized fun pdl(): Double? = pdl.takeIf { it.isFinite() }
    @Synchronized fun prevDayBars(): Int = prevDayBars
    @Synchronized fun armed(): Boolean = isArmed()
    @Synchronized fun isManualBootstrapActive(): Boolean = manualBootstrapActive
    @Synchronized fun isAutoHistoryPdhPdl(): Boolean = autoHistoryPdhPdl
    @Synchronized fun sweepDown(): Boolean = sweepDown
    @Synchronized fun sweepUp(): Boolean = sweepUp
    @Synchronized fun skipReason(): String = skipReason

    @Synchronized
    fun sweepDepth(): Double {
        if (sweepDown && (!sweepUp || sweepDownAt >= sweepUpAt)) return (pdl - sweepDownExtreme).coerceAtLeast(0.0)
        if (sweepUp) return (sweepUpExtreme - pdh).coerceAtLeast(0.0)
        return 0.0
    }

    @Synchronized
    fun phase(marketClosedWeekend: Boolean = false): String {
        if (marketClosedWeekend) return "WEEKEND"
        if (curDay == Long.MIN_VALUE) return "NO_DATA"
        if (active != null) return "ACTIVE"
        if (!isArmed()) return "COLLECTING_PREV"
        if (signalToday) return "DONE"
        val tod = todOf(lastNowMs)
        if (tod < 6 * HOUR_MS) return if (sweepDown || sweepUp) "SWEPT" else "EARLY"
        if (tod >= 20 * HOUR_MS) return "DONE"
        return if (sweepDown || sweepUp) "WAITING_RECLAIM" else "WAITING"
    }

    @Synchronized
    fun stats(): JournalStats = computeCombinedStats(history)

    /* ---------------- Frozen Previous-Day Persistence ---------------- */

    @Synchronized
    fun prevDayToText(): String {
        if (prevDayIdx == Long.MIN_VALUE || pdh.isNaN() || pdl.isNaN() || prevDayBars < MIN_PREV_DAY_BARS) {
            return ""
        }
        return "$prevDayIdx|$pdh|$pdl|$prevDayBars"
    }

    @Synchronized
    fun prevDayFromText(text: String?) {
        if (text.isNullOrBlank()) return
        val p = text.trim().split("|")
        if (p.size < 4) return
        try {
            val idx = p[0].toLong()
            val h = p[1].toDouble()
            val l = p[2].toDouble()
            val bars = p[3].toInt()
            if (h.isFinite() && l.isFinite() && h > l && bars >= MIN_PREV_DAY_BARS) {
                prevDayIdx = idx
                pdh = h
                pdl = l
                prevDayBars = bars
                manualBootstrapActive = false
            }
        } catch (_: Exception) {
        }
    }

    /* ---------------- Journal Persistence (v3, backward-compatible with v1/v2) ---------------- */

    @Synchronized
    fun journalToText(): String = serializeSignals(history)

    @Synchronized
    fun journalFromText(text: String?) {
        if (text.isNullOrBlank()) return
        val loaded = deserializeSignals(text)
        history.clear()
        signalDays.clear()
        active = null
        for (s in loaded) {
            history.add(s)
            signalDays.add(s.dayIdx)
            if (s.status == SignalStatus.ACTIVE) active = s
        }
        while (history.size > 300) history.removeAt(0)
    }

    /* ---------------- Export Helpers (CSV & JSON) ---------------- */

    @Synchronized
    fun exportCsv(): String = exportCsv(history)

    @Synchronized
    fun exportJson(): String = exportJson(history)

    companion object {
        const val DAY_MS = 86_400_000L
        const val HOUR_MS = 3_600_000L
        const val MIN_MS = 60_000L
        const val MIN_PREV_DAY_BARS = 600

        const val EV_SIGNAL = "SIGNAL"
        const val EV_TP1 = "TP1"
        const val EV_TP2 = "TP2"
        const val EV_SL = "SL"
        const val EV_DAY_END = "DAY_END"

        private fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0

        fun dateStrOf(dayIdx: Long): String {
            val z = dayIdx + 719468L
            val era = Math.floorDiv(z, 146097L)
            val doe = z - era * 146097L
            val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
            val y = yoe + era * 400L
            val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
            val mp = (5L * doy + 2L) / 153L
            val d = doy - (153L * mp + 2L) / 5L + 1L
            val m = if (mp < 10L) mp + 3L else mp - 9L
            val year = if (m <= 2L) y + 1L else y
            return String.format(Locale.US, "%04d-%02d-%02d", year, m, d)
        }

        fun serializeSignals(signals: List<SweepSignal>): String {
            val sb = StringBuilder()
            for (s in signals) {
                val safeReason = s.reasonAr.replace('|', '/').replace('\n', ' ').replace('\r', ' ')
                sb.append(s.id).append('|')
                    .append(s.dayIdx).append('|')
                    .append(s.dateStr).append('|')
                    .append(if (s.isLong) "L" else "S").append('|')
                    .append(s.rawEntry).append('|')
                    .append(s.rawSl).append('|')
                    .append(s.rawTp1).append('|')
                    .append(s.rawTp2).append('|')
                    .append(s.risk).append('|')
                    .append(s.sweepDepth).append('|')
                    .append(s.sweptExtreme).append('|')
                    .append(s.refLevel).append('|')
                    .append(if (s.prime) 1 else 0).append('|')
                    .append(s.triggerAtMs).append('|')
                    .append(s.triggerCandleT).append('|')
                    .append(if (s.tp1Hit) 1 else 0).append('|')
                    .append(s.status.code).append('|')
                    .append(if (s.rawExitPrice.isNaN()) "" else s.rawExitPrice.toString()).append('|')
                    .append(if (s.resultR.isNaN()) "" else s.resultR.toString()).append('|')
                    .append(s.resolvedAtMs).append('|')
                    // v2 columns
                    .append(s.brokerOffsetAtSignal).append('|')
                    .append(s.spreadAtSignal).append('|')
                    .append(s.trendTag.code).append('|')
                    .append(s.beStatus).append('|')
                    .append(if (s.beResultR.isNaN()) "" else s.beResultR.toString()).append('|')
                    .append(if (s.beHit) 1 else 0).append('|')
                    // v3 columns
                    .append(s.strategy.code).append('|')
                    .append(s.qualityScore).append('|')
                    .append(safeReason)
                    .append('\n')
            }
            return sb.toString()
        }

        fun deserializeSignals(text: String?): List<SweepSignal> {
            if (text.isNullOrBlank()) return emptyList()
            val out = ArrayList<SweepSignal>()
            for (line in text.split("\n")) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val p = trimmed.split("|")
                if (p.size < 20) continue
                try {
                    val status = SignalStatus.fromCode(p[16])
                    val resR = if (p[18].isEmpty()) Double.NaN else p[18].toDouble()
                    val s = SweepSignal(
                        id = p[0],
                        dayIdx = p[1].toLong(),
                        dateStr = p[2],
                        isLong = p[3] == "L",
                        rawEntry = p[4].toDouble(),
                        rawSl = p[5].toDouble(),
                        rawTp1 = p[6].toDouble(),
                        rawTp2 = p[7].toDouble(),
                        risk = p[8].toDouble(),
                        sweepDepth = p[9].toDouble(),
                        sweptExtreme = p[10].toDouble(),
                        refLevel = p[11].toDouble(),
                        prime = p[12] == "1",
                        triggerAtMs = p[13].toLong(),
                        triggerCandleT = p[14].toLong(),
                        tp1Hit = p[15] == "1",
                        status = status,
                        rawExitPrice = if (p[17].isEmpty()) Double.NaN else p[17].toDouble(),
                        resultR = resR,
                        resolvedAtMs = p[19].toLong(),
                        brokerOffsetAtSignal = if (p.size > 20 && p[20].isNotEmpty()) p[20].toDouble() else 0.0,
                        spreadAtSignal = if (p.size > 21 && p[21].isNotEmpty()) p[21].toDouble() else 0.0,
                        trendTag = if (p.size > 22) TrendTag.fromCode(p[22]) else TrendTag.UNKNOWN,
                        beStatus = if (p.size > 23 && p[23].isNotEmpty()) p[23] else status.code,
                        beResultR = if (p.size > 24 && p[24].isNotEmpty()) p[24].toDouble() else resR,
                        beHit = p.size > 25 && p[25] == "1",
                        strategy = if (p.size > 26 && p[26].isNotEmpty()) StrategyType.fromCode(p[26]) else StrategyType.DAWN_SWEEP,
                        qualityScore = if (p.size > 27 && p[27].isNotEmpty()) p[27].toInt().coerceIn(0, 100) else 70,
                        reasonAr = if (p.size > 28) p[28] else ""
                    )
                    out.add(s)
                } catch (_: Exception) {
                }
            }
            return out
        }

        fun computeCombinedStats(signals: List<SweepSignal>): JournalStats {
            val ordered = signals.sortedBy { it.triggerAtMs }
            var resolved = 0
            var wins = 0
            var totalR = 0.0
            var totalBeR = 0.0
            var peakR = 0.0
            var maxDdR = 0.0
            var primeCount = 0
            var primeR = 0.0
            var nonPrimeCount = 0
            var nonPrimeR = 0.0
            var longCount = 0
            var longR = 0.0
            var shortCount = 0
            var shortR = 0.0

            for (s in ordered) {
                if (s.status == SignalStatus.ACTIVE) continue
                resolved++
                val r = if (s.resultR.isFinite()) s.resultR else 0.0
                val beR = if (s.beResultR.isFinite()) s.beResultR else r
                if (r > 0.0) wins++
                totalR += r
                totalBeR += beR
                if (totalR > peakR) peakR = totalR
                val dd = peakR - totalR
                if (dd > maxDdR) maxDdR = dd

                if (s.prime) {
                    primeCount++
                    primeR += r
                } else {
                    nonPrimeCount++
                    nonPrimeR += r
                }
                if (s.isLong) {
                    longCount++
                    longR += r
                } else {
                    shortCount++
                    shortR += r
                }
            }

            val byStrategy = StrategyType.entries.map { st ->
                val list = ordered.filter { it.strategy == st }
                var sRes = 0
                var sWin = 0
                var sR = 0.0
                var sBeR = 0.0
                for (s in list) {
                    if (s.status == SignalStatus.ACTIVE) continue
                    sRes++
                    val r = if (s.resultR.isFinite()) s.resultR else 0.0
                    val beR = if (s.beResultR.isFinite()) s.beResultR else r
                    if (r > 0.0) sWin++
                    sR += r
                    sBeR += beR
                }
                val sWr = if (sRes > 0) Math.round(1000.0 * sWin / sRes) / 10.0 else 0.0
                StrategyStat(
                    strategy = st,
                    signals = list.size,
                    resolved = sRes,
                    wins = sWin,
                    winRate = sWr,
                    totalR = round2(sR),
                    totalBeR = round2(sBeR)
                )
            }

            val wr = if (resolved > 0) Math.round(1000.0 * wins / resolved) / 10.0 else 0.0
            return JournalStats(
                signals = ordered.size,
                resolved = resolved,
                wins = wins,
                winRate = wr,
                totalR = round2(totalR),
                totalBeR = round2(totalBeR),
                maxDrawdownR = round2(maxDdR),
                primeCount = primeCount,
                primeR = round2(primeR),
                nonPrimeCount = nonPrimeCount,
                nonPrimeR = round2(nonPrimeR),
                longCount = longCount,
                longR = round2(longR),
                shortCount = shortCount,
                shortR = round2(shortR),
                byStrategy = byStrategy
            )
        }

        fun exportCsv(signals: List<SweepSignal>): String {
            val sb = StringBuilder()
            sb.appendLine("id,strategy,quality_score,date_server,direction,prime,trend_h1,entry,sl,tp1,tp2,risk,broker_offset,sweep_depth,ref_level,spread,tp1_hit,status,exit_price,result_r,be_status,be_result_r,trigger_utc_ms,resolved_utc_ms,reason")
            for (s in signals) {
                val safeReason = s.reasonAr.replace("\"", "\"\"")
                sb.append(s.id).append(',')
                    .append(s.strategy.code).append(',')
                    .append(s.qualityScore).append(',')
                    .append(s.dateStr).append(',')
                    .append(if (s.isLong) "LONG" else "SHORT").append(',')
                    .append(s.prime).append(',')
                    .append(s.trendTag.code).append(',')
                    .append(fmt2(s.entry)).append(',')
                    .append(fmt2(s.sl)).append(',')
                    .append(fmt2(s.tp1)).append(',')
                    .append(fmt2(s.tp2)).append(',')
                    .append(fmt2(s.risk)).append(',')
                    .append(fmt2(s.brokerOffsetAtSignal)).append(',')
                    .append(fmt2(s.sweepDepth)).append(',')
                    .append(fmt2(s.refLevel)).append(',')
                    .append(fmt2(s.spreadAtSignal)).append(',')
                    .append(s.tp1Hit).append(',')
                    .append(s.status.code).append(',')
                    .append(if (s.exitPrice.isNaN()) "" else fmt2(s.exitPrice)).append(',')
                    .append(if (s.resultR.isNaN()) "" else fmt2(s.resultR)).append(',')
                    .append(s.beStatus).append(',')
                    .append(if (s.beResultR.isNaN()) "" else fmt2(s.beResultR)).append(',')
                    .append(s.triggerAtMs).append(',')
                    .append(s.resolvedAtMs).append(',')
                    .append('"').append(safeReason).append('"')
                    .append('\n')
            }
            return sb.toString()
        }

        fun exportJson(signals: List<SweepSignal>): String {
            val arr = JSONArray()
            for (s in signals) {
                arr.put(
                    JSONObject().apply {
                        put("id", s.id)
                        put("strategy", s.strategy.code)
                        put("strategyLabel", s.strategy.labelAr)
                        put("qualityScore", s.qualityScore)
                        put("reason", s.reasonAr)
                        put("dateServer", s.dateStr)
                        put("direction", if (s.isLong) "LONG" else "SHORT")
                        put("prime", s.prime)
                        put("trendH1", s.trendTag.code)
                        put("entry", round2(s.entry))
                        put("stopLoss", round2(s.sl))
                        put("tp1", round2(s.tp1))
                        put("tp2", round2(s.tp2))
                        put("risk", round2(s.risk))
                        put("brokerOffset", round2(s.brokerOffsetAtSignal))
                        put("sweepDepth", round2(s.sweepDepth))
                        put("refLevel", round2(s.refLevel))
                        put("spread", round2(s.spreadAtSignal))
                        put("tp1Hit", s.tp1Hit)
                        put("status", s.status.code)
                        if (!s.exitPrice.isNaN()) put("exitPrice", round2(s.exitPrice))
                        if (!s.resultR.isNaN()) put("resultR", round2(s.resultR))
                        put("beStatus", s.beStatus)
                        if (!s.beResultR.isNaN()) put("beResultR", round2(s.beResultR))
                        put("triggerAtMs", s.triggerAtMs)
                        put("resolvedAtMs", s.resolvedAtMs)
                    }
                )
            }
            return JSONObject().apply {
                put("app", "Gold Sweep Scanner")
                put("version", "2.1.0")
                put("count", signals.size)
                put("signals", arr)
            }.toString(2)
        }

        private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
    }
}
