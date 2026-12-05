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
import com.example.data.Formatters
import com.example.data.ScannerSettings
import com.example.engine.SweepEngine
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

    LaunchedEffect(s.manualPdh, s.manualPdl) {
        if (s.manualPdh == null && s.manualPdl == null) {
            manualPdhText = ""
            manualPdlText = ""
        }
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
                    Text("تردد جلب الأسعار من MQL5 (وضع الأداء الكامل)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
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
                                text = "آخر جلب ناجح من MQL5: $lastOkStr",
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

            // 3. Data Source, Time & Optional Manual PDH/PDL Bootstrap
            item {
                SettingsCard("مصدر الشموع والوقت") {
                    Text(
                        text = "المصدر الوحيد: MQL5 · XAUUSD (حتى 3,200 شمعة 1m محفوظة). يتوقف بناء الشموع تلقائياً أثناء عطلة نهاية الأسبوع (الجمعة 22:00 UTC ← الأحد 22:00 UTC) لحماية قمة وقاع الجمعة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted
                    )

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

                    DarkTextField(
                        value = brokerOffsetText,
                        onValueChange = { brokerOffsetText = it },
                        label = "فرق سعر الوسيط (\$)",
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
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "تسليح فوري لليوم الأول (اختياري)",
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
                        text = "أدخل PDH و PDL لليوم السابق من Exness لتسليح الماسح فوراً دون انتظار 600 شمعة (تُستبدل تلقائياً فور اكتمال يوم كامل من MQL5).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        fontSize = 11.sp
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DarkTextField(
                            value = manualPdhText,
                            onValueChange = { manualPdhText = it },
                            label = "PDH يدوي",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("manual_pdh_input")
                        )
                        DarkTextField(
                            value = manualPdlText,
                            onValueChange = { manualPdlText = it },
                            label = "PDL يدوي",
                            keyboardType = KeyboardType.Decimal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("manual_pdl_input")
                        )
                    }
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

            // 6. Honest Backtest Summary («عن النمط — بصراحة»)
            item {
                SettingsCard("عن النمط — بصراحة") {
                    Text(
                        text = "النمط: كنس قاع/قمة اليوم السابق في نافذة الفجر (00:00–06:00 بتوقيت السيرفر)، ثم أول إغلاق شمعة 5M (تبدأ ≥ 06:00 وتغلق قبل 20:00) يسترد المستوى = إشارة. الوقف خلف الطرف المكنوس ∓ 0.5×ATR(14, M15)، والأهداف 1.5R و 2R. إشارة واحدة في اليوم كحد أقصى بتعريف النمط نفسه.\n\n" +
                            "نتيجة الاختبار التاريخي (Dukascopy H1، 2015–2025، 2,838 يوم): صيغة الزناد هذه أعطت 884 إشارة بمجموع −10.5R — أي حول التعادل وسالبة بعد تكاليف التداول الحقيقية. لم تثبت كقاعدة رابحة قائمة بذاتها.\n\n" +
                            "المثبت إحصائياً فعلاً: ذروة تقلب الذهب 12:00–16:00 UTC (متوسط مدى الساعة 13:00 UTC = \$8.30 مقابل \$2.40 في أهدأ ساعة)، لذلك تُعلَّم إشارات 14:00–18:00 سيرفر بـ «⭐ ذروة».\n\n" +
                            "الخلاصة: هذه الأداة للاختبار الأمامي المنظّم على حساب تجريبي (مع مقارنة BE بعد TP1 وتصدير CSV) — وليست وعداً بأي ربح.",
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
