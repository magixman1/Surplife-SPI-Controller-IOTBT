package com.adam.surplifespi

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.adam.surplifespi.ble.ConnectionStatus
import com.adam.surplifespi.ble.ScannedBleDevice
import com.adam.surplifespi.ble.SurplifeBleManager
import com.adam.surplifespi.ble.SurplifeBleProtocol
import com.adam.surplifespi.data.DevicePreferences
import com.adam.surplifespi.service.SurplifeBridgeService

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SurplifeTheme {
                SurplifeControllerScreen()
            }
        }
    }
}

@Composable
fun SurplifeTheme(content: @Composable () -> Unit) {
    val darkScheme = darkColorScheme(
        primary = Color(0xFF38BDF8),
        secondary = Color(0xFF818CF8),
        background = Color(0xFF0B0F19),
        surface = Color(0xFF131A2A),
        surfaceVariant = Color(0xFF1E293B),
        onBackground = Color(0xFFF8FAFC),
        onSurface = Color(0xFFF1F5F9)
    )
    MaterialTheme(colorScheme = darkScheme, content = content)
}

data class ColorPreset(val name: String, val r: Int, val g: Int, val b: Int)

val COLOR_PRESETS = listOf(
    ColorPreset("Pure White", 255, 255, 255),
    ColorPreset("Warm Glow", 255, 165, 70),
    ColorPreset("Crimson Red", 255, 20, 20),
    ColorPreset("Electric Blue", 20, 110, 255),
    ColorPreset("Emerald", 20, 235, 95),
    ColorPreset("Cyber Purple", 175, 45, 255),
    ColorPreset("Cyan Ice", 0, 240, 255),
    ColorPreset("Off (Black)", 0, 0, 0)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurplifeControllerScreen() {
    val context = LocalContext.current
    val bleManager = remember { SurplifeBleManager.getInstance(context) }
    val webhookServer = remember { SurplifeBridgeService.getOrCreateWebhookServer(context) }
    val prefs = remember { DevicePreferences(context) }
    val initialConfig = remember { prefs.loadConfig() }

    LaunchedEffect(Unit) {
        if (initialConfig.webhookEnabled) {
            SurplifeBridgeService.startBridge(context, initialConfig.webhookPort)
        }
    }

    val connectionStatus by bleManager.connectionStatus.collectAsState()
    val scannedDevices by bleManager.scannedDevices.collectAsState()
    val connectedName by bleManager.connectedDeviceName.collectAsState()
    val connectedAddress by bleManager.connectedDeviceAddress.collectAsState()
    val activeDeviceFamily by bleManager.activeDeviceFamily.collectAsState()
    val statusMessage by bleManager.statusMessage.collectAsState()
    val gattDebugInfo by bleManager.gattDebugInfo.collectAsState()
    val lastTxHex by bleManager.lastTxHex.collectAsState()
    val lastRxHex by bleManager.lastRxHex.collectAsState()
    val probeLog by bleManager.probeLog.collectAsState()
    val isEffectPlaying by bleManager.isEffectPlaying.collectAsState()

    val isServerRunning by webhookServer.isServerRunning.collectAsState()
    val serverPort by webhookServer.serverPort.collectAsState()
    val webhookLogs by webhookServer.webhookLogs.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var isPowerOn by remember { mutableStateOf(true) }

    var red by remember { mutableFloatStateOf(56f) }
    var green by remember { mutableFloatStateOf(189f) }
    var blue by remember { mutableFloatStateOf(248f) }
    var brightness by remember { mutableFloatStateOf(100f) }

    var selectedEffectId by remember { mutableIntStateOf(1) }
    var effectSpeed by remember { mutableFloatStateOf(32f) }
    var effectEngineMode by remember {
        mutableStateOf(SurplifeBleProtocol.EffectEngineMode.HARDWARE_AUTONOMOUS)
    }

    var pixelCount by remember { mutableIntStateOf(initialConfig.pixelCount) }
    var colorOrder by remember { mutableStateOf(initialConfig.colorOrder) }
    var icType by remember { mutableStateOf(initialConfig.icType) }
    var packetMode by remember { mutableStateOf(initialConfig.packetMode) }
    var savedAddress by remember { mutableStateOf(initialConfig.savedAddress) }
    var savedName by remember { mutableStateOf(initialConfig.savedName) }

    val zoneColors = remember {
        mutableStateListOf<Triple<Int, Int, Int>>().apply {
            repeat(30) { add(Triple(56, 189, 248)) }
        }
    }

    val enableBtLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (bleManager.isBluetoothEnabled()) {
            bleManager.startScan()
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val allGranted = perms.values.all { it }
        if (allGranted) {
            if (!bleManager.isBluetoothEnabled()) {
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                bleManager.startScan()
            }
        }
    }

    fun requestPermissionsAndScan() {
        val requiredPermissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requiredPermissions.add(Manifest.permission.BLUETOOTH_SCAN)
            requiredPermissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            requiredPermissions.add(Manifest.permission.BLUETOOTH)
            requiredPermissions.add(Manifest.permission.BLUETOOTH_ADMIN)
            requiredPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requiredPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else if (!bleManager.isBluetoothEnabled()) {
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            bleManager.startScan()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "Surplife & MELK LED",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp
                        )
                        Text(
                            text = statusMessage,
                            fontSize = 12.sp,
                            color = if (connectionStatus == ConnectionStatus.CONNECTED)
                                Color(0xFF4ADE80) else Color(0xFF94A3B8)
                        )
                    }
                },
                actions = {
                    if (connectionStatus == ConnectionStatus.CONNECTED) {
                        IconButton(onClick = {
                            isPowerOn = !isPowerOn
                            bleManager.setPower(isPowerOn, packetMode)
                        }) {
                            Icon(
                                imageVector = Icons.Default.PowerSettingsNew,
                                contentDescription = "Power",
                                tint = if (isPowerOn) Color(0xFF4ADE80) else Color(0xFFEF4444)
                            )
                        }
                        IconButton(onClick = { bleManager.disconnect() }) {
                            Icon(
                                imageVector = Icons.Default.BluetoothDisabled,
                                contentDescription = "Disconnect",
                                tint = Color(0xFFF87171)
                            )
                        }
                    } else {
                        IconButton(onClick = { requestPermissionsAndScan() }) {
                            Icon(
                                imageVector = Icons.Default.BluetoothSearching,
                                contentDescription = "Scan",
                                tint = Color(0xFF38BDF8)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Bluetooth, contentDescription = "Device") },
                    label = { Text("Device", fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Palette, contentDescription = "Color") },
                    label = { Text("Kolor", fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.ViewColumn, contentDescription = "Strefy") },
                    label = { Text("Strefy 10", fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.AutoAwesome, contentDescription = "FX") },
                    label = { Text("Efekty", fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 4,
                    onClick = { selectedTab = 4 },
                    icon = { Icon(Icons.Default.Http, contentDescription = "Webhook") },
                    label = { Text("Webhook", fontSize = 10.sp) }
                )
                NavigationBarItem(
                    selected = selectedTab == 5,
                    onClick = { selectedTab = 5 },
                    icon = { Icon(Icons.Default.Tune, contentDescription = "Setup") },
                    label = { Text("Setup", fontSize = 10.sp) }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when (selectedTab) {
                0 -> DeviceConnectionTab(
                    connectionStatus = connectionStatus,
                    connectedName = connectedName,
                    connectedAddress = connectedAddress,
                    activeDeviceFamily = activeDeviceFamily,
                    scannedDevices = scannedDevices,
                    savedAddress = savedAddress,
                    savedName = savedName,
                    gattDebugInfo = gattDebugInfo,
                    lastTxHex = lastTxHex,
                    lastRxHex = lastRxHex,
                    probeLog = probeLog,
                    onScanClick = { requestPermissionsAndScan() },
                    onStopScanClick = { bleManager.stopScan() },
                    onConnectDevice = { addr, name ->
                        prefs.saveController(addr, name, pixelCount, colorOrder, icType, packetMode)
                        savedAddress = addr
                        savedName = name
                        bleManager.connect(addr, name)
                    },
                    onSendCustomHex = { hex ->
                        bleManager.sendCustomHex(hex)
                    },
                    onSaveFavorite = {
                        val addr = connectedAddress
                        val nm = connectedName ?: "LED Controller"
                        if (!addr.isNullOrBlank()) {
                            prefs.saveController(addr, nm, pixelCount, colorOrder, icType, packetMode)
                            savedAddress = addr
                            savedName = nm
                        }
                    }
                )

                1 -> SolidColorTab(
                    red = red,
                    green = green,
                    blue = blue,
                    brightness = brightness,
                    isPowerOn = isPowerOn,
                    onTogglePower = {
                        isPowerOn = !isPowerOn
                        bleManager.setPower(isPowerOn, packetMode)
                    },
                    onColorChange = { r, g, b ->
                        red = r
                        green = g
                        blue = b
                        isPowerOn = true
                        bleManager.setSolidColor(
                            r.toInt(),
                            g.toInt(),
                            b.toInt(),
                            brightness.toInt(),
                            colorOrder,
                            packetMode
                        )
                    },
                    onBrightnessChange = { newBright ->
                        brightness = newBright
                        bleManager.setSolidColor(
                            red.toInt(),
                            green.toInt(),
                            blue.toInt(),
                            brightness.toInt(),
                            colorOrder,
                            packetMode
                        )
                    }
                )

                2 -> TenLedZonesTab(
                    pixelCount = pixelCount,
                    zoneColors = zoneColors,
                    brightness = brightness,
                    onUpdateZoneColor = { zoneIdx, rgb ->
                        zoneColors[zoneIdx] = rgb
                        val count = (pixelCount / 10).coerceIn(1, 30)
                        bleManager.applyZoneColors(
                            zoneColors = zoneColors.take(count),
                            ledsPerZone = 10,
                            brightnessPercent = brightness.toInt(),
                            colorOrder = colorOrder,
                            mode = packetMode
                        )
                    },
                    onApplyAllZones = {
                        val count = (pixelCount / 10).coerceIn(1, 30)
                        bleManager.applyZoneColors(
                            zoneColors = zoneColors.take(count),
                            ledsPerZone = 10,
                            brightnessPercent = brightness.toInt(),
                            colorOrder = colorOrder,
                            mode = packetMode
                        )
                    }
                )

                3 -> SpiEffectsTab(
                    selectedEffectId = selectedEffectId,
                    speed = effectSpeed,
                    brightness = brightness,
                    isEffectPlaying = isEffectPlaying,
                    engineMode = effectEngineMode,
                    onEngineModeChange = { newMode ->
                        effectEngineMode = newMode
                        bleManager.startSpiEffect(
                            selectedEffectId,
                            effectSpeed.toInt(),
                            brightness.toInt(),
                            colorOrder,
                            packetMode,
                            newMode
                        )
                    },
                    onSelectEffect = { id ->
                        selectedEffectId = id
                        isPowerOn = true
                        bleManager.startSpiEffect(
                            id,
                            effectSpeed.toInt(),
                            brightness.toInt(),
                            colorOrder,
                            packetMode,
                            effectEngineMode
                        )
                    },
                    onStopEffect = {
                        bleManager.stopAppEffectLoop()
                    },
                    onSpeedChange = { newSpeed ->
                        effectSpeed = newSpeed
                        bleManager.updateEffectParams(
                            newSpeed.toInt(),
                            brightness.toInt(),
                            packetMode,
                            effectEngineMode
                        )
                    },
                    onBrightnessChange = { newBright ->
                        brightness = newBright
                        bleManager.updateEffectParams(
                            effectSpeed.toInt(),
                            newBright.toInt(),
                            packetMode,
                            effectEngineMode
                        )
                    }
                )

                4 -> SmartThingsWebhookTab(
                    isServerRunning = isServerRunning,
                    localIp = webhookServer.getLocalIpAddress(),
                    port = serverPort,
                    savedControllerAddress = savedAddress,
                    savedControllerName = savedName,
                    webhookLogs = webhookLogs,
                    onToggleServer = { enable ->
                        prefs.saveWebhookSettings(serverPort, enable)
                        if (enable) {
                            SurplifeBridgeService.startBridge(context, serverPort)
                        } else {
                            SurplifeBridgeService.stopBridge(context)
                        }
                    }
                )

                5 -> SpiHardwareSetupTab(
                    pixelCount = pixelCount,
                    colorOrder = colorOrder,
                    icType = icType,
                    packetMode = packetMode,
                    onPixelCountChange = { pixelCount = it.coerceIn(10, 300) },
                    onColorOrderChange = { colorOrder = it },
                    onIcTypeChange = { icType = it },
                    onPacketModeChange = { packetMode = it },
                    onApplyHardwareConfig = {
                        bleManager.applySpiHardwareConfig(pixelCount, icType, colorOrder, packetMode)
                        val addr = connectedAddress
                        if (!addr.isNullOrBlank()) {
                            prefs.saveController(
                                addr,
                                connectedName ?: "LED Controller",
                                pixelCount,
                                colorOrder,
                                icType,
                                packetMode
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun TenLedZonesTab(
    pixelCount: Int,
    zoneColors: List<Triple<Int, Int, Int>>,
    brightness: Float,
    onUpdateZoneColor: (Int, Triple<Int, Int, Int>) -> Unit,
    onApplyAllZones: () -> Unit
) {
    val activeZoneCount = (pixelCount / 10).coerceIn(1, 30)
    var selectedZoneIndex by remember { mutableIntStateOf(0) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "Sterowanie Strefami co 10 LED-ów (IOTBT625)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Text(
                        "Aktywnych stref: $activeZoneCount (łącznie ${activeZoneCount * 10} LED z zakładki Setup)",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                    ) {
                        for (i in 0 until activeZoneCount) {
                            val (zr, zg, zb) = zoneColors[i]
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(Color(zr, zg, zb))
                                    .clickable { selectedZoneIndex = i }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Wybrana: Strefa #${selectedZoneIndex + 1} (LED ${selectedZoneIndex * 10 + 1}–${(selectedZoneIndex + 1) * 10})",
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF38BDF8),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(COLOR_PRESETS) { preset ->
                            val swatch = Color(preset.r, preset.g, preset.b)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clickable {
                                    onUpdateZoneColor(
                                        selectedZoneIndex,
                                        Triple(preset.r, preset.g, preset.b)
                                    )
                                }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                        .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                )
                                Text(preset.name, fontSize = 10.sp, color = Color(0xFFCBD5E1))
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onApplyAllZones,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Wyślij wszystkie strefy na taśmę")
                    }
                }
            }
        }

        items(activeZoneCount) { idx ->
            val (zr, zg, zb) = zoneColors[idx]
            val isSelected = idx == selectedZoneIndex
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) Color(0xFF17253B) else MaterialTheme.colorScheme.surface
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { selectedZoneIndex = idx }
            ) {
                Row(
                    modifier = Modifier
                        .padding(12.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(zr, zg, zb))
                                .border(1.dp, Color.White.copy(alpha = 0.4f), CircleShape)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                "Strefa #${idx + 1}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Text(
                                "Diody LED ${idx * 10 + 1} – ${(idx + 1) * 10} • RGB($zr, $zg, $zb)",
                                fontSize = 11.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                    TextButton(onClick = {
                        selectedZoneIndex = idx
                        onUpdateZoneColor(idx, Triple(0, 0, 0))
                    }) {
                        Text("Wyłącz", fontSize = 11.sp, color = Color(0xFFF87171))
                    }
                }
            }
        }
    }
}

@Composable
fun SmartThingsWebhookTab(
    isServerRunning: Boolean,
    localIp: String,
    port: Int,
    savedControllerAddress: String,
    savedControllerName: String,
    webhookLogs: List<String>,
    onToggleServer: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val baseUrl = "http://$localIp:$port"

    val endpoints = listOf(
        "Power ON" to "$baseUrl/on",
        "Power OFF" to "$baseUrl/off",
        "Automatyczne odtwarzanie (Bez BT)" to "$baseUrl/effect?id=1&speed=32",
        "Magiczne przód (Bez BT)" to "$baseUrl/effect?id=2&speed=32",
        "Magiczne tył (Bez BT)" to "$baseUrl/effect?id=3&speed=32",
        "Energia 7 kolorów (Bez BT)" to "$baseUrl/effect?id=4&speed=32",
        "Strefa #1 Czerwona (LED 1-10)" to "$baseUrl/zone?id=1&r=255&g=0&b=0",
        "Strefa #2 Zielona (LED 11-20)" to "$baseUrl/zone?id=2&r=0&g=255&b=0",
        "SmartThings JSON" to "$baseUrl/smartthings"
    )

    fun copyUrl(label: String, url: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, url))
        Toast.makeText(context, "Skopiowano: $url", Toast.LENGTH_SHORT).show()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (isServerRunning) Color(0xFF0F2922) else MaterialTheme.colorScheme.surface
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "SMARTTHINGS LOCAL WEBHOOK",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isServerRunning) Color(0xFF4ADE80) else Color(0xFF94A3B8)
                            )
                            Text(
                                if (isServerRunning) baseUrl else "Webhook Server Stopped",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                if (savedControllerAddress.isNotBlank())
                                    "Cel: $savedControllerName ($savedControllerAddress)"
                                else "Połącz się z IOTBT625 lub MELK-OA10 raz, aby zapisać",
                                fontSize = 12.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        Switch(
                            checked = isServerRunning,
                            onCheckedChange = onToggleServer
                        )
                    }
                }
            }
        }

        item {
            Text(
                "Dotknij adresu, aby skopiować do SmartThings Web Requestor",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }

        items(endpoints) { (label, url) ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { copyUrl(label, url) }
            ) {
                Row(
                    modifier = Modifier
                        .padding(14.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            url,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFF38BDF8)
                        )
                    }
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "Copy",
                        tint = Color(0xFF94A3B8)
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        "Log przychodzących zapytań SmartThings",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = Color(0xFF38BDF8)
                    )
                    Spacer(Modifier.height(6.dp))
                    if (webhookLogs.isEmpty()) {
                        Text(
                            "Oczekiwanie na zapytania HTTP ze SmartThings...",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    } else {
                        webhookLogs.forEach { entry ->
                            Text(
                                entry,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = Color(0xFF4ADE80)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DeviceConnectionTab(
    connectionStatus: ConnectionStatus,
    connectedName: String?,
    connectedAddress: String?,
    activeDeviceFamily: SurplifeBleProtocol.DeviceFamily,
    scannedDevices: List<ScannedBleDevice>,
    savedAddress: String,
    savedName: String,
    gattDebugInfo: String,
    lastTxHex: String,
    lastRxHex: String,
    probeLog: List<String>,
    onScanClick: () -> Unit,
    onStopScanClick: () -> Unit,
    onConnectDevice: (String, String) -> Unit,
    onSendCustomHex: (String) -> Unit,
    onSaveFavorite: () -> Unit
) {
    val defaultHex = if (activeDeviceFamily == SurplifeBleProtocol.DeviceFamily.MELK_BLEDOM) {
        "7E 05 03 87 03 FF FF 00 EF"
    } else {
        "00 01 80 00 00 05 06 0B 42 01 20 64 0F D6"
    }
    var customHexInput by remember(activeDeviceFamily) { mutableStateOf(defaultHex) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (connectionStatus == ConnectionStatus.CONNECTED && connectedAddress != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F2922)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                Text(
                                    "AKTYWNY: ${activeDeviceFamily.label.uppercase()}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF4ADE80)
                                )
                                Text(
                                    connectedName ?: "LED Controller",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    connectedAddress,
                                    fontSize = 13.sp,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF4ADE80),
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = onSaveFavorite,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.BookmarkAdded, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Zapisz kontroler do auto-połączenia")
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            "Monitor protokołu BLE",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = Color(0xFF38BDF8)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            gattDebugInfo,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFFCBD5E1)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Last TX: $lastTxHex",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFF4ADE80)
                        )
                        Text(
                            "Last RX: $lastRxHex",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = Color(0xFFFBBF24)
                        )
                        if (probeLog.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                            Spacer(Modifier.height(6.dp))
                            probeLog.forEach { logLine ->
                                Text(
                                    logLine,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (logLine.startsWith("RX")) Color(0xFFFBBF24)
                                    else Color(0xFF94A3B8)
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = customHexInput,
                            onValueChange = { customHexInput = it },
                            label = { Text("Własna ramka HEX", fontSize = 11.sp) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = { onSendCustomHex(customHexInput) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Send, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Wyślij ramkę HEX")
                        }
                    }
                }
            }
        }

        if (savedAddress.isNotBlank() && savedAddress != connectedAddress) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .padding(16.dp)
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "ZAPISANY KONTROLER",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF38BDF8)
                            )
                            Text(savedName, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Text(savedAddress, fontSize = 12.sp, color = Color(0xFF94A3B8))
                        }
                        Button(onClick = { onConnectDevice(savedAddress, savedName) }) {
                            Text("Połącz")
                        }
                    }
                }
            }
        }

        item {
            Button(
                onClick = {
                    if (connectionStatus == ConnectionStatus.SCANNING) onStopScanClick()
                    else onScanClick()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(
                    if (connectionStatus == ConnectionStatus.SCANNING) Icons.Default.Stop
                    else Icons.Default.Search,
                    contentDescription = null
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (connectionStatus == ConnectionStatus.SCANNING) "Zatrzymaj skanowanie"
                    else "Skanuj IOTBT625 i MELK-OA10"
                )
            }
        }

        item {
            Text(
                "Wykryte urządzenia Bluetooth (${scannedDevices.size})",
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = Color(0xFF94A3B8)
            )
        }

        items(scannedDevices) { device ->
            val tag = device.deviceTypeTag
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (tag != null) Color(0xFF17253B)
                    else MaterialTheme.colorScheme.surface
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onConnectDevice(device.address, device.name) }
            ) {
                Row(
                    modifier = Modifier
                        .padding(14.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(device.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            if (tag != null) {
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    color = if (tag.contains("MELK")) Color(0xFF7C3AED) else Color(0xFF0284C7),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        tag,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(device.address, fontSize = 12.sp, color = Color(0xFF94A3B8))
                    }
                    Text("${device.rssi} dBm", fontSize = 12.sp, color = Color(0xFF64748B))
                }
            }
        }
    }
}

