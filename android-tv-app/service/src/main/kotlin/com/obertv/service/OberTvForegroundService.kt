package com.obertv.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * ForegroundService resiliente que mantém captura de controles e sockets ativos mesmo quando
 * a Android TV alterna para a entrada HDMI do Xbox Series S|X.
 *
 * Proteções ativas:
 * - START_STICKY + notificação persistente de baixa prioridade visual;
 * - PARTIAL_WAKE_LOCK para evitar suspensão da CPU durante o Modo HDMI;
 * - WifiLock (WIFI_MODE_FULL_LOW_LATENCY) para reduzir picos de jitter do rádio Wi-Fi;
 * - NetworkCallback para recuperação automática após queda momentânea de Wi-Fi/Ethernet;
 * - BroadcastReceiver de hot-plug USB para anexar/desanexar controles USB/2.4 GHz em background.
 */
class OberTvForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var usbReceiverRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    if (device != null) {
                        OberTvBridgeRuntime.usbHidReader?.attachDevice(device)
                    } else {
                        OberTvBridgeRuntime.usbHidReader?.scanAndAttachPermittedDevices()
                    }
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (device != null) {
                        OberTvBridgeRuntime.usbHidReader?.detachDevice(device)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerNetworkMonitor()
        registerUsbReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                OberTvBridgeRuntime.stopBridge()
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                val hdmiMode = intent?.getBooleanExtra(EXTRA_HDMI_MODE, true) ?: true
                acquireLocks()
                startForegroundCompat(buildNotification(OberTvBridgeRuntime.uiState.value))
                OberTvBridgeRuntime.startBridge(this, hdmiBackgroundMode = hdmiMode)
                observeNotificationUpdates()
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        notificationJob?.cancel()
        unregisterNetworkMonitor()
        unregisterUsbReceiver()
        OberTvBridgeRuntime.stopBridge()
        releaseLocks()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(NOTIFICATION_ID, notification, type)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun observeNotificationUpdates() {
        notificationJob?.cancel()
        notificationJob = serviceScope.launch {
            var lastSignature = ""
            OberTvBridgeRuntime.uiState.collectLatest { state ->
                val connectedSlots = state.slots.count { it.isConnected }
                val sig = "${state.connectionStatus}|${state.hdmiBackgroundMode}|$connectedSlots|${state.tvLanIp}"
                if (sig != lastSignature) {
                    lastSignature = sig
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        }
    }

    private fun buildNotification(state: BridgeUiState): Notification {
        val stopIntent = Intent(this, OberTvForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val connectedSlots = state.slots.count { it.isConnected }
        val modeLabel = if (state.hdmiBackgroundMode) "Modo HDMI ativo" else "Servidor ativo"
        val title = "OberTV — $modeLabel"
        val content = when (state.connectionStatus) {
            BridgeConnectionStatus.CONNECTED ->
                "Xbox ${state.connectedXboxIp ?: ""} | $connectedSlots controle(s) | ${state.tvLanIp}:${state.wsPort}"
            BridgeConnectionStatus.RECOVERING_NETWORK ->
                "Aguardando rede Wi-Fi/Ethernet..."
            else ->
                "Aguardando Xbox em ${state.tvLanIp}:${state.wsPort} | $connectedSlots controle(s)"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Parar ponte", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "OberTV Ponte de Controles",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Mantém a ponte de controles ativa em segundo plano no Modo HDMI"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun acquireLocks() {
        if (wakeLock?.isHeld != true) {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OberTV:HdmiBridgeWakeLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
        if (wifiLock?.isHeld != true) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "OberTV:LowLatencyWifiLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                OberTvBridgeRuntime.onNetworkRestored()
            }

            override fun onLost(network: Network) {
                OberTvBridgeRuntime.onNetworkLost()
            }
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(req, callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkMonitor() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = networkCallback ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun registerUsbReceiver() {
        if (usbReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            this,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        usbReceiverRegistered = true
    }

    private fun unregisterUsbReceiver() {
        if (!usbReceiverRegistered) return
        runCatching { unregisterReceiver(usbReceiver) }
        usbReceiverRegistered = false
    }

    companion object {
        const val CHANNEL_ID = "obertv_hdmi_bridge_channel"
        const val NOTIFICATION_ID = 26401
        const val ACTION_START = "com.obertv.action.START_BRIDGE"
        const val ACTION_STOP = "com.obertv.action.STOP_BRIDGE"
        const val EXTRA_HDMI_MODE = "com.obertv.extra.HDMI_MODE"

        fun start(context: Context, hdmiBackgroundMode: Boolean) {
            val intent = Intent(context, OberTvForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_HDMI_MODE, hdmiBackgroundMode)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, OberTvForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
