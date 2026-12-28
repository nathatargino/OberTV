package com.obertv.core.processing

import com.obertv.core.model.ControllerSlotState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Configuração de calibração de zona morta (deadzone) e curva de resposta.
 */
data class InputCalibrationConfig(
    val stickDeadzone: Float = 0.08f,
    val triggerDeadzone: Float = 0.03f,
    val responseExponent: Float = 1.0f,
) {
    init {
        require(stickDeadzone in 0f..0.45f) { "stickDeadzone fora da faixa [0.0, 0.45]: $stickDeadzone" }
        require(triggerDeadzone in 0f..0.45f) { "triggerDeadzone fora da faixa [0.0, 0.45]: $triggerDeadzone" }
        require(responseExponent in 0.5f..3.0f) { "responseExponent fora da faixa [0.5, 3.0]: $responseExponent" }
    }
}

/**
 * Normalizador determinístico e sem alocações para eixos analógicos e gatilhos.
 * Usa deadzone radial escalonada para preservar precisão diagonal sem salto brusco.
 */
object InputNormalizer {

    fun normalizeTrigger(raw: Float, config: InputCalibrationConfig = InputCalibrationConfig()): Float {
        if (!raw.isFinite() || raw <= config.triggerDeadzone) return 0f
        if (raw >= 1f) return 1f
        val scaled = (raw - config.triggerDeadzone) / (1f - config.triggerDeadzone)
        return applyCurve(scaled.coerceIn(0f, 1f), config.responseExponent)
    }

    fun normalizeLeftStick(
        rawX: Float,
        rawY: Float,
        outSlot: ControllerSlotState,
        config: InputCalibrationConfig = InputCalibrationConfig(),
    ) {
        val x = sanitizeAxis(rawX)
        val y = sanitizeAxis(rawY)
        val mag = hypot(x.toDouble(), y.toDouble()).toFloat()
        if (mag <= config.stickDeadzone || mag == 0f) {
            outSlot.leftX = 0f
            outSlot.leftY = 0f
            return
        }
        val clampedMag = mag.coerceAtMost(1f)
        val scaledMag = ((clampedMag - config.stickDeadzone) / (1f - config.stickDeadzone)).coerceIn(0f, 1f)
        val curvedMag = applyCurve(scaledMag, config.responseExponent)
        val factor = curvedMag / mag
        outSlot.leftX = (x * factor).coerceIn(-1f, 1f)
        outSlot.leftY = (y * factor).coerceIn(-1f, 1f)
    }

    fun normalizeRightStick(
        rawX: Float,
        rawY: Float,
        outSlot: ControllerSlotState,
        config: InputCalibrationConfig = InputCalibrationConfig(),
    ) {
        val x = sanitizeAxis(rawX)
        val y = sanitizeAxis(rawY)
        val mag = hypot(x.toDouble(), y.toDouble()).toFloat()
        if (mag <= config.stickDeadzone || mag == 0f) {
            outSlot.rightX = 0f
            outSlot.rightY = 0f
            return
        }
        val clampedMag = mag.coerceAtMost(1f)
        val scaledMag = ((clampedMag - config.stickDeadzone) / (1f - config.stickDeadzone)).coerceIn(0f, 1f)
        val curvedMag = applyCurve(scaledMag, config.responseExponent)
        val factor = curvedMag / mag
        outSlot.rightX = (x * factor).coerceIn(-1f, 1f)
        outSlot.rightY = (y * factor).coerceIn(-1f, 1f)
    }

    private fun sanitizeAxis(value: Float): Float {
        if (!value.isFinite()) return 0f
        return value.coerceIn(-1f, 1f)
    }

    private fun applyCurve(magnitude: Float, exponent: Float): Float {
        if (exponent == 1.0f || abs(magnitude) < 1e-6f) return magnitude
        return magnitude.toDouble().pow(exponent.toDouble()).toFloat().coerceIn(0f, 1f)
    }
}
