package com.obertv.adapter.oberon

/**
 * Constantes literais do protocolo SamsidParty/OberonRemote (verificadas em código-fonte).
 * Toda dependência do protocolo Oberon fica isolada neste módulo.
 */
object OberonWireConstants {
    const val DEFAULT_WS_PORT: Int = 26401

    // Opcodes de frame binário WebSocket
    const val OPCODE_HANDSHAKE: Byte = 0x0A
    const val OPCODE_POLL_REQUEST: Byte = 0xFA.toByte()
    const val OPCODE_CONTROLLER_STATE: Byte = 0xFF.toByte()

    // Dimensões dos pacotes
    const val MAX_HANDSHAKE_PACKET_BYTES: Int = 255
    const val POLL_REQUEST_MIN_BYTES: Int = 1
    const val POLL_REQUEST_WITH_RUMBLE_BYTES: Int = 17
    const val SLOT_COUNT: Int = 4
    const val SLOT_SIZE_BYTES: Int = 25
    const val STATE_PACKET_SIZE_BYTES: Int = SLOT_COUNT * SLOT_SIZE_BYTES // 100 bytes

    // Offsets relativos dentro de um slot de 25 bytes
    const val OFFSET_MAGIC: Int = 0
    const val OFFSET_LEFT_STICK_X: Int = 1
    const val OFFSET_LEFT_STICK_Y: Int = 3
    const val OFFSET_RIGHT_STICK_X: Int = 5
    const val OFFSET_RIGHT_STICK_Y: Int = 7
    const val OFFSET_LEFT_TRIGGER: Int = 9
    const val OFFSET_RIGHT_TRIGGER: Int = 11
    const val OFFSET_BUTTON_GROUP_1: Int = 13
    const val OFFSET_BUTTON_GROUP_2: Int = 14

    // Faixa segura de eixos/gatilhos (evita -32768 / 32767.0 < -1.0 no Windows InputInjector)
    const val AXIS_MAX_INT16: Int = 32767
    const val AXIS_MIN_INT16: Int = -32767

    // Bitmasks de ButtonGroup1 (offset +13)
    const val BG1_A: Int = 1 shl 7
    const val BG1_B: Int = 1 shl 6
    const val BG1_X: Int = 1 shl 5
    const val BG1_Y: Int = 1 shl 4
    const val BG1_LB: Int = 1 shl 3
    const val BG1_RB: Int = 1 shl 2
    const val BG1_MENU: Int = 1 shl 1
    const val BG1_VIEW: Int = 1 shl 0

    // Bitmasks de ButtonGroup2 (offset +14)
    const val BG2_LEFT_STICK: Int = 1 shl 6
    const val BG2_RIGHT_STICK: Int = 1 shl 5
    const val BG2_DPAD_UP: Int = 1 shl 4
    const val BG2_DPAD_DOWN: Int = 1 shl 3
    const val BG2_DPAD_LEFT: Int = 1 shl 2
    const val BG2_DPAD_RIGHT: Int = 1 shl 1
    const val BG2_XBOX_GUIDE: Int = 1 shl 0
}
