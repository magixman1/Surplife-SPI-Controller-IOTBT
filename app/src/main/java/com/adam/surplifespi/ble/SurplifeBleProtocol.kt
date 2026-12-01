package com.adam.surplifespi.ble

import java.util.UUID

object SurplifeBleProtocol {

    val ZENGGE_SERVICE_UUID: UUID = UUID.fromString("0000ffff-0000-1000-8000-00805f9b34fb")
    val ZENGGE_WRITE_UUID: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
    val ZENGGE_NOTIFY_UUID: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")

    enum class PacketMode(val label: String) {
        AUTO_ALL("Auto All Variants (Recommended)"),
        ZENGGE_80_V1("Variant A: 00 seq 80 00 00 len len"),
        ZENGGE_80_V2("Variant B: 00 seq 80 00 00 00 len+1 len"),
        ZENGGE_EA_IOT("Variant C: EA 81 IoT Envelope"),
        RAW_ZENGGE("Variant D: Raw Unframed Zengge")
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
     * Variant A: Standard Zengge BLE 8-byte header
     * [0x00, seq, 0x80, 0x00, 0x00, lenHi, lenLo, payloadLen, ...payload]
     */
    fun wrapVariantA(payload: ByteArray, sequence: Int): ByteArray {
        val seqByte = (sequence and 0xFF).toByte()
        val len = payload.size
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
        return header + payload
    }

    /**
     * Variant B: Zengge IOTBT BLE 9-byte header (used by newer IOTBT625/LEDnetWF v4 firmware)
     * [0x00, seq, 0x80, 0x00, 0x00, 0x00, (len+1), len, ...payload]
     */
    fun wrapVariantB(payload: ByteArray, sequence: Int): ByteArray {
        val seqByte = (sequence and 0xFF).toByte()
        val len = payload.size
        val header = byteArrayOf(
            0x00,
            seqByte,
            0x80.toByte(),
            0x00,
            0x00,
            0x00,
            ((len + 1) and 0xFF).toByte(),
            (len and 0xFF).toByte()
        )
        return header + payload
    }

    /**
     * Variant C: Surplife IOTBT 0xEA 0x81 Direct Command Envelope
     * [0xEA, 0x81, seq, 0x00, len, ...payload]
     */
    fun wrapVariantC(payload: ByteArray, sequence: Int): ByteArray {
        val seqByte = (sequence and 0xFF).toByte()
        val len = payload.size
        val header = byteArrayOf(
            0xEA.toByte(),
            0x81.toByte(),
            seqByte,
            0x00,
            (len and 0xFF).toByte()
        )
        return header + payload
    }

    fun formatForMode(payload: ByteArray, sequence: Int, mode: PacketMode): List<ByteArray> {
        return when (mode) {
            PacketMode.ZENGGE_80_V1 -> listOf(wrapVariantA(payload, sequence))
            PacketMode.ZENGGE_80_V2 -> listOf(wrapVariantB(payload, sequence))
            PacketMode.ZENGGE_EA_IOT -> listOf(wrapVariantC(payload, sequence))
            PacketMode.RAW_ZENGGE -> listOf(payload)
            PacketMode.AUTO_ALL -> listOf(
                wrapVariantB(payload, sequence),
                wrapVariantA(payload, sequence + 1),
                wrapVariantC(payload, sequence + 2),
                payload
            )
        }
    }

    /**
     * Comprehensive probe list that tests every known Zengge / Surplife / IOTBT625 state query & wake frame
     * to force RX (0xFF02) to respond.
     */
    fun buildProbeSequence(sequenceStart: Int): List<Pair<String, ByteArray>> {
        val stateQuery = byteArrayOf(0x81.toByte(), 0x8A.toByte(), 0x8B.toByte(), 0x96.toByte())
        val powerOn = byteArrayOf(0x71, 0x23, 0x0F, 0xA3.toByte())
        val redStatic = byteArrayOf(0x31, 0xFF.toByte(), 0x00, 0x00, 0x00, 0xF0.toByte(), 0x0F, 0x2F)
        val spiRainbow = byteArrayOf(0x61, 0x01, 0x10, 0x64, 0x0F, 0xE5.toByte())

        return listOf(
            "VarB State Query (0x81)" to wrapVariantB(stateQuery, sequenceStart),
            "VarA State Query (0x81)" to wrapVariantA(stateQuery, sequenceStart + 1),
            "VarC State Query (0xEA)" to wrapVariantC(stateQuery, sequenceStart + 2),
            "Raw State Query (0x81)" to stateQuery,
            "VarB Power ON (0x71)" to wrapVariantB(powerOn, sequenceStart + 3),
            "VarA Power ON (0x71)" to wrapVariantA(powerOn, sequenceStart + 4),
            "VarB Solid Red (0x31)" to wrapVariantB(redStatic, sequenceStart + 5),
            "VarB SPI Rainbow (0x61)" to wrapVariantB(spiRainbow, sequenceStart + 6),
            "IOTBT Sync (0x22)" to byteArrayOf(0x22, 0x22, 0x22, 0x22),
            "Zengge Version Query (0xEA 0x81)" to byteArrayOf(0xEA.toByte(), 0x81.toByte(), 0x01, 0x00, 0x01, 0x01)
        )
    }

    fun buildPowerPackets(turnOn: Boolean, sequence: Int, mode: PacketMode): List<ByteArray> {
        val state: Byte = if (turnOn) 0x23 else 0x24
        val raw = byteArrayOf(0x71, state, 0x0F)
        val payload = raw + checksum(raw)
        return formatForMode(payload, sequence, mode)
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

        val raw31 = byteArrayOf(
            0x31,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            0x00,
            0xF0.toByte(),
            0x0F
        )
        val payload31 = raw31 + checksum(raw31)

        val raw41 = byteArrayOf(
            0x41,
            0x01,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            0x00,
            0x00,
            0x0F
        )
        val payload41 = raw41 + checksum(raw41)

        return formatForMode(payload31, sequence, mode) +
            formatForMode(payload41, sequence + 4, mode)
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

        val raw61 = byteArrayOf(
            0x61,
            clampedEffect,
            speedByte,
            brightByte,
            0x0F
        )
        val payload61 = raw61 + checksum(raw61)

        val raw42 = byteArrayOf(
            0x42,
            clampedEffect,
            speedByte,
            brightByte,
            0x0F
        )
        val payload42 = raw42 + checksum(raw42)

        return formatForMode(payload61, sequence, mode) +
            formatForMode(payload42, sequence + 4, mode)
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

        val raw62 = byteArrayOf(
            0x62,
            countHi,
            countLo,
            icType.code,
            colorOrder.code,
            0x0F
        )
        val payload62 = raw62 + checksum(raw62)
        return formatForMode(payload62, sequence, mode)
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }

    fun parseHexString(input: String): ByteArray? {
        val cleaned = input.replace("0x", "", ignoreCase = true)
            .replace(",", " ")
            .trim()
        if (cleaned.isEmpty()) return null
        val tokens = cleaned.split(Regex("\s+"))
        return try {
            tokens.map { it.toInt(16).toByte() }.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}
