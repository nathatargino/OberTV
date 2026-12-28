package com.obertv.core.framing

import com.obertv.core.ProtocolConstants

/**
 * Códigos de validação sem exceções no hot path para o framing OBTV/UDP v1.
 */
enum class PacketValidationStatus {
    OK,
    ERR_TRUNCATED,
    ERR_BAD_MAGIC,
    ERR_UNSUPPORTED_VERSION,
    ERR_UNKNOWN_TYPE,
    ERR_LENGTH_MISMATCH,
    ERR_INVALID_PAYLOAD_SIZE_FOR_TYPE,
    ERR_CRC_MISMATCH,
}

/**
 * Visão reutilizável (zero alocação) de um cabeçalho/payload OBTV/UDP v1 decodificado.
 */
class DecodedObtvPacket(
    var status: PacketValidationStatus = PacketValidationStatus.OK,
    var packetType: Byte = 0,
    var flags: Byte = 0,
    var slotMask: Int = 0,
    var payloadLength: Int = 0,
    var sequence: Int = 0,
    var timestampNanos: Long = 0L,
    var payloadOffset: Int = ProtocolConstants.HEADER_SIZE_BYTES,
)

/**
 * Codec binário compacto e alinhado para OBTV/UDP v1 (20B header + payload + 2B CRC-16).
 * Contrato exato: docs/protocol-contract.md §4.
 */
object ObtvBinaryCodec {

    fun expectedPayloadLength(packetType: Byte): Int? = when (packetType) {
        ProtocolConstants.TYPE_INPUT_STATE -> 100
        ProtocolConstants.TYPE_RUMBLE_FEEDBACK -> 17
        ProtocolConstants.TYPE_HEARTBEAT_PING -> 8
        ProtocolConstants.TYPE_HEARTBEAT_PONG -> 8
        ProtocolConstants.TYPE_DISCOVERY_PROBE -> 0
        ProtocolConstants.TYPE_DISCOVERY_ANNOUNCE -> -1 // tamanho variável
        else -> null
    }

    /**
     * Serializa um pacote OBTV/UDP v1 diretamente em [outBuffer] sem alocações.
     * Retorna o tamanho total escrito (`22 + payloadLength`).
     */
    fun encode(
        packetType: Byte,
        sequence: Int,
        timestampNanos: Long,
        payload: ByteArray?,
        payloadOffset: Int,
        payloadLength: Int,
        outBuffer: ByteArray,
        flags: Byte = 0,
        slotMask: Int = 0,
    ): Int {
        val expected = expectedPayloadLength(packetType)
            ?: throw IllegalArgumentException("Tipo de pacote desconhecido: 0x${(packetType.toInt() and 0xFF).toString(16)}")
        if (expected >= 0 && payloadLength != expected) {
            throw IllegalArgumentException("PayloadLength inválido para tipo $packetType: esperado $expected, recebido $payloadLength")
        }
        require(payloadLength in 0..ProtocolConstants.MAX_PAYLOAD_SIZE_BYTES) {
            "PayloadLength fora da faixa: $payloadLength"
        }

        val totalSize = ProtocolConstants.HEADER_SIZE_BYTES + payloadLength + ProtocolConstants.CRC_SIZE_BYTES
        require(outBuffer.size >= totalSize) {
            "Buffer de saída insuficiente: ${outBuffer.size} < $totalSize"
        }

        // Header Big-Endian (20 bytes)
        outBuffer[0] = ProtocolConstants.MAGIC_BYTE_0
        outBuffer[1] = ProtocolConstants.MAGIC_BYTE_1
        outBuffer[2] = ProtocolConstants.PROTOCOL_VERSION
        outBuffer[3] = packetType
        outBuffer[4] = flags
        outBuffer[5] = (slotMask and 0x0F).toByte()
        writeUInt16BE(outBuffer, 6, payloadLength)
        writeInt32BE(outBuffer, 8, sequence)
        writeInt64BE(outBuffer, 12, timestampNanos)

        if (payloadLength > 0) {
            requireNotNull(payload) { "Payload nulo com payloadLength=$payloadLength" }
            System.arraycopy(payload, payloadOffset, outBuffer, ProtocolConstants.HEADER_SIZE_BYTES, payloadLength)
        }

        val crcOffset = ProtocolConstants.HEADER_SIZE_BYTES + payloadLength
        val crc = Crc16.ccittFalse(outBuffer, 0, crcOffset)
        writeUInt16BE(outBuffer, crcOffset, crc)
        return totalSize
    }

