package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.EngineService
import com.example.service.NotificationHelper
import com.example.ui.MainViewModel
import com.example.ui.screens.RadarScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SignalsScreen
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.GoldSweepTheme
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceElevated
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        NotificationHelper.createAllChannels(this)
        EngineService.scheduleWatchdog(this)
        if (EngineService.isEnabled(this) && !EngineService.running) {
            EngineService.start(this, fromBackground = false)
        }

        setContent {
            GoldSweepTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val notifLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission()
                    ) { /* user choice handled gracefully */ }

                    LaunchedEffect(Unit) {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }

                    GoldSweepApp(
                        viewModel = viewModel,
                        onRequestBatteryExemption = ::openBatteryExemption,
                        onOpenBatterySettings = ::openBatterySettings,
                        onOpenAutoStartSettings = ::openAutoStartSettings,
                        onShareFile = ::shareExportFile
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Unconditional restart on resume if enabled and killed by OEM while away
        if (EngineService.isEnabled(this) && !EngineService.running) {
            EngineService.start(this, fromBackground = false)
        }
        viewModel.refreshDiagnostics()
    }

    private fun tryStart(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: Exception) {
        false
    }

    private fun openAppDetails() {
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
        }
        if (!tryStart(i)) {
            Toast.makeText(this, "تعذّر فتح إعدادات التطبيق", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryExemption() {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
            Toast.makeText(this, "إعفاء البطارية مفعّل أصلاً ✓", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        if (!tryStart(i)) openBatterySettings()
    }

    private fun openBatterySettings() {
        if (!tryStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) {
            openAppDetails()
        }
    }

    private fun openAutoStartSettings() {
        val candidates = listOf(
            "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            "com.hihonor.systemmanager" to "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity",
            "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"
        )
        for ((pkg, cls) in candidates) {
            val i = Intent().apply { component = ComponentName(pkg, cls) }
            if (tryStart(i)) return
        }
        Toast.makeText(
            this,
            "افتح من صفحة التطبيق: البطارية ← بلا قيود، وفعّل التشغيل التلقائي إن وُجد",
            Toast.LENGTH_LONG
        ).show()
        openAppDetails()
    }

    private fun shareExportFile(file: File, mime: String) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "سجل إشارات ماسح كنس الذهب")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "مشاركة سجل الإشارات"))
        } catch (e: Exception) {
            Toast.makeText(this, "تعذّرت المشاركة: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun GoldSweepApp(
    viewModel: MainViewModel,
    onRequestBatteryExemption: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onShareFile: (File, String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    if (state.selectedTab != 0) {
        BackHandler { viewModel.selectTab(0) }
    }

    val navItems = listOf(
        Triple("الرادار", Icons.Filled.Radar, Icons.Outlined.Radar),
        Triple("الإشارات", Icons.Filled.ReceiptLong, Icons.Outlined.ReceiptLong),
        Triple("الإعدادات", Icons.Filled.Settings, Icons.Outlined.Settings)
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = ObsidianBg,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = NavySurface,
                        tonalElevation = 0.dp
                    ) {
                        navItems.forEachIndexed { idx, (label, filled, outlined) ->
                            val selected = state.selectedTab == idx
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(idx) },
                                modifier = Modifier.testTag("nav_tab_$idx"),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) filled else outlined,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = GoldPrimary,
                                    selectedTextColor = GoldPrimary,
                                    indicatorColor = NavySurfaceElevated,
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = NavySurface,
                        contentColor = Color.White
                    ) {
                        navItems.forEachIndexed { idx, (label, filled, outlined) ->
                            val selected = state.selectedTab == idx
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(idx) },
                                modifier = Modifier.testTag("nav_rail_$idx"),
                                icon = {
                                    Icon(
                                        imageVector = if (selected) filled else outlined,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = GoldPrimary,
                                    selectedTextColor = GoldPrimary,
                                    indicatorColor = NavySurfaceElevated,
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                )
                            )
                        }
                    }
                }

                when (state.selectedTab) {
                    0 -> RadarScreen(
                        state = state,
                        onRestartEngine = viewModel::restartEngine,
                        onTogglePause = viewModel::togglePause,
                        onSelectTf = viewModel::setChartTf,
                        onToggleExpand = viewModel::toggleChartExpanded,
                        onOpenSettings = { viewModel.selectTab(2) },
                        modifier = Modifier.weight(1f)
                    )
                    1 -> SignalsScreen(
                        state = state,
                        onSelectFilter = viewModel::setSignalFilter,
                        onApplyRecommended = { set ->
                            viewModel.applyRecommendedStrategies(
                                set,
                                "تم تفعيل أفضل ${set.size} استراتيجيات حسب المحلل الذكي ✓"
                            )
                        },
                        onExportCsv = {
                            scope.launch {
                                val f = viewModel.createExportFile(asJson = false)
                                if (f != null) onShareFile(f, "text/csv")
                            }
                        },
                        onExportJson = {
                            scope.launch {
                                val f = viewModel.createExportFile(asJson = true)
                                if (f != null) onShareFile(f, "application/json")
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    else -> SettingsScreen(
                        state = state,
                        onSave = viewModel::saveSettings,
                        onClearManualLevels = viewModel::clearManualPdhPdl,
                        onSyncTelegram = viewModel::syncTelegramChatId,
                        onTestTelegram = viewModel::testTelegram,
                        onRefreshSubscribers = viewModel::refreshSubscribersNow,
                        onRemoveSubscriber = viewModel::removeSubscriber,
                        onRequestBatteryExemption = onRequestBatteryExemption,
                        onOpenBatterySettings = onOpenBatterySettings,
                        onOpenAutoStartSettings = onOpenAutoStartSettings,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
