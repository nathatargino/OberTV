package com.obertv.uitv

import com.obertv.input.ControllerTransport
import com.obertv.uitv.screen.transportLabel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UiTvFormattingTest {
    @Test
    fun `transport labels are clear and free of emojis`() {
        assertEquals("Bluetooth", transportLabel(ControllerTransport.BLUETOOTH))
        assertEquals("Dongle 2.4 GHz", transportLabel(ControllerTransport.USB_24GHZ_DONGLE))
        assertEquals("USB com fio", transportLabel(ControllerTransport.USB_WIRED))
        assertEquals("USB Host HID (ativo no Modo HDMI)", transportLabel(ControllerTransport.USB_HOST_HID))
    }
}
