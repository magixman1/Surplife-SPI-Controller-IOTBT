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

    private val _statusMessage = MutableStateFlow("Ready to scan for IOTBT625")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _gattDebugInfo = MutableStateFlow("Not connected yet")
    val gattDebugInfo: StateFlow<String> = _gattDebugInfo.asStateFlow()

    private val _lastTxHex = MutableStateFlow("None")
    val lastTxHex: StateFlow<String> = _lastTxHex.asStateFlow()

    private val _lastRxHex = MutableStateFlow("None")
    val lastRxHex: StateFlow<String> = _lastRxHex.asStateFlow()

    private val _probeLog = MutableStateFlow<List<String>>(emptyList())
    val probeLog: StateFlow<List<String>> = _probeLog.asStateFlow()

    private var bluetoothGatt: BluetoothGatt? = null
    private var ledWriteCharacteristic: BluetoothGattCharacteristic? = null
    private var sequenceCounter = 1
    private val handler = Handler(Looper.getMainLooper())

    private val writeQueue = ConcurrentLinkedQueue<Pair<ByteArray, Int>>()
    @Volatile
    private var isWriting = false

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    private fun appendLog(line: String) {
        val updated = (_probeLog.value + line).takeLast(14)
        _probeLog.value = updated
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val rawName = result.scanRecord?.deviceName ?: device.name ?: "Unknown BLE Device"

            val lower = rawName.lowercase()
            val isSurplife = lower.contains("iotbt") ||
                lower.contains("lednet") ||
                lower.contains("surplife") ||
                lower.contains("zengge")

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
        _statusMessage.value = "Scanning for IOTBT625..."

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(null, settings, scanCallback)

        handler.postDelayed({
            if (_connectionStatus.value == ConnectionStatus.SCANNING) {
                stopScan()
                _statusMessage.value = if (_scannedDevices.value.isEmpty()) {
                    "No devices found. Check 5V USB power."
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
        _probeLog.value = emptyList()
        _lastRxHex.value = "None"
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
                appendLog("BLE Connected (status=$status, bond=${gatt.device.bondState})")
                _statusMessage.value = "Requesting MTU & discovering services..."
                gatt.requestMtu(247)
                handler.postDelayed({ gatt.discoverServices() }, 400L)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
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

            val zenggeSvc = gatt.getService(SurplifeBleProtocol.ZENGGE_SERVICE_UUID)
            val writeChar = zenggeSvc?.getCharacteristic(SurplifeBleProtocol.ZENGGE_WRITE_UUID)
            val notifyChar = zenggeSvc?.getCharacteristic(SurplifeBleProtocol.ZENGGE_NOTIFY_UUID)

            ledWriteCharacteristic = writeChar
            val propsVal = writeChar?.properties ?: 0
            _gattDebugInfo.value = if (writeChar != null) {
                "Svc 0xFFFF -> Write 0xFF01 (props=0x${propsVal.toString(16)}), Notify 0xFF02"
            } else {
                "Warning: Svc 0xFFFF / 0xFF01 not found"
            }

            if (notifyChar != null) {
                val subOk = gatt.setCharacteristicNotification(notifyChar, true)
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
                    appendLog("CCCD 0x2902 enabled on 0xFF02 (sub=$subOk)")
                } else {
                    appendLog("Warning: No 0x2902 descriptor on 0xFF02")
                }
            }

            handler.postDelayed({
                if (ledWriteCharacteristic != null) {
                    _connectionStatus.value = ConnectionStatus.CONNECTED
                    _statusMessage.value = "Connected to ${_connectedDeviceName.value}"
                    runProtocolProber()
                }
            }, 350L)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            appendLog("CCCD Write callback status=$status")
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                appendLog("Write FAILED status=$status on 0xFF01")
            }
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

    /**
     * Enqueues a packet using BOTH WRITE_TYPE_NO_RESPONSE and WRITE_TYPE_DEFAULT if supported,
     * ensuring IOTBT625 accepts the frame regardless of its BLE stack write-type filter.
     */
    private fun enqueuePacket(packet: ByteArray, dualWriteType: Boolean = true) {
        val char = ledWriteCharacteristic ?: return
        if (bluetoothGatt == null) return

        val supportsWnr = (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val supportsWr = (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0

        if (dualWriteType && supportsWnr && supportsWr) {
            writeQueue.add(packet to BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
            writeQueue.add(packet to BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        } else if (supportsWnr) {
            writeQueue.add(packet to BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
        } else {
            writeQueue.add(packet to BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        }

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
            appendLog("writeCharacteristic returned false (type=$writeType)")
        }

        handler.postDelayed({
            if (isWriting) {
                isWriting = false
                processNextWrite()
            }
        }, 65L)
    }

    fun runProtocolProber() {
        appendLog("Starting 10-variant IOTBT625 probe...")
        val probes = SurplifeBleProtocol.buildProbeSequence(nextSeq())
        probes.forEachIndexed { idx, (label, pkt) ->
            handler.postDelayed({
                appendLog("TX [$label]: ${SurplifeBleProtocol.bytesToHex(pkt)}")
                enqueuePacket(pkt, dualWriteType = true)
            }, idx * 220L)
        }
    }

    fun sendCustomHex(hexText: String) {
        val bytes = SurplifeBleProtocol.parseHexString(hexText)
        if (bytes == null || bytes.isEmpty()) {
            _statusMessage.value = "Invalid HEX string (example: 71 23 0F A3)"
            return
        }
        appendLog("TX [Custom]: ${SurplifeBleProtocol.bytesToHex(bytes)}")
        enqueuePacket(bytes, dualWriteType = true)
        _statusMessage.value = "Sent ${bytes.size} bytes to 0xFF01"
    }

    fun requestBlePairBond() {
        val device = bluetoothGatt?.device ?: return
        val started = device.createBond()
        appendLog("Requested BLE createBond() -> $started")
        _statusMessage.value = "Requested Bluetooth pairing with IOTBT625..."
    }

    fun setPower(turnOn: Boolean, mode: SurplifeBleProtocol.PacketMode) {
        val pkts = SurplifeBleProtocol.buildPowerPackets(turnOn, nextSeq(), mode)
        pkts.forEach { enqueuePacket(it, dualWriteType = false) }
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
        pkts.forEach { enqueuePacket(it, dualWriteType = false) }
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
        pkts.forEach { enqueuePacket(it, dualWriteType = false) }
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
        pkts.forEach { enqueuePacket(it, dualWriteType = false) }
        _statusMessage.value = "Sent SPI config ($pixelCount px, ${icType.label}, ${colorOrder.name})"
    }
}
