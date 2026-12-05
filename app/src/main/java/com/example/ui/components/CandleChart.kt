package com.example.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.Candle
import com.example.data.Formatters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ChartLevel(
    val price: Double,
    val label: String,
    val colorInt: Int,
    val dashed: Boolean = true
)

/**
 * Composable wrapper for the native MT5-style candlestick chart.
 * Uses AndroidView so pinch-zoom, horizontal pan, double-tap, and long-press
 * crosshair cleanly call parent.requestDisallowInterceptTouchEvent(true)
 * without fighting the parent LazyColumn scroll!
 */
@Composable
fun Mt5CandleChart(
    candles: List<Candle>,
    tfMinutes: Int,
    serverOffsetHours: Int,
    lastPrice: Double?,
    levels: List<ChartLevel>,
    resetSignal: Int,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { ctx -> Mt5ChartView(ctx) },
        update = { view ->
            view.setData(
                series = candles,
                tfMinutes = tfMinutes.toLong(),
                serverOffsetMs = serverOffsetHours * 3_600_000L,
                lastPrice = lastPrice ?: Double.NaN,
                levels = levels,
                resetToken = resetSignal
            )
        },
        modifier = modifier
    )
}

private class Mt5ChartView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private var candles: List<Candle> = emptyList()
    private var levels: List<ChartLevel> = emptyList()
    private var lastPrice: Double = Double.NaN
    private var serverOffsetMs: Long = 2 * 3_600_000L
    private var tfMs: Long = 5 * 60_000L
    private var lastResetToken: Int = -1

    private var visibleCount: Int = 80
    private var endOffset: Int = 0

    private var crosshairActive = false
    private var crossIndex = -1
    private var crossY = 0f

    private var lastTouchX = 0f
    private var scaling = false
    private var panning = false

    private val gridHPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x28FFFFFF
        strokeWidth = 1f
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
    }
    private val gridVPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1DFFFFFF
        strokeWidth = 1f
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9AA7B8.toInt()
        textSize = 9.5f * density
        typeface = Typeface.MONOSPACE
    }
    private val upPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF26A69A.toInt()
    }
    private val downPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEF5350.toInt()
    }
    private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF26A69A.toInt()
        strokeWidth = 1.4f * density / 1.5f
        pathEffect = DashPathEffect(floatArrayOf(8f, 5f), 0f)
    }
    private val sepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xBBFFFFFF.toInt()
        strokeWidth = 1.1f
        pathEffect = DashPathEffect(floatArrayOf(9f, 6f), 0f)
    }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1C3D8BFF
        style = Paint.Style.FILL
    }
    private val levelDashedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.2f
        pathEffect = DashPathEffect(floatArrayOf(9f, 6f), 0f)
    }
    private val levelSolidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.5f
    }
    private val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 9f * density
        typeface = Typeface.MONOSPACE
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDDFFFFFF.toInt()
        strokeWidth = 1f
        pathEffect = DashPathEffect(floatArrayOf(5f, 5f), 0f)
    }
    private val crossBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xEE0F1623.toInt()
        style = Paint.Style.FILL
    }
    private val crossBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99F5C542.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val crossTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEDF2F8.toInt()
        textSize = 10f * density
        typeface = Typeface.MONOSPACE
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8B98A9.toInt()
        textSize = 13f * density
        textAlign = Paint.Align.CENTER
    }
    private val emptySubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF5D6B7E.toInt()
        textSize = 11f * density
        textAlign = Paint.Align.CENTER
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            lastTouchX = e.x
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            endOffset = 0
            visibleCount = 80
            crosshairActive = false
            invalidate()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            crosshairActive = true
            parent?.requestDisallowInterceptTouchEvent(true)
            updateCrosshair(e.x, e.y)
            invalidate()
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            scaling = true
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            scaling = false
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val f = detector.scaleFactor
            if (f > 0f) {
                visibleCount = (visibleCount / f).roundToInt().coerceIn(18, 480)
                clampViewport()
                invalidate()
            }
            return true
        }
    })

    init {
        setBackgroundColor(0xFF000000.toInt())
    }

    fun setData(
        series: List<Candle>,
        tfMinutes: Long,
        serverOffsetMs: Long,
        lastPrice: Double,
        levels: List<ChartLevel>,
        resetToken: Int
    ) {
        val wasLive = endOffset == 0
        this.candles = series
        this.tfMs = max(1L, tfMinutes) * 60_000L
        this.serverOffsetMs = serverOffsetMs
        this.lastPrice = lastPrice
        this.levels = levels
        if (resetToken != lastResetToken) {
            lastResetToken = resetToken
            endOffset = 0
            visibleCount = 80
            crosshairActive = false
        } else if (wasLive) {
            endOffset = 0
        }
        clampViewport()
        invalidate()
    }

    private fun clampViewport() {
        val n = candles.size
        visibleCount = visibleCount.coerceIn(12, 480)
        val maxOffset = max(0, n - 10)
        endOffset = endOffset.coerceIn(0, maxOffset)
    }

    private fun startIndex(): Int {
        val n = candles.size
        val end = n - endOffset
        return max(0, end - visibleCount)
    }

    private fun updateCrosshair(x: Float, y: Float) {
        val n = candles.size
        if (n == 0) return
        val chartW = width - dp(58f)
        if (chartW <= 0f) return
        val start = startIndex()
        val vis = min(visibleCount, n - start)
        if (vis <= 0) return
        val slot = chartW / vis
        crossIndex = start + ((x / slot).toInt()).coerceIn(0, vis - 1)
        crossY = y
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (scaling) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                crosshairActive = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }

        if (crosshairActive) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    updateCrosshair(event.x, event.y)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    crosshairActive = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    invalidate()
                    return true
                }
            }
        }

        val handled = gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                panning = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val chartW = width - dp(58f)
                val vis = max(1, min(visibleCount, candles.size))
                val slot = chartW / max(1, vis)
                val dx = event.x - lastTouchX
                if (slot > 0f && abs(dx) >= slot * 0.75f) {
                    panning = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val shift = (dx / slot).toInt()
                    if (shift != 0) {
                        endOffset += shift
                        clampViewport()
                        lastTouchX = event.x
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                panning = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return handled || super.onTouchEvent(event)
    }

    private fun fmtPrice(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun fmtTime(epochMs: Long): String {
        val offsetH = (serverOffsetMs / 3_600_000L).toInt()
        return Formatters.serverClock(epochMs, offsetH, withSeconds = false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(0xFF000000.toInt())

        val n = candles.size
        if (n < 2) {
            canvas.drawText("بانتظار تكوّن أول شمعتين من MQL5…", w / 2f, h / 2f - dp(6f), emptyPaint)
            canvas.drawText("يُبنى الشارت تلقائياً من الأسعار الحية (1M / 5M / 15M / 1H)", w / 2f, h / 2f + dp(14f), emptySubPaint)
            return
        }

        val axisW = dp(58f)
        val timeAxisH = dp(20f)
        val chartW = w - axisW
        val top = dp(8f)
        val bottom = h - timeAxisH - dp(2f)
        val chartH = bottom - top

        val start = startIndex()
        val vis = min(visibleCount, n - start)
        if (vis < 2) return
        val end = start + vis

        var minP = Double.POSITIVE_INFINITY
        var maxP = Double.NEGATIVE_INFINITY
        for (i in start until end) {
            val cd = candles[i]
            if (cd.l < minP) minP = cd.l
            if (cd.h > maxP) maxP = cd.h
        }
        for (lv in levels) {
            if (lv.price.isFinite() && lv.price > 0.0) {
                if (lv.price < minP) minP = lv.price
                if (lv.price > maxP) maxP = lv.price
            }
        }
        if (lastPrice.isFinite() && lastPrice > 0.0) {
            if (lastPrice < minP) minP = lastPrice
            if (lastPrice > maxP) maxP = lastPrice
        }
        if (!minP.isFinite() || !maxP.isFinite()) return
        if (maxP - minP < 0.05) {
            minP -= 0.5
            maxP += 0.5
        }
        val pad = (maxP - minP) * 0.08
        minP -= pad
        maxP += pad
        val range = maxP - minP

        fun yOf(v: Double): Float = (top + (maxP - v) / range * chartH).toFloat()
        val slot = chartW / vis
        fun cxOf(i: Int): Float = slot * (i - start) + slot / 2f
        fun leftOf(i: Int): Float = slot * (i - start)

        /* ---- Gap-accurate 00:00-06:00 early-window shading & 00:00 server day separators ---- */
        val dayMs = 86_400_000L
        val firstT = candles[start].t
        val lastT = candles[end - 1].t + tfMs
        val firstSep = Math.floorDiv(firstT + serverOffsetMs, dayMs) * dayMs - serverOffsetMs

        var sep = firstSep
        while (sep <= lastT) {
            val dawnEnd = sep + 6 * 3_600_000L
            // Find actual X start & actual X end from candle timestamps (handles outage gaps accurately!)
            val xStart = timestampToX(sep, start, end, slot, ::leftOf, chartW)
            val xEnd = timestampToX(dawnEnd, start, end, slot, ::leftOf, chartW)
            if (xEnd > 0f && xStart < chartW && xEnd > xStart) {
                canvas.drawRect(
                    max(0f, xStart),
                    top,
                    min(chartW, xEnd),
                    bottom,
                    shadePaint
                )
            }
            if (xStart > 0f && xStart < chartW) {
                canvas.drawLine(xStart, top, xStart, bottom, sepPaint)
            }
            sep += dayMs
        }

        /* ---- Horizontal price gridlines + right price axis ---- */
        axisPaint.textAlign = Paint.Align.LEFT
        for (g in 0..4) {
            val v = minP + range * g / 4.0
            val yy = yOf(v)
            canvas.drawLine(0f, yy, chartW, yy, gridHPaint)
            canvas.drawText(fmtPrice(v), chartW + dp(4f), yy + dp(3.2f), axisPaint)
        }

        /* ---- Vertical time gridlines + bottom time axis ---- */
        val labelEvery = max(1, vis / 4)
        axisPaint.textAlign = Paint.Align.CENTER
        for (i in start until end) {
            if ((i - start) % labelEvery != 0) continue
            val x = cxOf(i)
            canvas.drawLine(x, top, x, bottom, gridVPaint)
            canvas.drawText(fmtTime(candles[i].t), x, h - dp(5f), axisPaint)
        }
        axisPaint.textAlign = Paint.Align.LEFT

        /* ---- Horizontal level lines with anti-overlap tags ---- */
        val placedTagYs = ArrayList<Float>(levels.size)
        val tagH = dp(13f)
        val sortedLevels = levels
            .filter { it.price.isFinite() && it.price > 0.0 }
            .sortedBy { yOf(it.price) }

        for (lv in sortedLevels) {
            val yy = yOf(lv.price)
            if (yy < top || yy > bottom) continue
            val p = if (lv.dashed) levelDashedPaint else levelSolidPaint
            p.color = lv.colorInt
            canvas.drawLine(0f, yy, chartW, yy, p)

            // Anti-overlap offset so close PDH / earlyHigh tags stay readable
            var tagBottom = yy
            for (prevY in placedTagYs) {
                if (abs(tagBottom - prevY) < tagH + dp(1.5f)) {
                    tagBottom = prevY + tagH + dp(1.5f)
                }
            }
            tagBottom = tagBottom.coerceIn(top + tagH, bottom)
            placedTagYs.add(tagBottom)

            val labelText = "${lv.label} ${fmtPrice(lv.price)}"
            val tw = tagTextPaint.measureText(labelText) + dp(8f)
            tagBgPaint.color = (lv.colorInt and 0x00FFFFFF) or 0xD8000000.toInt()
            canvas.drawRoundRect(
                RectF(dp(2f), tagBottom - tagH, dp(2f) + tw, tagBottom),
                dp(3f),
                dp(3f),
                tagBgPaint
            )
            tagTextPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(labelText, dp(6f), tagBottom - dp(3.2f), tagTextPaint)
        }

        /* ---- Candlesticks ---- */
        val bodyW = max(1.8f, slot * 0.64f)
        upPaint.strokeWidth = max(1f, slot * 0.11f)
        downPaint.strokeWidth = max(1f, slot * 0.11f)
        for (i in start until end) {
            val cd = candles[i]
            val paint = if (cd.c >= cd.o) upPaint else downPaint
            val x = cxOf(i)
            canvas.drawLine(x, yOf(cd.h), x, yOf(cd.l), paint)
            val yO = yOf(cd.o)
            val yC = yOf(cd.c)
            var t = min(yO, yC)
            var b = max(yO, yC)
            if (b - t < 1.4f) {
                t -= 0.7f
                b += 0.7f
            }
            canvas.drawRect(x - bodyW / 2f, t, x + bodyW / 2f, b, paint)
        }

        /* ---- Live price line & right axis price tag ---- */
        val lp = if (lastPrice.isFinite() && lastPrice > 0.0) lastPrice else candles[n - 1].c
        if (lp.isFinite() && lp in minP..maxP) {
            val yy = yOf(lp)
            val bull = lp >= candles[n - 1].o
            val color = if (bull) 0xFF26A69A.toInt() else 0xFFEF5350.toInt()
            lastPaint.color = color
            canvas.drawLine(0f, yy, chartW, yy, lastPaint)
            tagBgPaint.color = color
            val rect = RectF(chartW + dp(1f), yy - dp(8.5f), w - dp(1f), yy + dp(8.5f))
            canvas.drawRoundRect(rect, dp(3f), dp(3f), tagBgPaint)
            tagTextPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(fmtPrice(lp), chartW + axisW / 2f, yy + dp(3.2f), tagTextPaint)
            tagTextPaint.textAlign = Paint.Align.LEFT
        }

        /* ---- Long-press OHLC crosshair tooltip ---- */
        if (crosshairActive && crossIndex in start until end) {
            val cd = candles[crossIndex]
            val x = cxOf(crossIndex)
            canvas.drawLine(x, top, x, bottom, crossPaint)
            if (crossY in top..bottom) {
                canvas.drawLine(0f, crossY, chartW, crossY, crossPaint)
            }
            val lines = arrayOf(
                "${fmtTime(cd.t)} (سيرفر) · T:${cd.v}",
                "O ${fmtPrice(cd.o)}  H ${fmtPrice(cd.h)}",
                "L ${fmtPrice(cd.l)}  C ${fmtPrice(cd.c)}"
            )
            var bw = 0f
            for (s in lines) bw = max(bw, crossTextPaint.measureText(s))
            bw += dp(16f)
            val lineH = dp(14.5f)
            val bh = lines.size * lineH + dp(10f)
            var bx = if (x + dp(10f) + bw <= chartW) x + dp(10f) else x - bw - dp(10f)
            bx = bx.coerceIn(dp(4f), max(dp(4f), chartW - bw - dp(4f)))
            val by = top + dp(4f)
            val box = RectF(bx, by, bx + bw, by + bh)
            canvas.drawRoundRect(box, dp(6f), dp(6f), crossBoxPaint)
            canvas.drawRoundRect(box, dp(6f), dp(6f), crossBorderPaint)
            for (i in lines.indices) {
                canvas.drawText(lines[i], bx + dp(8f), by + (i + 1) * lineH, crossTextPaint)
            }
        }
    }

    private fun timestampToX(
        targetMs: Long,
        start: Int,
        end: Int,
        slot: Float,
        leftOf: (Int) -> Float,
        chartW: Float
    ): Float {
        if (targetMs <= candles[start].t) return 0f
        if (targetMs >= candles[end - 1].t + tfMs) return chartW
        for (i in start until end) {
            if (candles[i].t >= targetMs) {
                if (i == start) return 0f
                val prevT = candles[i - 1].t
                val span = max(tfMs, candles[i].t - prevT)
                val frac = ((targetMs - prevT).toFloat() / span.toFloat()).coerceIn(0f, 1f)
                return leftOf(i - 1) + slot * frac
            }
        }
        return chartW
    }
}
