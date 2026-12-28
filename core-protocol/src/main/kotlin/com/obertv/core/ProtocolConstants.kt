package com.obertv.core

/**
 * Constantes canônicas compartilhadas pelo núcleo de protocolo OBTV v1.
 * Ver docs/protocol-contract.md para o contrato completo byte a byte.
 */
object ProtocolConstants {
    const val MAX_CONTROLLER_SLOTS: Int = 4

    // Cabeçalho OBTV/UDP v1
    const val MAGIC_BYTE_0: Byte = 0x4F // 'O'
    const val MAGIC_BYTE_1: Byte = 0x42 // 'B'
    const val PROTOCOL_VERSION: Byte = 0x01
    const val HEADER_SIZE_BYTES: Int = 20
    const val CRC_SIZE_BYTES: Int = 2
    const val MIN_PACKET_SIZE_BYTES: Int = HEADER_SIZE_BYTES + CRC_SIZE_BYTES
    const val MAX_PAYLOAD_SIZE_BYTES: Int = 1024

    const val DEFAULT_UDP_PORT: Int = 26402

    // Tipos de pacote OBTV/UDP v1
    const val TYPE_INPUT_STATE: Byte = 0x01
    const val TYPE_RUMBLE_FEEDBACK: Byte = 0x02
    const val TYPE_HEARTBEAT_PING: Byte = 0x10
    const val TYPE_HEARTBEAT_PONG: Byte = 0x11
    const val TYPE_DISCOVERY_PROBE: Byte = 0x20
    const val TYPE_DISCOVERY_ANNOUNCE: Byte = 0x21

    // Flags do cabeçalho
    const val FLAG_ACK_REQUESTED: Byte = 0x01
    const val FLAG_HDMI_BACKGROUND_MODE: Byte = 0x02
}
