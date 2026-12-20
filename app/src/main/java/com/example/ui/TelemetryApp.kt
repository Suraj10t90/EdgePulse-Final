package com.example.ui

import android.Manifest
import com.example.telemetry.LiveTelemetryState
import android.content.Context
import android.content.Intent
import android.widget.Toast
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.Stroke.Companion.DefaultMiter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.Session
import com.example.data.TelemetryLog
import com.example.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelemetryApp(viewModel: TelemetryViewModel) {
    val context = LocalContext.current
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val isLogging by viewModel.isSessionLogging.collectAsStateWithLifecycle()
    val sessionLogs by viewModel.sessionLogs.collectAsStateWithLifecycle()
    val allSessionsList by viewModel.allSessions.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val loggingInterval by viewModel.loggingIntervalMs.collectAsStateWithLifecycle()

    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasPhonePermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        )
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        hasLocationPermission = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: hasLocationPermission
        hasPhonePermission = permissions[Manifest.permission.READ_PHONE_STATE] ?: hasPhonePermission
    }

    LaunchedEffect(Unit) {
        if (!hasLocationPermission || !hasPhonePermission) {
            launcher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.READ_PHONE_STATE
                )
            )
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "EdgePulse",
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 21.sp,
                            color = TechWhite
                        )

                        // Connected status capsule label
                        val activeState = liveState
                        val ipText = activeState?.current?.ipAddress ?: "127.0.0.1"
                        Row(
                            modifier = Modifier
                                .background(CardSlate, RoundedCornerShape(100.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(100.dp))
                                .padding(horizontal = 10.dp, vertical = 4.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                        .background(if (activeState != null && activeState.current.connectionType != "None") EmeraldBeam else CoralAlert)
                            )
                            Text(
                                text = ipText,
                                fontSize = 10.sp,
                                color = TechWhite,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SpaceSlateDark,
                    titleContentColor = TechWhite
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = SophisticatedDarkFooter,
                tonalElevation = 8.dp,
                modifier = Modifier.navigationBarsPadding(),
                contentColor = TechWhite
            ) {
                NavigationBarItem(
                    selected = selectedTab == "data",
                    onClick = { viewModel.setTab("data") },
                    icon = { Icon(Icons.Default.Home, contentDescription = "DATA Screen") },
                    label = { Text("DATA", fontWeight = FontWeight.Bold, fontSize = 10.sp) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = SpaceSlateDark,
                        selectedTextColor = SophisticatedLavenderAccent,
                        indicatorColor = SophisticatedLavenderAccent,
                        unselectedIconColor = MutedSlate,
                        unselectedTextColor = MutedSlate
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == "log",
                    onClick = { viewModel.setTab("log") },
                    icon = { Icon(Icons.Default.List, contentDescription = "LOG Screen") },
                    label = { Text("LOGS", fontWeight = FontWeight.Bold, fontSize = 10.sp) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = SpaceSlateDark,
                        selectedTextColor = SophisticatedLavenderAccent,
                        indicatorColor = SophisticatedLavenderAccent,
                        unselectedIconColor = MutedSlate,
                        unselectedTextColor = MutedSlate
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == "config",
                    onClick = { viewModel.setTab("config") },
                    icon = { Icon(Icons.Default.Settings, contentDescription = "CONFIG Screen") },
                    label = { Text("CONFIG", fontWeight = FontWeight.Bold, fontSize = 10.sp) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = SpaceSlateDark,
                        selectedTextColor = SophisticatedLavenderAccent,
                        indicatorColor = SophisticatedLavenderAccent,
                        unselectedIconColor = MutedSlate,
                        unselectedTextColor = MutedSlate
                    )
                )
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(SpaceSlateDark)
                .padding(innerPadding)
        ) {
            // Permission Banner fallback
            if (!hasLocationPermission || !hasPhonePermission) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CoralAlert.copy(alpha = 0.15f))
                        .border(1.dp, CoralAlert.copy(alpha = 0.4f))
                        .clickable {
                            launcher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.READ_PHONE_STATE
                                )
                            )
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Hardware permissions restricted. Tap to authorization locations and telephony parameters.",
                        fontSize = 11.sp,
                        color = CoralAlert,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Global Start/Stop Control Card displayed on top of EVERY screen
            GlobalLoggingControlCard(isLogging, sessionLogs, viewModel)

            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    fadeIn(animationSpec = tween(150)) togetherWith fadeOut(animationSpec = tween(150))
                },
                label = "screen-selector",
                modifier = Modifier.weight(1f)
            ) { target ->
                when (target) {
                    "data" -> DataScreenPanel(liveState, viewModel)
                    "log" -> LogScreenPanel(allSessionsList, viewModel)
                    "config" -> ConfigScreenPanel(loggingInterval, viewModel)
                }
            }
        }
    }
}