@Composable
fun SolidColorTab(
    red: Float,
    green: Float,
    blue: Float,
    brightness: Float,
    isPowerOn: Boolean,
    onTogglePower: () -> Unit,
    onColorChange: (Float, Float, Float) -> Unit,
    onBrightnessChange: (Float) -> Unit
) {
    val previewColor = Color(red.toInt(), green.toInt(), blue.toInt())

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (isPowerOn) Brush.horizontalGradient(
                            listOf(previewColor.copy(alpha = 0.7f), previewColor, previewColor.copy(alpha = 0.7f))
                        ) else Brush.horizontalGradient(listOf(Color(0xFF1E293B), Color(0xFF0F172A)))
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FilledTonalButton(onClick = onTogglePower) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (isPowerOn) "ON" else "OFF", fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "RGB(${red.toInt()}, ${green.toInt()}, ${blue.toInt()}) • ${brightness.toInt()}%",
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        item {
            Text("Szybkie kolory", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(COLOR_PRESETS.filter { it.r > 0 || it.g > 0 || it.b > 0 }) { preset ->
                    val swatch = Color(preset.r, preset.g, preset.b)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable {
                            onColorChange(preset.r.toFloat(), preset.g.toFloat(), preset.b.toFloat())
                        }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(swatch)
                                .border(2.dp, Color.White.copy(alpha = 0.3f), CircleShape)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(preset.name, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Jasność główna: ${brightness.toInt()}%", fontWeight = FontWeight.Bold)
                    Slider(
                        value = brightness,
                        onValueChange = onBrightnessChange,
                        valueRange = 1f..100f
                    )

                    Spacer(Modifier.height(8.dp))
                    Text("Czerwony (R): ${red.toInt()}", color = Color(0xFFF87171), fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = red,
                        onValueChange = { onColorChange(it, green, blue) },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(thumbColor = Color.Red, activeTrackColor = Color.Red)
                    )

                    Text("Zielony (G): ${green.toInt()}", color = Color(0xFF4ADE80), fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = green,
                        onValueChange = { onColorChange(red, it, blue) },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(thumbColor = Color.Green, activeTrackColor = Color.Green)
                    )

                    Text("Niebieski (B): ${blue.toInt()}", color = Color(0xFF38BDF8), fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = blue,
                        onValueChange = { onColorChange(red, green, it) },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(thumbColor = Color.Cyan, activeTrackColor = Color.Cyan)
                    )
                }
            }
        }
    }
}

