package com.adam.surplifespi.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.sin
import kotlin.random.Random

data class ScannedBleDevice(
    val name: String,
    val address: String,
    val rssi: Int,
    val deviceTypeTag: String?
)

enum class ConnectionStatus {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED
}

@SuppressLint("MissingPermission")
class SurplifeBleManager private constructor(context: Context) {

    companion object {
        @Volatile
        private var instance: SurplifeBleManager? = null

        fun getInstance(context: Context): SurplifeBleManager {
            return instance ?: synchronized(this) {
                instance ?: SurplifeBleManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val appContext = context.applicationContext
    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _scannedDevices = MutableStateFlow<List<ScannedBleDevice>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedBleDevice>> = _scannedDevices.asStateFlow()

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName.asStateFlow()

    private val _connectedDeviceAddress = MutableStateFlow<String?>(null)
    val connectedDeviceAddress: StateFlow<String?> = _connectedDeviceAddress.asStateFlow()

    private val _activeDeviceFamily = MutableStateFlow(SurplifeBleProtocol.DeviceFamily.SURPLIFE_IOTBT)
    val activeDeviceFamily: StateFlow<SurplifeBleProtocol.DeviceFamily> = _activeDeviceFamily.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready to scan (IOTBT625 & MELK-OA10)")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _gattDebugInfo = MutableStateFlow("Not connected yet")
    val gattDebugInfo: StateFlow<String> = _gattDebugInfo.asStateFlow()

    private val _lastTxHex = MutableStateFlow("None")
    val lastTxHex: StateFlow<String> = _lastTxHex.asStateFlow()

    private val _lastRxHex = MutableStateFlow("None")
    val lastRxHex: StateFlow<String> = _lastRxHex.asStateFlow()

    private val _probeLog = MutableStateFlow<List<String>>(emptyList())
    val probeLog: StateFlow<List<String>> = _probeLog.asStateFlow()

    private val _isEffectPlaying = MutableStateFlow(false)
    val isEffectPlaying: StateFlow<Boolean> = _isEffectPlaying.asStateFlow()

    private val _isPowerOnState = MutableStateFlow(true)
    val isPowerOnState: StateFlow<Boolean> = _isPowerOnState.asStateFlow()

    private val _currentRgb = MutableStateFlow(Triple(56, 189, 248))
    val currentRgb: StateFlow<Triple<Int, Int, Int>> = _currentRgb.asStateFlow()

    private val _currentBrightness = MutableStateFlow(100)
    val currentBrightness: StateFlow<Int> = _currentBrightness.asStateFlow()

    private var bluetoothGatt: BluetoothGatt? = null
    private var ledWriteCharacteristic: BluetoothGattCharacteristic? = null
    private var sequenceCounter = 1
    private val handler = Handler(Looper.getMainLooper())

    private val writeQueue = ConcurrentLinkedQueue<Pair<ByteArray, Int>>()
    @Volatile
    private var isWriting = false

    private var activeEffectId = 1
    private var activeEffectSpeed = 32
    private var activeEffectBrightness = 100
    private var activeColorOrder = SurplifeBleProtocol.ColorOrder.GRB
    private var animTick = 0

    private val effectTicker = object : Runnable {
        override fun run() {
            if (!_isEffectPlaying.value || _connectionStatus.value != ConnectionStatus.CONNECTED) {
                return
            }
            if (writeQueue.size <= 2) {
                sendAppAnimationFrame(activeEffectId, animTick, activeEffectBrightness)
                animTick++
            }
            val intervalMs = (165L - ((activeEffectSpeed.coerceIn(1, 100) * 130L) / 100L)).coerceIn(35L, 165L)
            handler.postDelayed(this, intervalMs)
        }
    }

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    private fun appendLog(line: String) {
        val updated = (_probeLog.value + line).takeLast(14)
        _probeLog.value = updated
    }

    private fun detectDeviceTag(rawName: String): String? {
        val lower = rawName.lowercase()
        return when {
            lower.contains("iotbt") || lower.contains("surplife") || lower.contains("lednet") || lower.contains("zengge") ->
                "SURPLIFE / IOTBT"
            lower.contains("melk") || lower.contains("elk") || lower.contains("bledom") ->
                "MELK / BLEDOM"
            else -> null
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val rawName = result.scanRecord?.deviceName ?: device.name ?: "Unknown BLE Device"
            val tag = detectDeviceTag(rawName)

            val currentList = _scannedDevices.value.toMutableList()
            val existingIndex = currentList.indexOfFirst { it.address == address }
            val entry = ScannedBleDevice(
                name = rawName,
                address = address,
                rssi = result.rssi,
                deviceTypeTag = tag
            )

            if (existingIndex >= 0) {
                currentList[existingIndex] = entry
            } else {
                currentList.add(entry)
            }

            _scannedDevices.value = currentList.sortedWith(
                compareByDescending<ScannedBleDevice> { it.deviceTypeTag != null }
                    .thenByDescending { it.rssi }
            )
        }

        override fun onScanFailed(errorCode: Int) {
            _statusMessage.value = "BLE scan failed (Error $errorCode)"
            if (_connectionStatus.value == ConnectionStatus.SCANNING) {
                _connectionStatus.value = ConnectionStatus.DISCONNECTED
            }
        }
    }

    fun startScan() {
        val scanner = bluetoothAdapter?.bluetoothLeScanner
        if (scanner == null || !isBluetoothEnabled()) {
            _statusMessage.value = "Bluetooth is off. Please enable Bluetooth."
            return
        }

        _scannedDevices.value = emptyList()
        _connectionStatus.value = ConnectionStatus.SCANNING
        _statusMessage.value = "Scanning for IOTBT625 & MELK-OA10..."

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            scanner.startScan(null, settings, scanCallback)
        } catch (e: SecurityException) {
            _connectionStatus.value = ConnectionStatus.DISCONNECTED
            _statusMessage.value = "Missing Bluetooth scan permission"
            return
        }

        handler.postDelayed({
            if (_connectionStatus.value == ConnectionStatus.SCANNING) {
                stopScan()
                _statusMessage.value = if (_scannedDevices.value.isEmpty()) {
                    "No devices found. Check strip power."
                } else {
                    "Scan complete. Tap IOTBT625 or MELK-OA10."
                }
            }
        }, 12000L)
    }

    fun stopScan() {
        try {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
        if (_connectionStatus.value == ConnectionStatus.SCANNING) {
            _connectionStatus.value = ConnectionStatus.DISCONNECTED
        }
    }

    fun connect(address: String, displayName: String? = null) {
        stopScan()
        stopAppEffectLoop()
        val device = try {
            bluetoothAdapter?.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            _statusMessage.value = "Invalid MAC address: $address"
            return
        } ?: return

        disconnect(silent = true)
        _probeLog.value = emptyList()
        _lastRxHex.value = "None"
        _connectionStatus.value = ConnectionStatus.CONNECTING
        val resolvedName = displayName ?: device.name ?: "LED Controller"
        _connectedDeviceName.value = resolvedName
        _connectedDeviceAddress.value = address

        val lower = resolvedName.lowercase()
        if (lower.contains("melk") || lower.contains("elk") || lower.contains("bledom")) {
            _activeDeviceFamily.value = SurplifeBleProtocol.DeviceFamily.MELK_BLEDOM
        } else {
            _activeDeviceFamily.value = SurplifeBleProtocol.DeviceFamily.SURPLIFE_IOTBT
        }

        _statusMessage.value = "Connecting to $resolvedName..."

        try {
            bluetoothGatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: SecurityException) {
            _connectionStatus.value = ConnectionStatus.DISCONNECTED
            _statusMessage.value = "Missing Bluetooth connect permission"
        }
    }

    fun disconnect(silent: Boolean = false) {
        stopAppEffectLoop()
        writeQueue.clear()
        isWriting = false
        try {
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
        } catch (_: Exception) {
        }
        bluetoothGatt = null
        ledWriteCharacteristic = null
        if (!silent) {
            _connectionStatus.value = ConnectionStatus.DISCONNECTED
            _connectedDeviceName.value = null
            _connectedDeviceAddress.value = null
            _statusMessage.value = "Disconnected"
            _gattDebugInfo.value = "Disconnected"
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                appendLog("BLE Connected (status=$status)")
                _statusMessage.value = "Discovering GATT services..."
                gatt.requestMtu(247)
                handler.postDelayed({ gatt.discoverServices() }, 400L)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                stopAppEffectLoop()
                ledWriteCharacteristic = null
                writeQueue.clear()
                isWriting = false
                _connectionStatus.value = ConnectionStatus.DISCONNECTED
                _statusMessage.value = "Controller disconnected (status=$status)"
                appendLog("BLE Disconnected (status=$status)")
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _statusMessage.value = "Service discovery failed ($status)"
                return
            }

            val melkSvc = gatt.getService(SurplifeBleProtocol.MELK_SERVICE_UUID)
            val melkWrite = melkSvc?.getCharacteristic(SurplifeBleProtocol.MELK_WRITE_UUID)
            val melkNotify = melkSvc?.getCharacteristic(SurplifeBleProtocol.MELK_NOTIFY_UUID)

            val zenggeSvc = gatt.getService(SurplifeBleProtocol.ZENGGE_SERVICE_UUID)
            val zenggeWrite = zenggeSvc?.getCharacteristic(SurplifeBleProtocol.ZENGGE_WRITE_UUID)
            val zenggeNotify = zenggeSvc?.getCharacteristic(SurplifeBleProtocol.ZENGGE_NOTIFY_UUID)

            val notifyChar: BluetoothGattCharacteristic?
            if (melkWrite != null) {
                _activeDeviceFamily.value = SurplifeBleProtocol.DeviceFamily.MELK_BLEDOM
                ledWriteCharacteristic = melkWrite
                notifyChar = melkNotify
                _gattDebugInfo.value = "MELK-OA10 Mode: Svc 0xFFF0 -> Write 0xFFF3 (0x7E..0xEF)"
            } else if (zenggeWrite != null) {
                _activeDeviceFamily.value = SurplifeBleProtocol.DeviceFamily.SURPLIFE_IOTBT
                ledWriteCharacteristic = zenggeWrite
                notifyChar = zenggeNotify
                _gattDebugInfo.value = "Surplife Mode: Svc 0xFFFF -> Write 0xFF01 (0x0B frame)"
            } else {
                var fallbackWrite: BluetoothGattCharacteristic? = null
                var fallbackNotify: BluetoothGattCharacteristic? = null
                for (svc in gatt.services) {
                    val sUuid = svc.uuid.toString().lowercase()
                    if (sUuid.startsWith("00001800") || sUuid.startsWith("00001801")) continue
                    for (ch in svc.characteristics) {
                        val props = ch.properties
                        if (fallbackWrite == null && ((props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                                    (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                        ) {
                            fallbackWrite = ch
                        }
                        if (fallbackNotify == null && (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
                            fallbackNotify = ch
                        }
                    }
                }
                ledWriteCharacteristic = fallbackWrite
                notifyChar = fallbackNotify
                _gattDebugInfo.value = if (fallbackWrite != null) {
                    "Fallback Svc -> Write ${fallbackWrite.uuid.toString().substring(4, 8).uppercase()}"
                } else {
                    "Warning: No writable LED characteristic found"
                }
            }

            if (notifyChar != null) {
                gatt.setCharacteristicNotification(notifyChar, true)
                val cccd = notifyChar.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
                if (cccd != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(cccd)
                    }
                }
            }

            handler.postDelayed({
                if (ledWriteCharacteristic != null) {
                    _connectionStatus.value = ConnectionStatus.CONNECTED
                    val modeLabel = if (_activeDeviceFamily.value == SurplifeBleProtocol.DeviceFamily.MELK_BLEDOM)
                        "MELK-OA10" else "IOTBT625"
                    _statusMessage.value = "Connected (${_connectedDeviceName.value} • $modeLabel)"
                    runProtocolProber()
                }
            }, 350L)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            isWriting = false
            processNextWrite()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            val hex = SurplifeBleProtocol.bytesToHex(data)
            _lastRxHex.value = hex
            appendLog("RX <- $hex")
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            val hex = SurplifeBleProtocol.bytesToHex(value)
            _lastRxHex.value = hex
            appendLog("RX <- $hex")
        }
    }

    private fun nextSeq(): Int {
        val current = sequenceCounter
        sequenceCounter = if (sequenceCounter >= 250) 1 else sequenceCounter + 1
        return current
    }

    private fun enqueuePacket(packet: ByteArray) {
        val char = ledWriteCharacteristic ?: return
        if (bluetoothGatt == null) return

        val supportsWnr = (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val writeType = if (supportsWnr) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

        writeQueue.add(packet to writeType)
        _lastTxHex.value = SurplifeBleProtocol.bytesToHex(packet)
        processNextWrite()
    }

    private fun processNextWrite() {
        if (isWriting) return
        val gatt = bluetoothGatt ?: return
        val char = ledWriteCharacteristic ?: return
        val next = writeQueue.poll() ?: return
        val (packet, writeType) = next

        isWriting = true
        val initiated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(char, packet, writeType) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            char.writeType = writeType
            @Suppress("DEPRECATION")
            char.value = packet
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(char)
        }

        if (!initiated) {
            isWriting = false
        }

        handler.postDelayed({
            if (isWriting) {
                isWriting = false
                processNextWrite()
            }
        }, 35L)
    }

    fun stopAppEffectLoop() {
        _isEffectPlaying.value = false
        handler.removeCallbacks(effectTicker)
    }

    private fun sendAppAnimationFrame(effectId: Int, tick: Int, maxBrightness: Int) {
        var r = 255
        var g = 255
        var b = 255
        var bright = maxBrightness.coerceIn(5, 100)

        when (effectId) {
            1 -> {
                // 1. Automatyczne odtwarzanie (Cycles through all patterns automatically every ~45 ticks)
                val subMode = ((tick / 45) % 4) + 2
                sendAppAnimationFrame(subMode, tick, maxBrightness)
                return
            }
            2 -> {
                // 2. Magiczne przód (Forward smooth rainbow wave with bright surge)
                val hue = (tick * 5f) % 360f
                val pulse = 0.65 + 0.35 * sin(tick * 0.25)
                val rgb = AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f))
                r = AndroidColor.red(rgb)
                g = AndroidColor.green(rgb)
                b = AndroidColor.blue(rgb)
                bright = (maxBrightness * pulse).toInt().coerceIn(15, 100)
            }
            3 -> {
                // 3. Magiczne tył (Reverse rainbow sweep from Violet -> Blue -> Green -> Red)
                val hue = (360f - ((tick * 5f) % 360f)) % 360f
                val pulse = 0.65 + 0.35 * sin(tick * 0.25 + 1.5)
                val rgb = AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f))
                r = AndroidColor.red(rgb)
                g = AndroidColor.green(rgb)
                b = AndroidColor.blue(rgb)
                bright = (maxBrightness * pulse).toInt().coerceIn(15, 100)
            }
            4 -> {
                // 4. Energia 7 kolorów (7-color energetic burst & crisp white sparkle surge)
                val sevenColors = listOf(
                    Triple(255, 0, 0),     // Red
                    Triple(255, 140, 0),   // Orange
                    Triple(255, 240, 0),   // Yellow
                    Triple(0, 255, 50),    // Green
                    Triple(0, 220, 255),   // Cyan
                    Triple(30, 80, 255),   // Blue
                    Triple(190, 0, 255)    // Magenta
                )
                val step = tick % 14
                if (step % 2 == 1) {
                    // Energetic white flash between color steps
                    r = 255; g = 255; b = 255
                    bright = maxBrightness
                } else {
                    val c = sevenColors[(step / 2) % sevenColors.size]
                    r = c.first; g = c.second; b = c.third
                    bright = maxBrightness
                }
            }
            5 -> {
                val hue = (tick * 4f) % 360f
                val rgb = AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f))
                r = AndroidColor.red(rgb); g = AndroidColor.green(rgb); b = AndroidColor.blue(rgb)
            }
            6 -> {
                val wave = (sin(tick * 0.14) + 1.0) / 2.0
                r = 20; g = 180; b = 255
                bright = (10 + wave * (maxBrightness - 10)).toInt()
            }
            7 -> {
                val wave = (sin(tick * 0.12) + 1.0) / 2.0
                r = (255 * (1.0 - wave)).toInt(); g = (220 * wave).toInt(); b = 255
            }
            8 -> {
                r = 255; g = Random.nextInt(55, 125); b = Random.nextInt(0, 12)
                bright = (maxBrightness * Random.nextInt(65, 100) / 100).coerceIn(10, 100)
            }
            9 -> {
                val phase = tick % 6
                if (phase == 0 || phase == 2) {
                    r = 255; g = 0; b = 0
                } else if (phase == 3 || phase == 5) {
                    r = 0; g = 30; b = 255
                } else {
                    r = 0; g = 0; b = 0; bright = 5
                }
            }
            10 -> {
                val wave = (sin(tick * 0.1) + 1.0) / 2.0
                r = 0; g = (90 + wave * 165).toInt(); b = 255
            }
            11 -> {
                val wave = (sin(tick * 0.09) + 1.0) / 2.0
                r = (140 * wave).toInt(); g = (255 * (1.0 - wave * 0.7)).toInt(); b = (120 + 135 * wave).toInt()
            }
            12 -> {
                val wave = (sin(tick * 0.1) + 1.0) / 2.0
                r = 255; g = (35 + wave * 130).toInt(); b = (10 * wave).toInt()
            }
            13 -> {
                if (tick % 2 == 0) {
                    r = 255; g = 255; b = 255
                } else {
                    r = 10; g = 10; b = 20; bright = 5
                }
            }
            14 -> {
                val wave = (sin(tick * 0.12) + 1.0) / 2.0
                r = 10; g = 255; b = (40 + wave * 80).toInt()
                bright = (20 + wave * (maxBrightness - 20)).toInt()
            }
            15 -> {
                when ((tick / 4) % 3) {
                    0 -> { r = 255; g = 0; b = 0 }
                    1 -> { r = 0; g = 255; b = 0 }
                    else -> { r = 0; g = 0; b = 255 }
                }
            }
            else -> {
                val hue = (tick * 3f) % 360f
                val rgb = AndroidColor.HSVToColor(floatArrayOf(hue, 0.55f, 1f))
                r = AndroidColor.red(rgb); g = AndroidColor.green(rgb); b = AndroidColor.blue(rgb)
            }
        }

