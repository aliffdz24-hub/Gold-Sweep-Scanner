package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WbTwilight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Formatters
import com.example.data.Mql5Feed
import com.example.data.SweepSignal
import com.example.data.SweepSnapshot
import com.example.engine.SweepEngine
import com.example.ui.MainUiState
import com.example.ui.components.ChartLevel
import com.example.ui.components.Mt5CandleChart
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.BearCoral
import com.example.ui.theme.BullGreen
import com.example.ui.theme.DawnBlue
import com.example.ui.theme.GoldBright
import com.example.ui.theme.GoldDeep
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyBorderGold
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceElevated
import com.example.ui.theme.OnGoldDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.abs

@Composable
fun RadarScreen(
    state: MainUiState,
    onRestartEngine: () -> Unit,
    onTogglePause: () -> Unit,
    onSelectTf: (Int) -> Unit,
    onToggleExpand: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val snap = state.snapshot
    val diag = state.fetchDiag
    var chartResetToken by remember { mutableIntStateOf(0) }

    val tfCandles = remember(state.candles1m, state.chartTfMinutes) {
        if (state.chartTfMinutes <= 1) state.candles1m
        else Mql5Feed.aggregate(state.candles1m, state.chartTfMinutes)
    }

    val chartLevels = remember(
        snap.pdh,
        snap.pdl,
        snap.earlyHigh,
        snap.earlyLow,
        snap.asiaHigh,
        snap.asiaLow,
        snap.vwap,
        snap.profileVah,
        snap.profileVal,
        snap.activeSignal
    ) {
        buildList {
            snap.pdh?.let { add(ChartLevel(it, "PDH", 0xFFE8A33D.toInt(), dashed = true)) }
            snap.pdl?.let { add(ChartLevel(it, "PDL", 0xFFE8A33D.toInt(), dashed = true)) }
            snap.vwap?.let { add(ChartLevel(it, "VWAP", 0xFF00D4FF.toInt(), dashed = false)) }
            snap.asiaHigh?.let { add(ChartLevel(it, "آسيا H", 0xFFAB87FF.toInt(), dashed = true)) }
            snap.asiaLow?.let { add(ChartLevel(it, "آسيا L", 0xFFAB87FF.toInt(), dashed = true)) }
            snap.profileVah?.let { add(ChartLevel(it, "VAH", 0xFF56C2A8.toInt(), dashed = true)) }
            snap.profileVal?.let { add(ChartLevel(it, "VAL", 0xFF56C2A8.toInt(), dashed = true)) }
            snap.activeSignal?.let { sig ->
                add(ChartLevel(sig.rawEntry, "ENTRY", 0xFFF5C542.toInt(), dashed = false))
                add(ChartLevel(sig.rawSl, "SL", 0xFFF0524A.toInt(), dashed = false))
                add(ChartLevel(sig.rawTp1, "TP1", 0xFF26A69A.toInt(), dashed = true))
                add(ChartLevel(sig.rawTp2, "TP2", 0xFF2FBF71.toInt(), dashed = false))
            }
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Background Service Status Banner
            item {
                EngineStatusBanner(
                    running = state.diagnostics.serviceRunning,
                    error = state.diagnostics.svcError,
                    lastLogLine = state.diagnostics.svcLogLines.lastOrNull().orEmpty(),
                    onRestart = onRestartEngine
                )
            }

            // 2. Gold Hero Price Header Card
            item {
                HeroPriceCard(
                    state = state,
                    onTogglePause = onTogglePause
                )
            }

            // 2b. Compact Live Indicator Strip (Trend, RSI 5M, ATR 15M, Asia Range)
            item {
                LiveIndicatorsStrip(snap = snap)
            }

            // 3. MT5-Style Candlestick Chart Card
            item {
                ChartCard(
                    state = state,
                    tfCandles = tfCandles,
                    levels = chartLevels,
                    resetToken = chartResetToken,
                    onSelectTf = onSelectTf,
                    onToggleExpand = {
                        onToggleExpand()
                        chartResetToken++
                    },
                    onResetLive = { chartResetToken++ }
                )
            }

            // 4. Today's Pattern Status Card
            item {
                PatternStatusCard(snap = snap, onOpenSettings = onOpenSettings)
            }

            // 5. Active Signals (all enabled strategies, with live unrealized R!)
            if (snap.activeSignals.isEmpty()) {
                item {
                    ActiveSignalCard(signal = null, liveBid = snap.price)
                }
            } else {
                items(snap.activeSignals, key = { "active_${it.id}" }) { sig ->
                    ActiveSignalCard(signal = sig, liveBid = snap.price)
                }
            }

            // 6. Feed Health & Diagnostics Card
            item {
                FeedHealthCard(state = state, diagAt = diag.at)
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun EngineStatusBanner(
    running: Boolean,
    error: String,
    lastLogLine: String,
    onRestart: () -> Unit
) {
    val bgColor = if (running) Color(0xFF103022) else Color(0xFF3A1416)
    val borderColor = if (running) BullGreen.copy(alpha = 0.7f) else BearCoral.copy(alpha = 0.85f)
    val iconColor = if (running) BullGreen else BearCoral

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("engine_status_banner")
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = !running, onClick = onRestart),
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (running) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                contentDescription = if (running) "المحرك يعمل" else "المحرك متوقف",
                tint = iconColor,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (running) "المحرك يعمل في الخلفية" else "المحرك متوقف — اضغط للتشغيل",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextPrimary
                )
                if (!running && error.isNotEmpty()) {
                    Text(
                        text = "⚠ آخر خطأ خدمة: $error",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB4B0),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (!running && lastLogLine.isNotEmpty()) {
                    Text(
                        text = "آخر مرحلة بدء: $lastLogLine",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFD0CD),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!running) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "إعادة تشغيل المحرك",
                    tint = TextPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun HeroPriceCard(
    state: MainUiState,
    onTogglePause: () -> Unit
) {
    val snap = state.snapshot
    val dotColor = when {
        snap.paused -> AmberWarn
        snap.marketClosedWeekend -> DawnBlue
        snap.connected -> BullGreen
        else -> BearCoral
    }
    val statusText = when {
        snap.paused -> "متوقف مؤقتاً — لا إشارات جديدة"
        snap.marketClosedWeekend -> "السوق مغلق (عطلة نهاية الأسبوع)"
        snap.connected -> "متصل — المراقبة متعددة الاستراتيجيات نشطة"
        snap.updatedAt == 0L -> "جارٍ جلب الشموع التاريخية…"
        else -> "انقطاع مؤقت — إعادة المحاولة تلقائياً"
    }

    val displayedPrice = if (snap.price > 0.0) snap.price + snap.brokerOffset else 0.0
    val serverTime = Formatters.serverClock(state.nowUtcMs, state.settings.serverOffsetHours, withSeconds = true)
    val offsetSign = if (state.settings.serverOffsetHours >= 0) "+" else ""

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorderGold)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0x1FF5C542), Color.Transparent)
                    )
                )
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(listOf(GoldBright, GoldPrimary, GoldDeep))
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Au",
                        color = OnGoldDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        fontFamily = MonoFontFamily
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ماسح كنس الذهب",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "XAUUSD",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = MonoFontFamily,
                            color = TextMuted
                        )
                        if (snap.spread > 0.0) {
                            Surface(
                                color = NavySurfaceElevated,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(0.5.dp, NavyBorder)
                            ) {
                                Text(
                                    text = "سبريد ${Formatters.price(snap.spread)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = if (displayedPrice > 0.0) Formatters.price(displayedPrice) else "—",
                        style = MaterialTheme.typography.displaySmall,
                        color = GoldPrimary,
                        modifier = Modifier.testTag("live_price_text")
                    )
                    if (snap.brokerOffset != 0.0 && snap.price > 0.0) {
                        Text(
                            text = "خام: ${Formatters.price(snap.price)} · فرق MT5: ${if (snap.brokerOffset > 0) "+" else ""}${Formatters.price(snap.brokerOffset)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = snap.activeSourceLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = GoldBright,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("active_source_label")
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Schedule,
                            contentDescription = "وقت السيرفر",
                            tint = GoldPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "$serverTime",
                            fontFamily = MonoFontFamily,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            modifier = Modifier.testTag("server_clock_text")
                        )
                    }
                    Text(
                        text = "سيرفر UTC$offsetSign${state.settings.serverOffsetHours}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Button(
                onClick = onTogglePause,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pause_resume_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (snap.paused) BullGreen else GoldPrimary,
                    contentColor = OnGoldDark
                )
            ) {
                Icon(
                    imageVector = if (snap.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (snap.paused) "استئناف المراقبة" else "إيقاف مؤقت",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun LiveIndicatorsStrip(snap: SweepSnapshot) {
    val rsiText = snap.rsi5m?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
    val rsiColor = when {
        snap.rsi5m == null -> TextPrimary
        snap.rsi5m >= 70.0 -> BearCoral
        snap.rsi5m <= 30.0 -> BullGreen
        else -> TextPrimary
    }
    val atrText = snap.atr15m?.let { "\$${Formatters.price(it)}" } ?: "—"
    val asiaRange = if (snap.asiaHigh != null && snap.asiaLow != null) {
        "\$${Formatters.price(snap.asiaHigh - snap.asiaLow)}"
    } else "—"
    val trendColor = when {
        snap.trendBiasAr.contains("صاعد") -> BullGreen
        snap.trendBiasAr.contains("هابط") -> BearCoral
        else -> TextSecondary
    }

    val cvdColor = when {
        snap.cvdBiasAr.contains("↑") -> BullGreen
        snap.cvdBiasAr.contains("↓") -> BearCoral
        else -> TextSecondary
    }
    val vwapText = snap.vwap?.let { Formatters.price(it + snap.brokerOffset) } ?: "—"
    val ema200Text = snap.ema200?.let { Formatters.price(it + snap.brokerOffset) } ?: "—"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live_indicators_strip"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IndicatorPill("الاتجاه", snap.trendBiasAr, trendColor, Modifier.weight(1.1f))
            IndicatorPill("RSI 5M", rsiText, rsiColor, Modifier.weight(0.9f))
            IndicatorPill("ATR 15M", atrText, GoldPrimary, Modifier.weight(1f))
            IndicatorPill("بوابة CVD", snap.cvdBiasAr, cvdColor, Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IndicatorPill("VWAP", vwapText, Color(0xFF00D4FF), Modifier.weight(1f))
            IndicatorPill("EMA200", ema200Text, DawnBlue, Modifier.weight(1f))
            IndicatorPill("نطاق آسيا", asiaRange, Color(0xFFAB87FF), Modifier.weight(0.95f))
        }
    }
}

@Composable
private fun IndicatorPill(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = NavySurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(label, fontSize = 10.sp, color = TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = value,
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.5.sp,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ChartCard(
    state: MainUiState,
    tfCandles: List<com.example.data.Candle>,
    levels: List<ChartLevel>,
    resetToken: Int,
    onSelectTf: (Int) -> Unit,
    onToggleExpand: () -> Unit,
    onResetLive: () -> Unit
) {
    val countdown = Formatters.countdown5m(state.nowUtcMs)
    val tfs = listOf(1 to "1M", 5 to "5M", 15 to "15M", 60 to "1H")

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "الشارت",
                        style = MaterialTheme.typography.titleSmall,
                        color = GoldPrimary
                    )
                    Surface(
                        color = NavySurfaceElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.5.dp, NavyBorderGold.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = "5M ⏱ $countdown",
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            color = GoldBright,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    tfs.forEach { (tfVal, label) ->
                        val selected = state.chartTfMinutes == tfVal
                        Surface(
                            modifier = Modifier
                                .testTag("tf_chip_$label")
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectTf(tfVal) },
                            color = if (selected) GoldPrimary else NavySurfaceElevated,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = label,
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (selected) OnGoldDark else TextSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onToggleExpand,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("chart_expand_button")
                    ) {
                        Icon(
                            imageVector = if (state.chartExpanded) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                            contentDescription = "تكبير أو تصغير الشارت",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (state.chartExpanded) 430.dp else 260.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, NavyBorder, RoundedCornerShape(12.dp))
            ) {
                Mt5CandleChart(
                    candles = tfCandles,
                    tfMinutes = state.chartTfMinutes,
                    serverOffsetHours = state.settings.serverOffsetHours,
                    lastPrice = state.snapshot.price.takeIf { it > 0.0 },
                    levels = levels,
                    resetSignal = resetToken,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "سحب للتنقل · تكبير بإصبعين · ضغطة مطوّلة = OHLC",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    fontSize = 10.5.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "عودة للحي",
                    style = MaterialTheme.typography.labelMedium,
                    color = GoldPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onResetLive() }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun PatternStatusCard(snap: SweepSnapshot, onOpenSettings: () -> Unit) {
    val (phaseLabel, phaseColor) = when (snap.phase) {
        "WEEKEND" -> "عطلة نهاية الأسبوع — بناء الشموع متوقف لحماية PDH/PDL" to DawnBlue
        "NO_DATA" -> "بانتظار أول شمعة مغلقة…" to TextMuted
        "COLLECTING_PREV" -> "تجميع بيانات اليوم السابق (${snap.prevDayBars}/${SweepEngine.MIN_PREV_DAY_BARS})" to AmberWarn
        "EARLY" -> "نافذة الفجر جارية (00:00–06:00) — مراقبة الكنس" to DawnBlue
        "SWEPT" -> "⚡ حدث كنس في الفجر — بانتظار نافذة الزناد بعد 06:00" to GoldPrimary
        "WAITING" -> "لا كنس اليوم في الفجر — لا إشارة متوقعة" to TextSecondary
        "WAITING_RECLAIM" -> "⚡ كنس مسجّل — بانتظار إغلاق 5M يسترد المستوى (حتى 20:00)" to GoldPrimary
        "ACTIVE" -> "🎯 إشارة نشطة قيد التتبع نحو TP2 / SL" to BullGreen
        "DONE" -> "انتهت نافذة اليوم (إشارة واحدة كحد أقصى)" to TextSecondary
        else -> snap.phase to TextSecondary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.WbTwilight,
                        contentDescription = null,
                        tint = GoldPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("حالة النمط اليوم", style = MaterialTheme.typography.titleSmall, color = GoldPrimary)
                }
                if (snap.dateStr.isNotEmpty()) {
                    Text(
                        text = snap.dateStr,
                        fontFamily = MonoFontFamily,
                        fontSize = 11.5.sp,
                        color = TextMuted
                    )
                }
            }

            Text(
                text = phaseLabel,
                style = MaterialTheme.typography.titleMedium,
                color = phaseColor
            )

            // Warm-up progress bar if still collecting previous day and no manual PDH/PDL
            if (!snap.armed && snap.phase == "COLLECTING_PREV") {
                val progress = (snap.prevDayBars.toFloat() / SweepEngine.MIN_PREV_DAY_BARS).coerceIn(0f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = AmberWarn,
                        trackColor = NavySurfaceElevated
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "التقدّم: ${snap.prevDayBars} / ${SweepEngine.MIN_PREV_DAY_BARS} شمعة 1m",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                        Text(
                            text = "إدخال PDH/PDL يدوياً ←",
                            style = MaterialTheme.typography.labelMedium,
                            color = GoldPrimary,
                            modifier = Modifier.clickable { onOpenSettings() }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val pdTitle = when {
                    snap.manualBootstrapActive -> "اليوم السابق (يدوي)"
                    snap.autoHistoryPdhPdl -> "اليوم السابق (تلقائي ✓)"
                    else -> "اليوم السابق"
                }
                val pdFooter = when {
                    snap.autoHistoryPdhPdl -> "مسلّح تلقائياً ✓"
                    snap.armed -> "مسلّح ✓"
                    else -> "${snap.prevDayBars} شمعة"
                }
                LevelMiniBox(
                    title = pdTitle,
                    highLabel = "PDH",
                    highVal = Formatters.price(snap.pdh?.let { it + snap.brokerOffset }),
                    lowLabel = "PDL",
                    lowVal = Formatters.price(snap.pdl?.let { it + snap.brokerOffset }),
                    accent = AmberWarn,
                    footer = pdFooter,
                    modifier = Modifier.weight(1f)
                )
                LevelMiniBox(
                    title = "الفجر 00:00–06:00",
                    highLabel = "القمة",
                    highVal = Formatters.price(snap.earlyHigh),
                    lowLabel = "القاع",
                    lowVal = Formatters.price(snap.earlyLow),
                    accent = DawnBlue,
                    footer = "${snap.earlyBars} / 360 شمعة",
                    modifier = Modifier.weight(1f)
                )
            }

            // Sweep direction pill
            val sweepText = when {
                snap.sweepDown && snap.sweepUp -> "كنس في الاتجاهين — يُعتمد الأحدث · العمق \$${Formatters.price(snap.sweepDepth)}"
                snap.sweepDown -> "⬇ كنس قاع اليوم السابق (مراقبة شراء) · العمق \$${Formatters.price(snap.sweepDepth)}"
                snap.sweepUp -> "⬆ كنس قمة اليوم السابق (مراقبة بيع) · العمق \$${Formatters.price(snap.sweepDepth)}"
                else -> "لا كنس مسجّل حتى الآن"
            }
            Surface(
                color = NavySurfaceElevated,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = sweepText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (snap.sweepDown || snap.sweepUp) GoldBright else TextMuted,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            if (snap.skipReason.isNotEmpty()) {
                Text(
                    text = "فلتر الاختبار: ${snap.skipReason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = AmberWarn
                )
            }
        }
    }
}

@Composable
private fun LevelMiniBox(
    title: String,
    highLabel: String,
    highVal: String,
    lowLabel: String,
    lowVal: String,
    accent: Color,
    footer: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = NavySurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, accent.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = accent, maxLines = 1)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(highLabel, style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Text(highVal, fontFamily = MonoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(lowLabel, style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Text(lowVal, fontFamily = MonoFontFamily, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            }
            Text(footer, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        }
    }
}

@Composable
private fun ActiveSignalCard(signal: SweepSignal?, liveBid: Double) {
    val accent = when {
        signal == null -> NavyBorder
        signal.isLong -> BullGreen
        else -> BearCoral
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_signal_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(if (signal != null) 1.5.dp else 1.dp, accent)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (signal == null) "الإشارات النشطة" else "${signal.strategy.emoji} ${signal.strategy.labelAr}",
                    style = MaterialTheme.typography.titleSmall,
                    color = GoldPrimary
                )
                if (signal != null) {
                    val qColor = when {
                        signal.qualityScore >= 80 -> BullGreen
                        signal.qualityScore >= 65 -> GoldPrimary
                        else -> TextSecondary
                    }
                    Surface(
                        color = qColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.6.dp, qColor.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "⭐ ${signal.qualityScore}/100",
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = qColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            if (signal == null) {
                Text(
                    text = "لا إشارة نشطة حالياً — الماسح يراقب الاستراتيجيات المفعّلة…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextMuted
                )
            } else {
                val unrealR = signal.unrealizedR(liveBid)
                val tp1Mult = if (signal.risk > 0.0) String.format(Locale.US, "%.1fR", abs(signal.rawTp1 - signal.rawEntry) / signal.risk) else "1.5R"
                val tp2Mult = if (signal.risk > 0.0) String.format(Locale.US, "%.1fR", abs(signal.rawTp2 - signal.rawEntry) / signal.risk) else "2.0R"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = if (signal.isLong) Icons.Filled.TrendingUp else Icons.Filled.TrendingDown,
                            contentDescription = null,
                            tint = accent
                        )
                        Text(
                            text = if (signal.isLong) "شراء LONG" else "بيع SHORT",
                            style = MaterialTheme.typography.titleMedium,
                            color = accent
                        )
                        if (signal.prime) {
                            Surface(color = GoldDeep.copy(alpha = 0.25f), shape = RoundedCornerShape(8.dp)) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.Star, null, tint = GoldPrimary, modifier = Modifier.size(12.dp))
                                    Spacer(Modifier.width(2.dp))
                                    Text("ذروة", style = MaterialTheme.typography.labelMedium, color = GoldPrimary)
                                }
                            }
                        }
                    }

                    if (unrealR != null) {
                        val rColor = if (unrealR >= 0.0) BullGreen else BearCoral
                        Surface(
                            color = rColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = Formatters.rValue(unrealR),
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = rColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Text(
                    text = if (signal.reasonAr.isNotBlank()) signal.reasonAr
                    else "${signal.dateStr} · عمق \$${Formatters.price(signal.sweepDepth)} · ${signal.trendTag.labelAr}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )

                HorizontalDivider(color = NavyBorder)

                KvRow("الدخول", Formatters.price(signal.entry), GoldPrimary)
                KvRow("وقف الخسارة SL", Formatters.price(signal.sl), BearCoral)
                KvRow(
                    "الهدف الأول TP1 ($tp1Mult)",
                    Formatters.price(signal.tp1) + if (signal.tp1Hit) "  ✓" else "",
                    if (signal.tp1Hit) BullGreen else TextPrimary
                )
                KvRow("الهدف الثاني TP2 ($tp2Mult)", Formatters.price(signal.tp2), BullGreen)
                KvRow("المخاطرة R", "\$${Formatters.price(signal.risk)}", TextSecondary)
                if (signal.beHit) {
                    Text(
                        text = "معلومة A/B: في نظام نقل الوقف بعد TP1 كانت الصفقة قد أُغلقت على التعادل (0.00R).",
                        style = MaterialTheme.typography.bodySmall,
                        color = DawnBlue
                    )
                }
            }
        }
    }
}

@Composable
private fun KvRow(label: String, value: String, valueColor: Color = TextPrimary) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextMuted)
        Text(
            text = value,
            fontFamily = MonoFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.5.sp,
            color = valueColor
        )
    }
}

@Composable
private fun FeedHealthCard(state: MainUiState, diagAt: Long) {
    val d = state.fetchDiag
    val snap = state.snapshot
    val off = state.settings.serverOffsetHours

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Info, null, tint = TextMuted, modifier = Modifier.size(16.dp))
                Text(
                    text = "صحة مصدر البيانات (${snap.activeSourceLabel})",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (snap.feedOutage) {
                Surface(
                    color = BearCoral.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, BearCoral.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Warning, null, tint = BearCoral, modifier = Modifier.size(18.dp))
                        Text(
                            text = "انقطاع الجلب منذ أكثر من 3 دقائق. غياب الإشارات الآن سببه البيانات وليس السوق.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFFB4B0)
                        )
                    }
                }
            }

            val diagSummary = when {
                diagAt == 0L -> "بانتظار أول دورة جلب للشموع…"
                d.marketClosedWeekend -> "السوق مغلق (عطلة نهاية الأسبوع) — فحص الفتح كل 10 ثوانٍ لحماية PDH/PDL."
                d.error.isNotEmpty() -> "خطأ: ${d.error} · الساعة ${Formatters.serverClock(diagAt, off)} · يعيد المحاولة فوراً"
                else -> "HTTP ${d.status} · ${Formatters.serverClock(diagAt, off)} · حجم ${Formatters.kb(d.bytesRead)}"
            }

            Text(
                text = diagSummary,
                style = MaterialTheme.typography.bodySmall,
                color = if (d.error.isNotEmpty()) AmberWarn else TextSecondary
            )

            Text(
                text = "الشموع المحفوظة: ${snap.closedCandles} / ${Mql5Feed.MAX_CANDLES} (1m) · التردد: كل ${state.settings.pollIntervalSec}ث",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )

            HorizontalDivider(color = NavyBorder, modifier = Modifier.padding(vertical = 4.dp))

            Text(
                text = "أداة تحليل وإشارات فقط — لا تنفيذ تلقائي ولا ضمان ربح. جرّب الإشارات على حساب تجريبي أولاً.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                fontSize = 11.sp
            )
        }
    }
}