@Composable
fun SpiEffectsTab(
    selectedEffectId: Int,
    speed: Float,
    brightness: Float,
    isEffectPlaying: Boolean,
    engineMode: SurplifeBleProtocol.EffectEngineMode,
    onEngineModeChange: (SurplifeBleProtocol.EffectEngineMode) -> Unit,
    onSelectEffect: (Int) -> Unit,
    onStopEffect: () -> Unit,
    onSpeedChange: (Float) -> Unit,
    onBrightnessChange: (Float) -> Unit
) {
    val engineModes = remember { SurplifeBleProtocol.EffectEngineMode.values().toList() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tryb pracy efektów", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        if (isEffectPlaying) {
                            FilledTonalButton(onClick = onStopEffect) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop")
                                Spacer(Modifier.width(4.dp))
                                Text("Zatrzymaj")
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(engineModes) { mode ->
                            FilterChip(
                                selected = engineMode == mode,
                                onClick = { onEngineModeChange(mode) },
                                label = { Text(mode.label, fontSize = 12.sp) }
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("Prędkość animacji: ${speed.toInt()}%", fontWeight = FontWeight.SemiBold)
                    Slider(value = speed, onValueChange = onSpeedChange, valueRange = 1f..100f)

                    Text("Jasność efektu: ${brightness.toInt()}%", fontWeight = FontWeight.SemiBold)
                    Slider(value = brightness, onValueChange = onBrightnessChange, valueRange = 1f..100f)
                }
            }
        }

        item {
            Text(
                "Autonomiczne Efekty Sprzętowe (Działają bez Bluetooth)",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }

        items(SurplifeBleProtocol.BUILT_IN_EFFECTS) { effect ->
            val isSelected = effect.id == selectedEffectId
            val isPodstawowe = effect.category == "Podstawowe"
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isSelected -> Color(0xFF1D4ED8)
                        isPodstawowe -> Color(0xFF162238)
                        else -> MaterialTheme.colorScheme.surface
                    }
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectEffect(effect.id) }
            ) {
                Row(
                    modifier = Modifier
                        .padding(16.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(effect.name, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Tryb #${effect.id} • ${effect.category}",
                            fontSize = 12.sp,
                            color = if (isPodstawowe) Color(0xFF38BDF8) else Color(0xFFCBD5E1)
                        )
                    }
                    Icon(
                        if (isSelected) Icons.Default.Bolt else Icons.Default.PlayArrow,
                        contentDescription = "Play",
                        tint = if (isSelected) Color(0xFF4ADE80) else Color(0xFF94A3B8)
                    )
                }
            }
        }
    }
}

