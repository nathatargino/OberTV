package com.obertv.service

import com.obertv.core.ProtocolConstants
import com.obertv.core.metrics.NetworkMetricsSnapshot
import com.obertv.core.processing.InputCalibrationConfig
import com.obertv.input.AssignedSlotInfo

/**
 * Snapshot consolidado exposto via StateFlow para a interface Android TV (atualizado a ~10-12 Hz).
 */
data class BridgeUiState(
    val serviceRunning: Boolean = false,
    val hdmiBackgroundMode: Boolean = false,
    val connectionStatus: BridgeConnectionStatus = BridgeConnectionStatus.STOPPED,
    val tvLanIp: String = "0.0.0.0",
    val wsPort: Int = 26401,
    val udpPort: Int = ProtocolConstants.DEFAULT_UDP_PORT,
    val xboxHostInput: String = "",
    val connectedXboxIp: String? = null,
    val discoveredPeers: List<String> = emptyList(),
    val slots: List<AssignedSlotInfo> = List(ProtocolConstants.MAX_CONTROLLER_SLOTS) {
        AssignedSlotInfo(it, "P${it + 1}", null)
    },
    val metrics: NetworkMetricsSnapshot = NetworkMetricsSnapshot(),
    val batteryOptimizationExempt: Boolean = false,
    val calibration: InputCalibrationConfig = InputCalibrationConfig(),
    val statusMessage: String = "Pronto para iniciar",
)
