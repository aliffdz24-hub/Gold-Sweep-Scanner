package com.example.engine

import com.example.data.Candle
import kotlin.math.abs

/**
 * Pure quantitative indicator library for gold scalping strategies:
 *  - EMA(n) & EMA series
 *  - Wilder/SMA RSI(14) & RSI series
 *  - ATR(14)
 *  - Anchored Daily Session VWAP (UTC 00:00 reset)
 *  - Candle-Delta CVD (Cumulative Volume Delta proxy from bar close location * volume)
 *  - 24-Bin Session Volume Profile (POC, VAH, VAL covering 70% Value Area)
 *  - Kaufman Efficiency Ratio (trend vs chop classifier)
 */
object TechnicalIndicators {

    private const val DAY_MS = 86_400_000L

    data class VolumeProfile(
        val poc: Double,
        val vah: Double,
        val valLevel: Double
    )

    data class CvdState(
        val recentDelta: Double,
        val priorDelta: Double,
        val slopeBullish: Boolean,
        val slopeBearish: Boolean,
        val labelAr: String
    )

    fun ema(series: List<Candle>, period: Int): Double? {
        if (series.size < period || period <= 0) return null
        val k = 2.0 / (period + 1.0)
        var value = series[0].c
        for (i in 1 until series.size) {
            value = series[i].c * k + value * (1.0 - k)
        }
        return value.takeIf { it.isFinite() }
    }

    fun emaBias(series: List<Candle>, fast: Int, slow: Int): Int {
        if (series.size < slow) return 0
        val f = ema(series, fast) ?: return 0
        val s = ema(series, slow) ?: return 0
        return when {
            f > s -> 1
            f < s -> -1
            else -> 0
        }
    }

    fun atr(series: List<Candle>, period: Int): Double? {
        if (series.size <= period || period <= 0) return null
        var sum = 0.0
        val start = series.size - period
        for (i in start until series.size) {
            val cur = series[i]
            val prev = series[i - 1]
            val tr = maxOf(cur.h - cur.l, maxOf(abs(cur.h - prev.c), abs(cur.l - prev.c)))
            sum += tr
        }
        return (sum / period.toDouble()).takeIf { it.isFinite() && it > 0.0 }
    }

    fun rsiSeries(series: List<Candle>, period: Int = 14): DoubleArray {
        val out = DoubleArray(series.size) { Double.NaN }
        if (series.size <= period || period <= 0) return out

        var avgGain = 0.0
        var avgLoss = 0.0
        for (i in 1..period) {
            val diff = series[i].c - series[i - 1].c
            if (diff > 0.0) avgGain += diff else avgLoss -= diff
        }
        avgGain /= period
        avgLoss /= period
        out[period] = if (avgLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))

