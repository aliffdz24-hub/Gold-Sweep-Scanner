package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TrendingDown
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Formatters
import com.example.data.JournalStats
import com.example.data.SignalFilter
import com.example.data.SignalStatus
import com.example.data.StrategyStat
import com.example.data.StrategyType
import com.example.data.SweepSignal
import com.example.engine.AdvisorReport
import com.example.engine.LocalQuantitativeAdvisor
import com.example.ui.MainUiState
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.BearCoral
import com.example.ui.theme.BullGreen
import com.example.ui.theme.DawnBlue
import com.example.ui.theme.GoldDeep
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceElevated
import com.example.ui.theme.OnGoldDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun SignalsScreen(
    state: MainUiState,
    onSelectFilter: (SignalFilter) -> Unit,
    onApplyRecommended: (Set<StrategyType>) -> Unit,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    modifier: Modifier = Modifier
) {
    val history = state.snapshot.history
    val stats = state.snapshot.stats
    val advisor = remember { LocalQuantitativeAdvisor() }
    val advisorReport = remember(state.snapshot, state.nowUtcMs / 30_000L) {
        advisor.analyze(state.snapshot, state.nowUtcMs)
    }
    val filtered = remember(history, state.signalFilter) {
        when (state.signalFilter) {
            SignalFilter.ALL -> history
            SignalFilter.ACTIVE -> history.filter { it.status == SignalStatus.ACTIVE }
            SignalFilter.WINS -> history.filter { it.status != SignalStatus.ACTIVE && it.resultR > 0.0 }
            SignalFilter.LOSSES -> history.filter { it.status != SignalStatus.ACTIVE && it.resultR <= 0.0 }
            SignalFilter.PRIME -> history.filter { it.prime }
            SignalFilter.GOLD_PRIME -> history.filter { it.strategy == StrategyType.GOLD_PRIME }
            SignalFilter.ORB -> history.filter { it.strategy == StrategyType.SESSION_ORB }
            SignalFilter.PULLBACK -> history.filter { it.strategy == StrategyType.TREND_PULLBACK }
            SignalFilter.ASIAN_SWEEP -> history.filter { it.strategy == StrategyType.ASIAN_SWEEP }
            SignalFilter.MEAN_REV -> history.filter { it.strategy == StrategyType.MEAN_REVERSION }
            SignalFilter.SMC_SD -> history.filter { it.strategy == StrategyType.SMC_SD }
            SignalFilter.SWEEP -> history.filter { it.strategy == StrategyType.DAWN_SWEEP }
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
            // 1. Stats Summary + A/B Breakeven comparison
            item {
                StatsSummaryCard(
                    stats = stats,
                    hasSignals = history.isNotEmpty(),
                    onExportCsv = onExportCsv,
                    onExportJson = onExportJson
                )
            }

            // 1a. 100% Free Local AI / Quantitative Strategy Advisor
            item {
                StrategyAdvisorCard(
                    report = advisorReport,
                    bannerMessage = state.saveBannerMessage,
                    onApplyRecommended = { onApplyRecommended(advisorReport.recommendedSet) }
                )
            }

            // 1b. Strategy Comparison Leaderboard
            item {
                val rows = stats.byStrategy.ifEmpty {
                    StrategyType.entries.map { StrategyStat(strategy = it) }
                }
                StrategyComparisonCard(rows = rows)
            }

            // 2. Filter Chips
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SignalFilter.entries.forEach { filter ->
                        val selected = state.signalFilter == filter
                        Surface(
                            modifier = Modifier
                                .testTag("filter_${filter.name.lowercase()}")
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectFilter(filter) },
                            color = if (selected) GoldPrimary else NavySurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (selected) GoldPrimary else NavyBorder)
                        ) {
                            Text(
                                text = filter.labelAr,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) OnGoldDark else TextSecondary,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }

            // 3. Journal Items or Empty State
            if (filtered.isEmpty()) {
                item {
                    EmptyJournalCard(isFiltered = state.signalFilter != SignalFilter.ALL && history.isNotEmpty())
                }
            } else {
                items(filtered, key = { it.id }) { sig ->
                    SignalHistoryCard(
                        signal = sig,
                        serverOffsetHours = state.settings.serverOffsetHours
                    )
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun StatsSummaryCard(
    stats: JournalStats,
    hasSignals: Boolean,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Assessment, null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                Text("إحصاءات الاختبار الأمامي (A/B)", style = MaterialTheme.typography.titleSmall, color = GoldPrimary)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCell("الإشارات", "${stats.signals}", TextPrimary, Modifier.weight(1f))
                StatCell("نسبة الفوز", if (stats.resolved > 0) "${stats.winRate}%" else "—", GoldPrimary, Modifier.weight(1f))
                StatCell("أقصى تراجع", if (stats.resolved > 0) "-${Formatters.price(stats.maxDrawdownR)}R" else "—", BearCoral, Modifier.weight(1f))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val rColor = if (stats.totalR >= 0.0) BullGreen else BearCoral
                val beColor = if (stats.totalBeR >= 0.0) BullGreen else BearCoral
                StatCell("المجموع العادي", Formatters.rValue(stats.totalR), rColor, Modifier.weight(1f))
                StatCell("نظام BE بعد TP1", Formatters.rValue(stats.totalBeR), beColor, Modifier.weight(1f))
            }

            HorizontalDivider(color = NavyBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "⭐ ذروة (${stats.primeCount}): ${Formatters.rValue(stats.primeR)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = GoldPrimary
                )
                Text(
                    text = "خارج الذروة (${stats.nonPrimeCount}): ${Formatters.rValue(stats.nonPrimeR)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "شراء (${stats.longCount}): ${Formatters.rValue(stats.longR)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = BullGreen
                )
                Text(
                    text = "بيع (${stats.shortCount}): ${Formatters.rValue(stats.shortR)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = BearCoral
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onExportCsv,
                    enabled = hasSignals,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("export_csv_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NavyBorder)
                ) {
                    Icon(Icons.Filled.Download, null, modifier = Modifier.size(16.dp), tint = GoldPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text("تصدير CSV", color = TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onExportJson,
                    enabled = hasSignals,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("export_json_button"),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NavyBorder)
                ) {
                    Icon(Icons.Filled.Download, null, modifier = Modifier.size(16.dp), tint = DawnBlue)
                    Spacer(Modifier.width(6.dp))
                    Text("تصدير JSON", color = TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun StrategyAdvisorCard(
    report: AdvisorReport,
    bannerMessage: String,
    onApplyRecommended: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("strategy_advisor_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.AutoAwesome, null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                Text(report.engineTitleAr, style = MaterialTheme.typography.titleSmall, color = GoldPrimary)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(report.regimeLabelAr, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = DawnBlue)
                Text(report.sessionLabelAr, fontSize = 10.5.sp, color = TextMuted)
            }

            Text(
                text = report.summaryAr,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                lineHeight = 18.sp
            )

            HorizontalDivider(color = NavyBorder)

            report.rankings.forEachIndexed { idx, item ->
                val barColor = when {
                    item.score >= 80 -> BullGreen
                    item.score >= 65 -> GoldPrimary
                    item.score >= 50 -> AmberWarn
                    else -> BearCoral
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${idx + 1}. ${item.strategy.emoji} ${item.strategy.labelAr}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (idx < 3) FontWeight.Bold else FontWeight.Normal,
                            color = if (idx < 3) TextPrimary else TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(item.badgeAr, fontSize = 10.sp, color = barColor)
                            Text(
                                text = "${item.score}/100",
                                fontFamily = MonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = barColor
                            )
                        }
                    }
                    LinearProgressIndicator(
                        progress = { (item.score / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = barColor,
                        trackColor = NavySurfaceElevated
                    )
                    Text(
                        text = item.reasonAr,
                        fontSize = 10.sp,
                        color = TextMuted
                    )
                }
            }

            Button(
                onClick = onApplyRecommended,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .testTag("apply_ai_top3_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GoldPrimary,
                    contentColor = OnGoldDark
                )
            ) {
                Icon(Icons.Filled.Check, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("تفعيل أفضل 3 استراتيجيات الآن تلقائياً", style = MaterialTheme.typography.labelLarge)
            }

            if (bannerMessage.isNotEmpty()) {
                Text(
                    text = bannerMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = BullGreen
                )
            }
        }
    }
}

@Composable
private fun StrategyComparisonCard(rows: List<StrategyStat>) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("strategy_comparison_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("مقارنة الاستراتيجيات (أداء مباشر)", style = MaterialTheme.typography.titleSmall, color = GoldPrimary)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("الاستراتيجية", fontSize = 10.5.sp, color = TextMuted, modifier = Modifier.weight(1.9f))
                Text("العدد", fontSize = 10.5.sp, color = TextMuted, textAlign = TextAlign.Center, modifier = Modifier.weight(0.6f))
                Text("الفوز", fontSize = 10.5.sp, color = TextMuted, textAlign = TextAlign.Center, modifier = Modifier.weight(0.8f))
                Text("R عادي", fontSize = 10.5.sp, color = TextMuted, textAlign = TextAlign.End, modifier = Modifier.weight(0.85f))
                Text("R (BE)", fontSize = 10.5.sp, color = TextMuted, textAlign = TextAlign.End, modifier = Modifier.weight(0.85f))
            }
            HorizontalDivider(color = NavyBorder)
            rows.forEach { st ->
                val rColor = when {
                    st.resolved == 0 -> TextMuted
                    st.totalR >= 0.0 -> BullGreen
                    else -> BearCoral
                }
                val beColor = when {
                    st.resolved == 0 -> TextMuted
                    st.totalBeR >= 0.0 -> BullGreen
                    else -> BearCoral
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${st.strategy.emoji} ${st.strategy.labelAr}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        modifier = Modifier.weight(1.9f),
                        maxLines = 1
                    )
                    Text(
                        text = "${st.signals}",
                        fontFamily = MonoFontFamily,
                        fontSize = 11.5.sp,
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(0.6f)
                    )
                    Text(
                        text = if (st.resolved > 0) "${st.winRate}%" else "—",
                        fontFamily = MonoFontFamily,
                        fontSize = 11.5.sp,
                        color = GoldPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(0.8f)
                    )
                    Text(
                        text = if (st.resolved > 0) Formatters.rValue(st.totalR) else "—",
                        fontFamily = MonoFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = rColor,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(0.85f)
                    )
                    Text(
                        text = if (st.resolved > 0) Formatters.rValue(st.totalBeR) else "—",
                        fontFamily = MonoFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = beColor,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(0.85f)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = NavySurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.8.dp, NavyBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = TextMuted, fontSize = 11.sp, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                fontFamily = MonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = valueColor
            )
        }
    }
}

@Composable
private fun EmptyJournalCard(isFiltered: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.ReceiptLong,
                contentDescription = null,
                tint = TextMuted,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = if (isFiltered) "لا توجد إشارات مطابقة لهذا الفلتر" else "لا إشارات صادرة بعد",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
            Text(
                text = if (isFiltered) {
                    "جرّب اختيار فلتر «الكل» لعرض كامل السجل."
                } else {
                    "سيتم تسجيل كل إشارة (كنس الفجر · ORB · ارتداد الاتجاه) تلقائياً هنا مع تتبع TP1 / TP2 / SL ومقارنة نظام Breakeven."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SignalHistoryCard(signal: SweepSignal, serverOffsetHours: Int) {
    val dirColor = if (signal.isLong) BullGreen else BearCoral
    val (statusLabel, statusColor) = when (signal.status) {
        SignalStatus.TP2 -> {
            val r = if (signal.resultR.isFinite()) signal.resultR else 2.0
            "TP2  ${Formatters.rValue(r)} 🏆" to BullGreen
        }
        SignalStatus.SL -> "SL  -1.00R" to BearCoral
        SignalStatus.DAY_END -> {
            val r = if (signal.resultR.isFinite()) signal.resultR else 0.0
            val c = if (r > 0) BullGreen else if (r < 0) BearCoral else TextMuted
            "نهاية اليوم ${Formatters.rValue(r)}" to c
        }
        SignalStatus.ACTIVE -> "نشطة…" to AmberWarn
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("signal_card_${signal.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, if (signal.status == SignalStatus.ACTIVE) AmberWarn.copy(alpha = 0.7f) else NavyBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        color = NavySurfaceElevated,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.6.dp, NavyBorder)
                    ) {
                        Text(
                            text = "${signal.strategy.emoji} ${signal.strategy.labelAr}",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = GoldPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        color = GoldDeep.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = "⭐ ${signal.qualityScore}",
                            fontFamily = MonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = GoldPrimary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = statusLabel,
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = statusColor
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(
                    imageVector = if (signal.isLong) Icons.Filled.TrendingUp else Icons.Filled.TrendingDown,
                    contentDescription = null,
                    tint = dirColor,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "${if (signal.isLong) "شراء" else "بيع"} · ${signal.dateStr} · ${Formatters.serverClock(signal.triggerAtMs, serverOffsetHours, withSeconds = false)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary
                )
                if (signal.prime) {
                    Surface(color = GoldDeep.copy(alpha = 0.28f), shape = RoundedCornerShape(6.dp)) {
                        Row(Modifier.padding(horizontal = 5.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Star, null, tint = GoldPrimary, modifier = Modifier.size(11.dp))
                            Text("ذروة", fontSize = 10.sp, color = GoldPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            Text(
                text = if (signal.reasonAr.isNotBlank()) "${signal.reasonAr} · ${signal.trendTag.labelAr}"
                else "${signal.trendTag.labelAr} · عمق \$${Formatters.price(signal.sweepDepth)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )

            HorizontalDivider(color = NavyBorder)

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PricePair("الدخول", Formatters.price(signal.entry))
                PricePair("SL", Formatters.price(signal.sl), BearCoral)
                PricePair("TP1${if (signal.tp1Hit) " ✓" else ""}", Formatters.price(signal.tp1), if (signal.tp1Hit) BullGreen else TextPrimary)
                PricePair("TP2", Formatters.price(signal.tp2), BullGreen)
            }

            if (signal.status != SignalStatus.ACTIVE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "الإغلاق: ${Formatters.price(signal.exitPrice)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                    Text(
                        text = "نظام BE: ${signal.beStatus} (${Formatters.rValue(signal.beResultR)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = DawnBlue
                    )
                }
            }
        }
    }
}

@Composable
private fun PricePair(label: String, value: String, color: Color = TextPrimary) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 10.sp, color = TextMuted)
        Text(value, fontFamily = MonoFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color)
    }
}
