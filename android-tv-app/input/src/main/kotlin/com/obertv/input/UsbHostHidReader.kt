package com.obertv.input

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.processing.InputCalibrationConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Leitor direto via Android USB Host (HID / XInput Interrupt IN endpoint) em thread dedicada.
 *
 * Vantagem crítica no Modo HDMI: diferentemente de KeyEvent/MotionEvent vinculados à Activity,
 * uma conexão [UsbDeviceConnection] mantida pelo ForegroundService continua lendo controles USB
 * e dongles 2.4 GHz mesmo depois que a TV alterna para a entrada HDMI do Xbox.
 */
class UsbHostHidReader(
    context: Context,
    private val ringBuffer: LatestSnapshotRingBuffer,
    private val slotManager: SlotManager,
    @Volatile var calibration: InputCalibrationConfig = InputCalibrationConfig(),
) {
    private val usbManager: UsbManager? = context.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val running = AtomicBoolean(false)
    private val activeReaders = ConcurrentHashMap<String, DeviceReadLoop>()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        scanAndAttachPermittedDevices()
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        for ((key, loop) in activeReaders) {
            loop.stop()
            slotManager.onDeviceDisconnectedByKey(key)
        }
        activeReaders.clear()
    }

    /**
     * Lista dispositivos USB candidatos (HID ou classe Vendor-Specific / XInput) conectados à TV.
     */
    fun listCandidateDevices(): List<UsbDevice> {
        val mgr = usbManager ?: return emptyList()
        return mgr.deviceList.values.filter { findGamepadInterface(it) != null }
    }

    fun scanAndAttachPermittedDevices() {
        val mgr = usbManager ?: return
        if (!running.get()) return
        for (device in listCandidateDevices()) {
            if (mgr.hasPermission(device)) {
                attachDevice(device)
            }
        }
    }

    fun attachDevice(device: UsbDevice): Boolean {
        val mgr = usbManager ?: return false
        if (!running.get() || !mgr.hasPermission(device)) return false

        val key = usbDeviceKey(device)
        if (activeReaders.containsKey(key)) return true

        val pair = findGamepadInterface(device) ?: return false
        val (usbInterface, endpointIn) = pair

        val connection = mgr.openDevice(device) ?: return false
        if (!connection.claimInterface(usbInterface, true)) {
            connection.close()
            return false
        }

        val descriptor = ControllerDeviceDescriptor(
            deviceKey = key,
            androidDeviceId = -1,
            displayName = device.productName?.takeIf { it.isNotBlank() } ?: "USB Gamepad (${device.vendorId}:${device.productId})",
            vendorId = device.vendorId,
            productId = device.productId,
            transport = ControllerTransport.USB_HOST_HID,
        )
        val slotIndex = slotManager.onDeviceConnected(descriptor)
        if (slotIndex == null) {
            connection.releaseInterface(usbInterface)
            connection.close()
            return false
        }

        val loop = DeviceReadLoop(
            deviceKey = key,
            slotIndex = slotIndex,
            connection = connection,
            usbInterface = usbInterface,
            endpointIn = endpointIn,
        )
        activeReaders[key] = loop
        loop.start()
        return true
    }

    fun detachDevice(device: UsbDevice) {
        val key = usbDeviceKey(device)
        activeReaders.remove(key)?.stop()
        slotManager.onDeviceDisconnectedByKey(key)
    }

    private fun findGamepadInterface(device: UsbDevice): Pair<UsbInterface, UsbEndpoint>? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            val isHid = intf.interfaceClass == UsbConstants.USB_CLASS_HID
            val isXInputVendor = intf.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                intf.interfaceSubclass == 93 && intf.interfaceProtocol == 1
            if (!isHid && !isXInputVendor) continue

            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.direction == UsbConstants.USB_DIR_IN &&
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_INT
                ) {
                    return intf to ep
                }
            }
        }
        return null
    }

    private inner class DeviceReadLoop(
        private val deviceKey: String,
        private val slotIndex: Int,
        private val connection: UsbDeviceConnection,
        private val usbInterface: UsbInterface,
        private val endpointIn: UsbEndpoint,
    ) {
        private val active = AtomicBoolean(false)
        private var thread: Thread? = null

        fun start() {
            if (!active.compareAndSet(false, true)) return
            thread = Thread(::runLoop, "obtv-usb-hid-$slotIndex").apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY - 1
                start()
            }
        }

        fun stop() {
            if (!active.compareAndSet(true, false)) return
            runCatching { connection.releaseInterface(usbInterface) }
            runCatching { connection.close() }
            thread?.join(300L)
            thread = null
        }

        private fun runLoop() {
            val packetSize = endpointIn.maxPacketSize.coerceIn(8, 64)
            val buf = ByteArray(packetSize)
            var consecutiveErrors = 0

            while (active.get() && running.get()) {
                val read = connection.bulkTransfer(endpointIn, buf, buf.size, 25)
                if (read > 0) {
                    consecutiveErrors = 0
                    val cfg = calibration
                    val nowNs = System.nanoTime()
                    ringBuffer.updateSlot(slotIndex, nowNs) { slot ->
                        if (!UsbHidReportParser.parseXInputReport(buf, read, slot, cfg)) {
                            UsbHidReportParser.parseGenericHidReport(buf, read, slot, cfg)
                        }
                    }
                } else if (read < 0) {
                    // Timeout normal (-1) ou desconexão física
                    consecutiveErrors++
                    if (consecutiveErrors > 120) {
                        // ~3 segundos sem resposta -> verifica se o dispositivo ainda existe
                        val stillPresent = usbManager?.deviceList?.values?.any { usbDeviceKey(it) == deviceKey } == true
                        if (!stillPresent) {
                            break
                        }
                        consecutiveErrors = 0
                    }
                }
            }

            if (active.compareAndSet(true, false)) {
                runCatching { connection.releaseInterface(usbInterface) }
                runCatching { connection.close() }
                activeReaders.remove(deviceKey)
                slotManager.onDeviceDisconnectedByKey(deviceKey)
            }
        }
    }

    companion object {
        fun usbDeviceKey(device: UsbDevice): String =
            "usb:${device.vendorId}:${device.productId}:${device.deviceName}"
    }
}