        for (i in (period + 1) until series.size) {
            val diff = series[i].c - series[i - 1].c
            val gain = if (diff > 0.0) diff else 0.0
            val loss = if (diff < 0.0) -diff else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period
            avgLoss = (avgLoss * (period - 1) + loss) / period
            out[i] = if (avgLoss == 0.0) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
        }
        return out
    }

    fun rsi(series: List<Candle>, period: Int = 14): Double? {
        val arr = rsiSeries(series, period)
        val v = arr.lastOrNull() ?: return null
        return v.takeIf { it.isFinite() }
    }

    /** Anchored UTC daily VWAP using typical price * volume (fallback weight 1 when volume is tick-only). */
    fun sessionVwap(candles1m: List<Candle>, nowMs: Long): Double? {
        if (candles1m.isEmpty()) return null
        val utcDayStart = Math.floorDiv(nowMs, DAY_MS) * DAY_MS
        var pvSum = 0.0
        var volSum = 0.0
        for (c in candles1m) {
            if (c.t < utcDayStart) continue
            val tp = (c.h + c.l + c.c) / 3.0
            val w = c.v.coerceAtLeast(1L).toDouble()
            pvSum += tp * w
            volSum += w
        }
        if (volSum <= 0.0) return null
        return (pvSum / volSum).takeIf { it.isFinite() && it > 0.0 }
    }

    /**
     * CVD (Cumulative Volume Delta) proxy derived from intrabar close-location value:
     *   CLV = ((c - l) - (h - c)) / (h - l)  in [-1, +1]
     *   barDelta = CLV * max(volume, 1)
     */
    fun computeCvdState(series5m: List<Candle>, window: Int = 6): CvdState {
        if (series5m.size < window * 2) {
            return CvdState(0.0, 0.0, slopeBullish = false, slopeBearish = false, labelAr = "محايد")
        }
        fun barDelta(c: Candle): Double {
            val range = c.h - c.l
            if (range <= 1e-6) return 0.0
            val clv = ((c.c - c.l) - (c.h - c.c)) / range
            return clv * c.v.coerceAtLeast(1L).toDouble()
        }
        val n = series5m.size
        var recent = 0.0
        var prior = 0.0
        for (i in (n - window) until n) recent += barDelta(series5m[i])
        for (i in (n - window * 2) until (n - window)) prior += barDelta(series5m[i])

        val lastBar = barDelta(series5m.last())
        val bull = recent > 0.0 && (recent > prior || lastBar > 0.0)
        val bear = recent < 0.0 && (recent < prior || lastBar < 0.0)
        val label = when {
            bull -> "شرائي ↑"
            bear -> "بيعي ↓"
            else -> "متوازن"
        }
        return CvdState(recent, prior, bull, bear, label)
    }

    /**
     * 24-bin Volume Profile over the trailing ~24h (up to 1440 1m bars).
     * Returns Point of Control (POC), Value Area High (VAH), and Value Area Low (VAL) covering 70% of volume.
     */
    fun volumeProfile(candles1m: List<Candle>, bins: Int = 24, lookback: Int = 1440): VolumeProfile? {
        if (candles1m.size < 60 || bins < 8) return null
        val slice = if (candles1m.size > lookback) candles1m.subList(candles1m.size - lookback, candles1m.size) else candles1m
        var minP = Double.POSITIVE_INFINITY
        var maxP = Double.NEGATIVE_INFINITY
        for (c in slice) {
            if (c.l < minP) minP = c.l
            if (c.h > maxP) maxP = c.h
        }
        val span = maxP - minP
        if (!span.isFinite() || span <= 0.2) return null

        val hist = DoubleArray(bins)
        var totalVol = 0.0
        for (c in slice) {
            val tp = (c.h + c.l + c.c) / 3.0
            val idx = (((tp - minP) / span) * (bins - 1)).toInt().coerceIn(0, bins - 1)
            val w = c.v.coerceAtLeast(1L).toDouble()
            hist[idx] += w
            totalVol += w
        }
        if (totalVol <= 0.0) return null

        var pocIdx = 0
        for (i in 1 until bins) {
            if (hist[i] > hist[pocIdx]) pocIdx = i
        }

        val target = totalVol * 0.70
        var acc = hist[pocIdx]
        var lo = pocIdx
        var hi = pocIdx
        while (acc < target && (lo > 0 || hi < bins - 1)) {
            val nextLo = if (lo > 0) hist[lo - 1] else -1.0
            val nextHi = if (hi < bins - 1) hist[hi + 1] else -1.0
            if (nextHi >= nextLo && hi < bins - 1) {
                hi++
                acc += hist[hi]
            } else if (lo > 0) {
                lo--
                acc += hist[lo]
            } else {
                break
            }
        }

        val step = span / bins.toDouble()
        val poc = minP + (pocIdx + 0.5) * step
        val vah = minP + (hi + 1.0) * step
        val valLevel = minP + lo * step
        if (vah <= valLevel) return null
        return VolumeProfile(poc = poc, vah = vah, valLevel = valLevel)
    }

    /**
     * Kaufman Efficiency Ratio in [0.0, 1.0]:
     *  - Near 1.0 = strong directional trend (favors ORB / Trend Pullback / SMC)
     *  - Near 0.0 = choppy / ranging market (favors Mean Reversion / Sweeps)
     */
    fun efficiencyRatio(series: List<Candle>, period: Int = 20): Double {
        if (series.size <= period) return 0.0
        val start = series.size - period - 1
        val netMove = abs(series.last().c - series[start].c)
        var sumMove = 0.0
        for (i in (start + 1) until series.size) {
            sumMove += abs(series[i].c - series[i - 1].c)
        }
        if (sumMove <= 1e-6) return 0.0
        return (netMove / sumMove).coerceIn(0.0, 1.0)
    }
}