    /**
     * Valida e decodifica [raw] (com [length] bytes válidos) em [outPacket] sem alocações.
     */
    fun decode(raw: ByteArray, length: Int, outPacket: DecodedObtvPacket): PacketValidationStatus {
        if (length < ProtocolConstants.MIN_PACKET_SIZE_BYTES || length > raw.size) {
            outPacket.status = PacketValidationStatus.ERR_TRUNCATED
            return outPacket.status
        }
        if (raw[0] != ProtocolConstants.MAGIC_BYTE_0 || raw[1] != ProtocolConstants.MAGIC_BYTE_1) {
            outPacket.status = PacketValidationStatus.ERR_BAD_MAGIC
            return outPacket.status
        }
        if (raw[2] != ProtocolConstants.PROTOCOL_VERSION) {
            outPacket.status = PacketValidationStatus.ERR_UNSUPPORTED_VERSION
            return outPacket.status
        }

        val packetType = raw[3]
        val expected = expectedPayloadLength(packetType)
        if (expected == null) {
            outPacket.status = PacketValidationStatus.ERR_UNKNOWN_TYPE
            return outPacket.status
        }

        val payloadLen = readUInt16BE(raw, 6)
        if (payloadLen > ProtocolConstants.MAX_PAYLOAD_SIZE_BYTES) {
            outPacket.status = PacketValidationStatus.ERR_LENGTH_MISMATCH
            return outPacket.status
        }
        if (expected >= 0 && payloadLen != expected) {
            outPacket.status = PacketValidationStatus.ERR_INVALID_PAYLOAD_SIZE_FOR_TYPE
            return outPacket.status
        }

        val expectedTotal = ProtocolConstants.HEADER_SIZE_BYTES + payloadLen + ProtocolConstants.CRC_SIZE_BYTES
        if (length != expectedTotal) {
            outPacket.status = PacketValidationStatus.ERR_LENGTH_MISMATCH
            return outPacket.status
        }

        val crcOffset = ProtocolConstants.HEADER_SIZE_BYTES + payloadLen
        val receivedCrc = readUInt16BE(raw, crcOffset)
        val computedCrc = Crc16.ccittFalse(raw, 0, crcOffset)
        if (receivedCrc != computedCrc) {
            outPacket.status = PacketValidationStatus.ERR_CRC_MISMATCH
            return outPacket.status
        }

        outPacket.status = PacketValidationStatus.OK
        outPacket.packetType = packetType
        outPacket.flags = raw[4]
        outPacket.slotMask = raw[5].toInt() and 0x0F
        outPacket.payloadLength = payloadLen
        outPacket.sequence = readInt32BE(raw, 8)
        outPacket.timestampNanos = readInt64BE(raw, 12)
        outPacket.payloadOffset = ProtocolConstants.HEADER_SIZE_BYTES
        return PacketValidationStatus.OK
    }

    fun writeUInt16BE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    fun readUInt16BE(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }

    fun writeInt32BE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 24) and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 3] = (value and 0xFF).toByte()
    }

    fun readInt32BE(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)
    }

    fun writeInt64BE(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = ((value ushr 56) and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 48) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 40) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 32) and 0xFF).toByte()
        buf[offset + 4] = ((value ushr 24) and 0xFF).toByte()
        buf[offset + 5] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 6] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 7] = (value and 0xFF).toByte()
    }

    fun readInt64BE(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFF) shl 56) or
            ((buf[offset + 1].toLong() and 0xFF) shl 48) or
            ((buf[offset + 2].toLong() and 0xFF) shl 40) or
            ((buf[offset + 3].toLong() and 0xFF) shl 32) or
            ((buf[offset + 4].toLong() and 0xFF) shl 24) or
            ((buf[offset + 5].toLong() and 0xFF) shl 16) or
            ((buf[offset + 6].toLong() and 0xFF) shl 8) or
            (buf[offset + 7].toLong() and 0xFF)
    }
}
