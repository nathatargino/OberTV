package com.obertv.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.obertv.service.BatteryOptimizationHelper
import com.obertv.service.OberTvBridgeRuntime
import com.obertv.service.OberTvForegroundService
import com.obertv.uitv.screen.OberTvActions
import com.obertv.uitv.screen.OberTvDashboardScreen
import com.obertv.uitv.theme.OberTvTheme

/**
 * Activity principal do OberTV para Android TV / Google TV.
 *
 * Responsabilidades:
 * - Renderizar a interface D-Pad first com foco previsível;
 * - Guiar permissões (notificação Android 13+, otimização de bateria, USB Host HID);
 * - Encaminhar eventos de gamepads físicos para o [OberTvBridgeRuntime] mantendo o controle
 *   remoto da TV sempre funcional para navegação D-Pad.
 */
class MainActivity : ComponentActivity() {

    private var usbPermissionReceiverRegistered = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // Inicia o ForegroundService mesmo que a notificação seja negada em TVs antigas/restritas
        OberTvForegroundService.start(this, hdmiBackgroundMode = true)
    }

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            if (granted && device != null) {
                OberTvBridgeRuntime.usbHidReader?.attachDevice(device)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        OberTvBridgeRuntime.ensureInitialized(this)
        OberTvBridgeRuntime.inputMonitor?.start()
        registerUsbPermissionReceiver()

        setContent {
            OberTvTheme {
                val state by OberTvBridgeRuntime.uiState.collectAsState()
                OberTvDashboardScreen(
                    state = state,
                    actions = OberTvActions(
                        onStartHdmiBackgroundMode = ::startHdmiBackgroundModeWithPermissions,
                        onStopBridge = { OberTvForegroundService.stop(this) },
                        onXboxHostChanged = { OberTvBridgeRuntime.setXboxHostInput(it) },
                        onDiscoverLan = { OberTvBridgeRuntime.triggerLanDiscovery() },
                        onRequestBatteryOptimizationExemption = ::requestBatteryOptimizationExemption,
                        onScanUsbControllers = ::requestPermissionsForAttachedUsbControllers,
                        onCalibrationChanged = { OberTvBridgeRuntime.updateCalibration(it) },
                    ),
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        OberTvBridgeRuntime.refreshSystemFlags(this)
        OberTvBridgeRuntime.inputMonitor?.scanConnectedDevices()
    }

    override fun onDestroy() {
        unregisterUsbPermissionReceiver()
        // NÃO para o ForegroundService: a ponte precisa continuar ativa ao trocar para HDMI!
        super.onDestroy()
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val state = OberTvBridgeRuntime.uiState.value
        if (state.serviceRunning) {
            // Encaminha gamepads físicos para o Xbox sem interceptar o controle remoto da TV
            val monitor = OberTvBridgeRuntime.inputMonitor
            if (monitor != null && monitor.onKeyEvent(event)) {
                // Permite ainda que o usuário navegue com o controle remoto da TV;
                // só consome eventos vindos de gamepads quando o Xbox já está conectado.
                if (state.connectedXboxIp != null) {
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val monitor = OberTvBridgeRuntime.inputMonitor
        if (monitor != null && monitor.onGenericMotionEvent(ev)) {
            if (OberTvBridgeRuntime.uiState.value.connectedXboxIp != null) {
                return true
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    private fun startHdmiBackgroundModeWithPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        OberTvForegroundService.start(this, hdmiBackgroundMode = true)
    }

    private fun requestBatteryOptimizationExemption() {
        val intent = BatteryOptimizationHelper.createExemptionIntent(this)
        runCatching { startActivity(intent) }
    }

    private fun requestPermissionsForAttachedUsbControllers() {
        val usbManager = getSystemService(Context.USB_SERVICE) as? UsbManager ?: return
        val reader = OberTvBridgeRuntime.usbHidReader ?: return
        reader.start()

        val candidates = reader.listCandidateDevices()
        for (device in candidates) {
            if (usbManager.hasPermission(device)) {
                reader.attachDevice(device)
            } else {
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val permissionIntent = PendingIntent.getBroadcast(
                    this,
                    device.deviceId,
                    Intent(ACTION_USB_PERMISSION).setPackage(packageName),
                    flags,
                )
                usbManager.requestPermission(device, permissionIntent)
            }
        }
    }

    private fun registerUsbPermissionReceiver() {
        if (usbPermissionReceiverRegistered) return
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        ContextCompat.registerReceiver(
            this,
            usbPermissionReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        usbPermissionReceiverRegistered = true
    }

    private fun unregisterUsbPermissionReceiver() {
        if (!usbPermissionReceiverRegistered) return
        runCatching { unregisterReceiver(usbPermissionReceiver) }
        usbPermissionReceiverRegistered = false
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.obertv.app.USB_PERMISSION"
    }
}
