package com.adam.surplifespi.ble

import android.graphics.Color as AndroidColor
import java.util.UUID

object SurplifeBleProtocol {

    val ZENGGE_SERVICE_UUID: UUID = UUID.fromString("0000ffff-0000-1000-8000-00805f9b34fb")
    val ZENGGE_WRITE_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
    val ZENGGE_NOTIFY_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")

    enum class PacketMode(val label: String) {
        ZENGGE_0B_STD("Zengge 0x0B Frame (Standard)"),
        ZENGGE_0B_DUAL("Zengge 0x0B + Legacy Dual"),
        RAW_ZENGGE("Raw Unframed")
    }

    enum class EffectEngineMode(val label: String) {
        HYBRID("Hybrid (Hardware + App Engine)"),
        APP_ENGINE_ONLY("App Live Engine (Guaranteed)"),
        HARDWARE_ONLY("Controller Hardware Opcodes Only")
    }

    enum class ColorOrder(val label: String, val code: Byte) {
        GRB("GRB (WS2812B)", 0x03),
        RGB("RGB", 0x01),
        RBG("RBG", 0x02),
        GBR("GBR", 0x04),
        BRG("BRG", 0x05),
        BGR("BGR", 0x06)
    }

    enum class IcType(val label: String, val code: Byte) {
        WS2812B("WS2812B / SK6812", 0x01),
        SM16703("SM16703", 0x02),
        UCS1903("UCS1903", 0x03),
        WS2811("WS2811", 0x04),
        TM1814("TM1814", 0x05)
    }

    data class BuiltInEffect(
        val id: Int,
        val name: String,
        val category: String
    )

    val BUILT_IN_EFFECTS = listOf(
        BuiltInEffect(1, "Rainbow Spectrum Cycle", "Symphony"),
        BuiltInEffect(2, "Breathing Pulse", "Calm"),
        BuiltInEffect(3, "Cyberpunk Neon Fade", "Dynamic"),
        BuiltInEffect(4, "Warm Candle / Fire Flicker", "Ambient"),
        BuiltInEffect(5, "Police Red/Blue Strobe", "Party"),
        BuiltInEffect(6, "Ocean Deep Wave", "Calm"),
        BuiltInEffect(7, "Aurora Borealis", "Symphony"),
        BuiltInEffect(8, "Sunset Horizon", "Ambient"),
        BuiltInEffect(9, "Club Strobe Flash", "Party"),
        BuiltInEffect(10, "Emerald Forest Pulse", "Calm"),
        BuiltInEffect(11, "RGB Primary Jump", "Party"),
        BuiltInEffect(12, "Pastel Dream Fade", "Symphony")
    )

    private fun checksum(bytes: ByteArray): Byte {
        var sum = 0
        for (b in bytes) {
            sum += (b.toInt() and 0xFF)
        }
        return (sum and 0xFF).toByte()
    }

    fun wrapZengge0BFrame(payload: ByteArray, sequence: Int, markerByte: Byte = 0x0B): ByteArray {
        val seqByte = (sequence and 0xFF).toByte()
        val wordLen = payload.size + 1
        val remLen = payload.size + 2
        val header = byteArrayOf(
            0x00,
            seqByte,
            0x80.toByte(),
            0x00,
            ((wordLen shr 8) and 0xFF).toByte(),
            (wordLen and 0xFF).toByte(),
            (remLen and 0xFF).toByte(),
            markerByte
        )
        return header + payload + checksum(payload)
    }

    fun wrapLegacyFrame(payload: ByteArray, sequence: Int): ByteArray {
        val seqByte = (sequence and 0xFF).toByte()
        val fullPayload = payload + checksum(payload)
        val len = fullPayload.size
        val header = byteArrayOf(
            0x00,
            seqByte,
            0x80.toByte(),
            0x00,
            0x00,
            ((len shr 8) and 0xFF).toByte(),
            (len and 0xFF).toByte(),
            (len and 0xFF).toByte()
        )
        return header + fullPayload
    }

    fun formatForMode(payload: ByteArray, sequence: Int, mode: PacketMode): List<ByteArray> {
        return when (mode) {
            PacketMode.ZENGGE_0B_STD -> listOf(wrapZengge0BFrame(payload, sequence, 0x0B))
            PacketMode.ZENGGE_0B_DUAL -> listOf(
                wrapZengge0BFrame(payload, sequence, 0x0B),
                wrapLegacyFrame(payload, sequence + 1)
            )
            PacketMode.RAW_ZENGGE -> listOf(payload + checksum(payload))
        }
    }

    fun buildProbeSequence(sequenceStart: Int): List<Pair<String, ByteArray>> {
        val stateQuery = byteArrayOf(0x81.toByte(), 0x8A.toByte(), 0x8B.toByte())
        val powerOn = byteArrayOf(0x71, 0x23, 0x0F)
        return listOf(
            "0x0B State Query (0x81)" to wrapZengge0BFrame(stateQuery, sequenceStart, 0x0B),
            "0x0B Power ON (0x71)" to wrapZengge0BFrame(powerOn, sequenceStart + 1, 0x0B)
        )
    }

    fun buildPowerPackets(turnOn: Boolean, sequence: Int, mode: PacketMode): List<ByteArray> {
        val state: Byte = if (turnOn) 0x23 else 0x24
        val payload = byteArrayOf(0x71, state, 0x0F)
        return formatForMode(payload, sequence, mode)
    }

