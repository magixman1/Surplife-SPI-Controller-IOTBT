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
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

data class ScannedBleDevice(
    val name: String,
    val address: String,
    val rssi: Int,
    val isLikelySurplife: Boolean
)

enum class ConnectionStatus {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED
}

@SuppressLint("MissingPermission")
class SurplifeBleManager(private val context: Context) {

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _scannedDevices = MutableStateFlow<List<ScannedBleDevice>>(emptyList())
    val scannedDevices: StateFlow<List<ScannedBleDevice>> = _scannedDevices.asStateFlow()

    private val _connectedDeviceName = MutableStateFlow<String?>(null)
    val connectedDeviceName: StateFlow<String?> = _connectedDeviceName.asStateFlow()

    private val _connectedDeviceAddress = MutableStateFlow<String?>(null)
    val connectedDeviceAddress: StateFlow<String?> = _connectedDeviceAddress.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready to scan for IOTBT625 / Surplife")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _gattDebugInfo = MutableStateFlow("Not connected yet")
    val gattDebugInfo: StateFlow<String> = _gattDebugInfo.asStateFlow()

    private val _lastTxHex = MutableStateFlow("None")
    val lastTxHex: StateFlow<String> = _lastTxHex.asStateFlow()

    private val _lastRxHex = MutableStateFlow("None")
    val lastRxHex: StateFlow<String> = _lastRxHex.asStateFlow()

    private var bluetoothGatt: BluetoothGatt? = null
    private var writableCharacteristics: List<BluetoothGattCharacteristic> = emptyList()
    private var sequenceCounter = 1
    private val handler = Handler(Looper.getMainLooper())

    private val writeQueue = ConcurrentLinkedQueue<Pair<BluetoothGattCharacteristic, ByteArray>>()
    @Volatile
    private var isWriting = false

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val rawName = result.scanRecord?.deviceName ?: device.name ?: "Unknown BLE Device"

            val lower = rawName.lowercase()
            val isSurplife = lower.contains("iotbt") ||
                lower.contains("lednet") ||
                lower.contains("surplife") ||
                lower.contains("zengge") ||
                lower.contains("ble") ||
                lower.contains("spi") ||
                lower.contains("magic")

            val currentList = _scannedDevices.value.toMutableList()
            val existingIndex = currentList.indexOfFirst { it.address == address }
            val entry = ScannedBleDevice(
                name = rawName,
                address = address,
                rssi = result.rssi,
                isLikelySurplife = isSurplife
            )

            if (existingIndex >= 0) {
                currentList[existingIndex] = entry
            } else {
                currentList.add(entry)
            }

