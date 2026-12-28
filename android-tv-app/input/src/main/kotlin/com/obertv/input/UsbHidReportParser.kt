package com.obertv.input

import com.obertv.core.model.ButtonBits
import com.obertv.core.model.ControllerSlotState
import com.obertv.core.processing.InputCalibrationConfig
import com.obertv.core.processing.InputNormalizer

/**
 * Parser binário zero-alocação para relatórios USB Host HID / XInput (controles USB com fio
 * e dongles 2.4 GHz em modo XInput ou HID Gamepad genérico).
 */
object UsbHidReportParser {

    /**
     * Decodifica relatório padrão XInput (20 bytes, header [0x00, 0x14]).
     * Comum em controles Xbox 360/One com fio e dongles 2.4 GHz (8BitDo, GameSir, Flydigi, etc.).
     */
    fun parseXInputReport(
        report: ByteArray,
        length: Int,
        outSlot: ControllerSlotState,
        calibration: InputCalibrationConfig = InputCalibrationConfig(),
    ): Boolean {
        if (length < 14 || report[0] != 0x00.toByte() || report[1] != 0x14.toByte()) {
            return false
        }

        val b0 = report[2].toInt() and 0xFF
        val b1 = report[3].toInt() and 0xFF
        val lt = (report[4].toInt() and 0xFF) / 255f
        val rt = (report[5].toInt() and 0xFF) / 255f

        val lx = readInt16LE(report, 6) / 32767f
        val ly = readInt16LE(report, 8) / 32767f // XInput já usa +32767 = Cima
        val rx = readInt16LE(report, 10) / 32767f
        val ry = readInt16LE(report, 12) / 32767f // XInput já usa +32767 = Cima

        outSlot.connected = true
        InputNormalizer.normalizeLeftStick(lx, ly, outSlot, calibration)
        InputNormalizer.normalizeRightStick(rx, ry, outSlot, calibration)
        outSlot.leftTrigger = InputNormalizer.normalizeTrigger(lt, calibration)
        outSlot.rightTrigger = InputNormalizer.normalizeTrigger(rt, calibration)

        var bg1 = 0
        if ((b1 and 0x10) != 0) bg1 = bg1 or ButtonBits.A
        if ((b1 and 0x20) != 0) bg1 = bg1 or ButtonBits.B
        if ((b1 and 0x40) != 0) bg1 = bg1 or ButtonBits.X
        if ((b1 and 0x80) != 0) bg1 = bg1 or ButtonBits.Y
        if ((b1 and 0x01) != 0) bg1 = bg1 or ButtonBits.LB
        if ((b1 and 0x02) != 0) bg1 = bg1 or ButtonBits.RB
        if ((b0 and 0x10) != 0) bg1 = bg1 or ButtonBits.MENU
        if ((b0 and 0x20) != 0) bg1 = bg1 or ButtonBits.VIEW
        outSlot.buttonGroup1 = bg1

        var bg2 = 0
        if ((b0 and 0x40) != 0) bg2 = bg2 or ButtonBits.LEFT_STICK
        if ((b0 and 0x80) != 0) bg2 = bg2 or ButtonBits.RIGHT_STICK
        if ((b0 and 0x01) != 0) bg2 = bg2 or ButtonBits.DPAD_UP
        if ((b0 and 0x02) != 0) bg2 = bg2 or ButtonBits.DPAD_DOWN
        if ((b0 and 0x04) != 0) bg2 = bg2 or ButtonBits.DPAD_LEFT
        if ((b0 and 0x08) != 0) bg2 = bg2 or ButtonBits.DPAD_RIGHT
        if ((b1 and 0x04) != 0) bg2 = bg2 or ButtonBits.XBOX_GUIDE
        outSlot.buttonGroup2 = bg2

        return true
    }

    /**
     * Decodifica relatório USB HID Gamepad genérico de 8+ bytes (estilo DirectInput / DualShock USB):
     * - [0]: LX (0..255, centro 128)
     * - [1]: LY (0..255, 0 = Cima, 255 = Baixo)
     * - [2]: RX (0..255)
     * - [3]: RY (0..255, 0 = Cima, 255 = Baixo)
     * - [4]: low nibble = Hat (0=N..7=NW, 8=neutro), high nibble = X/A/B/Y
     * - [5]: LB, RB, LT(digital), RT(digital), View, Menu, LS, RS
     */
    fun parseGenericHidReport(
        report: ByteArray,
        length: Int,
        outSlot: ControllerSlotState,
        calibration: InputCalibrationConfig = InputCalibrationConfig(),
    ): Boolean {
        if (length < 6) return false

        val lx = ((report[0].toInt() and 0xFF) - 128) / 127.5f
        val ly = -(((report[1].toInt() and 0xFF) - 128) / 127.5f)
        val rx = ((report[2].toInt() and 0xFF) - 128) / 127.5f
        val ry = -(((report[3].toInt() and 0xFF) - 128) / 127.5f)

        val b4 = report[4].toInt() and 0xFF
        val b5 = report[5].toInt() and 0xFF
        val hat = b4 and 0x0F

        outSlot.connected = true
        InputNormalizer.normalizeLeftStick(lx, ly, outSlot, calibration)
        InputNormalizer.normalizeRightStick(rx, ry, outSlot, calibration)

        val lt = if (length >= 8) (report[6].toInt() and 0xFF) / 255f else if ((b5 and 0x04) != 0) 1f else 0f
        val rt = if (length >= 8) (report[7].toInt() and 0xFF) / 255f else if ((b5 and 0x08) != 0) 1f else 0f
        outSlot.leftTrigger = InputNormalizer.normalizeTrigger(lt, calibration)
        outSlot.rightTrigger = InputNormalizer.normalizeTrigger(rt, calibration)

        var bg1 = 0
        if ((b4 and 0x20) != 0) bg1 = bg1 or ButtonBits.A
        if ((b4 and 0x40) != 0) bg1 = bg1 or ButtonBits.B
        if ((b4 and 0x10) != 0) bg1 = bg1 or ButtonBits.X
        if ((b4 and 0x80) != 0) bg1 = bg1 or ButtonBits.Y
        if ((b5 and 0x01) != 0) bg1 = bg1 or ButtonBits.LB
        if ((b5 and 0x02) != 0) bg1 = bg1 or ButtonBits.RB
        if ((b5 and 0x20) != 0) bg1 = bg1 or ButtonBits.MENU
        if ((b5 and 0x10) != 0) bg1 = bg1 or ButtonBits.VIEW
        outSlot.buttonGroup1 = bg1

        var bg2 = 0
        if ((b5 and 0x40) != 0) bg2 = bg2 or ButtonBits.LEFT_STICK
        if ((b5 and 0x80) != 0) bg2 = bg2 or ButtonBits.RIGHT_STICK
        if (hat == 0 || hat == 1 || hat == 7) bg2 = bg2 or ButtonBits.DPAD_UP
        if (hat == 3 || hat == 4 || hat == 5) bg2 = bg2 or ButtonBits.DPAD_DOWN
        if (hat == 5 || hat == 6 || hat == 7) bg2 = bg2 or ButtonBits.DPAD_LEFT
        if (hat == 1 || hat == 2 || hat == 3) bg2 = bg2 or ButtonBits.DPAD_RIGHT
        outSlot.buttonGroup2 = bg2

        return true
    }

    private fun readInt16LE(buf: ByteArray, offset: Int): Int {
        val lo = buf[offset].toInt() and 0xFF
        val hi = buf[offset + 1].toInt()
        return (hi shl 8) or lo
    }
}