@Composable
fun GlobalLoggingControlCard(
    isLogging: Boolean,
    sessionLogs: List<TelemetryLog>,
    viewModel: TelemetryViewModel
) {
    val selectedFormat by viewModel.selectedFormatForNewSession.collectAsStateWithLifecycle()
    var showFormatDropdown by remember { mutableStateOf(false) }
    val formats = listOf("CSV", "JSON", "PDF")

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = SophisticatedDarkFooter),
        border = BorderStroke(1.dp, BorderSlate),
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left segment: Status info
            val latencyIp by viewModel.latencyTargetIp.collectAsStateWithLifecycle()
            val latencyPort by viewModel.latencyTargetPort.collectAsStateWithLifecycle()
            Column {
                Text(
                    text = if (isLogging) "LOGGING SESSION ACTIVE" else "SESSION LOGGER INACTIVE",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isLogging) CoralAlert else MutedSlate,
                    fontFamily = FontFamily.Monospace
                )
                
                Spacer(modifier = Modifier.height(2.dp))
                
                Text(
                    text = if (isLogging) "${sessionLogs.size} logs • Target: $latencyIp:$latencyPort" else "Target: $latencyIp:$latencyPort • $selectedFormat",
                    fontSize = 11.sp,
                    color = TechWhite,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Right segment: Trigger button and configuration selector
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Dropdown to select format for the active logging runs (only if not active logging)
                if (!isLogging) {
                    Box {
                        OutlinedButton(
                            onClick = { showFormatDropdown = true },
                            border = BorderStroke(1.dp, BorderSlate),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(selectedFormat, color = SophisticatedLavenderAccent, fontSize = 11.sp)
                            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = SophisticatedLavenderAccent, modifier = Modifier.size(14.dp))
                        }
                        DropdownMenu(
                            expanded = showFormatDropdown,
                            onDismissRequest = { showFormatDropdown = false },
                            modifier = Modifier.background(CardSlate)
                        ) {
                            formats.forEach { fmt ->
                                DropdownMenuItem(
                                    text = { Text(fmt, color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace) },
                                    onClick = {
                                        viewModel.setFormatForNewSession(fmt)
                                        showFormatDropdown = false
                                    }
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = { viewModel.toggleSessionLogging() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLogging) CoralAlert else SophisticatedLavenderAccent,
                        contentColor = SpaceSlateDark
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.height(38.dp)
                ) {
                    Icon(
                        imageVector = if (isLogging) Icons.Default.Close else Icons.Default.PlayArrow,
                        contentDescription = "Trigger Logging",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isLogging) "STOP" else "START",
                        fontWeight = FontWeight.Black,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

// PANEL 1: DATA SCREEN
@Composable
fun DataScreenPanel(
    liveState: LiveTelemetryState?,
    viewModel: TelemetryViewModel
) {
    val selectedTelemetry by viewModel.selectedTelemetry.collectAsStateWithLifecycle()
    val telemetryOrder by viewModel.telemetryOrder.collectAsStateWithLifecycle()
    var throughputHistory by remember { mutableStateOf(emptyList<Double>()) }
    var snrHistory by remember { mutableStateOf(emptyList<Double>()) }
    var sinrHistory by remember { mutableStateOf(emptyList<Double>()) }
    var rsrpHistory by remember { mutableStateOf(emptyList<Double>()) }
    var ssRsrpHistory by remember { mutableStateOf(emptyList<Double>()) }
    var rsrqHistory by remember { mutableStateOf(emptyList<Double>()) }
    var ssRsrqHistory by remember { mutableStateOf(emptyList<Double>()) }
    var rssiHistory by remember { mutableStateOf(emptyList<Double>()) }
    var pingHistory by remember { mutableStateOf(emptyList<Double>()) }
    var jitterHistory by remember { mutableStateOf(emptyList<Double>()) }
    var rtt95History by remember { mutableStateOf(emptyList<Double>()) }
    var medianRttHistory by remember { mutableStateOf(emptyList<Double>()) }
    var owdHistory by remember { mutableStateOf(emptyList<Double>()) }
    var dlSpeedHistory by remember { mutableStateOf(emptyList<Double>()) }
    var ulSpeedHistory by remember { mutableStateOf(emptyList<Double>()) }
    var frequencyHistory by remember { mutableStateOf(emptyList<Double>()) }
    var bandwidthHistory by remember { mutableStateOf(emptyList<Double>()) }
    var cqiHistory by remember { mutableStateOf(emptyList<Double>()) }
    var asuHistory by remember { mutableStateOf(emptyList<Double>()) }
    var cpuHistory by remember { mutableStateOf(emptyList<Double>()) }
    var gpuHistory by remember { mutableStateOf(emptyList<Double>()) }
    var tempHistory by remember { mutableStateOf(emptyList<Double>()) }
    var batteryHistory by remember { mutableStateOf(emptyList<Double>()) }
    var ramHistory by remember { mutableStateOf(emptyList<Double>()) }
    var storageHistory by remember { mutableStateOf(emptyList<Double>()) }

    LaunchedEffect(liveState) {
        if (liveState != null) {
            val log = liveState.current
            val calcThroughput = log.throughput ?: ((log.dlSpeed ?: 0.0) + (log.ulSpeed ?: 0.0))
            throughputHistory = if (calcThroughput > 0.0) (throughputHistory + calcThroughput).takeLast(25) else emptyList()
            snrHistory = if (log.snr != null) (snrHistory + log.snr).takeLast(25) else emptyList()
            sinrHistory = if (log.sinr != null) (sinrHistory + log.sinr).takeLast(25) else emptyList()
            rsrpHistory = if (log.rsrp != null) (rsrpHistory + log.rsrp).takeLast(25) else emptyList()
            ssRsrpHistory = if (log.ssRsrp != null) (ssRsrpHistory + log.ssRsrp).takeLast(25) else emptyList()
            rsrqHistory = if (log.rsrq != null) (rsrqHistory + log.rsrq).takeLast(25) else emptyList()
            ssRsrqHistory = if (log.ssRsrq != null) (ssRsrqHistory + log.ssRsrq).takeLast(25) else emptyList()
            rssiHistory = if (log.rssi != null) (rssiHistory + log.rssi).takeLast(25) else emptyList()
            pingHistory = if (log.ping != null) (pingHistory + log.ping).takeLast(25) else emptyList()
            jitterHistory = if (log.jitter != null) (jitterHistory + log.jitter).takeLast(25) else emptyList()
            rtt95History = if (log.rtt95 != null) (rtt95History + log.rtt95).takeLast(25) else emptyList()
            medianRttHistory = if (log.medianRtt != null) (medianRttHistory + log.medianRtt).takeLast(25) else emptyList()
            owdHistory = if (log.owd != null) (owdHistory + log.owd).takeLast(25) else emptyList()
            dlSpeedHistory = if (log.dlSpeed != null) (dlSpeedHistory + log.dlSpeed).takeLast(25) else emptyList()
            ulSpeedHistory = if (log.ulSpeed != null) (ulSpeedHistory + log.ulSpeed).takeLast(25) else emptyList()
            frequencyHistory = if (log.frequency != null) (frequencyHistory + log.frequency).takeLast(25) else emptyList()
            bandwidthHistory = if (log.bandwidth != null) (bandwidthHistory + log.bandwidth).takeLast(25) else emptyList()
            cqiHistory = if (log.cqi != null) (cqiHistory + log.cqi.toDouble()).takeLast(25) else emptyList()
            asuHistory = if (log.asu != null) (asuHistory + log.asu.toDouble()).takeLast(25) else emptyList()
            cpuHistory = if (log.cpuUtil != null) (cpuHistory + log.cpuUtil).takeLast(25) else emptyList()
            gpuHistory = if (log.gpuUtil != null) (gpuHistory + log.gpuUtil).takeLast(25) else emptyList()
            tempHistory = if (log.batteryTemp != null) (tempHistory + log.batteryTemp).takeLast(25) else emptyList()
            batteryHistory = if (log.batteryLevel != null) (batteryHistory + log.batteryLevel.toDouble()).takeLast(25) else emptyList()
            ramHistory = if (log.ramUsed != null) (ramHistory + (log.ramUsed.toDouble() / 1024.0)).takeLast(25) else emptyList()
            storageHistory = if (log.storageUsed != null) (storageHistory + (log.storageUsed.toDouble() / 1024.0)).takeLast(25) else emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (liveState == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = SophisticatedLavenderAccent)
                Spacer(modifier = Modifier.height(16.dp))
                Text("Synthesizing primary metrics signals...", color = MutedSlate, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        } else {
            val log = liveState.current

            // 1. TOP CARRIER SUMMARY BADGE - Operator, RAT, Mode, Band
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SophisticatedCardPrimary),
                border = BorderStroke(1.dp, BorderSlate),
                shape = RoundedCornerShape(20.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = log.networkOperator ?: "Quantum Cell",
                            color = TechWhite,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.SansSerif
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(IndigoLaser, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = log.ratType ?: "LTE",
                                    color = ElectricSky,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            if (log.isSa != null) {
                                Box(
                                    modifier = Modifier
                                        .background(BorderSlate, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = if (log.isSa) "SA" else "NSA",
                                        color = TechWhite,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "ACTIVE BAND",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = MutedSlate,
                            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.sp)
                        )
                        Text(
                            text = log.bandNumber ?: "--",
                            color = EmeraldBeam,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            // 2. UNIFIED REORDERABLE TELEMETRY GRID
            val activeCards = mutableListOf<TelemetryDataCardInfo>()
            for (key in telemetryOrder) {
                if (selectedTelemetry.contains(key)) {
                    val displayName = when (key) {
                        "CPU" -> "CPU Utilization"
                        "GPU" -> "GPU Utilization"
                        "Temp" -> "Temperature"
                        else -> key
                    }
                    val displayValue = when (key) {
                        "Throughput" -> if (log.throughput != null) "${String.format(Locale.US, "%.2f", log.throughput)} Mbps" else "NULL"
                        "SNR" -> if (log.snr != null) "${log.snr} dB" else "NULL"
                        "SINR" -> if (log.sinr != null) "${log.sinr} dB" else "NULL"
                        "RSRP" -> if (log.rsrp != null) "${log.rsrp} dBm" else "NULL"
                        "SS-RSRP" -> if (log.ssRsrp != null) "${log.ssRsrp} dBm" else "NULL"
                        "RSRQ" -> if (log.rsrq != null) "${log.rsrq} dB" else "NULL"
                        "SS-RSRQ" -> if (log.ssRsrq != null) "${log.ssRsrq} dB" else "NULL"
                        "RSSI" -> if (log.rssi != null) "${log.rssi} dBm" else "NULL"
                        "Ping" -> if (log.ping != null) "${log.ping} ms" else "NULL"
                        "Jitter" -> if (log.jitter != null) "${log.jitter} ms" else "NULL"
                        "RTT 95%" -> if (log.rtt95 != null) "${log.rtt95} ms" else "NULL"
                        "Median RTT" -> if (log.medianRtt != null) "${log.medianRtt} ms" else "NULL"
                        "OWD" -> if (log.owd != null) "${log.owd} ms" else "NULL"
                        "Probed IP" -> log.probedIp ?: "NULL"
                        "DL Speed" -> if (log.dlSpeed != null) "${String.format(Locale.US, "%.2f", log.dlSpeed)} Mbps" else "NULL"
                        "UL Speed" -> if (log.ulSpeed != null) "${String.format(Locale.US, "%.2f", log.ulSpeed)} Mbps" else "NULL"
                        "SCS" -> log.scs ?: "NULL"
                        "Frequency" -> if (log.frequency != null) "${log.frequency} MHz" else "NULL"
                        "Bandwidth" -> if (log.bandwidth != null) "${log.bandwidth} MHz" else "NULL"
                        "BWP" -> log.bwp ?: "NULL"
                        "CQI" -> if (log.cqi != null) "${log.cqi}" else "NULL"
                        "ASU" -> if (log.asu != null) "${log.asu}" else "NULL"
                        "IP Address" -> log.ipAddress ?: "NULL"
                        "CPU" -> if (log.cpuUtil != null) "${log.cpuUtil} %" else "NULL"
                        "GPU" -> if (log.gpuUtil != null) "${log.gpuUtil} %" else "NULL"
                        "Temp" -> if (log.batteryTemp != null) "${log.batteryTemp} °C" else "NULL"
                        "RAM" -> {
                            if (log.ramUsed != null && log.ramTotal != null) {
                                val usedGB = log.ramUsed / 1024.0
                                val totalGB = log.ramTotal / 1024.0
                                "${String.format(Locale.US, "%.2f", usedGB)}/${String.format(Locale.US, "%.1f", totalGB)} GB"
                            } else "NULL"
                        }
                        "Storage" -> {
                            if (log.storageUsed != null && log.storageTotal != null) {
                                val usedGB = log.storageUsed / 1024.0
                                val totalGB = log.storageTotal / 1024.0
                                "${String.format(Locale.US, "%.1f", usedGB)}/${String.format(Locale.US, "%.1f", totalGB)} GB"
                            } else "NULL"
                        }
                        "Battery" -> if (log.batteryLevel != null) "${log.batteryLevel} %" else "NULL"
                        else -> "NULL"
                    }
                    val history = when (key) {
                        "Throughput" -> if (log.throughput != null) throughputHistory else null
                        "SNR" -> if (log.snr != null) snrHistory else null
                        "SINR" -> if (log.sinr != null) sinrHistory else null
                        "RSRP" -> if (log.rsrp != null) rsrpHistory else null
                        "SS-RSRP" -> if (log.ssRsrp != null) ssRsrpHistory else null
                        "RSRQ" -> if (log.rsrq != null) rsrqHistory else null
                        "SS-RSRQ" -> if (log.ssRsrq != null) ssRsrqHistory else null
                        "RSSI" -> if (log.rssi != null) rssiHistory else null
                        "Ping" -> if (log.ping != null) pingHistory else null
                        "Jitter" -> if (log.jitter != null) jitterHistory else null
                        "RTT 95%" -> if (log.rtt95 != null) rtt95History else null
                        "Median RTT" -> if (log.medianRtt != null) medianRttHistory else null
                        "OWD" -> if (log.owd != null) owdHistory else null
                        "DL Speed" -> if (log.dlSpeed != null) dlSpeedHistory else null
                        "UL Speed" -> if (log.ulSpeed != null) ulSpeedHistory else null
                        "Frequency" -> if (log.frequency != null) frequencyHistory else null
                        "Bandwidth" -> if (log.bandwidth != null) bandwidthHistory else null
                        "CQI" -> if (log.cqi != null) cqiHistory else null
                        "ASU" -> if (log.asu != null) asuHistory else null
                        "CPU" -> if (log.cpuUtil != null) cpuHistory else null
                        "GPU" -> if (log.gpuUtil != null) gpuHistory else null
                        "Temp" -> if (log.batteryTemp != null) tempHistory else null
                        "Battery" -> if (log.batteryLevel != null) batteryHistory else null
                        "RAM" -> if (log.ramUsed != null) ramHistory else null
                        "Storage" -> if (log.storageUsed != null) storageHistory else null
                        else -> null
                    }
                    val lineColor = when (key) {
                        "Throughput" -> SophisticatedLavenderAccent
                        "SNR", "SINR", "RSRP", "SS-RSRP", "Frequency", "Bandwidth", "CQI", "ASU", "Battery", "RAM", "Storage" -> EmeraldBeam
                        "RSRQ", "SS-RSRQ", "RSSI" -> CoralAlert
                        "Ping", "Jitter", "RTT 95%", "Median RTT", "OWD" -> ElectricSky
                        "DL Speed", "UL Speed" -> OrangeBeam
                        "CPU", "GPU" -> RedPinkAccent
                        "Temp" -> SophisticatedLavenderAccent
                        else -> EmeraldBeam
                    }
                    activeCards.add(TelemetryDataCardInfo(key, displayName, displayValue, history, lineColor))
                }
            }

            if (activeCards.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No metrics active. Configure selections in CONFIG tab.", color = MutedSlate, fontSize = 11.sp, textAlign = TextAlign.Center)
                }
            } else {
                ReorderableTelemetryGrid(
                    cards = activeCards,
                    onOrderChanged = { newOrder ->
                        viewModel.updateTelemetryOrder(newOrder)
                    },
                    onResetOrder = {
                        viewModel.resetTelemetryOrder()
                    }
                )
            }
        }
    }
}

@Composable
fun GripHandleIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(10.dp, 6.dp)) {
        val barHeight = 1.2.dp.toPx()
        val spacing = 2.2.dp.toPx()
        val cornerRadius = CornerRadius(0.8.dp.toPx(), 0.8.dp.toPx())
        // Top bar
        drawRoundRect(
            color = tint,
            topLeft = Offset(0f, 0f),
            size = Size(size.width, barHeight),
            cornerRadius = cornerRadius
        )
        // Bottom bar
        drawRoundRect(
            color = tint,
            topLeft = Offset(0f, barHeight + spacing),
            size = Size(size.width, barHeight),
            cornerRadius = cornerRadius
        )
    }
}

@Composable
fun ReorderableTelemetryGrid(
    cards: List<TelemetryDataCardInfo>,
    onOrderChanged: (List<String>) -> Unit,
    onResetOrder: () -> Unit,
    modifier: Modifier = Modifier
) {
    var orderedKeys by remember(cards) {
        mutableStateOf(cards.map { it.key })
    }

    LaunchedEffect(cards) {
        val currentSelected = cards.map { it.key }
        val filtered = orderedKeys.filter { currentSelected.contains(it) }
        val added = currentSelected.filter { !filtered.contains(it) }
        orderedKeys = filtered + added
    }

    var draggedKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var initialSlotIndex by remember { mutableIntStateOf(0) }
    var baseOrderBeforeDrag by remember { mutableStateOf<List<String>>(emptyList()) }

    var settlingKey by remember { mutableStateOf<String?>(null) }
    val settleAnimOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val coroutineScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val cardsByKey = remember(cards) { cards.associateBy { it.key } }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Reorder Header & Hint Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GripHandleIcon(
                    tint = ElectricSky,
                    modifier = Modifier.padding(end = 2.dp)
                )
                Text(
                    text = "HOLD & DRAG TO REARRANGE",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MutedSlate,
                    fontFamily = FontFamily.Monospace,
                    style = androidx.compose.ui.text.TextStyle(letterSpacing = 0.8.sp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple()
                    ) {
                        onResetOrder()
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reset order",
                    tint = SophisticatedLavenderAccent,
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    text = "RESET ORDER",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = SophisticatedLavenderAccent,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        // Adaptive Spring-Animated Absolute Grid
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth()
        ) {
            val numCols = if (maxWidth > 600.dp) 3 else 2
            val spacingDp = 8.dp
            val cardHeightDp = 104.dp
            val spacingPx = with(density) { spacingDp.toPx() }
            val cardHeightPx = with(density) { cardHeightDp.toPx() }
            val containerWidthPx = constraints.maxWidth.toFloat()
            val colWidthPx = (containerWidthPx - (numCols - 1) * spacingPx) / numCols
            val itemWidthDp = with(density) { colWidthPx.toDp() }

            val totalItems = orderedKeys.size
            val totalRows = (totalItems + numCols - 1) / numCols
            val totalHeightDp = (totalRows * 104).dp + ((totalRows - 1).coerceAtLeast(0) * 8).dp

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(totalHeightDp)
            ) {
                orderedKeys.forEach { key ->
                    val card = cardsByKey[key] ?: return@forEach
                    val currentIndex = orderedKeys.indexOf(key)
                    val targetCol = currentIndex % numCols
                    val targetRow = currentIndex / numCols
                    val targetX = targetCol * (colWidthPx + spacingPx)
                    val targetY = targetRow * (cardHeightPx + spacingPx)

                    val isDragging = draggedKey == key
                    val isSettling = settlingKey == key

                    // Spring animation for smooth slot shifts
                    val animatedSlotOffset by animateIntOffsetAsState(
                        targetValue = IntOffset(targetX.roundToInt(), targetY.roundToInt()),
                        animationSpec = spring(
                            dampingRatio = 0.88f,
                            stiffness = 850f
                        ),
                        label = "slot_anim_$key"
                    )

                    // Card scale & elevation
                    val scale by animateFloatAsState(
                        targetValue = if (isDragging) 1.06f else 1.0f,
                        animationSpec = spring(
                            dampingRatio = 0.75f,
                            stiffness = 600f
                        ),
                        label = "scale_$key"
                    )
                    val shadowElevation by animateDpAsState(
                        targetValue = if (isDragging) 20.dp else 0.dp,
                        animationSpec = spring(
                            dampingRatio = 0.85f,
                            stiffness = 600f
                        ),
                        label = "shadow_$key"
                    )

                    val initialCol = initialSlotIndex % numCols
                    val initialRow = initialSlotIndex / numCols
                    val initialX = initialCol * (colWidthPx + spacingPx)
                    val initialY = initialRow * (cardHeightPx + spacingPx)

                    val currentOffset = when {
                        isDragging -> IntOffset(
                            (initialX + dragOffset.x).roundToInt(),
                            (initialY + dragOffset.y).roundToInt()
                        )
                        isSettling -> IntOffset(
                            (targetX + settleAnimOffset.value.x).roundToInt(),
                            (targetY + settleAnimOffset.value.y).roundToInt()
                        )
                        else -> animatedSlotOffset
                    }

                    Box(
                        modifier = Modifier
                            .size(itemWidthDp, cardHeightDp)
                            .offset { currentOffset }
                            .zIndex(if (isDragging) 100f else if (isSettling) 50f else 1f)
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                this.shadowElevation = shadowElevation.toPx()
                                shape = RoundedCornerShape(12.dp)
                                clip = false
                            }
                            .pointerInput(key) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggedKey = key
                                        initialSlotIndex = orderedKeys.indexOf(key)
                                        baseOrderBeforeDrag = orderedKeys.toList()
                                        dragOffset = Offset.Zero
                                        // Haptic Event 1: When lifted
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragOffset += dragAmount

                                        val currentCenterX = initialX + dragOffset.x + colWidthPx / 2f
                                        val currentCenterY = initialY + dragOffset.y + cardHeightPx / 2f

                                        // Find closest slot center instantly for effortless, immediate swapping
                                        var bestIdx = initialSlotIndex
                                        var bestDistSq = Float.MAX_VALUE
                                        for (i in 0 until totalItems) {
                                            val sCol = i % numCols
                                            val sRow = i / numCols
                                            val slotCx = sCol * (colWidthPx + spacingPx) + colWidthPx / 2f
                                            val slotCy = sRow * (cardHeightPx + spacingPx) + cardHeightPx / 2f
                                            val dx = currentCenterX - slotCx
                                            val dy = currentCenterY - slotCy
                                            val distSq = dx * dx + dy * dy
                                            if (distSq < bestDistSq) {
                                                bestDistSq = distSq
                                                bestIdx = i
                                            }
                                        }
                                        val hoverIdx = bestIdx

                                        // Pairwise direct swap: t1 is lifted from initial slot, when hovering over t2 at hoverIdx,
                                        // t2 moves to initial slot and t1 is placed at hoverIdx.
                                        if (baseOrderBeforeDrag.isNotEmpty()) {
                                            if (hoverIdx == initialSlotIndex) {
                                                if (orderedKeys != baseOrderBeforeDrag) {
                                                    orderedKeys = baseOrderBeforeDrag
                                                }
                                            } else if (hoverIdx in baseOrderBeforeDrag.indices && initialSlotIndex in baseOrderBeforeDrag.indices) {
                                                val swapped = baseOrderBeforeDrag.toMutableList()
                                                val t1 = baseOrderBeforeDrag[initialSlotIndex]
                                                val t2 = baseOrderBeforeDrag[hoverIdx]
                                                swapped[initialSlotIndex] = t2
                                                swapped[hoverIdx] = t1
                                                if (orderedKeys != swapped) {
                                                    orderedKeys = swapped
                                                }
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        val currentDragKey = key
                                        val finalOrder = orderedKeys.toList()
                                        val finalIdx = finalOrder.indexOf(currentDragKey)
                                        val finalTargetX = (finalIdx % numCols) * (colWidthPx + spacingPx)
                                        val finalTargetY = (finalIdx / numCols) * (cardHeightPx + spacingPx)
                                        val currentVisualX = initialX + dragOffset.x
                                        val currentVisualY = initialY + dragOffset.y
                                        val settleDelta = Offset(currentVisualX - finalTargetX, currentVisualY - finalTargetY)

                                        draggedKey = null
                                        dragOffset = Offset.Zero
                                        baseOrderBeforeDrag = emptyList()

                                        // Haptic Event 2: When placed
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)

                                        coroutineScope.launch {
                                            settlingKey = currentDragKey
                                            settleAnimOffset.snapTo(settleDelta)
                                            settleAnimOffset.animateTo(
                                                targetValue = Offset.Zero,
                                                animationSpec = spring(
                                                    dampingRatio = 0.85f,
                                                    stiffness = 700f
                                                )
                                            )
                                            settlingKey = null
                                            onOrderChanged(finalOrder)
                                        }
                                    },
                                    onDragCancel = {
                                        if (baseOrderBeforeDrag.isNotEmpty()) {
                                            orderedKeys = baseOrderBeforeDrag
                                        }
                                        draggedKey = null
                                        dragOffset = Offset.Zero
                                        baseOrderBeforeDrag = emptyList()
                                    }
                                )
                            }
                    ) {
                        TelemetryCard(
                            label = card.displayName,
                            value = card.displayValue,
                            history = card.history,
                            lineColor = card.lineColor,
                            isDragging = isDragging || isSettling,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
    }
}

// Colors helper for charts
val OrangeBeam = Color(0xFFFF9F43)
val RedPinkAccent = Color(0xFFFF6B6B)

// Layout details helper to compute UI Grid items
data class TelemetryDataCardInfo(
    val key: String,
    val displayName: String,
    val displayValue: String,
    val history: List<Double>?,
    val lineColor: Color
)

@Composable
fun TelemetryCard(
    label: String,
    value: String,
    history: List<Double>?,
    lineColor: Color,
    isDragging: Boolean = false,
    modifier: Modifier = Modifier
) {
    val hasPlot = history != null && history.isNotEmpty()
    Card(
        modifier = modifier.height(104.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isDragging) SophisticatedCardPrimary else CardSlate
        ),
        border = BorderStroke(
            width = if (isDragging) 1.5.dp else 1.dp,
            color = if (isDragging) SophisticatedLavenderAccent else BorderSlate
        ),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Header Row: Grip Handle, Label & Value
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    GripHandleIcon(
                        tint = if (isDragging) SophisticatedLavenderAccent else MutedSlate.copy(alpha = 0.5f),
                        modifier = Modifier.padding(end = 4.dp)
                    )
                    Text(
                        text = label.uppercase(),
                        style = androidx.compose.ui.text.TextStyle(
                            color = if (isDragging) TechWhite else MutedSlate,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = value,
                    color = TechWhite,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Plot or space
            if (hasPlot) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .padding(top = 4.dp)
                ) {
                    MiniTransparentPlot(data = history!!, lineColor = lineColor)
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun MiniTransparentPlot(
    data: List<Double>,
    lineColor: Color
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val width = size.width
        val height = size.height

        if (data.size > 1) {
            val maxVal = (data.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
            val minVal = data.minOrNull() ?: 0.0
            val deltaVal = (maxVal - minVal).coerceAtLeast(0.0001)

            val dx = width / (data.size - 1)
            val points = mutableListOf<Offset>()

            for (i in data.indices) {
                val x = i * dx
                val fraction = (data[i] - minVal) / deltaVal
                val y = (height - (fraction * height)).toFloat().coerceIn(0f, height)
                points.add(Offset(x, y))
            }

            // Gradient Area Path under the curve
            val fillPath = Path().apply {
                moveTo(points[0].x, height)
                for (p in points) {
                    lineTo(p.x, p.y)
                }
                lineTo(points.last().x, height)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.15f), Color.Transparent),
                    startY = 0f,
                    endY = height
                )
            )

            // Smooth Line Path
            val strokePath = Path().apply {
                moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) {
                    lineTo(points[i].x, points[i].y)
                }
            }
            drawPath(
                path = strokePath,
                color = lineColor,
                style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

// PANEL 2: LOG SCREEN
@Composable
fun LogScreenPanel(
    sessions: List<Session>,
    viewModel: TelemetryViewModel
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val deviceId by viewModel.deviceIdentifier.collectAsStateWithLifecycle()
    val ftpServerIp by viewModel.ftpServerIp.collectAsStateWithLifecycle()
    val ftpServerPort by viewModel.ftpServerPort.collectAsStateWithLifecycle()
    val ftpUsername by viewModel.ftpUsername.collectAsStateWithLifecycle()
    val ftpPassword by viewModel.ftpPassword.collectAsStateWithLifecycle()
    val ftpHostIdentifier by viewModel.ftpHostIdentifier.collectAsStateWithLifecycle()
    val ftpUploadLimitN by viewModel.ftpUploadLimitN.collectAsStateWithLifecycle()
    val ftpAutoUpload by viewModel.ftpAutoUpload.collectAsStateWithLifecycle()

    val serverLogs by com.example.telemetry.EmbeddedHttpServer.accessLogs.collectAsStateWithLifecycle()
    val ftpLogs by com.example.telemetry.FtpTransmissionManager.ftpLogs.collectAsStateWithLifecycle()

    var renamingSessionTarget by remember { mutableStateOf<Session?>(null) }

    if (renamingSessionTarget != null) {
        RenameSessionDialog(
            initialName = renamingSessionTarget!!.sessionName,
            onRename = { 
                viewModel.renameSession(renamingSessionTarget!!.id, it)
                renamingSessionTarget = null
            },
            onDismiss = { renamingSessionTarget = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // A. AUTOMATIC REMOTE FTP TRANSMISSION CONFIGURATION
        Text(
            text = "AUTOMATIC REMOTE FTP TRANSMISSION",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricSky,
            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardSlate),
            border = BorderStroke(1.dp, BorderSlate),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Configures dynamic, unencrypted background logging sync to your organization's remote FTP host server with zero latency.",
                    fontSize = 11.sp,
                    color = MutedSlate
                )

                var deviceIdInput by remember(deviceId) { mutableStateOf(deviceId) }
                var ftpIpInput by remember(ftpServerIp) { mutableStateOf(ftpServerIp) }
                var ftpPortInput by remember(ftpServerPort) { mutableStateOf(ftpServerPort.toString()) }
                var ftpUsernameInput by remember(ftpUsername) { mutableStateOf(ftpUsername) }
                var ftpPasswordInput by remember(ftpPassword) { mutableStateOf(ftpPassword) }
                var ftpHostIdInput by remember(ftpHostIdentifier) { mutableStateOf(ftpHostIdentifier) }
                var ftpLimitInput by remember(ftpUploadLimitN) { mutableStateOf(ftpUploadLimitN.toString()) }

                OutlinedTextField(
                    value = deviceIdInput,
                    onValueChange = { deviceIdInput = it },
                    label = { Text("Device Identifier (Self ID)", color = MutedSlate, fontSize = 11.sp) },
                    textStyle = LocalTextStyle.current.copy(color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricSky,
                        unfocusedBorderColor = BorderSlate,
                        focusedLabelColor = ElectricSky,
                        cursorColor = ElectricSky
                    ),
                    shape = RoundedCornerShape(10.dp)
                )

                OutlinedTextField(
                    value = ftpIpInput,
                    onValueChange = { ftpIpInput = it },
                    label = { Text("FTP Server Host IP / Domain", color = MutedSlate, fontSize = 11.sp) },
                    textStyle = LocalTextStyle.current.copy(color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricSky,
                        unfocusedBorderColor = BorderSlate,
                        focusedLabelColor = ElectricSky,
                        cursorColor = ElectricSky
                    ),
                    shape = RoundedCornerShape(10.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = ftpPortInput,
                        onValueChange = { ftpPortInput = it },
                        label = { Text("FTP Port", color = MutedSlate, fontSize = 10.sp) },
                        textStyle = LocalTextStyle.current.copy(color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricSky,
                            unfocusedBorderColor = BorderSlate,
                            focusedLabelColor = ElectricSky,
                            cursorColor = ElectricSky
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    OutlinedTextField(
                        value = ftpUsernameInput,
                        onValueChange = { ftpUsernameInput = it },
                        label = { Text("FTP Username", color = MutedSlate, fontSize = 10.sp) },
                        textStyle = LocalTextStyle.current.copy(color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1.5f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricSky,
                            unfocusedBorderColor = BorderSlate,
                            focusedLabelColor = ElectricSky,
                            cursorColor = ElectricSky
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = ftpPasswordInput,
                        onValueChange = { ftpPasswordInput = it },
                        label = { Text("FTP Password", color = MutedSlate, fontSize = 10.sp) },
                        textStyle = LocalTextStyle.current.copy(color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1.2f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricSky,
                            unfocusedBorderColor = BorderSlate,
                            focusedLabelColor = ElectricSky,
                            cursorColor = ElectricSky
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    OutlinedTextField(
                        value = ftpHostIdInput,
                        onValueChange = { ftpHostIdInput = it },
                        label = { Text("Target Host ID", color = MutedSlate, fontSize = 10.sp) },
                        textStyle = LocalTextStyle.current.copy(color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1.3f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricSky,
                            unfocusedBorderColor = BorderSlate,
                            focusedLabelColor = ElectricSky,
                            cursorColor = ElectricSky
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Upload on Logs Update", fontSize = 12.sp, color = TechWhite, fontWeight = FontWeight.Bold)
                        Text("Triggers background FTP upload immediately as data is appended", fontSize = 10.sp, color = MutedSlate)
                    }
                    Switch(
                        checked = ftpAutoUpload,
                        onCheckedChange = { viewModel.setFtpAutoUpload(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SophisticatedLavenderAccent,
                            checkedTrackColor = IndigoLaser,
                            uncheckedThumbColor = MutedSlate,
                            uncheckedTrackColor = SpaceSlateDark
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = ftpLimitInput,
                        onValueChange = { ftpLimitInput = it },
                        label = { Text("Log limit count (n)", color = MutedSlate, fontSize = 10.sp) },
                        textStyle = LocalTextStyle.current.copy(color = TechWhite, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricSky,
                            unfocusedBorderColor = BorderSlate,
                            focusedLabelColor = ElectricSky,
                            cursorColor = ElectricSky
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Button(
                        onClick = {
                            val portInt = ftpPortInput.toIntOrNull() ?: 21
                            val limitInt = ftpLimitInput.toIntOrNull() ?: 50
                            viewModel.setDeviceIdentifier(deviceIdInput)
                            viewModel.setFtpServerIp(ftpIpInput)
                            viewModel.setFtpServerPort(portInt)
                            viewModel.setFtpUsername(ftpUsernameInput)
                            viewModel.setFtpPassword(ftpPasswordInput)
                            viewModel.setFtpHostIdentifier(ftpHostIdInput)
                            viewModel.setFtpUploadLimitN(limitInt)
                            android.widget.Toast.makeText(context, "FTP Configurations applied successfully!", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SophisticatedLavenderAccent, contentColor = SpaceSlateDark),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1.8f).height(44.dp)
                    ) {
                        Text("SAVE & BIND", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            com.example.telemetry.FtpTransmissionManager.uploadLatestLogs(context, force = true)
                            android.widget.Toast.makeText(context, "FTP Upload action initiated...", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = IndigoLaser, contentColor = SophisticatedLavenderAccent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1.5f).height(38.dp)
                    ) {
                        Text("TRANSMIT TELEMETRY NOW", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }

                    Button(
                        onClick = {
                            com.example.telemetry.FtpTransmissionManager.clearLogs()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SpaceSlateDark, contentColor = SophisticatedLavenderAccent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.border(1.dp, BorderSlate, RoundedCornerShape(10.dp)).height(38.dp)
                    ) {
                        Text("CLEAR CONSOLE", fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }

        // B. REAL-TIME HTTP SERVER METRIC REQUEST ACCESS MONITOR
        Text(
            text = "FAST EMBEDDED HTTP SERVER ACTIVE ACCESS LOG",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricSky,
            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF151419)),
            border = BorderStroke(1.dp, BorderSlate),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (serverLogs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No active GET queries processed yet. (Server listening on :8080)",
                            color = MutedSlate,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 140.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        serverLogs.forEach { logLine ->
                            val timeLabel = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(logLine.timestamp))
                            val displayText = "[$timeLabel] Host \"${logLine.hostId}\" (${logLine.clientIp}) -> GET ${logLine.requestedN} logs. Status: ${logLine.status} (${logLine.details})"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color(0xFF201E26), RoundedCornerShape(6.dp))
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = displayText,
                                    color = Color(0xFF34D399),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // C. REMOTE FTP TRANSMISSION SESSION CONSOLE
        Text(
            text = "REMOTE FTP TRANSMISSION SESSION CONSOLE",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricSky,
            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color.Black),
            border = BorderStroke(1.dp, Color(0xFF4B5563)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (ftpLogs.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(65.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "[FTP console idle. Save/bind parameters or start dynamic streaming to prompt remote transmissions]",
                            color = Color.LightGray.copy(alpha = 0.6f),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ftpLogs.forEach { logLine ->
                            Text(
                                text = logLine,
                                color = if (logLine.contains("Error") || logLine.contains("Den") || logLine.contains("Fail")) RedPinkAccent else Color(0xFFA7F3D0),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // B. SESSION ARCHIVE LIST
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LOGGED JOURNAL ARCHIVE",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = ElectricSky,
                style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
            )
            if (sessions.isNotEmpty()) {
                TextButton(
                    onClick = { viewModel.clearAllSessions() },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("Clear All", color = CoralAlert, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (sessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = MutedSlate.copy(alpha = 0.5f), modifier = Modifier.size(32.dp))
                    Text("No completed session logs registered yet.", color = MutedSlate, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                sessions.forEach { sess ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = CardSlate),
                        border = BorderStroke(1.dp, BorderSlate),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Top Row: Renamable Name & Metadata Detail Labels
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.clickable { renamingSessionTarget = sess }
                                    ) {
                                        Text(
                                            text = sess.sessionName,
                                            color = TechWhite,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Icon(Icons.Default.Edit, contentDescription = "Rename", tint = MutedSlate, modifier = Modifier.size(12.dp))
                                    }

                                    // Action controls row (Save As, Download, Upload, Delete)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // "Save As" (Share Sheet)
                                        Box(
                                            modifier = Modifier
                                                .background(SpaceSlateDark, RoundedCornerShape(8.dp))
                                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                                .clickable { viewModel.saveSessionFile(sess, isDirectDownload = false) }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text("SHARE", color = SophisticatedLavenderAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        }

                                        // "DOWN" (Download to folder)
                                        Box(
                                            modifier = Modifier
                                                .background(SpaceSlateDark, RoundedCornerShape(8.dp))
                                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                                .clickable { viewModel.saveSessionFile(sess, isDirectDownload = true) }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text("DEVICE", color = ElectricSky, fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        }

                                        // Delete
                                        Box(
                                            modifier = Modifier
                                                .background(SpaceSlateDark, RoundedCornerShape(8.dp))
                                                .border(1.dp, CoralAlert.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                                .clickable { viewModel.deleteSession(sess.id) }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text("DROP", color = CoralAlert, fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                // Dynamic detail pills row: format, size, date, time, duration
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val pillText = "${sess.formattedSize} • ${sess.fileFormat} • ${sess.durationSeconds}s • ${sess.date} ${sess.time}"
                                    Text(
                                        text = pillText,
                                        fontSize = 10.sp,
                                        color = MutedSlate,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// PANEL 3: CONFIG SCREEN
@Composable
fun ConfigScreenPanel(
    intervalMs: Long,
    viewModel: TelemetryViewModel
) {
    val selectedTelemetry by viewModel.selectedTelemetry.collectAsStateWithLifecycle()
    val customTemplatesMap by viewModel.customTemplates.collectAsStateWithLifecycle()
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showCreateTemplateDialog by remember { mutableStateOf(false) }
    var infoTargetMetric by remember { mutableStateOf<Pair<String, String>?>(null) }

    if (showCreateTemplateDialog) {
        CreateTemplateDialog(
            onSave = {
                viewModel.createTemplate(it)
                showCreateTemplateDialog = false
            },
            onDismiss = { showCreateTemplateDialog = false }
        )
    }

    if (infoTargetMetric != null) {
        InfoDialog(
            metricName = infoTargetMetric!!.first,
            definition = infoTargetMetric!!.second,
            onDismiss = { infoTargetMetric = null }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 0. LATENCY & N6 SERVER TARGET PROBE CONFIGURATION
        Text(
            text = "LATENCY & N6 SERVER PROBE TARGET",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricSky,
            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
        )

        val latencyTargetIp by viewModel.latencyTargetIp.collectAsStateWithLifecycle()
        val latencyTargetPort by viewModel.latencyTargetPort.collectAsStateWithLifecycle()
        val latencyTimeoutMs by viewModel.latencyTimeoutMs.collectAsStateWithLifecycle()
        val latencyProbeMode by viewModel.latencyProbeMode.collectAsStateWithLifecycle()

        var ipInput by remember(latencyTargetIp) { mutableStateOf(latencyTargetIp) }
        var portInput by remember(latencyTargetPort) { mutableStateOf(latencyTargetPort.toString()) }
        var selectedTimeout by remember(latencyTimeoutMs) { mutableStateOf(latencyTimeoutMs) }
        var selectedMode by remember(latencyProbeMode) { mutableStateOf(latencyProbeMode) }
        var testResultBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
        var isTestingProbe by remember { mutableStateOf(false) }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardSlate),
            border = BorderStroke(1.dp, BorderSlate),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Configure specific N6 UPF / packet core test server IP and port for user-plane latency benchmarking against Wireshark.",
                    fontSize = 11.sp,
                    color = MutedSlate
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = ipInput,
                        onValueChange = { ipInput = it },
                        label = { Text("Target IP / Hostname", fontSize = 11.sp, color = MutedSlate) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SophisticatedLavenderAccent,
                            unfocusedBorderColor = BorderSlate,
                            focusedTextColor = TechWhite,
                            unfocusedTextColor = TechWhite,
                            cursorColor = SophisticatedLavenderAccent
                        ),
                        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        modifier = Modifier.weight(2f)
                    )

                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Port", fontSize = 11.sp, color = MutedSlate) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SophisticatedLavenderAccent,
                            unfocusedBorderColor = BorderSlate,
                            focusedTextColor = TechWhite,
                            unfocusedTextColor = TechWhite,
                            cursorColor = SophisticatedLavenderAccent
                        ),
                        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        modifier = Modifier.weight(1f)
                    )
                }

                Text("Measurement Protocol:", fontSize = 11.sp, color = MutedSlate)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val modes = listOf("TCP_SYN" to "TCP Handshake (SYN-ACK)", "ICMP" to "ICMP Echo (Ping)")
                    modes.forEach { (modeKey, modeLabel) ->
                        val selected = selectedMode == modeKey
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (selected) IndigoLaser else Color(0xFF25232A), RoundedCornerShape(8.dp))
                                .border(1.dp, if (selected) SophisticatedLavenderAccent else BorderSlate, RoundedCornerShape(8.dp))
                                .clickable { selectedMode = modeKey }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = modeLabel,
                                color = if (selected) SophisticatedLavenderAccent else TechWhite,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                Text("Quick N6 & Benchmark Presets:", fontSize = 11.sp, color = MutedSlate)
                val presets = listOf(
                    "N6 UPF (8080)" to ("" to 8080),
                    "iPerf3 N6 (5201)" to ("" to 5201),
                    "HTTP (80)" to ("" to 80),
                    "HTTPS (443)" to ("" to 443),
                    "Cloudflare (1.1.1.1:53)" to ("1.1.1.1" to 53),
                    "Google (8.8.8.8:53)" to ("8.8.8.8" to 53)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { (label, target) ->
                        Box(
                            modifier = Modifier
                                .background(Color(0xFF25232A), RoundedCornerShape(8.dp))
                                .border(1.dp, BorderSlate, RoundedCornerShape(8.dp))
                                .clickable {
                                    if (target.first.isNotEmpty()) ipInput = target.first
                                    portInput = target.second.toString()
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = ElectricSky, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }

                Text("Socket Timeout:", fontSize = 11.sp, color = MutedSlate)
                val timeouts = listOf("250ms" to 250, "500ms" to 500, "1s" to 1000, "2s" to 2000, "5s" to 5000)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    timeouts.forEach { (label, value) ->
                        val active = selectedTimeout == value
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (active) IndigoLaser else Color(0xFF25232A), RoundedCornerShape(8.dp))
                                .border(1.dp, if (active) SophisticatedLavenderAccent else BorderSlate, RoundedCornerShape(8.dp))
                                .clickable { selectedTimeout = value }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (active) SophisticatedLavenderAccent else TechWhite, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                val hasUnsavedTargetChanges =
                    ipInput.trim() != latencyTargetIp ||
                    (portInput.toIntOrNull() ?: latencyTargetPort) != latencyTargetPort ||
                    selectedTimeout != latencyTimeoutMs ||
                    selectedMode != latencyProbeMode

                if (hasUnsavedTargetChanges) {
                    Text(
                        text = "• Unsaved changes (Active: $latencyTargetIp:$latencyTargetPort • $latencyProbeMode). Tap SAVE & APPLY.",
                        fontSize = 10.sp,
                        color = OrangeBeam,
                        fontFamily = FontFamily.Monospace
                    )
                }

                if (testResultBanner != null) {
                    val (isSuccess, msg) = testResultBanner!!
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isSuccess) EmeraldBeam.copy(alpha = 0.15f) else CoralAlert.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                            .border(1.dp, if (isSuccess) EmeraldBeam else CoralAlert, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = msg,
                            color = if (isSuccess) EmeraldBeam else CoralAlert,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            isTestingProbe = true
                            testResultBanner = null
                            val portInt = portInput.toIntOrNull() ?: 53
                            viewModel.testLatencyProbe(ipInput, portInt, selectedTimeout, selectedMode) { rtt, status ->
                                isTestingProbe = false
                                if (rtt != null) {
                                    testResultBanner = Pair(true, "✓ ${String.format(Locale.US, "%.2f", rtt)} ms (Round-trip to $status)")
                                } else {
                                    val hint = if (selectedMode == "TCP_SYN" && status.contains("Timeout", ignoreCase = true)) {
                                        " — ensure firewall allows/responds on port $portInt or use ICMP."
                                    } else ""
                                    testResultBanner = Pair(false, "✗ Failed: $status$hint")
                                }
                            }
                        },
                        enabled = !isTestingProbe,
                        colors = ButtonDefaults.buttonColors(containerColor = IndigoLaser, contentColor = SophisticatedLavenderAccent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).height(40.dp)
                    ) {
                        if (isTestingProbe) {
                            CircularProgressIndicator(color = SophisticatedLavenderAccent, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("PROBING...", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("TEST PROBE", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Button(
                        onClick = {
                            val portInt = portInput.toIntOrNull() ?: 53
                            viewModel.updateLatencyTarget(ipInput, portInt, selectedTimeout, selectedMode)
                            android.widget.Toast.makeText(context, "Latency target applied: $ipInput:$portInt", android.widget.Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = SophisticatedLavenderAccent, contentColor = SpaceSlateDark),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).height(40.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("SAVE & APPLY", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // A. SAMPLING RATE CONFIGS
        Text(
            text = "SAMPLING DISPATCH INTERVAL",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricSky,
            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardSlate),
            border = BorderStroke(1.dp, BorderSlate),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Select polling telemetry capture rate:", fontSize = 11.sp, color = MutedSlate)
                
                // Horizontal scrollable flow of interval rate selections
                val intervals = listOf(
                    0.25 to 250L, 0.5 to 500L, 1.0 to 1000L, 3.0 to 3000L, 5.0 to 5000L,
                    10.0 to 10000L, 15.0 to 15000L, 20.0 to 20000L, 25.0 to 25000L, 30.0 to 30000L
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    intervals.forEach { (label, value) ->
                        val active = intervalMs == value
                        Box(
                            modifier = Modifier
                                .background(if (active) IndigoLaser else Color(0xFF25232A), RoundedCornerShape(8.dp))
                                .border(1.dp, if (active) SophisticatedLavenderAccent else BorderSlate, RoundedCornerShape(8.dp))
                                .clickable { viewModel.setLoggingInterval(value) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${label}s",
                                color = if (active) SophisticatedLavenderAccent else TechWhite,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // B. QUICK CHOOSE TEMPLATES
        Text(
            text = "SELECT TELEMETRY SHORTCUTS",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricSky,
            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = CardSlate),
            border = BorderStroke(1.dp, BorderSlate),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Pre-defined shortcuts grid
                val templatesList = customTemplatesMap.keys.toList()
                val chunkedT = templatesList.chunked(2)
                
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (row in chunkedT) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            for (tName in row) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .background(Color(0xFF25232A), RoundedCornerShape(10.dp))
                                        .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                                        .clickable {
                                            viewModel.applyTemplate(tName)
                                            android.widget.Toast.makeText(context, "Applied '$tName' template!", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tName.uppercase(),
                                        color = SophisticatedLavenderAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            if (row.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.selectAllTelemetry(true) },
                        colors = ButtonDefaults.buttonColors(containerColor = IndigoLaser, contentColor = SophisticatedLavenderAccent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).height(36.dp)
                    ) {
                        Text("SELECT ALL", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { viewModel.selectAllTelemetry(false) },
                        colors = ButtonDefaults.buttonColors(containerColor = SpaceSlateDark, contentColor = CoralAlert),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, BorderSlate),
                        modifier = Modifier.weight(1f).height(36.dp)
                    ) {
                        Text("UNSELECT ALL", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Button(
                    onClick = { showCreateTemplateDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = SophisticatedLavenderAccent, contentColor = SpaceSlateDark),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(38.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("SAVE SELECTION AS TEMPLATE", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // C. CUSTOM TELEMETRY DIRECTORY LISTS WITH INFO ITEMS (i)
        Text(
            text = "CUSTOM TELEMETRY PARAMETERS",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = ElectricSky,
            style = androidx.compose.ui.text.TextStyle(letterSpacing = 1.2.sp)
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val allKeysList = listOf(
                "Throughput" to "Aggregate network data transfer throughput rate (Mbps) combining downlink (DL) and uplink (UL) data pipelines.",
                "DL Speed" to "Throughput download payload channel transfer rate (Mbps).",
                "UL Speed" to "Throughput upload payload channel transfer rate (Mbps).",
                "SNR" to "Signal-to-Noise Ratio (dB) - ratio of signal power to noise power.",
                "SINR" to "Signal-to-Interference-Plus-Noise Ratio (dB) - quality indicator.",
                "RSRP" to "Reference Signal Received Power (dBm) - level of received signal.",
                "SS-RSRP" to "Synchronization Signal RSRP (dBm) - secondary power measurement.",
                "RSRQ" to "Reference Signal Received Quality (dB) - quality of signal reference.",
                "SS-RSRQ" to "Synchronization Signal RSRQ (dB) - ratio of reference signal quality.",
                "RSSI" to "Received Signal Strength Indicator (dBm) - total wideband level.",
                "Ping" to "Ping latency (ms) - standard packet round trip time.",
                "Jitter" to "Jitter fluctuation (ms) - variance of consecutive RTT times.",
                "RTT 95%" to "95th percentile RTT (ms) - upper boundary latency coverage.",
                "Median RTT" to "Median RTT latency (ms) - middle sample of packet times.",
                "OWD" to "One-Way Delay estimation (ms) - computed as RTT divided by 2.",
                "Probed IP" to "Current IP address (Gateway or Server IP) probed to fetch RTT latency values.",
                "SCS" to "Subcarrier Spacing (kHz) - channel spacings between subcarriers.",
                "Frequency" to "Active Carrier Frequency (MHz) - center band electromagnetic speed.",
                "Bandwidth" to "Carrier Bandwidth allocation (MHz) - physical capacity slice size.",
                "BWP" to "Bandwidth Part section indicator (BWP) - active subband part.",
                "CQI" to "Channel Quality Index (0-15) - dynamic code modulation rate advice index.",
                "ASU" to "Arbitrary Strength Unit index (0-97) - proportional indicator level.",
                "IP Address" to "Network Host IP address node locator identifier.",
                "CPU" to "System processor logic overhead capacity loading utilization (%).",
                "GPU" to "Graphics card frame rendering processor load (%).",
                "Temp" to "Device SoC core battery heating thermal temperature (°C).",
                "RAM" to "Volatile RAM consumption footprint capacity (MB).",
                "Storage" to "Permanent partition data volume space capacity of device (MB).",
                "Battery" to "Chemical battery charge indicator fuel percentage state (%)."
            )

            allKeysList.forEach { (key, definition) ->
                val checked = selectedTelemetry.contains(key)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardSlate, RoundedCornerShape(10.dp))
                        .border(1.dp, BorderSlate, RoundedCornerShape(10.dp))
                        .clickable { viewModel.toggleTelemetryKey(key) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { viewModel.toggleTelemetryKey(key) },
                            colors = CheckboxDefaults.colors(
                                checkedColor = SophisticatedLavenderAccent,
                                uncheckedColor = MutedSlate,
                                checkmarkColor = SpaceSlateDark
                            )
                        )
                        Text(
                            text = key,
                            color = TechWhite,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = { infoTargetMetric = key to definition },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Definition Info",
                            tint = SophisticatedLavenderAccent.copy(alpha = 0.85f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

// DIALOG COMPOSABLES ABOVE AS PROXIES
@Composable
fun InfoDialog(
    metricName: String,
    definition: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = metricName,
                    fontWeight = FontWeight.Black,
                    fontSize = 16.sp,
                    color = ElectricSky,
                    fontFamily = FontFamily.Monospace
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close description dialog",
                        tint = CoralAlert
                    )
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text(
                    text = "SPECIFICATION DEFINITION:",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = MutedSlate,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = definition,
                    fontSize = 13.sp,
                    color = TechWhite
                )
            }
        },
        confirmButton = {},
        containerColor = CardSlate,
        shape = RoundedCornerShape(16.dp)
    )
}

@Composable
fun CreateTemplateDialog(
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Create A Selection Template",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = ElectricSky,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Template Name", color = MutedSlate) },
                textStyle = androidx.compose.ui.text.TextStyle(color = TechWhite),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricSky,
                    unfocusedBorderColor = BorderSlate,
                    focusedLabelColor = ElectricSky
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(name)
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = SophisticatedLavenderAccent, contentColor = SpaceSlateDark)
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = CoralAlert)
            }
        },
        containerColor = CardSlate
    )
}

@Composable
fun RenameSessionDialog(
    initialName: String,
    onRename: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Rename Session File",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = ElectricSky,
                fontFamily = FontFamily.Monospace
            )
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("File Session Name", color = MutedSlate) },
                textStyle = androidx.compose.ui.text.TextStyle(color = TechWhite),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricSky,
                    unfocusedBorderColor = BorderSlate,
                    focusedLabelColor = ElectricSky
                ),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onRename(name)
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = SophisticatedLavenderAccent, contentColor = SpaceSlateDark)
            ) {
                Text("Rename", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = CoralAlert)
            }
        },
        containerColor = CardSlate
    )
}
