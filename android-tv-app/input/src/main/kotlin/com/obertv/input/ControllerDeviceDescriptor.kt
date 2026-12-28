package com.obertv.input

/**
 * Meio físico de conexão detectado para um controle na Android TV.
 */
enum class ControllerTransport {
    BLUETOOTH,
    USB_24GHZ_DONGLE,
    USB_WIRED,
    USB_HOST_HID,
}

/**
 * Metadados estáveis de um controle físico.
 * [deviceKey] deve permanecer constante entre reconexões para manter afinidade de slot (P1-P4).
 */
data class ControllerDeviceDescriptor(
    val deviceKey: String,
    val androidDeviceId: Int,
    val displayName: String,
    val vendorId: Int = 0,
    val productId: Int = 0,
    val transport: ControllerTransport = ControllerTransport.BLUETOOTH,
    val connectedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Visão imutável de um slot P1–P4 para exibição na UI.
 */
data class AssignedSlotInfo(
    val slotIndex: Int,
    val label: String,
    val descriptor: ControllerDeviceDescriptor?,
) {
    val isConnected: Boolean
        get() = descriptor != null
}
