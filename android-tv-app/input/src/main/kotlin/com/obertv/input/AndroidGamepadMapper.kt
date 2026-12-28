package com.obertv.input

import com.obertv.core.model.ButtonBits
import com.obertv.core.model.ControllerSlotState
import com.obertv.core.processing.InputCalibrationConfig
import com.obertv.core.processing.InputNormalizer

/**
 * Códigos numéricos canônicos do Android KeyEvent (espelhados como constantes puras
 * para permitir testes unitários JVM sem depender do runtime android.jar).
 */
object AndroidKeyCodes {
    const val KEYCODE_DPAD_UP = 19
    const val KEYCODE_DPAD_DOWN = 20
    const val KEYCODE_DPAD_LEFT = 21
    const val KEYCODE_DPAD_RIGHT = 22
    const val KEYCODE_BUTTON_A = 96
    const val KEYCODE_BUTTON_B = 97
    const val KEYCODE_BUTTON_X = 99
    const val KEYCODE_BUTTON_Y = 100
    const val KEYCODE_BUTTON_L1 = 102
    const val KEYCODE_BUTTON_R1 = 103
    const val KEYCODE_BUTTON_L2 = 104
    const val KEYCODE_BUTTON_R2 = 105
    const val KEYCODE_BUTTON_THUMBL = 106
    const val KEYCODE_BUTTON_THUMBR = 107
    const val KEYCODE_BUTTON_START = 108
    const val KEYCODE_BUTTON_SELECT = 109
    const val KEYCODE_BUTTON_MODE = 110
}

/**
 * Mapeador puro (sem alocações) de eventos Android (KeyEvent / MotionEvent) para
 * o modelo normalizado [ControllerSlotState] do OberTV.
 */
object AndroidGamepadMapper {

    /**
     * Aplica alteração de botão ao [outSlot]. Retorna true se o keyCode pertence a um gamepad.
     */
    fun applyKeyCode(keyCode: Int, pressed: Boolean, outSlot: ControllerSlotState): Boolean {
        outSlot.connected = true
        when (keyCode) {
            AndroidKeyCodes.KEYCODE_BUTTON_A -> outSlot.setButtonGroup1Bit(ButtonBits.A, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_B -> outSlot.setButtonGroup1Bit(ButtonBits.B, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_X -> outSlot.setButtonGroup1Bit(ButtonBits.X, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_Y -> outSlot.setButtonGroup1Bit(ButtonBits.Y, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_L1 -> outSlot.setButtonGroup1Bit(ButtonBits.LB, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_R1 -> outSlot.setButtonGroup1Bit(ButtonBits.RB, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_START -> outSlot.setButtonGroup1Bit(ButtonBits.MENU, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_SELECT -> outSlot.setButtonGroup1Bit(ButtonBits.VIEW, pressed)

            AndroidKeyCodes.KEYCODE_BUTTON_L2 -> {
                outSlot.leftTrigger = if (pressed) 1f else 0f
            }

            AndroidKeyCodes.KEYCODE_BUTTON_R2 -> {
                outSlot.rightTrigger = if (pressed) 1f else 0f
            }

            AndroidKeyCodes.KEYCODE_BUTTON_THUMBL -> outSlot.setButtonGroup2Bit(ButtonBits.LEFT_STICK, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_THUMBR -> outSlot.setButtonGroup2Bit(ButtonBits.RIGHT_STICK, pressed)
            AndroidKeyCodes.KEYCODE_DPAD_UP -> outSlot.setButtonGroup2Bit(ButtonBits.DPAD_UP, pressed)
            AndroidKeyCodes.KEYCODE_DPAD_DOWN -> outSlot.setButtonGroup2Bit(ButtonBits.DPAD_DOWN, pressed)
            AndroidKeyCodes.KEYCODE_DPAD_LEFT -> outSlot.setButtonGroup2Bit(ButtonBits.DPAD_LEFT, pressed)
            AndroidKeyCodes.KEYCODE_DPAD_RIGHT -> outSlot.setButtonGroup2Bit(ButtonBits.DPAD_RIGHT, pressed)
            AndroidKeyCodes.KEYCODE_BUTTON_MODE -> outSlot.setButtonGroup2Bit(ButtonBits.XBOX_GUIDE, pressed)

            else -> return false
        }
        return true
    }

    /**
     * Aplica eixos brutos do Android MotionEvent ao [outSlot].
     * IMPORTANTE: no Android, AXIS_Y e AXIS_RZ retornam -1.0 para CIMA e +1.0 para BAIXO.
     * Aqui negamos ambos para manter o espaço cartesiano interno (+1.0 = CIMA).
     */
    fun applyMotionAxes(
        androidAxisX: Float,
        androidAxisY: Float,
        androidAxisZ: Float,
        androidAxisRz: Float,
        androidLeftTrigger: Float,
        androidRightTrigger: Float,
        hatX: Float,
        hatY: Float,
        outSlot: ControllerSlotState,
        calibration: InputCalibrationConfig = InputCalibrationConfig(),
    ) {
        outSlot.connected = true
        InputNormalizer.normalizeLeftStick(androidAxisX, -androidAxisY, outSlot, calibration)
        InputNormalizer.normalizeRightStick(androidAxisZ, -androidAxisRz, outSlot, calibration)
        outSlot.leftTrigger = InputNormalizer.normalizeTrigger(androidLeftTrigger, calibration)
        outSlot.rightTrigger = InputNormalizer.normalizeTrigger(androidRightTrigger, calibration)

        // Hat switch (D-Pad analógico em muitos controles BT / 2.4 GHz)
        outSlot.setButtonGroup2Bit(ButtonBits.DPAD_LEFT, hatX <= -0.5f)
        outSlot.setButtonGroup2Bit(ButtonBits.DPAD_RIGHT, hatX >= 0.5f)
        outSlot.setButtonGroup2Bit(ButtonBits.DPAD_UP, hatY <= -0.5f)
        outSlot.setButtonGroup2Bit(ButtonBits.DPAD_DOWN, hatY >= 0.5f)
    }
}
