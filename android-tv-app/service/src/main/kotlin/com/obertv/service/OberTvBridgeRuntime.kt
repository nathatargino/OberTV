package com.obertv.service

import android.content.Context
import android.os.Build
import com.obertv.adapter.oberon.OberonSessionState
import com.obertv.adapter.oberon.OberonWebSocketServer
import com.obertv.adapter.oberon.OberonWireConstants
import com.obertv.core.ProtocolConstants
import com.obertv.core.buffer.LatestSnapshotRingBuffer
import com.obertv.core.processing.InputCalibrationConfig
import com.obertv.core.transport.ObtvUdpDataplane
import com.obertv.input.AndroidInputDeviceMonitor
import com.obertv.input.SlotManager
import com.obertv.input.UsbHostHidReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Runtime central da ponte OberTV (instância única por processo).
 * Mantém a captura de controles, o ring buffer lock-free, o servidor Oberon WebSocket (:26401)
 * e o canal UDP/heartbeat (:26402) desacoplados da Activity de UI.
 */
object OberTvBridgeRuntime {

    val ringBuffer: LatestSnapshotRingBuffer = LatestSnapshotRingBuffer(capacity = 4)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val supervisor = ReconnectSupervisor()
    private val discoveredPeers = CopyOnWriteArraySet<String>()

    private val _uiState = MutableStateFlow(BridgeUiState())
    val uiState: StateFlow<BridgeUiState> = _uiState.asStateFlow()

    @Volatile
    private var wsServer: OberonWebSocketServer? = null

    @Volatile
    private var udpDataplane: ObtvUdpDataplane? = null

    @Volatile
    private var slotManager: SlotManager? = null

    @Volatile
    var inputMonitor: AndroidInputDeviceMonitor? = null
        private set

    @Volatile
    var usbHidReader: UsbHostHidReader? = null
        private set

    private var telemetryJob: Job? = null
    private var retryJob: Job? = null

    @Volatile
    private var appContext: Context? = null

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (appContext != null) {
            refreshSystemFlags(context)
            return
        }
        val appCtx = context.applicationContext
        appContext = appCtx

