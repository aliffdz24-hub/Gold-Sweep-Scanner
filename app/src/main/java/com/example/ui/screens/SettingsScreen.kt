package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.FeedSource
import com.example.data.Formatters
import com.example.data.ScannerSettings
import com.example.data.StrategyType
import com.example.engine.LocalQuantitativeAdvisor
import com.example.engine.SweepEngine
import java.util.Locale
import com.example.ui.MainUiState
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.BearCoral
import com.example.ui.theme.BullGreen
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceElevated
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.OnGoldDark
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun SettingsScreen(
    state: MainUiState,
    onSave: (ScannerSettings) -> Unit,
    onClearManualLevels: () -> Unit,
    onSyncTelegram: (ScannerSettings, (String) -> Unit) -> Unit,
    onTestTelegram: (ScannerSettings) -> Unit,
    onRefreshSubscribers: (ScannerSettings) -> Unit,
    onRemoveSubscriber: (String) -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val s = state.settings
    var enabled by remember { mutableStateOf(s.enabled) }
    var soundEnabled by remember { mutableStateOf(s.soundEnabled) }
    var pollIntervalSec by remember { mutableIntStateOf(s.pollIntervalSec) }
    var feedSource by remember { mutableStateOf(s.feedSource) }
    var customFeedUrl by remember { mutableStateOf(s.customFeedUrl) }
    var enableGoldPrime by remember { mutableStateOf(s.enableGoldPrime) }
    var enableSessionOrb by remember { mutableStateOf(s.enableSessionOrb) }
    var enableTrendPullback by remember { mutableStateOf(s.enableTrendPullback) }
    var enableAsianSweep by remember { mutableStateOf(s.enableAsianSweep) }
    var enableMeanReversion by remember { mutableStateOf(s.enableMeanReversion) }
    var enableSmcSd by remember { mutableStateOf(s.enableSmcSd) }
    var enableDawnSweep by remember { mutableStateOf(s.enableDawnSweep) }
    var minQualityScore by remember { mutableIntStateOf(s.minQualityScore) }
    var mt5RefPriceText by remember { mutableStateOf("") }
    var offsetCalcNote by remember { mutableStateOf("") }
    var serverOffsetText by remember { mutableStateOf(s.serverOffsetHours.toString()) }
    var brokerOffsetText by remember { mutableStateOf(s.brokerOffset.toString()) }
    var manualPdhText by remember { mutableStateOf(s.manualPdh?.toString().orEmpty()) }
    var manualPdlText by remember { mutableStateOf(s.manualPdl?.toString().orEmpty()) }
    var minSweepAtrText by remember { mutableStateOf(s.minSweepAtrMult.toString()) }
    var maxSpreadText by remember { mutableStateOf(s.maxSpread.toString()) }
    var primeOnly by remember { mutableStateOf(s.primeOnly) }
    var tgEnabled by remember { mutableStateOf(s.telegramEnabled) }
    var tgAutoSubscribe by remember { mutableStateOf(s.telegramAutoSubscribe) }
    var tgToken by remember { mutableStateOf(s.telegramBotToken) }
    var tgChatId by remember { mutableStateOf(s.telegramChatId) }
    var showToken by remember { mutableStateOf(false) }

    // Sync toggles if changed from SignalsScreen AI Advisor 1-tap apply
    LaunchedEffect(
        s.enableGoldPrime, s.enableSessionOrb, s.enableTrendPullback,
        s.enableAsianSweep, s.enableMeanReversion, s.enableSmcSd, s.enableDawnSweep
    ) {
        enableGoldPrime = s.enableGoldPrime
        enableSessionOrb = s.enableSessionOrb
        enableTrendPullback = s.enableTrendPullback
        enableAsianSweep = s.enableAsianSweep
        enableMeanReversion = s.enableMeanReversion
        enableSmcSd = s.enableSmcSd
        enableDawnSweep = s.enableDawnSweep
    }

    LaunchedEffect(s.manualPdh, s.manualPdl) {
        if (s.manualPdh == null && s.manualPdl == null) {
            manualPdhText = ""
            manualPdlText = ""
        }
    }

    fun applyPreset(set: Set<StrategyType>) {
        enableGoldPrime = StrategyType.GOLD_PRIME in set
        enableSessionOrb = StrategyType.SESSION_ORB in set
        enableTrendPullback = StrategyType.TREND_PULLBACK in set
        enableAsianSweep = StrategyType.ASIAN_SWEEP in set
        enableMeanReversion = StrategyType.MEAN_REVERSION in set
        enableSmcSd = StrategyType.SMC_SD in set
        enableDawnSweep = StrategyType.DAWN_SWEEP in set
    }

    fun buildDraft(): ScannerSettings {
        val parsedServerOff = serverOffsetText.trim().toIntOrNull() ?: s.serverOffsetHours
        val parsedPdh = manualPdhText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
        val parsedPdl = manualPdlText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
        val dayIdx = if (parsedPdh != null && parsedPdl != null && parsedPdh > parsedPdl) {
            Math.floorDiv(System.currentTimeMillis() + parsedServerOff * SweepEngine.HOUR_MS, SweepEngine.DAY_MS)
        } else null
        return ScannerSettings(
            enabled = enabled,
            soundEnabled = soundEnabled,
            telegramEnabled = tgEnabled,
            telegramAutoSubscribe = tgAutoSubscribe,
            feedSource = feedSource,
            customFeedUrl = customFeedUrl.trim(),
            enableGoldPrime = enableGoldPrime,
            enableSessionOrb = enableSessionOrb,
            enableTrendPullback = enableTrendPullback,
            enableAsianSweep = enableAsianSweep,
            enableMeanReversion = enableMeanReversion,
            enableSmcSd = enableSmcSd,
            enableDawnSweep = enableDawnSweep,
            minQualityScore = minQualityScore,
            brokerOffset = brokerOffsetText.trim().toDoubleOrNull() ?: 0.0,
            serverOffsetHours = parsedServerOff,
            pollIntervalSec = pollIntervalSec,
            minSweepAtrMult = minSweepAtrText.trim().toDoubleOrNull() ?: 0.0,
            maxSpread = maxSpreadText.trim().toDoubleOrNull() ?: 0.0,
            primeOnly = primeOnly,
            manualPdh = if (dayIdx != null) parsedPdh else null,
            manualPdl = if (dayIdx != null) parsedPdl else null,
            manualDayIdx = dayIdx,
            telegramBotToken = tgToken.trim(),
            telegramChatId = tgChatId.trim()
        ).sanitized()
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Main Engine & Poll Cadence
            item {
                SettingsCard("المحرك الرئيسي") {
                    ToggleRow("تفعيل ماسح الكنس", enabled) { enabled = it }
                    HorizontalDivider(color = NavyBorder)
                    ToggleRow("تنبيه صوتي عند صدور إشارة", soundEnabled) { soundEnabled = it }
                    HorizontalDivider(color = NavyBorder)
                    Spacer(Modifier.height(6.dp))
                    Text("تردد جلب الأسعار والشموع (وضع الأداء الكامل)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1 to "1ث", 2 to "2ث", 3 to "3ث", 5 to "5ث").forEach { (sec, label) ->
                            val sel = pollIntervalSec == sec
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("poll_interval_$sec")
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { pollIntervalSec = sec },
                                color = if (sel) GoldPrimary else NavySurfaceElevated,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (sel) GoldPrimary else NavyBorder)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (sel) OnGoldDark else TextSecondary
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = "قراءة كاملة للصفحة مع 3 محاولات عند أي خطأ، وقفل CPU (WakeLock) + قفل Wi-Fi منخفض الكمون، وحارس إعادة تشغيل كل 5 دقائق لضمان أعلى كفاءة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            // 2. Background Survival (ALL 3 buttons properly full-width & visible!)
            item {
                val diag = state.diagnostics
                val fDiag = state.fetchDiag
                val lastOkStr = if (fDiag.lastOkAt > 0L) {
                    Formatters.serverClock(fDiag.lastOkAt, s.serverOffsetHours)
                } else "—"

                SettingsCard("التشغيل في الخلفية (Honor / MagicOS)") {
                    Surface(
                        color = NavySurfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.8.dp, NavyBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "حالة الخدمة: ${if (diag.serviceRunning) "تعمل الآن ✓" else "متوقفة ✗"}",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (diag.serviceRunning) BullGreen else BearCoral
                            )
                            Text(
                                text = "آخر جلب ناجح (${state.snapshot.activeSourceLabel}): $lastOkStr",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            Text(
                                text = "إعفاء البطارية: ${if (diag.batteryExempt) "مفعّل ✓" else "غير مفعّل — يُنصح بتفعيله"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (diag.batteryExempt) BullGreen else AmberWarn
                            )
                            if (diag.svcError.isNotEmpty()) {
                                HorizontalDivider(color = NavyBorder, modifier = Modifier.padding(vertical = 4.dp))
                                Text(
                                    text = "⚠ آخر خطأ خدمة: ${diag.svcError}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFFB4B0)
                                )
                            }
                            if (diag.svcLogLines.isNotEmpty()) {
                                HorizontalDivider(color = NavyBorder, modifier = Modifier.padding(vertical = 4.dp))
                                Text("سجل بدء الخدمة (الأحدث أخيراً):", fontSize = 11.sp, color = TextMuted)
                                diag.svcLogLines.takeLast(6).forEach { line ->
                                    Text(
                                        text = "· $line",
                                        fontFamily = MonoFontFamily,
                                        fontSize = 10.5.sp,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = onRequestBatteryExemption,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("battery_exempt_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GoldPrimary,
                            contentColor = OnGoldDark
                        )
                    ) {
                        Icon(Icons.Filled.BatteryChargingFull, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("إعفاء البطارية", style = MaterialTheme.typography.labelLarge)
                    }

                    OutlinedButton(
                        onClick = onOpenBatterySettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("battery_settings_button"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NavyBorder)
                    ) {
                        Icon(Icons.Filled.Settings, null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("إعدادات بطارية التطبيق", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                    }

                    OutlinedButton(
                        onClick = onOpenAutoStartSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("autostart_settings_button"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NavyBorder)
                    ) {
                        Icon(Icons.Filled.RocketLaunch, null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("التشغيل التلقائي (MagicOS / EMUI)", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                    }

                    Text(
                        text = "إذا منع أندرويد 12–17 بدء الخدمة من الخلفية، يصلك إشعار «اضغط لإعادة التشغيل» لأن فتح الإشعار مسموح له بإعادة تشغيل الخدمة فوراً.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            // 3. Data Source, MT5 Offset Calculator, Time & Optional Manual PDH/PDL
            item {
                val liveRaw = state.snapshot.price
                SettingsCard("مصدر الشموع والأسعار") {
                    Text(
                        text = "الوضع «تلقائي ذكي» يجلب تاريخ الشموع 1m ومستويات PDH/PDL لليوم السابق فوراً خلال ثوانٍ عبر MEXC فيوتشر ← Binance ← Yahoo ← MQL5 دون انتظار 24 ساعة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )

                    val rows = FeedSource.entries.chunked(2)
                    rows.forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { src ->
                                val sel = feedSource == src
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("feed_source_${src.code.lowercase()}")
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { feedSource = src },
                                    color = if (sel) GoldPrimary else NavySurfaceElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, if (sel) GoldPrimary else NavyBorder)
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 11.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = src.shortLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (sel) OnGoldDark else TextSecondary,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    AnimatedVisibility(visible = feedSource == FeedSource.CUSTOM_URL) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            DarkTextField(
                                value = customFeedUrl,
                                onValueChange = { customFeedUrl = it },
                                label = "رابط صفحة ويب أو JSON API للشموع (HTTPS)",
                                keyboardType = KeyboardType.Uri,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_feed_url_input")
                            )
                            Text(
                                text = "يدعم تلقائياً صيغ: Binance Klines، MEXC Futures، Yahoo Chart، مصفوفة JSON عامة (t/o/h/l/c)، أو صفحة HTML تحتوي symbolData.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    HorizontalDivider(color = NavyBorder, modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "حاسبة فرق سعر MT5 / Exness التلقائية (لمرة واحدة)",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "السعر الخام الحالي للمصدر (${state.snapshot.activeSourceLabel}): ${if (liveRaw > 0.0) Formatters.price(liveRaw) else "جارٍ الجلب…"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DarkTextField(
                            value = mt5RefPriceText,
                            onValueChange = { mt5RefPriceText = it },
                            label = "سعر XAUUSD الآن في MT5",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mt5_ref_price_input")
                        )
                        Button(
                            onClick = {
                                val mt5 = mt5RefPriceText.trim().replace(',', '.').toDoubleOrNull()
                                if (mt5 == null || mt5 <= 0.0) {
                                    offsetCalcNote = "أدخل سعر MT5 الصحيح أولاً."
                                } else if (liveRaw <= 0.0) {
                                    offsetCalcNote = "انتظر وصول أول سعر حي من المصدر."
                                } else {
                                    val diff = mt5 - liveRaw
                                    brokerOffsetText = String.format(Locale.US, "%.2f", diff)
                                    offsetCalcNote = "تم حساب الفرق تلقائياً ✓ (${if (diff >= 0) "+" else ""}$brokerOffsetText \$) — اضغط حفظ بالأسفل."
                                }
                            },
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("calc_mt5_offset_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GoldPrimary,
                                contentColor = OnGoldDark
                            )
                        ) {
                            Icon(Icons.Filled.Calculate, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("احسب", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    if (offsetCalcNote.isNotEmpty()) {
                        Text(
                            text = offsetCalcNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (offsetCalcNote.contains("✓")) BullGreen else AmberWarn
                        )
                    }

                    DarkTextField(
                        value = brokerOffsetText,
                        onValueChange = { brokerOffsetText = it },
                        label = "فرق سعر الوسيط المحسوب (\$)",
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("broker_offset_input")
                    )
                    Text(
                        text = "تغيير الإزاحة لا يغيّر تتبع أي إشارة نشطة حالياً (تُحفظ الإزاحة لكل إشارة وقت صدورها).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )

                    HorizontalDivider(color = NavyBorder, modifier = Modifier.padding(vertical = 4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DarkTextField(
                            value = serverOffsetText,
                            onValueChange = { serverOffsetText = it },
                            label = "إزاحة السيرفر عن UTC (ساعات)",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("server_offset_input")
                        )
                        listOf(2 to "+2 شتوي", 3 to "+3 صيفي").forEach { (h, lbl) ->
                            val sel = serverOffsetText.trim().toIntOrNull() == h
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { serverOffsetText = h.toString() },
                                color = if (sel) GoldPrimary else NavySurfaceElevated,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (sel) GoldPrimary else NavyBorder)
                            ) {
                                Text(
                                    text = lbl,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (sel) OnGoldDark else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = NavyBorder, modifier = Modifier.padding(vertical = 4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "PDH / PDL يدوي (اختياري — يُملأ تلقائياً الآن)",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                        if (manualPdhText.isNotEmpty() || manualPdlText.isNotEmpty()) {
                            TextButton(onClick = {
                                manualPdhText = ""
                                manualPdlText = ""
                                onClearManualLevels()
                            }) {
                                Text("مسح", color = BearCoral, fontSize = 12.sp)
                            }
                        }
                    }
                    Text(
                        text = "لا تحتاج لملئه! التطبيق يجلب PDH/PDL تلقائياً من شمعة اليوم السابق. استخدم هذه الخانات فقط إذا أردت فرض قيم يدوية مخصصة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DarkTextField(
                            value = manualPdhText,
                            onValueChange = { manualPdhText = it },
                            label = "PDH يدوي (اختياري)",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("manual_pdh_input")
                        )
                        DarkTextField(
                            value = manualPdlText,
                            onValueChange = { manualPdlText = it },
                            label = "PDL يدوي (اختياري)",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("manual_pdl_input")
                        )
                    }
                }
            }

            // 3b. Enabled Strategies (All 6 from screenshot + Dawn Sweep) & Quick Presets
            item {
                val activeCount = listOf(
                    enableGoldPrime, enableSessionOrb, enableTrendPullback,
                    enableAsianSweep, enableMeanReversion, enableSmcSd, enableDawnSweep
                ).count { it }
                val advisor = remember { LocalQuantitativeAdvisor() }

                SettingsCard("الاستراتيجيات المفعّلة ($activeCount / 7)") {
                    // Quick select buttons row 1: All / Smart Top 3 / Clear
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PresetChip(
                            label = "تحديد الكل",
                            selected = activeCount == 7,
                            tag = "preset_all_strategies",
                            modifier = Modifier.weight(1f)
                        ) { applyPreset(StrategyType.entries.toSet()) }
                        PresetChip(
                            label = "أفضل 3 (ذكي)",
                            selected = false,
                            tag = "preset_smart_top3",
                            modifier = Modifier.weight(1f)
                        ) {
                            val top = advisor.analyze(state.snapshot, state.nowUtcMs).recommendedSet
                            applyPreset(top)
                        }
                        PresetChip(
                            label = "إلغاء الكل",
                            selected = activeCount == 0,
                            tag = "preset_clear_strategies",
                            modifier = Modifier.weight(1f)
                        ) { applyPreset(emptySet()) }
                    }
                    // Quick select buttons row 2: Focused modes
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PresetChip(
                            label = "سكالب سريع",
                            selected = false,
                            tag = "preset_fast_scalp",
                            modifier = Modifier.weight(1f)
                        ) {
                            applyPreset(setOf(StrategyType.TREND_PULLBACK, StrategyType.MEAN_REVERSION, StrategyType.SMC_SD))
                        }
                        PresetChip(
                            label = "صيد السيولة",
                            selected = false,
                            tag = "preset_liquidity",
                            modifier = Modifier.weight(1f)
                        ) {
                            applyPreset(setOf(StrategyType.GOLD_PRIME, StrategyType.ASIAN_SWEEP, StrategyType.DAWN_SWEEP))
                        }
                    }

                    HorizontalDivider(color = NavyBorder)

                    StrategyToggleRow(StrategyType.GOLD_PRIME, enableGoldPrime) { enableGoldPrime = it }
                    HorizontalDivider(color = NavyBorder)
                    StrategyToggleRow(StrategyType.SESSION_ORB, enableSessionOrb) { enableSessionOrb = it }
                    HorizontalDivider(color = NavyBorder)
                    StrategyToggleRow(StrategyType.TREND_PULLBACK, enableTrendPullback) { enableTrendPullback = it }
                    HorizontalDivider(color = NavyBorder)
                    StrategyToggleRow(StrategyType.ASIAN_SWEEP, enableAsianSweep) { enableAsianSweep = it }
                    HorizontalDivider(color = NavyBorder)
                    StrategyToggleRow(StrategyType.MEAN_REVERSION, enableMeanReversion) { enableMeanReversion = it }
                    HorizontalDivider(color = NavyBorder)
                    StrategyToggleRow(StrategyType.SMC_SD, enableSmcSd) { enableSmcSd = it }
                    HorizontalDivider(color = NavyBorder)
                    StrategyToggleRow(StrategyType.DAWN_SWEEP, enableDawnSweep) { enableDawnSweep = it }

                    HorizontalDivider(color = NavyBorder)
                    Spacer(Modifier.height(4.dp))
                    Text("الحد الأدنى لنقاط جودة الإشارة (⭐ Score)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "الكل (0)", 65 to "≥ 65", 75 to "≥ 75", 85 to "≥ 85").forEach { (sc, lbl) ->
                            val sel = minQualityScore == sc
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("min_quality_$sc")
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { minQualityScore = sc },
                                color = if (sel) GoldPrimary else NavySurfaceElevated,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (sel) GoldPrimary else NavyBorder)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = lbl,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (sel) OnGoldDark else TextSecondary
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = "المحلل الذكي المحلي (مجاني 100% بدون API) يرتّب الاستراتيجيات السبع مباشرة في تبويب «الإشارات» حسب حالة السوق الحالية ونتائجك الفعلية.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            // 4. Optional Forward-Testing Filters
            item {
                SettingsCard("فلاتر الاختبار الأمامي (اختيارية)") {
                    ToggleRow("إشارات الذروة فقط (14:00–18:00 سيرفر)", primeOnly) { primeOnly = it }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DarkTextField(
                            value = minSweepAtrText,
                            onValueChange = { minSweepAtrText = it },
                            label = "أدنى عمق كنس (× ATR15)",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("min_sweep_atr_input")
                        )
                        DarkTextField(
                            value = maxSpreadText,
                            onValueChange = { maxSpreadText = it },
                            label = "أقصى سبريد (\$)",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("max_spread_input")
                        )
                    }
                    Text(
                        text = "القيمة 0 تعني إيقاف الفلتر (النمط الخام كما اختُبر تاريخياً). مثال مقترح للتجربة: 0.25 × ATR15.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            // 5. Telegram Alerts
            item {
                SettingsCard("تنبيهات تيليجرام") {
                    OutlinedTextField(
                        value = tgToken,
                        onValueChange = { tgToken = it },
                        label = { Text("Bot Token (من @BotFather)") },
                        singleLine = true,
                        visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showToken = !showToken }) {
                                Icon(
                                    imageVector = if (showToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = "إظهار أو إخفاء التوكن",
                                    tint = TextMuted
                                )
                            }
                        },
                        colors = darkFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tg_token_input")
                    )

                    DarkTextField(
                        value = tgChatId,
                        onValueChange = { tgChatId = it },
                        label = "Chat ID (مثل 123456789 أو -100...)",
                        keyboardType = KeyboardType.Text,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("tg_chat_input")
                    )

                    ToggleRow("إرسال الإشارات ومتابعاتها إلى تيليجرام", tgEnabled) { tgEnabled = it }
                    ToggleRow("قبول المشتركين تلقائياً عند إرسال /start", tgAutoSubscribe) { tgAutoSubscribe = it }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onSyncTelegram(buildDraft()) { syncedId -> tgChatId = syncedId }
                            },
                            enabled = !state.telegramBusy,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("tg_sync_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = GoldPrimary,
                                contentColor = OnGoldDark
                            )
                        ) {
                            if (state.telegramBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = OnGoldDark)
                            } else {
                                Icon(Icons.Filled.Sync, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("مزامنة ID", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        OutlinedButton(
                            onClick = { onTestTelegram(buildDraft()) },
                            enabled = !state.telegramBusy,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("tg_test_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, NavyBorder)
                        ) {
                            Icon(Icons.Filled.Send, null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("اختبار البث", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    OutlinedButton(
                        onClick = { onRefreshSubscribers(buildDraft()) },
                        enabled = !state.telegramBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .testTag("tg_refresh_subs_button"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NavyBorder)
                    ) {
                        Icon(Icons.Filled.Group, null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "فحص المشتركين الجدد (${state.subscribers.size})",
                            color = TextPrimary,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    if (state.subscribers.isNotEmpty()) {
                        Surface(
                            color = NavySurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.8.dp, NavyBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "المشتركون النشطون عبر /start (${state.subscribers.size}):",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = GoldPrimary
                                )
                                state.subscribers.forEach { sub ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = sub.displayName.ifBlank { sub.chatId },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = TextPrimary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = buildString {
                                                    if (sub.username.isNotBlank()) append("@${sub.username} · ")
                                                    append(sub.chatId)
                                                },
                                                fontFamily = MonoFontFamily,
                                                fontSize = 10.5.sp,
                                                color = TextMuted
                                            )
                                        }
                                        IconButton(
                                            onClick = { onRemoveSubscriber(sub.chatId) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "إزالة المشترك",
                                                tint = BearCoral,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (state.telegramStatus.isNotEmpty()) {
                        Text(
                            text = state.telegramStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (state.telegramStatus.contains("✓")) BullGreen else AmberWarn
                        )
                    }

                    Text(
                        text = "الأوامر المدعومة في البوت: /start للاشتراك التلقائي، /stop لإلغاء الاشتراك، /status لعرض السعر وحالة اليوم. يتم فحص الأوامر تلقائياً كل 4 ثوانٍ ما دام التطبيق يعمل على هاتفك (وحفظ القائمة مشفّرة عبر Android Keystore).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                }
            }

            // 6. Honest Backtest Summary («عن الاستراتيجيات — بصراحة»)
            item {
                SettingsCard("عن الاستراتيجيات — بصراحة") {
                    Text(
                        text = "• 👑 Gold Prime: صيد سيولة قمة/قاع + تباعد RSI + فلتر EMA200 + بوابة CVD (1.5R / 2.5R).\n" +
                            "• 🚀 Session ORB: اختراق نطاق لندن (07:00–10:30 UTC) ونيويورك (12:30–16:30 UTC) بجسم شمعة ≥52% (1.5R / 2.5R).\n" +
                            "• ⚡ Trend Pullback: ارتداد إلى EMA21 و VWAP اليومي مع اتجاه 5m/15m/H1 (1.2R / 2.0R).\n" +
                            "• 🌏 Asian Sweep: ضرب قمة/قاع الجلسة الآسيوية داخل الكيل زون ثم العودة داخل النطاق (1.5R / 2.5R).\n" +
                            "• ⚖️ Mean Reversion: تشبع RSI عند حدود بروفايل السيولة (VAH/VAL) في السوق العرضي (1.2R / 2.0R).\n" +
                            "• 🧱 SMC Supply & Demand: كسر هيكل BOS على 5m + منطقة Order Block + لمس دقيق على 1m (1.5R / 3.0R).\n" +
                            "• 🕯️ كنس الفجر: كنس PDH/PDL فجراً + استرداد 5m (أداؤها التاريخي الخام محايد −10.5R على 2015–2025).\n\n" +
                            "ملاحظة صادقة: لا توجد استراتيجية تضمن الربح. استخدم جدول المقارنة والمحلل الذكي المحلي لتجربة الاستراتيجيات على حساب تجريبي (Demo) ثم أبقِ الأفضل أداءً فقط.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        lineHeight = 19.sp
                    )
                }
            }

            // 7. Save Button
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSave(buildDraft()) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("save_settings_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GoldPrimary,
                            contentColor = OnGoldDark
                        )
                    ) {
                        Icon(Icons.Filled.Save, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("حفظ جميع الإعدادات", style = MaterialTheme.typography.titleMedium)
                    }

                    AnimatedVisibility(visible = state.saveBannerMessage.isNotEmpty()) {
                        Surface(
                            color = BullGreen.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, BullGreen.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = state.saveBannerMessage,
                                style = MaterialTheme.typography.labelLarge,
                                color = BullGreen,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(18.dp)) }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NavySurface),
        border = BorderStroke(1.dp, NavyBorder)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = GoldPrimary)
            content()
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OnGoldDark,
                checkedTrackColor = GoldPrimary,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = NavySurfaceElevated
            )
        )
    }
}

@Composable
private fun StrategyToggleRow(
    type: StrategyType,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("toggle_strategy_${type.code.lowercase()}")
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "${type.emoji} ${type.labelAr} — ${type.subtitleAr}",
                style = MaterialTheme.typography.bodyMedium,
                color = if (checked) TextPrimary else TextMuted,
                lineHeight = 20.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OnGoldDark,
                checkedTrackColor = GoldPrimary,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = NavySurfaceElevated
            )
        )
    }
}

@Composable
private fun PresetChip(
    label: String,
    selected: Boolean,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .testTag(tag)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        color = if (selected) GoldPrimary else NavySurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) GoldPrimary else NavyBorder)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) OnGoldDark else TextSecondary,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DarkTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = darkFieldColors(),
        modifier = modifier
    )
}

@Composable
private fun darkFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = GoldPrimary,
    unfocusedBorderColor = NavyBorder,
    focusedLabelColor = GoldPrimary,
    unfocusedLabelColor = TextMuted,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    cursorColor = GoldPrimary,
    focusedContainerColor = ObsidianBg,
    unfocusedContainerColor = ObsidianBg
)
