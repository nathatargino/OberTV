package com.obertv.input

import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.model.ButtonBits
import com.obertv.core.model.ControllerFrame
import com.obertv.core.model.ControllerSlotState
import com.obertv.core.processing.InputCalibrationConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InputModuleTest {

    @Test
    fun `slot manager assigns p1-p4 deterministically preserves affinity on reconnect and resets disconnected slot`() {
        val rb = LatestSnapshotRingBuffer()
        val mgr = SlotManager(rb)

        val p1 = ControllerDeviceDescriptor("bt:aa:11", 10, "DualSense", transport = ControllerTransport.BLUETOOTH)
        val p2 = ControllerDeviceDescriptor("usb:24g:22", 11, "8BitDo 2.4G", transport = ControllerTransport.USB_24GHZ_DONGLE)
        val p3 = ControllerDeviceDescriptor("usb:wired:33", 12, "Xbox Wired", transport = ControllerTransport.USB_WIRED)
        val p4 = ControllerDeviceDescriptor("bt:dd:44", 13, "Generic BT", transport = ControllerTransport.BLUETOOTH)
        val p5 = ControllerDeviceDescriptor("bt:ee:55", 14, "Extra BT", transport = ControllerTransport.BLUETOOTH)

        assertEquals(0, mgr.onDeviceConnected(p1))
        assertEquals(1, mgr.onDeviceConnected(p2))
        assertEquals(2, mgr.onDeviceConnected(p3))
        assertEquals(3, mgr.onDeviceConnected(p4))
        assertNull(mgr.onDeviceConnected(p5)) // Limite de 4 slots

        // Simula botão pressionado no P2 antes de desconectar
        rb.updateSlot(1) { s ->
            s.connected = true
            s.leftX = 0.9f
            s.buttonGroup1 = ButtonBits.A
        }

        // Desconecta P2 -> slot 1 deve ser zerado no ring buffer (evita botão preso no Xbox)
        assertEquals(1, mgr.onDeviceDisconnectedByAndroidId(11))
        val frame = ControllerFrame()
        rb.readLatest(frame)
        assertFalse(frame.slot(1).connected)
        assertEquals(0f, frame.slot(1).leftX)
        assertEquals(0, frame.slot(1).buttonGroup1)

        // Reconecta P2 com novo androidDeviceId -> deve recuperar exatamente o slot 1 (afinidade!)
        val p2Reconnected = p2.copy(androidDeviceId = 99)
        assertEquals(1, mgr.onDeviceConnected(p2Reconnected))
        assertEquals(1, mgr.slotForAndroidDeviceId(99))
        assertEquals(0, mgr.slotForAndroidDeviceId(10))
        assertEquals(2, mgr.slotForAndroidDeviceId(12))
        assertEquals(3, mgr.slotForAndroidDeviceId(13))
    }

    @Test
    fun `android gamepad mapper negates android y axis and maps buttons and hat switch`() {
        val slot = ControllerSlotState()
        val cfg = InputCalibrationConfig(stickDeadzone = 0.05f, triggerDeadzone = 0.02f)

        // Android AXIS_Y = -1.0 significa CIMA -> deve virar +1.0 no espaço interno
        AndroidGamepadMapper.applyMotionAxes(
            androidAxisX = 1.0f,
            androidAxisY = -1.0f,
            androidAxisZ = -0.5f,
            androidAxisRz = 1.0f, // Baixo -> -1.0 interno
            androidLeftTrigger = 0.5f,
            androidRightTrigger = 1.0f,
            hatX = 1.0f,
            hatY = -1.0f,
            outSlot = slot,
            calibration = cfg,
        )

        assertTrue(slot.connected)
        assertTrue(slot.leftX > 0.6f)
        assertTrue(slot.leftY > 0.6f)
        assertTrue(slot.rightY < -0.7f)
        assertTrue(slot.leftTrigger > 0.45f)
        assertEquals(1.0f, slot.rightTrigger, 1e-4f)
        assertTrue((slot.buttonGroup2 and ButtonBits.DPAD_RIGHT) != 0)
        assertTrue((slot.buttonGroup2 and ButtonBits.DPAD_UP) != 0)

        assertTrue(AndroidGamepadMapper.applyKeyCode(AndroidKeyCodes.KEYCODE_BUTTON_A, true, slot))
        assertTrue(AndroidGamepadMapper.applyKeyCode(AndroidKeyCodes.KEYCODE_BUTTON_MODE, true, slot))
        assertTrue((slot.buttonGroup1 and ButtonBits.A) != 0)
        assertTrue((slot.buttonGroup2 and ButtonBits.XBOX_GUIDE) != 0)

        assertTrue(AndroidGamepadMapper.applyKeyCode(AndroidKeyCodes.KEYCODE_BUTTON_A, false, slot))
        assertEquals(0, slot.buttonGroup1 and ButtonBits.A)
    }

    @Test
    fun `usb hid parser decodes xinput and generic hid reports accurately`() {
        val slot = ControllerSlotState()
        val cfg = InputCalibrationConfig(stickDeadzone = 0.05f, triggerDeadzone = 0.02f)

        // Relatório XInput de 20 bytes: A + Menu + DPadUp + LT=255 + LX=+32767 + LY=+32767
        val xinput = ByteArray(20)
        xinput[0] = 0x00
        xinput[1] = 0x14
        xinput[2] = (0x01 or 0x10).toByte() // DPadUp + Start(Menu)
        xinput[3] = (0x10 or 0x04).toByte() // A + Guide
        xinput[4] = 0xFF.toByte() // LT full
        xinput[5] = 0x00 // RT 0
        xinput[6] = 0xFF.toByte() // LX = +32767 (0x7FFF LE)
        xinput[7] = 0x7F.toByte()
        xinput[8] = 0xFF.toByte() // LY = +32767 (Cima)
        xinput[9] = 0x7F.toByte()

        assertTrue(UsbHidReportParser.parseXInputReport(xinput, 20, slot, cfg))
        assertTrue(slot.connected)
        assertTrue(slot.leftX > 0.65f)
        assertTrue(slot.leftY > 0.65f)
        assertEquals(1.0f, slot.leftTrigger, 1e-4f)
        assertEquals(0.0f, slot.rightTrigger, 1e-4f)
        assertTrue((slot.buttonGroup1 and ButtonBits.A) != 0)
        assertTrue((slot.buttonGroup1 and ButtonBits.MENU) != 0)
        assertTrue((slot.buttonGroup2 and ButtonBits.DPAD_UP) != 0)
        assertTrue((slot.buttonGroup2 and ButtonBits.XBOX_GUIDE) != 0)

        // Relatório genérico HID 8 bytes: LX=255 (Dir), LY=0 (Cima), Hat=2 (Dir), A pressionado, RT=255
        val hid = byteArrayOf(
            0xFF.toByte(), // LX
            0x00, // LY (0 = Cima)
            0x80.toByte(), // RX centro
            0x80.toByte(), // RY centro
            (0x20 or 0x02).toByte(), // A + Hat Right
            0x01, // LB
            0x00, // LT
            0xFF.toByte(), // RT
        )
        slot.reset()
        assertTrue(UsbHidReportParser.parseGenericHidReport(hid, hid.size, slot, cfg))
        assertTrue(slot.leftX > 0.65f)
        assertTrue(slot.leftY > 0.65f)
        assertEquals(1.0f, slot.rightTrigger, 1e-4f)
        assertTrue((slot.buttonGroup1 and ButtonBits.A) != 0)
        assertTrue((slot.buttonGroup1 and ButtonBits.LB) != 0)
        assertTrue((slot.buttonGroup2 and ButtonBits.DPAD_RIGHT) != 0)
    }
}
