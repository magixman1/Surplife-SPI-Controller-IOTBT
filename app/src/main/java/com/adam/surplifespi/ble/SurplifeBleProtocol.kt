package com.adam.surplifespi.ble

import android.graphics.Color as AndroidColor
import java.util.UUID

/**
 * Exact Zengge / Surplife BLE protocol (8none1/zengge_lednetwf & IOTBT625):
 * Header (8 bytes):
 *   [0] = 0x00 (flags: single fragment)
 *   [1] = seq  (incrementing command counter)
 *   [2] = 0x80 (last/only fragment flag)
 *   [3] = 0x00 (fragment index 0)
 *   [4..5] = (payload.size + 1) big-endian 16-bit word
 *   [6] = (payload.size + 2) remaining byte count including checksum
 *   [7] = 0x0B (mandatory Zengge command marker byte; 0x0A for init queries)
 * Body:
 *   [...payload]
 *   [checksum] = sum(payload bytes) & 0xFF
 */
object SurplifeBleProtocol {

    val ZENGGE_SERVICE_UUID: UUID = UUID.fromString("0000ffff-0000-1000-8000-00805f9b34fb")
    val ZENGGE_WRITE_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
    val ZENGGE_NOTIFY_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")

    enum class PacketMode(val label: String) {
        ZENGGE_0B_STD("Zengge 0x0B Frame (Standard)"),
        ZENGGE_0B_DUAL("Zengge 0x0B + Legacy Dual"),
        RAW_ZENGGE("Raw Unframed")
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
        BuiltInEffect(1, "Rainbow Flow", "Symphony"),
        BuiltInEffect(2, "Rainbow Comet", "Symphony"),
        BuiltInEffect(3, "Color Chase", "Symphony"),
        BuiltInEffect(4, "Meteor Shower", "Dynamic"),
        BuiltInEffect(5, "Fireworks Burst", "Dynamic"),
        BuiltInEffect(6, "Breathing Pulse", "Calm"),
        BuiltInEffect(7, "Ocean Wave", "Calm"),
        BuiltInEffect(8, "Cyberpunk Scan", "Dynamic"),
        BuiltInEffect(9, "Warm Fire", "Ambient"),
        BuiltInEffect(10, "Strobe Flash", "Party"),
        BuiltInEffect(11, "Stacking Blocks", "Symphony"),
        BuiltInEffect(12, "Two-Way Shuttle", "Dynamic")
    )

    private fun checksum(bytes: ByteArray): Byte {
        var sum = 0
        for (b in bytes) {
            sum += (b.toInt() and 0xFF)
        }
        return (sum and 0xFF).toByte()
    }

    /**
     * Wraps a Zengge payload with the 8-byte header including the mandatory 0x0B (or 0x0A) marker
     * and appends the payload checksum at the end.
     */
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

    /**
     * Legacy 8-byte wrapper (without 0x0B) for fallback compatibility
     */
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

    /**
     * Probe sequence using the exact 0x0B & 0x0A Zengge BLE framing.
     */
    fun buildProbeSequence(sequenceStart: Int): List<Pair<String, ByteArray>> {
        val stateQuery = byteArrayOf(0x81.toByte(), 0x8A.toByte(), 0x8B.toByte())
        val powerOn = byteArrayOf(0x71, 0x23, 0x0F)
        val hsvRed = byteArrayOf(0x3B, 0xA1.toByte(), 0x00, 0x64, 0x64, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        val rgbRed = byteArrayOf(0x31, 0xFF.toByte(), 0x00, 0x00, 0x00, 0xF0.toByte(), 0x0F)
        val spiEffect1 = byteArrayOf(0x61, 0x01, 0x10, 0x64, 0x0F)

        return listOf(
            "0x0B State Query (0x81)" to wrapZengge0BFrame(stateQuery, sequenceStart, 0x0B),
            "0x0A Init Query (0x81)" to wrapZengge0BFrame(stateQuery, sequenceStart + 1, 0x0A),
            "0x0B Power ON (0x71)" to wrapZengge0BFrame(powerOn, sequenceStart + 2, 0x0B),
            "0x0B HSV Red (0x3B)" to wrapZengge0BFrame(hsvRed, sequenceStart + 3, 0x0B),
            "0x0B RGB Red (0x31)" to wrapZengge0BFrame(rgbRed, sequenceStart + 4, 0x0B),
            "0x0B SPI Effect #1 (0x61)" to wrapZengge0BFrame(spiEffect1, sequenceStart + 5, 0x0B)
        )
    }

    fun buildPowerPackets(turnOn: Boolean, sequence: Int, mode: PacketMode): List<ByteArray> {
        val state: Byte = if (turnOn) 0x23 else 0x24
        val payload = byteArrayOf(0x71, state, 0x0F)
        return formatForMode(payload, sequence, mode)
    }

    /**
     * Builds BOTH:
     *  1) Zengge 0x3B HSV Static Color command (used by newer Zengge/IOTBT addressable SPI firmware:
     *     Hue/2, Saturation 0..100, Value 0..100)
     *  2) Zengge 0x31 Direct RGB Static Color command
     *  3) Zengge 0x59 SPI Symphony Direct Color command
     */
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

        // Convert RGB to HSV for Zengge 0x3B command (Hue/2 in 0..180, Sat 0..100, Val 0..100)
        val hsv = FloatArray(3)
        AndroidColor.RGBToHSV(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255), hsv)
        val hueHalf = ((hsv[0] / 2f).toInt()).coerceIn(0, 180).toByte()
        val satPct = ((hsv[1] * 100f).toInt()).coerceIn(0, 100).toByte()
        val valPct = brightnessPercent.coerceIn(1, 100).toByte()

        // 1. Zengge 0x3B HSV static color (12-byte body)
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

        // 2. Zengge 0x31 RGB static color (7-byte body)
        val payload31 = byteArrayOf(
            0x31,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            0x00,
            0xF0.toByte(),
            0x0F
        )

        // 3. Zengge SPI 0x59 solid fill (7-byte body)
        val payload59 = byteArrayOf(
            0x59,
            0x01,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            brightnessPercent.coerceIn(1, 100).toByte(),
            0x0F
        )

        return formatForMode(payload3B, sequence, mode) +
            formatForMode(payload31, sequence + 2, mode) +
            formatForMode(payload59, sequence + 4, mode)
    }

    fun buildSpiEffectPackets(
        effectId: Int,
        speedPercent: Int,
        brightnessPercent: Int,
        sequence: Int,
        mode: PacketMode
    ): List<ByteArray> {
        val clampedEffect = effectId.coerceIn(1, 255).toByte()
        val speedByte = (32 - ((speedPercent.coerceIn(1, 100) * 31) / 100)).coerceIn(1, 31).toByte()
        val brightByte = brightnessPercent.coerceIn(1, 100).toByte()

        // Zengge SPI 0x61 preset mode
        val payload61 = byteArrayOf(
            0x61,
            clampedEffect,
            speedByte,
            brightByte,
            0x0F
        )

        // Zengge Symphony 0x42 preset mode
        val payload42 = byteArrayOf(
            0x42,
            clampedEffect,
            speedByte,
            brightByte,
            0x0F
        )

        return formatForMode(payload61, sequence, mode) +
            formatForMode(payload42, sequence + 2, mode)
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

        val payload62 = byteArrayOf(
            0x62,
            countHi,
            countLo,
            icType.code,
            colorOrder.code,
            0x0F
        )
        return formatForMode(payload62, sequence, mode)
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
