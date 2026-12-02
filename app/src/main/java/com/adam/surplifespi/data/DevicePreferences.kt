package com.adam.surplifespi.data

import android.content.Context
import com.adam.surplifespi.ble.SurplifeBleProtocol

data class SavedControllerConfig(
    val savedAddress: String,
    val savedName: String,
    val pixelCount: Int,
    val colorOrder: SurplifeBleProtocol.ColorOrder,
    val icType: SurplifeBleProtocol.IcType,
    val packetMode: SurplifeBleProtocol.PacketMode,
    val webhookPort: Int,
    val webhookEnabled: Boolean
)

class DevicePreferences(context: Context) {
    private val prefs = context.getSharedPreferences("surplife_spi_prefs", Context.MODE_PRIVATE)

    fun saveController(
        address: String,
        name: String,
        pixelCount: Int,
        colorOrder: SurplifeBleProtocol.ColorOrder,
        icType: SurplifeBleProtocol.IcType,
        packetMode: SurplifeBleProtocol.PacketMode
    ) {
        prefs.edit()
            .putString("saved_address", address)
            .putString("saved_name", name)
            .putInt("pixel_count", pixelCount.coerceIn(1, 2048))
            .putString("color_order", colorOrder.name)
            .putString("ic_type", icType.name)
            .putString("packet_mode", packetMode.name)
            .apply()
    }

    fun saveWebhookSettings(port: Int, enabled: Boolean) {
        prefs.edit()
            .putInt("webhook_port", port.coerceIn(1024, 65535))
            .putBoolean("webhook_enabled", enabled)
            .apply()
    }

    fun loadConfig(): SavedControllerConfig {
        val address = prefs.getString("saved_address", "") ?: ""
        val name = prefs.getString("saved_name", "IOTBT625") ?: "IOTBT625"
        val pixels = prefs.getInt("pixel_count", 60).coerceIn(1, 2048)
        val orderName = prefs.getString("color_order", SurplifeBleProtocol.ColorOrder.GRB.name)
        val icName = prefs.getString("ic_type", SurplifeBleProtocol.IcType.WS2812B.name)
        val modeName = prefs.getString("packet_mode", SurplifeBleProtocol.PacketMode.ZENGGE_0B_STD.name)
        val port = prefs.getInt("webhook_port", 8080)
        val webhookEnabled = prefs.getBoolean("webhook_enabled", true)

        val order = runCatching {
            SurplifeBleProtocol.ColorOrder.valueOf(orderName ?: "GRB")
        }.getOrDefault(SurplifeBleProtocol.ColorOrder.GRB)

        val ic = runCatching {
            SurplifeBleProtocol.IcType.valueOf(icName ?: "WS2812B")
        }.getOrDefault(SurplifeBleProtocol.IcType.WS2812B)

        val mode = runCatching {
            SurplifeBleProtocol.PacketMode.valueOf(modeName ?: "ZENGGE_0B_STD")
        }.getOrDefault(SurplifeBleProtocol.PacketMode.ZENGGE_0B_STD)

        return SavedControllerConfig(
            savedAddress = address,
            savedName = name,
            pixelCount = pixels,
            colorOrder = order,
            icType = ic,
            packetMode = mode,
            webhookPort = port,
            webhookEnabled = webhookEnabled
        )
    }
}
