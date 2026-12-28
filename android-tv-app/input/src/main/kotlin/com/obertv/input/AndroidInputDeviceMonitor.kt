package com.obertv.input

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.model.RumbleFrame
import com.obertv.core.processing.InputCalibrationConfig

/**
 * Monitor em tempo real de controles Bluetooth, dongles 2.4 GHz e USB reconhecidos pelo
 * subsistema [InputManager] do Android TV.
 *
 * O listener de hot-plug roda em uma [HandlerThread] dedicada, fora da main thread.
 */
class AndroidInputDeviceMonitor(
    context: Context,
    private val ringBuffer: LatestSnapshotRingBuffer,
    val slotManager: SlotManager,
    @Volatile var calibration: InputCalibrationConfig = InputCalibrationConfig(),
) {
    private val inputManager: InputManager =
        context.getSystemService(Context.INPUT_SERVICE) as InputManager

    private var listenerThread: HandlerThread? = null
    private var started = false

    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {
            InputDevice.getDevice(deviceId)?.let { registerIfGamepad(it) }
        }

        override fun onInputDeviceRemoved(deviceId: Int) {
            slotManager.onDeviceDisconnectedByAndroidId(deviceId)
        }

        override fun onInputDeviceChanged(deviceId: Int) {
            val device = InputDevice.getDevice(deviceId)
            if (device == null || !isGamepadDevice(device)) {
                slotManager.onDeviceDisconnectedByAndroidId(deviceId)
            } else {
                registerIfGamepad(device)
            }
        }
    }

    fun start() {
        if (started) return
        started = true

        val thread = HandlerThread("obtv-input-monitor").apply { start() }
        listenerThread = thread
        inputManager.registerInputDeviceListener(deviceListener, Handler(thread.looper))

        scanConnectedDevices()
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { inputManager.unregisterInputDeviceListener(deviceListener) }
        listenerThread?.quitSafely()
        listenerThread = null
    }

    fun scanConnectedDevices() {
        for (id in inputManager.inputDeviceIds) {
            val device = InputDevice.getDevice(id) ?: continue
            registerIfGamepad(device)
        }
    }

    /**
     * Processa eventos de tecla de controles físicos (chamado pela Activity quando em foco
     * ou por serviço auxiliar). Retorna true quando o evento foi capturado para um slot.
     */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val device = event.device ?: return false
        if (!isGamepadDevice(device)) return false

        val slotIndex = slotManager.slotForAndroidDeviceId(device.id)
            ?: registerIfGamepad(device)
            ?: return false

        val pressed = event.action == KeyEvent.ACTION_DOWN
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) {
            return false
        }

        var handled = false
        ringBuffer.updateSlot(slotIndex, event.eventTime * 1_000_000L) { slot ->
            handled = AndroidGamepadMapper.applyKeyCode(event.keyCode, pressed, slot)
        }
        return handled
    }

    /**
     * Processa eixos analógicos, gatilhos e hat-switch de [MotionEvent].
     */
    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val device = event.device ?: return false
        if (!isGamepadDevice(device)) return false
        if (event.action != MotionEvent.ACTION_MOVE) return false

        val slotIndex = slotManager.slotForAndroidDeviceId(device.id)
            ?: registerIfGamepad(device)
            ?: return false

        val lx = event.getAxisValue(MotionEvent.AXIS_X)
        val ly = event.getAxisValue(MotionEvent.AXIS_Y)
        val rx = resolveRightStickX(event, device)
        val ry = resolveRightStickY(event, device)
        val lt = maxOf(
            event.getAxisValue(MotionEvent.AXIS_LTRIGGER),
            event.getAxisValue(MotionEvent.AXIS_BRAKE),
        )
        val rt = maxOf(
            event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
            event.getAxisValue(MotionEvent.AXIS_GAS),
        )
        val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

        val cfg = calibration
        ringBuffer.updateSlot(slotIndex, event.eventTime * 1_000_000L) { slot ->
            AndroidGamepadMapper.applyMotionAxes(
                androidAxisX = lx,
                androidAxisY = ly,
                androidAxisZ = rx,
                androidAxisRz = ry,
                androidLeftTrigger = lt,
                androidRightTrigger = rt,
                hatX = hatX,
                hatY = hatY,
                outSlot = slot,
                calibration = cfg,
            )
        }
        return true
    }

    /**
     * Aplica feedback de vibração (rumble 0xFA vindo do Xbox) aos controles conectados.
     */
    @Suppress("DEPRECATION")
    fun applyRumble(rumbleFrame: RumbleFrame) {
        val slots = slotManager.snapshot()
        for (info in slots) {
            val desc = info.descriptor ?: continue
            if (desc.androidDeviceId < 0) continue
            val device = InputDevice.getDevice(desc.androidDeviceId) ?: continue
            val rumble = rumbleFrame.slot(info.slotIndex)
            val amplitude = maxOf(rumble.leftMotor, rumble.rightMotor).coerceIn(0, 255)

            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                device.vibratorManager.defaultVibrator
            } else {
                device.vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) continue

            runCatching {
                if (amplitude == 0) {
                    vibrator.cancel()
                } else {
                    vibrator.vibrate(VibrationEffect.createOneShot(120L, amplitude))
                }
            }
        }
    }

    private fun registerIfGamepad(device: InputDevice): Int? {
        if (!isGamepadDevice(device)) return null
        val descriptor = ControllerDeviceDescriptor(
            deviceKey = buildStableDeviceKey(device),
            androidDeviceId = device.id,
            displayName = device.name?.takeIf { it.isNotBlank() } ?: "Controle ${device.id}",
            vendorId = device.vendorId,
            productId = device.productId,
            transport = classifyTransport(device),
        )
        return slotManager.onDeviceConnected(descriptor)
    }

    private fun resolveRightStickX(event: MotionEvent, device: InputDevice): Float {
        return if (device.getMotionRange(MotionEvent.AXIS_Z) != null) {
            event.getAxisValue(MotionEvent.AXIS_Z)
        } else {
            event.getAxisValue(MotionEvent.AXIS_RX)
        }
    }

    private fun resolveRightStickY(event: MotionEvent, device: InputDevice): Float {
        return if (device.getMotionRange(MotionEvent.AXIS_RZ) != null) {
            event.getAxisValue(MotionEvent.AXIS_RZ)
        } else {
            event.getAxisValue(MotionEvent.AXIS_RY)
        }
    }

    companion object {
        fun isGamepadDevice(device: InputDevice): Boolean {
            if (device.isVirtual) return false
            val sources = device.sources
            val hasGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
            val hasJoystick = (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            return hasGamepad || hasJoystick
        }

        fun buildStableDeviceKey(device: InputDevice): String {
            val rawDesc = device.descriptor
            return if (!rawDesc.isNullOrBlank()) {
                "desc:$rawDesc"
            } else {
                "vidpid:${device.vendorId}:${device.productId}:${device.name}"
            }
        }

        fun classifyTransport(device: InputDevice): ControllerTransport {
            val nameLower = device.name?.lowercase().orEmpty()
            return when {
                nameLower.contains("2.4g") || nameLower.contains("dongle") || nameLower.contains("receiver") ->
                    ControllerTransport.USB_24GHZ_DONGLE
                nameLower.contains("usb") ->
                    ControllerTransport.USB_WIRED
                else ->
                    ControllerTransport.BLUETOOTH
            }
        }
    }
}
