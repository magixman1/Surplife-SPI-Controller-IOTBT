package com.adam.surplifespi.ble

import android.graphics.Color as AndroidColor
import java.util.UUID

/**
 * Dual BLE LED Protocol Engine supporting:
 *  1) Surplife / Zengge IOTBT625 (Svc 0xFFFF -> Write 0xFF01, Notify 0xFF02, 0x0B framing)
 *  2) MELK-OA10 / ELK-BLEDOM (Svc 0xFFF0 -> Write 0xFFF3, Notify 0xFFF4, 9-byte 0x7E ... 0xEF framing)
 */
object SurplifeBleProtocol {

    val ZENGGE_SERVICE_UUID: UUID = UUID.fromString("0000ffff-0000-1000-8000-00805f9b34fb")
    val ZENGGE_WRITE_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
    val ZENGGE_NOTIFY_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")

    val MELK_SERVICE_UUID: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    val MELK_WRITE_UUID: UUID = UUID.fromString("0000fff3-0000-1000-8000-00805f9b34fb")
    val MELK_NOTIFY_UUID: UUID = UUID.fromString("0000fff4-0000-1000-8000-00805f9b34fb")

    enum class DeviceFamily(val label: String) {
        SURPLIFE_IOTBT("Surplife / IOTBT625"),
        MELK_BLEDOM("MELK-OA10 / ELK-BLEDOM")
    }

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
        val category: String,
        val hwSurplifeModeId: Int
    )

    // Includes the 4 featured effects from Surplife "Podstawowe" (IDs 1..4) + 12 additional effects
    val BUILT_IN_EFFECTS = listOf(
        BuiltInEffect(1, "Automatyczne odtwarzanie (Auto Loop)", "Podstawowe", 0x01),
        BuiltInEffect(2, "Magiczne przód (Magic Forward)", "Podstawowe", 0x02),
        BuiltInEffect(3, "Magiczne tył (Magic Reverse)", "Podstawowe", 0x03),
        BuiltInEffect(4, "Energia 7 kolorów (7-Color Energy)", "Podstawowe", 0x04),
        BuiltInEffect(5, "Rainbow Spectrum Cycle", "Symphony", 0x05),
        BuiltInEffect(6, "Breathing Pulse", "Calm", 0x06),
        BuiltInEffect(7, "Cyberpunk Neon Fade", "Dynamic", 0x07),
        BuiltInEffect(8, "Warm Candle / Fire Flicker", "Ambient", 0x08),
        BuiltInEffect(9, "Police Red/Blue Strobe", "Party", 0x09),
        BuiltInEffect(10, "Ocean Deep Wave", "Calm", 0x0A),
        BuiltInEffect(11, "Aurora Borealis", "Symphony", 0x0B),
        BuiltInEffect(12, "Sunset Horizon", "Ambient", 0x0C),
        BuiltInEffect(13, "Club Strobe Flash", "Party", 0x0D),
        BuiltInEffect(14, "Emerald Forest Pulse", "Calm", 0x0E),
        BuiltInEffect(15, "RGB Primary Jump", "Party", 0x0F),
        BuiltInEffect(16, "Pastel Dream Fade", "Symphony", 0x10)
    )

    private fun checksum(bytes: ByteArray): Byte {
        var sum = 0
        for (b in bytes) {
            sum += (b.toInt() and 0xFF)
        }
        return (sum and 0xFF).toByte()
    }

    // =========================================================================
    // MELK-OA10 / ELK-BLEDOM 9-Byte Packet Builders (0x7E ... 0xEF)
    // =========================================================================

    fun buildMelkPowerPacket(turnOn: Boolean): ByteArray {
        val stateByte: Byte = if (turnOn) 0x01 else 0x00
        val flagByte: Byte = if (turnOn) 0x01 else 0x00
        return byteArrayOf(
            0x7E,
            0x04,
            0x04,
            stateByte,
            0x00,
            flagByte,
            0xFF.toByte(),
            0x00,
            0xEF.toByte()
        )
    }

    fun buildMelkColorPacket(
        r: Int,
        g: Int,
        b: Int,
        colorOrder: ColorOrder
    ): ByteArray {
        val rr = r.coerceIn(0, 255)
        val gg = g.coerceIn(0, 255)
        val bb = b.coerceIn(0, 255)

        val (c1, c2, c3) = when (colorOrder) {
            ColorOrder.RGB -> Triple(rr, gg, bb)
            ColorOrder.RBG -> Triple(rr, bb, gg)
            ColorOrder.GRB -> Triple(gg, rr, bb)
            ColorOrder.GBR -> Triple(gg, bb, rr)
            ColorOrder.BRG -> Triple(bb, rr, gg)
            ColorOrder.BGR -> Triple(bb, gg, rr)
        }

        return byteArrayOf(
            0x7E,
            0x07,
            0x05,
            0x03,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            0x10,
            0xEF.toByte()
        )
    }

    fun buildMelkBrightnessPacket(brightnessPercent: Int): ByteArray {
        val level = brightnessPercent.coerceIn(0, 100).toByte()
        return byteArrayOf(
            0x7E,
            0x04,
            0x01,
            level,
            0x01,
            0xFF.toByte(),
            0xFF.toByte(),
            0x00,
            0xEF.toByte()
        )
    }

    fun buildMelkHardwareEffectPackets(effectId: Int, speedPercent: Int, brightnessPercent: Int): List<ByteArray> {
        val melkModeByte = when (effectId) {
            1 -> 0x87.toByte() // 7-Color Auto Jump / Loop
            2 -> 0x8B.toByte() // 7-Color Crossfade Forward
            3 -> 0x8C.toByte() // RGBW Crossfade Reverse
            4 -> 0x95.toByte() // 7-Color Energy Flash/Strobe
            else -> (0x85 + effectId.coerceIn(1, 16)).toByte()
        }
        val speedVal = speedPercent.coerceIn(0, 100).toByte()
        val modePkt = byteArrayOf(
            0x7E,
            0x05,
            0x03,
            melkModeByte,
            0x03,
            0xFF.toByte(),
            0xFF.toByte(),
            0x00,
            0xEF.toByte()
        )
        val speedPkt = byteArrayOf(
            0x7E,
            0x04,
            0x02,
            speedVal,
            0xFF.toByte(),
            0xFF.toByte(),
            0xFF.toByte(),
            0x00,
            0xEF.toByte()
        )
        return listOf(modePkt, speedPkt, buildMelkBrightnessPacket(brightnessPercent))
    }

    // =========================================================================
    // Surplife / Zengge IOTBT625 Packet Builders (0x0B framing)
    // =========================================================================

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

    fun buildProbeSequence(sequenceStart: Int, family: DeviceFamily): List<Pair<String, ByteArray>> {
        return if (family == DeviceFamily.MELK_BLEDOM) {
            listOf(
                "MELK Power ON (0x7E)" to buildMelkPowerPacket(true),
                "MELK Brightness 100%" to buildMelkBrightnessPacket(100)
            )
        } else {
            val stateQuery = byteArrayOf(0x81.toByte(), 0x8A.toByte(), 0x8B.toByte())
            val powerOn = byteArrayOf(0x71, 0x23, 0x0F)
            listOf(
                "0x0B State Query (0x81)" to wrapZengge0BFrame(stateQuery, sequenceStart, 0x0B),
                "0x0B Power ON (0x71)" to wrapZengge0BFrame(powerOn, sequenceStart + 1, 0x0B)
            )
        }
    }

    fun buildPowerPackets(
        turnOn: Boolean,
        sequence: Int,
        mode: PacketMode,
        family: DeviceFamily
    ): List<ByteArray> {
        return if (family == DeviceFamily.MELK_BLEDOM) {
            listOf(buildMelkPowerPacket(turnOn))
        } else {
            val state: Byte = if (turnOn) 0x23 else 0x24
            val payload = byteArrayOf(0x71, state, 0x0F)
            formatForMode(payload, sequence, mode)
        }
    }

    fun buildFastColorPacket(
        r: Int,
        g: Int,
        b: Int,
        brightnessPercent: Int,
        colorOrder: ColorOrder,
        sequence: Int,
        family: DeviceFamily
    ): ByteArray {
        if (family == DeviceFamily.MELK_BLEDOM) {
            val scale = (brightnessPercent.coerceIn(1, 100)) / 100f
            return buildMelkColorPacket(
                (r * scale).toInt(),
                (g * scale).toInt(),
                (b * scale).toInt(),
                colorOrder
            )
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
        return wrapZengge0BFrame(payload3B, sequence, 0x0B)
    }

    fun buildSolidColorPackets(
        r: Int,
        g: Int,
        b: Int,
        brightnessPercent: Int,
        colorOrder: ColorOrder,
        sequence: Int,
        mode: PacketMode,
        family: DeviceFamily
    ): List<ByteArray> {
        if (family == DeviceFamily.MELK_BLEDOM) {
            return listOf(
                buildMelkColorPacket(r, g, b, colorOrder),
                buildMelkBrightnessPacket(brightnessPercent)
            )
        }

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

    fun buildHardwareSpiEffectPackets(
        effectId: Int,
        speedPercent: Int,
        brightnessPercent: Int,
        sequence: Int,
        mode: PacketMode,
        family: DeviceFamily
    ): List<ByteArray> {
        if (family == DeviceFamily.MELK_BLEDOM) {
            return buildMelkHardwareEffectPackets(effectId, speedPercent, brightnessPercent)
        }

        // Surplife "Podstawowe" hardware SPI symphony mode mapping:
        // 1 = Auto Loop (0x00 / 0x01), 2 = Magic Forward (0x02), 3 = Magic Reverse (0x03), 4 = 7-Color Energy (0x04)
        val hwMode = effectId.coerceIn(1, 255).toByte()
        val modeByte = (0x24 + effectId.coerceIn(1, 30)).toByte()
        val speedInv = (32 - ((speedPercent.coerceIn(1, 100) * 31) / 100)).coerceIn(1, 31).toByte()
        val speedPct = speedPercent.coerceIn(1, 100).toByte()
        val brightPct = brightnessPercent.coerceIn(1, 100).toByte()

        val payload38 = byteArrayOf(
            0x38,
            modeByte,
            speedInv,
            brightPct
        )

        val payload41 = byteArrayOf(
            0x41,
            hwMode,
            speedPct,
            brightPct,
            0x03,
            0xFF.toByte(), 0x00, 0x00,
            0x00, 0xFF.toByte(), 0x00,
            0x00, 0x00, 0xFF.toByte(),
            0x0F
        )

        val payload5A = byteArrayOf(
            0x5A,
            0x00,
            hwMode,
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
