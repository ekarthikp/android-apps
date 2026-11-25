package com.netwatch.monitor

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        setContent { AppTheme { AppRoot() } }
    }
}

val Teal = Color(0xFF3FD0C9)
val Amber = Color(0xFFFFB547)
val Coral = Color(0xFFFF6B6B)
val Violet = Color(0xFF9D8CFF)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Teal,
        onPrimary = Color(0xFF00201E),
        primaryContainer = Color(0xFF123C44),
        onPrimaryContainer = Color(0xFFBFF5F1),
        secondary = Amber,
        onSecondary = Color(0xFF2B1700),
        secondaryContainer = Color(0xFF1E3446),
        onSecondaryContainer = Color(0xFFD6E6F5),
        tertiary = Violet,
        error = Coral,
        background = Color(0xFF0A141D),
        onBackground = Color(0xFFE3EDF5),
        surface = Color(0xFF0A141D),
        onSurface = Color(0xFFE3EDF5),
        surfaceVariant = Color(0xFF142534),
        onSurfaceVariant = Color(0xFF9FB3C4),
        surfaceContainer = Color(0xFF101F2B),
        surfaceContainerHigh = Color(0xFF142534),
        outline = Color(0xFF3A5266),
        outlineVariant = Color(0xFF22384A),
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

private fun startMonitor(ctx: Context) {
    ctx.startService(Intent(ctx, MonitorVpnService::class.java).setAction(MonitorVpnService.ACTION_START))
}

private fun stopMonitor(ctx: Context) {
    ctx.startService(Intent(ctx, MonitorVpnService::class.java).setAction(MonitorVpnService.ACTION_STOP))
}

@Composable
fun AppRoot(vm: MainViewModel = viewModel()) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val running by vm.running.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val selected by vm.selectedUid.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    // Periodic refresh while the app is visible.
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                vm.refresh()
                delay(3000)
            }
        }
    }
    LaunchedEffect(range, filter, selected) { vm.refresh() }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) startMonitor(ctx)
    }
    val onToggle: () -> Unit = {
        if (running) {
            stopMonitor(ctx)
        } else {
            val consent = VpnService.prepare(ctx)
            if (consent != null) vpnLauncher.launch(consent) else startMonitor(ctx)
        }
    }
    val openUsageSettings: () -> Unit = {
        try {
            ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (e: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    val sel = selected
    if (sel != null) {
        BackHandler { vm.select(null) }
        AppDetailScreen(vm = vm, onBack = { vm.select(null) })
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    label = { Text("Home") },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    label = { Text("Trackers") },
                )
                NavigationBarItem(
                    selected = tab == 2, onClick = { tab = 2 },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                    label = { Text("Apps") },
                )
                NavigationBarItem(
                    selected = tab == 3, onClick = { tab = 3 },
                    icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                    label = { Text("Live") },
                )
                NavigationBarItem(
                    selected = tab == 4, onClick = { tab = 4 },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
        },
    ) { innerPadding ->
        val m = Modifier.padding(innerPadding)
        when (tab) {
            0 -> DashboardScreen(m, vm, running, onToggle, { vm.select(it) }, openUsageSettings)
            1 -> TrackersScreen(m, vm, running, onToggle, { vm.select(it) })
            2 -> AppsScreen(m, vm, { vm.select(it) }, openUsageSettings)
            3 -> LiveScreen(m, vm, running, onToggle)
            else -> SettingsScreen(m, vm, openUsageSettings)
        }
    }
}