        val sm = SlotManager(ringBuffer) { slots ->
            _uiState.update { it.copy(slots = slots) }
        }
        slotManager = sm
        inputMonitor = AndroidInputDeviceMonitor(appCtx, ringBuffer, sm)
        usbHidReader = UsbHostHidReader(appCtx, ringBuffer, sm)
        refreshSystemFlags(appCtx)
    }

    fun refreshSystemFlags(context: Context) {
        val ip = LanNetworkHelper.resolveLocalIpv4()
        val exempt = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
        _uiState.update {
            it.copy(
                tvLanIp = ip,
                batteryOptimizationExempt = exempt,
            )
        }
    }

    fun setXboxHostInput(host: String) {
        val clean = host.trim()
        _uiState.update { it.copy(xboxHostInput = clean) }
        if (LanNetworkHelper.isValidIpv4OrHost(clean)) {
            udpDataplane?.setHeartbeatTarget(clean, ProtocolConstants.DEFAULT_UDP_PORT)
        } else {
            udpDataplane?.setHeartbeatTarget(null)
        }
    }

    fun updateCalibration(config: InputCalibrationConfig) {
        inputMonitor?.calibration = config
        usbHidReader?.calibration = config
        _uiState.update { it.copy(calibration = config) }
    }

    fun triggerLanDiscovery() {
        val dp = udpDataplane ?: return
        scope.launch {
            dp.sendDiscoveryProbe()
        }
    }

    @Synchronized
    fun startBridge(context: Context, hdmiBackgroundMode: Boolean) {
        ensureInitialized(context)

        val ctx = context.applicationContext
        val deviceLabel = "OberTV ${Build.MODEL ?: "AndroidTV"}"

        inputMonitor?.start()
        usbHidReader?.start()

        if (wsServer == null) {
            startNetworkServers(deviceLabel, hdmiBackgroundMode)
        } else {
            udpDataplane?.setHdmiBackgroundMode(hdmiBackgroundMode)
        }

        supervisor.onServiceStarted()
        _uiState.update {
            it.copy(
                serviceRunning = true,
                hdmiBackgroundMode = hdmiBackgroundMode,
                connectionStatus = supervisor.currentStatus(),
                tvLanIp = LanNetworkHelper.resolveLocalIpv4(),
                batteryOptimizationExempt = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(ctx),
                statusMessage = if (hdmiBackgroundMode) {
                    "Modo HDMI ativo — aguardando Xbox conectar em ${LanNetworkHelper.resolveLocalIpv4()}:${OberonWireConstants.DEFAULT_WS_PORT}"
                } else {
                    "Servidor ativo em ${LanNetworkHelper.resolveLocalIpv4()}:${OberonWireConstants.DEFAULT_WS_PORT}"
                },
            )
        }

        startTelemetryLoop()
    }

    @Synchronized
    fun stopBridge() {
        retryJob?.cancel()
        retryJob = null
        telemetryJob?.cancel()
        telemetryJob = null

        runCatching { wsServer?.close() }
        wsServer = null
        runCatching { udpDataplane?.close() }
        udpDataplane = null

        inputMonitor?.stop()
        usbHidReader?.stop()
        slotManager?.resetAll()
        supervisor.onServiceStopped()

        _uiState.update {
            it.copy(
                serviceRunning = false,
                hdmiBackgroundMode = false,
                connectionStatus = BridgeConnectionStatus.STOPPED,
                connectedXboxIp = null,
                statusMessage = "Ponte parada",
            )
        }
    }

    fun onNetworkLost() {
        supervisor.onNetworkLost()
        _uiState.update {
            it.copy(
                connectionStatus = supervisor.currentStatus(),
                connectedXboxIp = null,
                statusMessage = "Rede Wi-Fi/Ethernet indisponível — aguardando recuperação",
            )
        }
    }

    fun onNetworkRestored() {
        val ctx = appContext ?: return
        val shouldRecover = supervisor.onNetworkRestored()
        val ip = LanNetworkHelper.resolveLocalIpv4()
        _uiState.update {
            it.copy(
                tvLanIp = ip,
                connectionStatus = supervisor.currentStatus(),
                statusMessage = "Rede restaurada ($ip) — pronto para o Xbox",
            )
        }
        if (shouldRecover && _uiState.value.serviceRunning) {
            scheduleServerRestart("Rebind após restauração de rede")
        } else {
            refreshSystemFlags(ctx)
        }
    }

    private fun startNetworkServers(deviceLabel: String, hdmiMode: Boolean) {
        try {
            val server = OberonWebSocketServer(
                ringBuffer = ringBuffer,
                port = OberonWireConstants.DEFAULT_WS_PORT,
                deviceName = deviceLabel,
                onRumble = { rumble -> inputMonitor?.applyRumble(rumble) },
                onSessionChanged = ::handleWsSessionChanged,
            )
            server.start()
            wsServer = server

            val udp = ObtvUdpDataplane(
                bindPort = ProtocolConstants.DEFAULT_UDP_PORT,
                deviceName = deviceLabel,
                wsPort = server.boundPort,
                onDiscoveryAnnounce = { info, sender ->
                    val entry = "${sender.address.hostAddress} ($info)"
                    if (discoveredPeers.add(entry)) {
                        _uiState.update { it.copy(discoveredPeers = discoveredPeers.toList()) }
                    }
                },
            )
            udp.setHdmiBackgroundMode(hdmiMode)
            val xboxHost = _uiState.value.xboxHostInput
            if (LanNetworkHelper.isValidIpv4OrHost(xboxHost)) {
                udp.setHeartbeatTarget(xboxHost, ProtocolConstants.DEFAULT_UDP_PORT)
            }
            udp.start()
            udpDataplane = udp
        } catch (ex: Exception) {
            val delayMs = supervisor.onFatalBindError(ex.message ?: "Falha ao abrir socket")
            _uiState.update {
                it.copy(
                    connectionStatus = BridgeConnectionStatus.ERROR,
                    statusMessage = "Erro de rede: ${ex.message} (nova tentativa em ${delayMs}ms)",
                )
            }
            scheduleServerRestart(ex.message ?: "Falha de socket", delayMs)
        }
    }

    private fun handleWsSessionChanged(session: OberonSessionState) {
        if (session.clientConnected) {
            supervisor.onXboxConnected()
            val clientIp = session.clientAddress
            if (!clientIp.isNullOrBlank()) {
                udpDataplane?.setHeartbeatTarget(clientIp, ProtocolConstants.DEFAULT_UDP_PORT)
            }
            _uiState.update {
                it.copy(
                    connectionStatus = BridgeConnectionStatus.CONNECTED,
                    connectedXboxIp = clientIp,
                    statusMessage = "Xbox conectado ($clientIp)",
                )
            }
        } else if (session.listening) {
            supervisor.onXboxDisconnected()
            _uiState.update {
                it.copy(
                    connectionStatus = supervisor.currentStatus(),
                    connectedXboxIp = null,
                    statusMessage = "Aguardando Xbox conectar em ${it.tvLanIp}:${session.listenPort}",
                )
            }
        }
    }

    private fun scheduleServerRestart(reason: String, explicitDelayMs: Long? = null) {
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            val waitMs = explicitDelayMs ?: ReconnectSupervisor.clampRetryDelay(supervisor.onXboxDisconnected())
            delay(waitMs)
            if (!_uiState.value.serviceRunning) return@launch
            runCatching { wsServer?.close() }
            wsServer = null
            runCatching { udpDataplane?.close() }
            udpDataplane = null
            val deviceLabel = "OberTV ${Build.MODEL ?: "AndroidTV"}"
            startNetworkServers(deviceLabel, _uiState.value.hdmiBackgroundMode)
            _uiState.update {
                it.copy(
                    tvLanIp = LanNetworkHelper.resolveLocalIpv4(),
                    statusMessage = "Servidor reiniciado ($reason)",
                )
            }
        }
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            while (isActive && _uiState.value.serviceRunning) {
                val wsMetrics = wsServer?.metricsSnapshot()
                val udpMetrics = udpDataplane?.metricsSnapshot(ringBuffer.overwrittenSnapshots())
                val merged = if (wsMetrics != null && wsMetrics.sentPackets > 0L) {
                    wsMetrics.copy(
                        droppedSnapshots = ringBuffer.overwrittenSnapshots(),
                    )
                } else {
                    udpMetrics ?: _uiState.value.metrics
                }
                _uiState.update { state ->
                    state.copy(
                        metrics = merged,
                        tvLanIp = LanNetworkHelper.resolveLocalIpv4(),
                    )
                }
                delay(100L) // 10 Hz para UI sem pesar na main thread
            }
        }
    }
}
