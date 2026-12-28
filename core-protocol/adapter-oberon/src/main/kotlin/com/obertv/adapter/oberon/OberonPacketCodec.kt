package com.obertv.adapter.oberon

import com.obertv.core.model.ControllerFrame
import com.obertv.core.model.RumbleFrame
import kotlin.math.roundToInt

/**
 * Resultado da decodificação do pacote de poll/rumble (0xFA) enviado pelo Xbox.
 */
enum class OberonPollDecodeStatus {
    OK_WITH_RUMBLE,
    OK_LEGACY_NO_RUMBLE,
    ERR_INVALID_OPCODE,
    ERR_INVALID_LENGTH,
}

/**
 * Codec binário 100% compatível com SamsidParty/OberonRemote (Oberon/InputForwarder.cs,
 * Oberon/SocketClient.cs, Oberon/ConnectionTester.cs e Oberon.Remote.Embedded).
 *
 * Todas as operações de hot path gravam em buffers pré-alocados (zero alocação por frame).
 */
object OberonPacketCodec {

    /**
     * Monta o pacote de handshake [0x0A, UTF-8 deviceName] respeitando as restrições do
     * ConnectionTester.cs e MainPage.xaml.cs do Xbox (<= 255 bytes, sem '\n', '\r' ou '\0').
     */
    fun encodeHandshake(deviceName: String, outBuffer: ByteArray): Int {
        val sanitized = sanitizeDeviceName(deviceName)
        val nameBytes = sanitized.toByteArray(Charsets.UTF_8)
        val maxNameBytes = (OberonWireConstants.MAX_HANDSHAKE_PACKET_BYTES - 1).coerceAtMost(outBuffer.size - 1)
        require(maxNameBytes >= 1) { "Buffer de handshake muito pequeno" }

        val copyLen = nameBytes.size.coerceAtMost(maxNameBytes)
        outBuffer[0] = OberonWireConstants.OPCODE_HANDSHAKE
        System.arraycopy(nameBytes, 0, outBuffer, 1, copyLen)
        return 1 + copyLen
    }

    fun sanitizeDeviceName(raw: String): String {
        val cleaned = buildString(raw.length) {
            for (ch in raw) {
                if (ch != '\n' && ch != '\r' && ch != '\u0000') {
                    append(ch)
                }
            }
        }.trim()
        return if (cleaned.isEmpty()) "OberTV" else cleaned.take(64)
    }

    /**
     * Codifica 4 slots (P1..P4) no pacote de 100 bytes (4 x 25B, Int16 Little-Endian).
     * - Eixos Y esquerdo e direito são INVERTIDOS no fio (-32767 = Cima, +32767 = Baixo).
     * - Valores são estritamente limitados em [-32767, +32767] (nunca -32768).
     * - Slot 0 mantém sempre byte[0] = 0xFF mesmo sem controle conectado.
     */
    fun encodeControllerState(frame: ControllerFrame, outBuffer: ByteArray, offset: Int = 0): Int {
        require(outBuffer.size - offset >= OberonWireConstants.STATE_PACKET_SIZE_BYTES) {
            "Buffer insuficiente para pacote Oberon de 100 bytes"
        }

        // Zera todo o bloco de 100 bytes para garantir padding limpo e slots desconectados = 0x00
        java.util.Arrays.fill(outBuffer, offset, offset + OberonWireConstants.STATE_PACKET_SIZE_BYTES, 0.toByte())

        for (i in 0 until OberonWireConstants.SLOT_COUNT) {
            val slot = frame.slot(i)
            val base = offset + (i * OberonWireConstants.SLOT_SIZE_BYTES)
            if (!slot.connected) {
                continue
            }

            outBuffer[base + OberonWireConstants.OFFSET_MAGIC] = OberonWireConstants.OPCODE_CONTROLLER_STATE
            writeInt16LE(outBuffer, base + OberonWireConstants.OFFSET_LEFT_STICK_X, scaleAxis(slot.leftX))
            writeInt16LE(outBuffer, base + OberonWireConstants.OFFSET_LEFT_STICK_Y, scaleAxis(-slot.leftY))
            writeInt16LE(outBuffer, base + OberonWireConstants.OFFSET_RIGHT_STICK_X, scaleAxis(slot.rightX))
            writeInt16LE(outBuffer, base + OberonWireConstants.OFFSET_RIGHT_STICK_Y, scaleAxis(-slot.rightY))
            writeInt16LE(outBuffer, base + OberonWireConstants.OFFSET_LEFT_TRIGGER, scaleTrigger(slot.leftTrigger))
            writeInt16LE(outBuffer, base + OberonWireConstants.OFFSET_RIGHT_TRIGGER, scaleTrigger(slot.rightTrigger))
            outBuffer[base + OberonWireConstants.OFFSET_BUTTON_GROUP_1] = (slot.buttonGroup1 and 0xFF).toByte()
            outBuffer[base + OberonWireConstants.OFFSET_BUTTON_GROUP_2] = (slot.buttonGroup2 and 0x7F).toByte()
        }

        // Invariante do Xbox SocketClient.cs: data[0] deve ser sempre 0xFF
        outBuffer[offset] = OberonWireConstants.OPCODE_CONTROLLER_STATE
        return OberonWireConstants.STATE_PACKET_SIZE_BYTES
    }

