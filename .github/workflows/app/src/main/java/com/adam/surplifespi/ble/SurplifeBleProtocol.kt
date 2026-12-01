package com.adam.surplifespi.ble

import java.util.UUID

/**
 * Protocol definitions for Surplife / Zengge IOTBT625 & LEDnetWF BT SPI LED Controllers.
 * IOTBT625 modules commonly expose 0xFFE0/0xFFE1, 0xFFF0/0xFFF1, or 0xFFFF/0xFF01 and use either:
 *  - Zengge IoT Transport Framing: [0x00, seq, 0x80, 0x00, 0x00, lenHi, lenLo, payloadLen, ...payload]
 *  - Raw Zengge BLE Framing: [...payload] directly on the write characteristic
 */
object SurplifeBleProtocol {

    // Known Zengge / Surplife / IOTBT625 Service & Characteristic UUIDs in priority order
    val KNOWN_SERVICE_PAIRS: List<Pair<UUID, UUID>> = listOf(
        // IOTBT625 / Zengge IoT primary service
        UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb") to UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb"),
        // Zengge FFF0 variant
        UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb") to UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb"),
        // LEDnetWF / Surplife FFFF variant
        UUID.fromString("0000ffff-0000-1000-8000-00805f9b34fb") to UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb"),
        // Legacy MagicHome / Zengge FFE5 variant
        UUID.fromString("0000ffe5-0000-1000-8000-00805f9b34fb") to UUID.fromString("0000ffe9-0000-1000-8000-00805f9b34fb")
    )

    enum class PacketMode(val label: String) {
        AUTO_DUAL("Auto (IOTBT Framed + Raw)"),
        IOTBT_FRAMED("IOTBT625 Framed Only"),
        RAW_ZENGGE("Raw Zengge Only")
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
     * Wraps a Zengge payload inside the IOTBT625 / LEDnetWF BLE transport envelope.
     */
    fun wrapBleFrame(payload: ByteArray, sequence: Int): ByteArray {
        val seqByte = (sequence and 0xFF).toByte()
        val payloadLen = payload.size
        val header = byteArrayOf(
            0x00,
            seqByte,
            (0x80).toByte(),
            0x00,
            0x00,
            ((payloadLen shr 8) and 0xFF).toByte(),
            (payloadLen and 0xFF).toByte(),
            (payloadLen and 0xFF).toByte()
        )
        return header + payload
    }

    /**
     * Handshake / Session Init packet used by IOTBT625 firmware after enabling notifications.
     */
    fun buildHandshakePackets(): List<ByteArray> {
        val queryStateRaw = byteArrayOf(0x81.toByte(), 0x8A.toByte(), 0x8B.toByte(), 0x96.toByte())
        val iotbtSync = byteArrayOf(0x22, 0x22, 0x22, 0x22)
        return listOf(
            wrapBleFrame(queryStateRaw, 0),
            queryStateRaw,
            iotbtSync
        )
    }

    /**
     * Power On / Off payload (Zengge 0x71 command)
     */
    fun buildPowerPackets(turnOn: Boolean, sequence: Int, mode: PacketMode): List<ByteArray> {
        val state: Byte = if (turnOn) 0x23 else 0x24
        val raw = byteArrayOf(0x71, state, 0x0F)
        val payload = raw + checksum(raw)
        return formatForMode(payload, sequence, mode)
    }

    /**
     * Solid RGB Color payload (Zengge 0x31 command + IOTBT 0x41 fallback)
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

        // Standard Zengge 0x31 static RGB command
        val raw31 = byteArrayOf(
            0x31,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            0x00,
            (0xF0).toByte(),
            0x0F
        )
        val payload31 = raw31 + checksum(raw31)

        // Alternative 8-byte Zengge RGBW command (used by some IOTBT SPI revisions)
        val raw41 = byteArrayOf(
            0x41,
            c1.toByte(),
            c2.toByte(),
            c3.toByte(),
            0x00,
            0x00,
            (0xF0).toByte(),
            0x0F
        )
        val payload41 = raw41 + checksum(raw41)

        return formatForMode(payload31, sequence, mode) +
            formatForMode(payload41, sequence + 1, mode)
    }

    /**
     * Addressable SPI Effect Packet (Zengge SPI 0x61 + 0x42 Symphony Mode)
     */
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

        // Standard Zengge SPI 0x61
        val raw61 = byteArrayOf(
            0x61,
            clampedEffect,
            speedByte,
            brightByte,
            0x0F
        )
        val payload61 = raw61 + checksum(raw61)

        // IOTBT625 Symphony 0x42 mode command
        val raw42 = byteArrayOf(
            0x42,
            clampedEffect,
            speedByte,
            brightByte,
            0x0F
        )
        val payload42 = raw42 + checksum(raw42)

        return formatForMode(payload61, sequence, mode) +
            formatForMode(payload42, sequence + 1, mode)
    }

    /**
     * Configure SPI Strip Pixel Count (1..2048), IC Type, and RGB Channel Order (0x62 command)
     */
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

    private fun formatForMode(payload: ByteArray, sequence: Int, mode: PacketMode): List<ByteArray> {
        return when (mode) {
            PacketMode.IOTBT_FRAMED -> listOf(wrapBleFrame(payload, sequence))
            PacketMode.RAW_ZENGGE -> listOf(payload)
            PacketMode.AUTO_DUAL -> listOf(wrapBleFrame(payload, sequence), payload)
        }
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }
}
