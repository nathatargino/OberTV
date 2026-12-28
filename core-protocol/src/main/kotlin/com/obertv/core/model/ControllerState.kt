package com.obertv.core.model

import com.obertv.core.ProtocolConstants

/**
 * Bitmasks canônicos de botões no modelo interno do OberTV.
 * Coincidem 1:1 com a semântica de gamepad Xbox para evitar remapeamentos redundantes.
 */
object ButtonBits {
    // Grupo 1
    const val A: Int = 1 shl 7
    const val B: Int = 1 shl 6
    const val X: Int = 1 shl 5
    const val Y: Int = 1 shl 4
    const val LB: Int = 1 shl 3
    const val RB: Int = 1 shl 2
    const val MENU: Int = 1 shl 1
    const val VIEW: Int = 1 shl 0

    // Grupo 2
    const val LEFT_STICK: Int = 1 shl 6
    const val RIGHT_STICK: Int = 1 shl 5
    const val DPAD_UP: Int = 1 shl 4
    const val DPAD_DOWN: Int = 1 shl 3
    const val DPAD_LEFT: Int = 1 shl 2
    const val DPAD_RIGHT: Int = 1 shl 1
    const val XBOX_GUIDE: Int = 1 shl 0
}

/**
 * Estado normalizado e mutável (reutilizável, zero alocação) de um slot de controle.
 * Convenção cartesiana interna:
 * - leftX / rightX: -1.0f (Esquerda) .. +1.0f (Direita)
 * - leftY / rightY: +1.0f (Cima) .. -1.0f (Baixo)
 * - leftTrigger / rightTrigger: 0.0f .. 1.0f
 */
class ControllerSlotState(
    var connected: Boolean = false,
    var leftX: Float = 0f,
    var leftY: Float = 0f,
    var rightX: Float = 0f,
    var rightY: Float = 0f,
    var leftTrigger: Float = 0f,
    var rightTrigger: Float = 0f,
    var buttonGroup1: Int = 0,
    var buttonGroup2: Int = 0,
    var updatedAtNanos: Long = 0L,
) {
    fun reset() {
        connected = false
        leftX = 0f
        leftY = 0f
        rightX = 0f
        rightY = 0f
        leftTrigger = 0f
        rightTrigger = 0f
        buttonGroup1 = 0
        buttonGroup2 = 0
        updatedAtNanos = 0L
    }

    fun copyFrom(other: ControllerSlotState) {
        connected = other.connected
        leftX = other.leftX
        leftY = other.leftY
        rightX = other.rightX
        rightY = other.rightY
        leftTrigger = other.leftTrigger
        rightTrigger = other.rightTrigger
        buttonGroup1 = other.buttonGroup1
        buttonGroup2 = other.buttonGroup2
        updatedAtNanos = other.updatedAtNanos
    }

    fun setButtonGroup1Bit(mask: Int, pressed: Boolean) {
        buttonGroup1 = if (pressed) buttonGroup1 or mask else buttonGroup1 and mask.inv()
    }

    fun setButtonGroup2Bit(mask: Int, pressed: Boolean) {
        buttonGroup2 = if (pressed) buttonGroup2 or mask else buttonGroup2 and mask.inv()
    }
}

/**
 * Snapshot completo dos 4 slots (P1..P4), pré-alocado para uso em ring buffer lock-free.
 */
class ControllerFrame {
    val slots: Array<ControllerSlotState> = Array(ProtocolConstants.MAX_CONTROLLER_SLOTS) {
        ControllerSlotState()
    }
    var sequence: Long = 0L
    var timestampNanos: Long = 0L

    fun slot(index: Int): ControllerSlotState = slots[index]

    fun slotMask(): Int {
        var mask = 0
        for (i in 0 until ProtocolConstants.MAX_CONTROLLER_SLOTS) {
            if (slots[i].connected) {
                mask = mask or (1 shl i)
            }
        }
        return mask
    }

    fun connectedCount(): Int {
        var count = 0
        for (i in 0 until ProtocolConstants.MAX_CONTROLLER_SLOTS) {
            if (slots[i].connected) count++
        }
        return count
    }

    fun copyFrom(other: ControllerFrame) {
        sequence = other.sequence
        timestampNanos = other.timestampNanos
        for (i in 0 until ProtocolConstants.MAX_CONTROLLER_SLOTS) {
            slots[i].copyFrom(other.slots[i])
        }
    }

    fun reset() {
        sequence = 0L
        timestampNanos = 0L
        for (i in 0 until ProtocolConstants.MAX_CONTROLLER_SLOTS) {
            slots[i].reset()
        }
    }
}

/**
 * Estado de vibração (rumble) de um slot recebido do console (0..255).
 */
class RumbleSlotState(
    var leftMotor: Int = 0,
    var rightMotor: Int = 0,
    var leftTrigger: Int = 0,
    var rightTrigger: Int = 0,
) {
    fun reset() {
        leftMotor = 0
        rightMotor = 0
        leftTrigger = 0
        rightTrigger = 0
    }

    fun copyFrom(other: RumbleSlotState) {
        leftMotor = other.leftMotor
        rightMotor = other.rightMotor
        leftTrigger = other.leftTrigger
        rightTrigger = other.rightTrigger
    }

    fun isNonZero(): Boolean =
        leftMotor != 0 || rightMotor != 0 || leftTrigger != 0 || rightTrigger != 0
}

class RumbleFrame {
    val slots: Array<RumbleSlotState> = Array(ProtocolConstants.MAX_CONTROLLER_SLOTS) {
        RumbleSlotState()
    }

    fun slot(index: Int): RumbleSlotState = slots[index]

    fun reset() {
        for (i in 0 until ProtocolConstants.MAX_CONTROLLER_SLOTS) {
            slots[i].reset()
        }
    }

    fun copyFrom(other: RumbleFrame) {
        for (i in 0 until ProtocolConstants.MAX_CONTROLLER_SLOTS) {
            slots[i].copyFrom(other.slots[i])
        }
    }
}