            _scannedDevices.value = currentList.sortedWith(
                compareByDescending<ScannedBleDevice> { it.isLikelySurplife }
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
        _statusMessage.value = "Scanning for IOTBT625 / Surplife controllers..."

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(null, settings, scanCallback)

        handler.postDelayed({
            if (_connectionStatus.value == ConnectionStatus.SCANNING) {
                stopScan()
                _statusMessage.value = if (_scannedDevices.value.isEmpty()) {
                    "No devices found. Ensure USB 5V power is plugged in."
                } else {
                    "Scan complete. Tap IOTBT625 to connect."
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
        val device = try {
            bluetoothAdapter?.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            _statusMessage.value = "Invalid MAC address: $address"
            return
        } ?: return

        disconnect(silent = true)
        _connectionStatus.value = ConnectionStatus.CONNECTING
        _connectedDeviceName.value = displayName ?: device.name ?: "IOTBT625"
        _connectedDeviceAddress.value = address
        _statusMessage.value = "Connecting to ${_connectedDeviceName.value}..."

        bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect(silent: Boolean = false) {
        writeQueue.clear()
        isWriting = false
        try {
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
        } catch (_: Exception) {
        }
        bluetoothGatt = null
        writableCharacteristics = emptyList()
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
                _statusMessage.value = "Discovering GATT services..."
                gatt.requestMtu(247)
                handler.postDelayed({ gatt.discoverServices() }, 300L)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                writableCharacteristics = emptyList()
                writeQueue.clear()
                isWriting = false
                _connectionStatus.value = ConnectionStatus.DISCONNECTED
                _statusMessage.value = "Controller disconnected"
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _statusMessage.value = "Service discovery failed ($status)"
                return
            }

            val foundWrites = mutableListOf<BluetoothGattCharacteristic>()
            val notifyChars = mutableListOf<BluetoothGattCharacteristic>()
            val debugLines = mutableListOf<String>()

            for ((svcUuid, charUuid) in SurplifeBleProtocol.KNOWN_SERVICE_PAIRS) {
                val svc = gatt.getService(svcUuid)
                val ch = svc?.getCharacteristic(charUuid)
                if (ch != null && isWritable(ch) && foundWrites.none { it.uuid == ch.uuid }) {
                    foundWrites.add(ch)
                }
            }

            for (service in gatt.services) {
                val sUuid = service.uuid.toString().lowercase()
                if (sUuid.startsWith("00001800") || sUuid.startsWith("00001801")) continue
                val shortSvc = if (sUuid.length >= 8) sUuid.substring(4, 8).uppercase() else sUuid
                val charLabels = mutableListOf<String>()

                for (ch in service.characteristics) {
                    val cUuid = ch.uuid.toString()
                    val shortCh = if (cUuid.length >= 8) cUuid.substring(4, 8).uppercase() else cUuid
                    val props = ch.properties
                    val flagsList = mutableListOf<String>()
                    if (isWritable(ch)) flagsList.add("W")
                    if ((props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) flagsList.add("N")
                    if ((props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) flagsList.add("I")
                    if ((props and BluetoothGattCharacteristic.PROPERTY_READ) != 0) flagsList.add("R")
                    charLabels.add("$shortCh(${flagsList.joinToString("/")})")

                    if (isWritable(ch) && foundWrites.none { it.uuid == ch.uuid && it.service.uuid == service.uuid }) {
                        foundWrites.add(ch)
                    }
                    if ((props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                        (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
                    ) {
                        notifyChars.add(ch)
                    }
                }
                debugLines.add("Svc 0x$shortSvc -> ${charLabels.joinToString(", ")}")
            }

            writableCharacteristics = foundWrites
            _gattDebugInfo.value = if (debugLines.isEmpty()) {
                "No custom GATT services found"
            } else {
                debugLines.joinToString("\n")
            }

            enableNotificationsSequential(gatt, notifyChars, 0) {
                if (writableCharacteristics.isNotEmpty()) {
                    _connectionStatus.value = ConnectionStatus.CONNECTED
                    val firstUuid = writableCharacteristics.first().uuid.toString()
                    val primaryShort = if (firstUuid.length >= 8) firstUuid.substring(4, 8).uppercase() else firstUuid
                    _statusMessage.value = "Connected (${_connectedDeviceName.value} • Write 0x$primaryShort)"

                    for (pkt in SurplifeBleProtocol.buildHandshakePackets()) {
                        enqueuePacket(pkt)
                    }
                } else {
                    _statusMessage.value = "Connected, but no writable characteristic found."
                }
            }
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
            _lastRxHex.value = SurplifeBleProtocol.bytesToHex(data)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            _lastRxHex.value = SurplifeBleProtocol.bytesToHex(value)
        }
    }

    private fun enableNotificationsSequential(
        gatt: BluetoothGatt,
        chars: List<BluetoothGattCharacteristic>,
        index: Int,
        onComplete: () -> Unit
    ) {
        if (index >= chars.size) {
            onComplete()
            return
        }
        val ch = chars[index]
        gatt.setCharacteristicNotification(ch, true)
        val cccd = ch.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
        if (cccd != null) {
            val enableVal = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, enableVal)
            } else {
                @Suppress("DEPRECATION")
                cccd.value = enableVal
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
        }
        handler.postDelayed({
            enableNotificationsSequential(gatt, chars, index + 1, onComplete)
        }, 180L)
    }

    private fun isWritable(ch: BluetoothGattCharacteristic): Boolean {
        val props = ch.properties
        return (props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
            (props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
    }

    private fun nextSeq(): Int {
        val current = sequenceCounter
        sequenceCounter = if (sequenceCounter >= 255) 1 else sequenceCounter + 1
        return current
    }

    private fun enqueuePacket(packet: ByteArray) {
        val targets = writableCharacteristics
        if (bluetoothGatt == null || targets.isEmpty()) return

        for (ch in targets.take(2)) {
            writeQueue.add(ch to packet)
        }
        _lastTxHex.value = SurplifeBleProtocol.bytesToHex(packet)
        processNextWrite()
    }

    private fun processNextWrite() {
        if (isWriting) return
        val gatt = bluetoothGatt ?: return
        val next = writeQueue.poll() ?: return
        val (char, packet) = next

        isWriting = true
        val writeType = if ((char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }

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
        }, 45L)
    }

    fun setPower(turnOn: Boolean, mode: SurplifeBleProtocol.PacketMode) {
        val pkts = SurplifeBleProtocol.buildPowerPackets(turnOn, nextSeq(), mode)
        pkts.forEach { enqueuePacket(it) }
    }

    fun setSolidColor(
        r: Int,
        g: Int,
        b: Int,
        brightnessPercent: Int,
        colorOrder: SurplifeBleProtocol.ColorOrder,
        mode: SurplifeBleProtocol.PacketMode
    ) {
        val pkts = SurplifeBleProtocol.buildSolidColorPackets(
            r = r,
            g = g,
            b = b,
            brightnessPercent = brightnessPercent,
            colorOrder = colorOrder,
            sequence = nextSeq(),
            mode = mode
        )
        pkts.forEach { enqueuePacket(it) }
    }

    fun setSpiEffect(
        effectId: Int,
        speedPercent: Int,
        brightnessPercent: Int,
        mode: SurplifeBleProtocol.PacketMode
    ) {
        val pkts = SurplifeBleProtocol.buildSpiEffectPackets(
            effectId = effectId,
            speedPercent = speedPercent,
            brightnessPercent = brightnessPercent,
            sequence = nextSeq(),
            mode = mode
        )
        pkts.forEach { enqueuePacket(it) }
    }

    fun applySpiHardwareConfig(
        pixelCount: Int,
        icType: SurplifeBleProtocol.IcType,
        colorOrder: SurplifeBleProtocol.ColorOrder,
        mode: SurplifeBleProtocol.PacketMode
    ) {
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
