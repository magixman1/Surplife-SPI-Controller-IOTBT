package com.adam.surplifespi.webhook

import com.adam.surplifespi.ble.ConnectionStatus
import com.adam.surplifespi.ble.SurplifeBleManager
import com.adam.surplifespi.data.DevicePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class LocalWebhookServer(
    private val bleManager: SurplifeBleManager,
    private val prefs: DevicePreferences
) {
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var isRunning = false

    private val _isServerRunning = MutableStateFlow(false)
    val isServerRunning: StateFlow<Boolean> = _isServerRunning.asStateFlow()

    private val _serverPort = MutableStateFlow(8080)
    val serverPort: StateFlow<Int> = _serverPort.asStateFlow()

    private val _webhookLogs = MutableStateFlow<List<String>>(emptyList())
    val webhookLogs: StateFlow<List<String>> = _webhookLogs.asStateFlow()

    private val zoneState = mutableListOf<Triple<Int, Int, Int>>().apply {
        repeat(30) { add(Triple(56, 189, 248)) }
    }

    private fun logEvent(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        _webhookLogs.value = (_webhookLogs.value + "[$ts] $msg").takeLast(12)
    }

    fun getLocalIpAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        return addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
            "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    fun start(port: Int = 8080) {
        if (isRunning) return
        _serverPort.value = port

        thread(name = "SurplifeWebhookServer", isDaemon = true) {
            try {
                val socket = ServerSocket(port)
                serverSocket = socket
                isRunning = true
                _isServerRunning.value = true
                logEvent("Webhook listener started on port $port")

                while (isRunning) {
                    val client = try {
                        socket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    thread(isDaemon = true) { handleClient(client) }
                }
            } catch (e: Exception) {
                logEvent("Server error: ${e.message}")
            } finally {
                isRunning = false
                _isServerRunning.value = false
            }
        }
    }

    fun stop() {
        isRunning = false
        _isServerRunning.value = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        logEvent("Webhook listener stopped")
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 4000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val writer = OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8)

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0].uppercase()
            val rawTarget = parts[1]

            var contentLength = 0
            var line: String?
            while (reader.readLine().also { line = it } != null && !line.isNullOrEmpty()) {
                val lower = line!!.lowercase()
                if (lower.startsWith("content-length:")) {
                    contentLength = lower.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            var body = ""
            if (contentLength > 0 && contentLength < 16384) {
                val buf = CharArray(contentLength)
                var totalRead = 0
                while (totalRead < contentLength) {
                    val count = reader.read(buf, totalRead, contentLength - totalRead)
                    if (count == -1) break
                    totalRead += count
                }
                body = String(buf, 0, totalRead)
            }

            val responseJson = dispatchRoute(method, rawTarget, body)
            val respBytes = responseJson.toByteArray(Charsets.UTF_8)

            writer.write("HTTP/1.1 200 OK\r\n")
            writer.write("Content-Type: application/json; charset=utf-8\r\n")
            writer.write("Access-Control-Allow-Origin: *\r\n")
            writer.write("Content-Length: ${respBytes.size}\r\n")
            writer.write("Connection: close\r\n\r\n")
            writer.write(responseJson)
            writer.flush()
        }
    }

    private fun ensureBleConnected(): Boolean {
        if (bleManager.connectionStatus.value == ConnectionStatus.CONNECTED) return true
        val saved = prefs.loadConfig()
        if (saved.savedAddress.isNotBlank()) {
            logEvent("Auto-connecting BLE to ${saved.savedAddress}...")
            bleManager.connect(saved.savedAddress, saved.savedName)
            Thread.sleep(1600L)
        }
        return bleManager.connectionStatus.value == ConnectionStatus.CONNECTED
    }

    private fun dispatchRoute(method: String, rawTarget: String, body: String): String {
        val path = rawTarget.substringBefore("?").trimEnd('/').ifEmpty { "/" }
        val query = rawTarget.substringAfter("?", "")
        val params = mutableMapOf<String, String>()

        if (query.isNotEmpty()) {
            for (pair in query.split("&")) {
                val kv = pair.split("=", limit = 2)
                if (kv.size == 2) {
                    params[URLDecoder.decode(kv[0], "UTF-8").lowercase()] =
                        URLDecoder.decode(kv[1], "UTF-8")
                }
            }
        }

        if (body.trim().startsWith("{")) {
            runCatching {
                val json = JSONObject(body)
                json.keys().forEach { key ->
                    params[key.lowercase()] = json.optString(key)
                }
            }
        }

        val cfg = prefs.loadConfig()

        return when (path.lowercase()) {
            "/on", "/power/on" -> {
                ensureBleConnected()
                bleManager.setPower(true, cfg.packetMode)
                logEvent("$method $rawTarget -> Power ON")
                statusJson("on")
            }
            "/off", "/power/off" -> {
                ensureBleConnected()
                bleManager.setPower(false, cfg.packetMode)
                logEvent("$method $rawTarget -> Power OFF")
                statusJson("off")
            }
            "/toggle" -> {
                ensureBleConnected()
                val nextState = !bleManager.isPowerOnState.value
                bleManager.setPower(nextState, cfg.packetMode)
                logEvent("$method $rawTarget -> Toggle (${if (nextState) "ON" else "OFF"})")
                statusJson(if (nextState) "on" else "off")
            }
            "/color" -> {
                ensureBleConnected()
                val hex = params["hex"]?.removePrefix("#")
                var r = params["r"]?.toIntOrNull()
                var g = params["g"]?.toIntOrNull()
                var b = params["b"]?.toIntOrNull()
                if (!hex.isNullOrBlank() && hex.length == 6) {
                    r = hex.substring(0, 2).toIntOrNull(16)
                    g = hex.substring(2, 4).toIntOrNull(16)
                    b = hex.substring(4, 6).toIntOrNull(16)
                }
                val finalR = (r ?: 255).coerceIn(0, 255)
                val finalG = (g ?: 255).coerceIn(0, 255)
                val finalB = (b ?: 255).coerceIn(0, 255)
                val bright = (params["brightness"] ?: params["level"])?.toIntOrNull()
                    ?: bleManager.currentBrightness.value

                bleManager.setSolidColor(finalR, finalG, finalB, bright, cfg.colorOrder, cfg.packetMode)
                logEvent("$method $rawTarget -> RGB($finalR,$finalG,$finalB) @ $bright%")
                statusJson("color_set")
            }
            "/zone" -> {
                ensureBleConnected()
                val zoneIdx = ((params["id"] ?: params["zone"] ?: "1").toIntOrNull() ?: 1).coerceIn(1, 30) - 1
                val hex = params["hex"]?.removePrefix("#")
                var r = params["r"]?.toIntOrNull()
                var g = params["g"]?.toIntOrNull()
                var b = params["b"]?.toIntOrNull()
                if (!hex.isNullOrBlank() && hex.length == 6) {
                    r = hex.substring(0, 2).toIntOrNull(16)
                    g = hex.substring(2, 4).toIntOrNull(16)
                    b = hex.substring(4, 6).toIntOrNull(16)
                }
                val finalR = (r ?: 255).coerceIn(0, 255)
                val finalG = (g ?: 255).coerceIn(0, 255)
                val finalB = (b ?: 255).coerceIn(0, 255)
                zoneState[zoneIdx] = Triple(finalR, finalG, finalB)

                val numZones = (cfg.pixelCount / 10).coerceIn(1, 30)
                bleManager.applyZoneColors(
                    zoneColors = zoneState.take(numZones),
                    ledsPerZone = 10,
                    brightnessPercent = bleManager.currentBrightness.value,
                    colorOrder = cfg.colorOrder,
                    mode = cfg.packetMode
                )
                logEvent("$method $rawTarget -> Zone #${zoneIdx + 1} RGB($finalR,$finalG,$finalB)")
                statusJson("zone_${zoneIdx + 1}_set")
            }
            "/brightness", "/dimmer" -> {
                ensureBleConnected()
                val level = (params["level"] ?: params["brightness"] ?: "100").toIntOrNull()?.coerceIn(1, 100) ?: 100
                val (r, g, b) = bleManager.currentRgb.value
                bleManager.setSolidColor(r, g, b, level, cfg.colorOrder, cfg.packetMode)
                logEvent("$method $rawTarget -> Brightness $level%")
                statusJson("brightness_set")
            }
            "/effect" -> {
                ensureBleConnected()
                val id = (params["id"] ?: params["mode"] ?: "1").toIntOrNull()?.coerceIn(1, 12) ?: 1
                val speed = (params["speed"] ?: "32").toIntOrNull()?.coerceIn(1, 100) ?: 32
                val bright = (params["brightness"] ?: params["level"])?.toIntOrNull()
                    ?: bleManager.currentBrightness.value
                bleManager.startSpiEffect(id, speed, bright, cfg.colorOrder, cfg.packetMode)
                logEvent("$method $rawTarget -> Autonomous FX #$id (speed=$speed%)")
                statusJson("effect_started")
            }
            "/webhook", "/smartthings" -> {
                ensureBleConnected()
                val sw = params["switch"]?.lowercase()
                val cmd = params["command"]?.lowercase()
                when {
                    sw == "on" || cmd == "on" -> {
                        bleManager.setPower(true, cfg.packetMode)
                        logEvent("SmartThings JSON -> ON")
                        statusJson("on")
                    }
                    sw == "off" || cmd == "off" -> {
                        bleManager.setPower(false, cfg.packetMode)
                        logEvent("SmartThings JSON -> OFF")
                        statusJson("off")
                    }
                    params.containsKey("zone") -> {
                        dispatchRoute(method, "/zone", body)
                    }
                    params.containsKey("effect") -> {
                        val id = params["effect"]?.toIntOrNull()?.coerceIn(1, 12) ?: 1
                        bleManager.startSpiEffect(id, 32, bleManager.currentBrightness.value, cfg.colorOrder, cfg.packetMode)
                        logEvent("SmartThings JSON -> Autonomous FX #$id")
                        statusJson("effect_$id")
                    }
                    params.containsKey("r") || params.containsKey("hex") -> {
                        dispatchRoute(method, "/color", body)
                    }
                    params.containsKey("level") || params.containsKey("brightness") -> {
                        dispatchRoute(method, "/brightness", body)
                    }
                    else -> statusJson("ok")
                }
            }
            else -> statusJson("ready")
        }
    }

    private fun statusJson(action: String): String {
        val (r, g, b) = bleManager.currentRgb.value
        val connected = bleManager.connectionStatus.value == ConnectionStatus.CONNECTED
        val power = if (bleManager.isPowerOnState.value) "on" else "off"
        val bright = bleManager.currentBrightness.value
        val devName = bleManager.connectedDeviceName.value ?: "none"
        return """{"ok":true,"action":"$action","device":"$devName","ble_connected":$connected,"switch":"$power","level":$bright,"rgb":[$r,$g,$b]}"""
    }
}