    /**
     * Decodifica um pacote de 100 bytes do formato Oberon de volta para [ControllerFrame].
     * Retorna false se o pacote for truncado ou não começar com 0xFF.
     */
    fun decodeControllerState(
        data: ByteArray,
        length: Int,
        outFrame: ControllerFrame,
        offset: Int = 0,
    ): Boolean {
        if (length < OberonWireConstants.STATE_PACKET_SIZE_BYTES || offset + length > data.size) {
            return false
        }
        if (data[offset] != OberonWireConstants.OPCODE_CONTROLLER_STATE) {
            return false
        }

        val denom = OberonWireConstants.AXIS_MAX_INT16.toFloat()
        for (i in 0 until OberonWireConstants.SLOT_COUNT) {
            val base = offset + (i * OberonWireConstants.SLOT_SIZE_BYTES)
            val slot = outFrame.slot(i)
            val connected = data[base + OberonWireConstants.OFFSET_MAGIC] == OberonWireConstants.OPCODE_CONTROLLER_STATE
            if (!connected) {
                slot.reset()
                continue
            }
            slot.connected = true
            slot.leftX = (readInt16LE(data, base + OberonWireConstants.OFFSET_LEFT_STICK_X) / denom).coerceIn(-1f, 1f)
            slot.leftY = (readInt16LE(data, base + OberonWireConstants.OFFSET_LEFT_STICK_Y) / -denom).coerceIn(-1f, 1f)
            slot.rightX = (readInt16LE(data, base + OberonWireConstants.OFFSET_RIGHT_STICK_X) / denom).coerceIn(-1f, 1f)
            slot.rightY = (readInt16LE(data, base + OberonWireConstants.OFFSET_RIGHT_STICK_Y) / -denom).coerceIn(-1f, 1f)
            slot.leftTrigger = (readInt16LE(data, base + OberonWireConstants.OFFSET_LEFT_TRIGGER) / denom).coerceIn(0f, 1f)
            slot.rightTrigger = (readInt16LE(data, base + OberonWireConstants.OFFSET_RIGHT_TRIGGER) / denom).coerceIn(0f, 1f)
            slot.buttonGroup1 = data[base + OberonWireConstants.OFFSET_BUTTON_GROUP_1].toInt() and 0xFF
            slot.buttonGroup2 = data[base + OberonWireConstants.OFFSET_BUTTON_GROUP_2].toInt() and 0x7F
        }
        return true
    }

    /**
     * Decodifica pacote 0xFA enviado pelo Xbox (17 bytes com rumble ou 1 byte legado).
     */
    fun decodePollRequest(data: ByteArray, length: Int, outRumble: RumbleFrame): OberonPollDecodeStatus {
        if (length < OberonWireConstants.POLL_REQUEST_MIN_BYTES || length > data.size) {
            return OberonPollDecodeStatus.ERR_INVALID_LENGTH
        }
        if (data[0] != OberonWireConstants.OPCODE_POLL_REQUEST) {
            return OberonPollDecodeStatus.ERR_INVALID_OPCODE
        }
        if (length == OberonWireConstants.POLL_REQUEST_MIN_BYTES) {
            outRumble.reset()
            return OberonPollDecodeStatus.OK_LEGACY_NO_RUMBLE
        }
        if (length != OberonWireConstants.POLL_REQUEST_WITH_RUMBLE_BYTES) {
            return OberonPollDecodeStatus.ERR_INVALID_LENGTH
        }

        for (i in 0 until OberonWireConstants.SLOT_COUNT) {
            val base = 1 + (i * 4)
            val slot = outRumble.slot(i)
            slot.leftMotor = data[base].toInt() and 0xFF
            slot.rightMotor = data[base + 1].toInt() and 0xFF
            slot.leftTrigger = data[base + 2].toInt() and 0xFF
            slot.rightTrigger = data[base + 3].toInt() and 0xFF
        }
        return OberonPollDecodeStatus.OK_WITH_RUMBLE
    }

    private fun scaleAxis(value: Float): Int {
        if (!value.isFinite()) return 0
        val clamped = value.coerceIn(-1f, 1f)
        return (clamped * OberonWireConstants.AXIS_MAX_INT16).roundToInt()
            .coerceIn(OberonWireConstants.AXIS_MIN_INT16, OberonWireConstants.AXIS_MAX_INT16)
    }

    private fun scaleTrigger(value: Float): Int {
        if (!value.isFinite()) return 0
        val clamped = value.coerceIn(0f, 1f)
        return (clamped * OberonWireConstants.AXIS_MAX_INT16).roundToInt()
            .coerceIn(0, OberonWireConstants.AXIS_MAX_INT16)
    }

    fun writeInt16LE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    fun readInt16LE(buf: ByteArray, offset: Int): Int {
        val lo = buf[offset].toInt() and 0xFF
        val hi = buf[offset + 1].toInt()
        return (hi shl 8) or lo
    }
}