    /**
     * Single-packet fast HSV + RGB update used by both Solid Color and the Live App Effect Engine
     */
    fun buildFastColorPacket(
        r: Int,
        g: Int,
        b: Int,
        brightnessPercent: Int,
        sequence: Int
    ): ByteArray {
        val hsv = FloatArray(3)
        AndroidColor.RGBToHSV(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255), hsv)
        val hueHalf = ((hsv[0] / 2f).toInt()).coerceIn(0, 180).toByte()
        val satPct = ((hsv[1] * 100f).toInt()).coerceIn(0, 100).toByte()
        val valPct = brightnessPercent.coerceIn(1, 100).toByte()

        val payload3B = byteArrayOf(
            0x3B,
            0xA1.toByte(),
            hueHalf,
            satPct,
            valPct,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00
        )
        return wrapZengge0BFrame(payload3B, sequence, 0x0B)
    }

    fun buildSolidColorPackets(
        r: Int,
        g: Int,
        b: Int,
        brightnessPercent: Int,
        colorOrder: ColorOrder,
        sequence: Int,
        mode: PacketMode
    ): List<ByteArray> {
        val scale = (brightnessPercent.coerceIn(1, 100)) / 100f
        val sr = (r.coerceIn(0, 255) * scale).toInt()
        val sg = (g.coerceIn(0, 255) * scale).toInt()
        val sb = (b.coerceIn(0, 255) * scale).toInt()

        val (c1, c2, c3) = when (colorOrder) {
            ColorOrder.RGB -> Triple(sr, sg, sb)
            ColorOrder.RBG -> Triple(sr, sb, sg)
            ColorOrder.GRB -> Triple(sg, sr, sb)
            ColorOrder.GBR -> Triple(sg, sb, sr)
            ColorOrder.BRG -> Triple(sb, sr, sg)
            ColorOrder.BGR -> Triple(sb, sg, sr)
        }

        val hsv = FloatArray(3)
        AndroidColor.RGBToHSV(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255), hsv)
        val hueHalf = ((hsv[0] / 2f).toInt()).coerceIn(0, 180).toByte()
        val satPct = ((hsv[1] * 100f).toInt()).coerceIn(0, 100).toByte()
        val valPct = brightnessPercent.coerceIn(1, 100).toByte()

        val payload3B = byteArrayOf(
            0x3B,
            0xA1.toByte(),
            hueHalf,
            satPct,
            valPct,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00,
            0x00
        )

        val payload31 = byteArrayOf(
            0x31,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            0x00,
            0xF0.toByte(),
            0x0F
        )

        return formatForMode(payload3B, sequence, mode) +
            formatForMode(payload31, sequence + 2, mode)
    }

    /**
     * Hardware SPI Effect Opcodes for Zengge IOTBT625 (0x38 Built-In Mode, 0x41 Symphony Palette, 0x5A SPI FX)
     */
    fun buildHardwareSpiEffectPackets(
        effectId: Int,
        speedPercent: Int,
        brightnessPercent: Int,
        sequence: Int,
        mode: PacketMode
    ): List<ByteArray> {
        val modeByte = (0x24 + effectId.coerceIn(1, 30)).toByte() // Zengge built-in modes 0x25..0x38
        val speedInv = (32 - ((speedPercent.coerceIn(1, 100) * 31) / 100)).coerceIn(1, 31).toByte()
        val speedPct = speedPercent.coerceIn(1, 100).toByte()
        val brightPct = brightnessPercent.coerceIn(1, 100).toByte()

        // 1. Zengge 0x38 Built-In Mode command (standard on Zengge HSV/SPI controllers)
        val payload38 = byteArrayOf(
            0x38,
            modeByte,
            speedInv,
            brightPct
        )

        // 2. Zengge 0x41 Symphony Multi-Color Palette Animation
        val payload41 = byteArrayOf(
            0x41,
            effectId.coerceIn(1, 100).toByte(),
            speedPct,
            brightPct,
            0x03, // 3 colors in palette
            0xFF.toByte(), 0x00, 0x00,
            0x00, 0xFF.toByte(), 0x00,
            0x00, 0x00, 0xFF.toByte(),
            0x0F
        )

        // 3. Zengge 0x5A Addressable SPI Effect Trigger
        val payload5A = byteArrayOf(
            0x5A,
            0x00,
            effectId.coerceIn(1, 255).toByte(),
            speedPct,
            brightPct,
            0x0F
        )

        return formatForMode(payload38, sequence, mode) +
            formatForMode(payload41, sequence + 1, mode) +
            formatForMode(payload5A, sequence + 2, mode)
    }

    fun buildSpiConfigPackets(
        pixelCount: Int,
        icType: IcType,
        colorOrder: ColorOrder,
        sequence: Int,
        mode: PacketMode
    ): List<ByteArray> {
        val pixels = pixelCount.coerceIn(1, 2048)
        val countHi = ((pixels shr 8) and 0xFF).toByte()
        val countLo = (pixels and 0xFF).toByte()

        val payload62Std = byteArrayOf(
            0x62,
            countHi,
            countLo,
            icType.code,
            colorOrder.code,
            0x0F
        )

        val payload62Ext = byteArrayOf(
            0x62,
            countHi,
            countLo,
            0x00,
            0x01,
            icType.code,
            colorOrder.code,
            0x32,
            0x0F
        )

        return formatForMode(payload62Std, sequence, mode) +
            formatForMode(payload62Ext, sequence + 1, mode)
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }

    fun parseHexString(input: String): ByteArray? {
        val cleaned = input.replace("0x", "", ignoreCase = true)
            .replace(",", " ")
            .trim()
        if (cleaned.isEmpty()) return null
        val tokens = cleaned.split(Regex("""\s+"""))
        return try {
            tokens.map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}