@Composable
fun SpiHardwareSetupTab(
    pixelCount: Int,
    colorOrder: SurplifeBleProtocol.ColorOrder,
    icType: SurplifeBleProtocol.IcType,
    packetMode: SurplifeBleProtocol.PacketMode,
    onPixelCountChange: (Int) -> Unit,
    onColorOrderChange: (SurplifeBleProtocol.ColorOrder) -> Unit,
    onIcTypeChange: (SurplifeBleProtocol.IcType) -> Unit,
    onPacketModeChange: (SurplifeBleProtocol.PacketMode) -> Unit,
    onApplyHardwareConfig: () -> Unit
) {
    val packetModes = remember { SurplifeBleProtocol.PacketMode.values().toList() }
    val colorOrders = remember { SurplifeBleProtocol.ColorOrder.values().toList() }
    val icTypes = remember { SurplifeBleProtocol.IcType.values().toList() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "Konfiguracja taśmy LED i stref",
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Text(
                        "Dotyczy IOTBT625 (SPI + Strefy co 10 LED) oraz MELK-OA10.",
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8)
                    )

                    Spacer(Modifier.height(16.dp))

                    Text(
                        "Kolejność kanałów RGB",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(colorOrders) { order ->
                            FilterChip(
                                selected = colorOrder == order,
                                onClick = { onColorOrderChange(order) },
                                label = { Text(order.label) }
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Text(
                        "Liczba diod LED (IOTBT625): $pixelCount px (${pixelCount / 10} stref)",
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = pixelCount.toFloat(),
                        onValueChange = { onPixelCountChange((it.toInt() / 10) * 10) },
                        valueRange = 10f..300f
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 60, 100, 150, 300).forEach { presetCount ->
                            FilterChip(
                                selected = pixelCount == presetCount,
                                onClick = { onPixelCountChange(presetCount) },
                                label = { Text("$presetCount") }
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Text("Układ scalony taśmy (IC)", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(icTypes) { ic ->
                            FilterChip(
                                selected = icType == ic,
                                onClick = { onIcTypeChange(ic) },
                                label = { Text(ic.label) }
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Text("Ramkowanie BLE IOTBT625", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(packetModes) { mode ->
                            FilterChip(
                                selected = packetMode == mode,
                                onClick = { onPacketModeChange(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                    }

                    Spacer(Modifier.height(20.dp))

                    Button(
                        onClick = onApplyHardwareConfig,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Send, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Zapisz konfigurację w kontrolerze")
                    }
                }
            }
        }
    }
}