        val pkt = SurplifeBleProtocol.buildFastColorPacket(
            r = r,
            g = g,
            b = b,
            brightnessPercent = bright,
            colorOrder = activeColorOrder,
            sequence = nextSeq(),
            family = _activeDeviceFamily.value
        )
        enqueuePacket(pkt)
    }

    fun runProtocolProber() {
        val probes = SurplifeBleProtocol.buildProbeSequence(nextSeq(), _activeDeviceFamily.value)
        probes.forEachIndexed { idx, (label, pkt) ->
            handler.postDelayed({
                appendLog("TX [$label]: ${SurplifeBleProtocol.bytesToHex(pkt)}")
                enqueuePacket(pkt)
            }, idx * 150L)
        }
    }

    fun sendCustomHex(hexText: String) {
        stopAppEffectLoop()
        val bytes = SurplifeBleProtocol.parseHexString(hexText)
        if (bytes == null || bytes.isEmpty()) {
            _statusMessage.value = "Invalid HEX string"
            return
        }
        appendLog("TX [Custom]: ${SurplifeBleProtocol.bytesToHex(bytes)}")
        enqueuePacket(bytes)
        _statusMessage.value = "Sent ${bytes.size} bytes"
    }

    fun setPower(
        turnOn: Boolean,
        mode: SurplifeBleProtocol.PacketMode = SurplifeBleProtocol.PacketMode.ZENGGE_0B_STD
    ) {
        _isPowerOnState.value = turnOn
        if (!turnOn) {
            stopAppEffectLoop()
        }
        val pkts = SurplifeBleProtocol.buildPowerPackets(
            turnOn = turnOn,
            sequence = nextSeq(),
            mode = mode,
            family = _activeDeviceFamily.value
        )
        pkts.forEach { enqueuePacket(it) }
    }

    fun setSolidColor(
        r: Int,
        g: Int,
        b: Int,
        brightnessPercent: Int,
        colorOrder: SurplifeBleProtocol.ColorOrder = SurplifeBleProtocol.ColorOrder.GRB,
        mode: SurplifeBleProtocol.PacketMode = SurplifeBleProtocol.PacketMode.ZENGGE_0B_STD
    ) {
        stopAppEffectLoop()
        activeColorOrder = colorOrder
        _isPowerOnState.value = true
        _currentRgb.value = Triple(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
        _currentBrightness.value = brightnessPercent.coerceIn(1, 100)

        val pkts = SurplifeBleProtocol.buildSolidColorPackets(
            r = r,
            g = g,
            b = b,
            brightnessPercent = brightnessPercent,
            colorOrder = colorOrder,
            sequence = nextSeq(),
            mode = mode,
            family = _activeDeviceFamily.value
        )
        pkts.forEach { enqueuePacket(it) }
    }

    fun startSpiEffect(
        effectId: Int,
        speedPercent: Int = activeEffectSpeed,
        brightnessPercent: Int = _currentBrightness.value,
        colorOrder: SurplifeBleProtocol.ColorOrder = activeColorOrder,
        packetMode: SurplifeBleProtocol.PacketMode = SurplifeBleProtocol.PacketMode.ZENGGE_0B_STD,
        engineMode: SurplifeBleProtocol.EffectEngineMode = SurplifeBleProtocol.EffectEngineMode.HYBRID
    ) {
        _isPowerOnState.value = true
        activeColorOrder = colorOrder
        activeEffectId = effectId.coerceIn(1, 16)
        activeEffectSpeed = speedPercent.coerceIn(1, 100)
        activeEffectBrightness = brightnessPercent.coerceIn(1, 100)

        if (engineMode != SurplifeBleProtocol.EffectEngineMode.APP_ENGINE_ONLY) {
            val hwPkts = SurplifeBleProtocol.buildHardwareSpiEffectPackets(
                effectId = activeEffectId,
                speedPercent = activeEffectSpeed,
                brightnessPercent = activeEffectBrightness,
                sequence = nextSeq(),
                mode = packetMode,
                family = _activeDeviceFamily.value
            )
            hwPkts.forEach { enqueuePacket(it) }
        }

        if (engineMode != SurplifeBleProtocol.EffectEngineMode.HARDWARE_ONLY) {
            if (!_isEffectPlaying.value) {
                _isEffectPlaying.value = true
                animTick = 0
                handler.removeCallbacks(effectTicker)
                handler.postDelayed(effectTicker, 120L)
            }
            _statusMessage.value = "Animating Effect #$activeEffectId (Speed $activeEffectSpeed%)"
        } else {
            stopAppEffectLoop()
            _statusMessage.value = "Sent Hardware FX #$activeEffectId"
        }
    }

    fun updateEffectParams(speedPercent: Int, brightnessPercent: Int) {
        activeEffectSpeed = speedPercent.coerceIn(1, 100)
        activeEffectBrightness = brightnessPercent.coerceIn(1, 100)
        _currentBrightness.value = activeEffectBrightness
    }

    fun applySpiHardwareConfig(
        pixelCount: Int,
        icType: SurplifeBleProtocol.IcType,
        colorOrder: SurplifeBleProtocol.ColorOrder,
        mode: SurplifeBleProtocol.PacketMode
    ) {
        activeColorOrder = colorOrder
        if (_activeDeviceFamily.value == SurplifeBleProtocol.DeviceFamily.MELK_BLEDOM) {
            _statusMessage.value = "Saved color order (${colorOrder.name}) for MELK-OA10"
            return
        }
        val pkts = SurplifeBleProtocol.buildSpiConfigPackets(
            pixelCount = pixelCount,
            icType = icType,
            colorOrder = colorOrder,
            sequence = nextSeq(),
            mode = mode
        )
        pkts.forEach { enqueuePacket(it) }
        _statusMessage.value = "Sent SPI config ($pixelCount px, ${icType.label}, ${colorOrder.name})"
    }
}
