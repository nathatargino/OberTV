package com.obertv.uitv.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obertv.core.processing.InputCalibrationConfig
import com.obertv.input.AssignedSlotInfo
import com.obertv.input.ControllerTransport
import com.obertv.service.BridgeConnectionStatus
import com.obertv.service.BridgeUiState
import com.obertv.uitv.components.GamepadVectorIcon
import com.obertv.uitv.components.HdmiVectorIcon
import com.obertv.uitv.components.NetworkVectorIcon
import com.obertv.uitv.components.ShieldVectorIcon
import com.obertv.uitv.components.TvActionButton
import com.obertv.uitv.components.TvSectionCard
import com.obertv.uitv.theme.OberTvColors
import java.util.Locale

data class OberTvActions(
    val onStartHdmiBackgroundMode: () -> Unit,
    val onStopBridge: () -> Unit,
    val onXboxHostChanged: (String) -> Unit,
    val onDiscoverLan: () -> Unit,
    val onRequestBatteryOptimizationExemption: () -> Unit,
    val onScanUsbControllers: () -> Unit,
    val onCalibrationChanged: (InputCalibrationConfig) -> Unit,
)

/**
 * Tela principal D-Pad first para Android TV / Google TV.
 * Layout 16:9 em 2 colunas, alto contraste, zero emojis, foco inicial previsível no botão Modo HDMI.
 */
@Composable
fun OberTvDashboardScreen(
    state: BridgeUiState,
    actions: OberTvActions,
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { primaryFocusRequester.requestFocus() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(OberTvColors.Background)
            .padding(horizontal = 36.dp, vertical = 26.dp),
    ) {
        DashboardHeader(state = state)

        Spacer(modifier = Modifier.height(20.dp))

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            // Coluna Esquerda: Modo HDMI, Rede/Pareamento, Sistema/Bateria
            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                HdmiControlCard(
                    state = state,
                    primaryFocusRequester = primaryFocusRequester,
                    onStartHdmi = actions.onStartHdmiBackgroundMode,
                    onStop = actions.onStopBridge,
                )

                PairingAndNetworkCard(
                    state = state,
                    onXboxHostChanged = actions.onXboxHostChanged,
                    onDiscoverLan = actions.onDiscoverLan,
                )

                SystemReadinessCard(
                    state = state,
                    onRequestBatteryExemption = actions.onRequestBatteryOptimizationExemption,
                    onScanUsb = actions.onScanUsbControllers,
                    onCalibrationChanged = actions.onCalibrationChanged,
                )
            }

            // Coluna Direita: Controles P1-P4 + Telemetria em tempo real
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ControllerSlotsCard(slots = state.slots)
                MetricsCard(state = state)
            }
        }
    }
}

@Composable
private fun DashboardHeader(state: BridgeUiState) {
    val (statusLabel, statusColor) = when (state.connectionStatus) {
        BridgeConnectionStatus.CONNECTED -> "Xbox conectado" to OberTvColors.StatusConnected
        BridgeConnectionStatus.WAITING_FOR_XBOX -> "Aguardando Xbox" to OberTvColors.AccentFocused
        BridgeConnectionStatus.RECOVERING_NETWORK -> "Recuperando rede" to OberTvColors.StatusWarning
        BridgeConnectionStatus.ERROR -> "Erro de conexão" to OberTvColors.StatusError
        BridgeConnectionStatus.STOPPED -> "Ponte parada" to OberTvColors.StatusIdle
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OberTvColors.Accent),
                contentAlignment = Alignment.Center,
            ) {
                GamepadVectorIcon(tint = OberTvColors.TextPrimary, size = 24.dp)
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column {
                Text(
                    text = "OberTV",
                    color = OberTvColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Ponte de controles para Xbox Series S|X",
                    color = OberTvColors.TextSecondary,
                    fontSize = 14.sp,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Endereço IP da TV para pareamento no app Xbox Oberon
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(OberTvColors.Surface)
                    .border(1.dp, OberTvColors.Border, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "IP DA TV  ",
                        color = OberTvColors.TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${state.tvLanIp}:${state.wsPort}",
                        color = OberTvColors.TextPrimary,
                        fontSize = 15.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Badge de status da conexão
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(OberTvColors.Surface)
                    .border(1.dp, statusColor, RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = statusLabel,
                    color = OberTvColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun HdmiControlCard(
    state: BridgeUiState,
    primaryFocusRequester: FocusRequester,
    onStartHdmi: () -> Unit,
    onStop: () -> Unit,
) {
    TvSectionCard(
        title = "Execução em Segundo Plano",
        trailingBadge = if (state.hdmiBackgroundMode) "WAKE LOCK ATIVO" else "INATIVO",
    ) {
        if (!state.serviceRunning) {
            TvActionButton(
                label = "Iniciar em segundo plano (Modo HDMI)",
                subtitle = "Mantém leitura de controles e socket ativos ao alternar para o HDMI do Xbox",
                primary = true,
                leadingIcon = { tint -> HdmiVectorIcon(tint = tint, size = 24.dp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(primaryFocusRequester),
                onClick = onStartHdmi,
            )
        } else {
            TvActionButton(
                label = "Parar ponte (Modo HDMI ativo)",
                subtitle = state.statusMessage,
                destructive = true,
                leadingIcon = { tint -> HdmiVectorIcon(tint = tint, size = 24.dp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(primaryFocusRequester),
                onClick = onStop,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "No app Oberon do Xbox, informe o IP ${state.tvLanIp} (porta ${state.wsPort}) e conecte antes de trocar a entrada HDMI.",
            color = OberTvColors.TextSecondary,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun PairingAndNetworkCard(
    state: BridgeUiState,
    onXboxHostChanged: (String) -> Unit,
    onDiscoverLan: () -> Unit,
) {
    val fieldInteraction = remember { MutableInteractionSource() }
    val fieldFocused by fieldInteraction.collectIsFocusedAsState()

    TvSectionCard(
        title = "Rede e Descoberta LAN",
        trailingBadge = state.connectedXboxIp?.let { "XBOX $it" } ?: "PORTA WS ${state.wsPort}",
    ) {
        Text(
            text = "IP do Xbox (opcional para sonda UDP de ping/jitter)",
            color = OberTvColors.TextSecondary,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(OberTvColors.Background)
                    .border(
                        width = if (fieldFocused) 2.dp else 1.dp,
                        color = if (fieldFocused) OberTvColors.TextPrimary else OberTvColors.Border,
                        shape = RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                BasicTextField(
                    value = state.xboxHostInput,
                    onValueChange = onXboxHostChanged,
                    singleLine = true,
                    interactionSource = fieldInteraction,
                    cursorBrush = SolidColor(OberTvColors.AccentFocused),
                    textStyle = TextStyle(
                        color = OberTvColors.TextPrimary,
                        fontSize = 15.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    decorationBox = { inner ->
                        if (state.xboxHostInput.isEmpty()) {
                            Text(
                                text = "Ex.: 192.168.1.40",
                                color = OberTvColors.TextMuted,
                                fontSize = 15.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        inner()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            TvActionButton(
                label = "Buscar LAN",
                leadingIcon = { tint -> NetworkVectorIcon(tint = tint, size = 18.dp) },
                onClick = onDiscoverLan,
            )
        }

        if (state.discoveredPeers.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Detectados na rede: ${state.discoveredPeers.joinToString("  |  ")}",
                color = OberTvColors.TextSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun SystemReadinessCard(
    state: BridgeUiState,
    onRequestBatteryExemption: () -> Unit,
    onScanUsb: () -> Unit,
    onCalibrationChanged: (InputCalibrationConfig) -> Unit,
) {
    val batteryStatusText = if (state.batteryOptimizationExempt) {
        "Otimização de bateria desativada (recomendado)"
    } else {
        "Otimização ativa — desative para não pausar no Modo HDMI"
    }

    TvSectionCard(
        title = "Sistema, Energia e Calibração",
        trailingBadge = if (state.batteryOptimizationExempt) "OK" else "AÇÃO RECOMENDADA",
    ) {
        TvActionButton(
            label = if (state.batteryOptimizationExempt) {
                "Economia de bateria já desativada"
            } else {
                "Desativar economia de bateria"
            },
            subtitle = batteryStatusText,
            leadingIcon = { tint -> ShieldVectorIcon(tint = tint, size = 20.dp) },
            modifier = Modifier.fillMaxWidth(),
            onClick = onRequestBatteryExemption,
        )

        Spacer(modifier = Modifier.height(10.dp))

        TvActionButton(
            label = "Verificar e autorizar controles USB / 2.4 GHz",
            subtitle = "Reescaneia dispositivos USB Host HID conectados à TV",
            leadingIcon = { tint -> GamepadVectorIcon(tint = tint, size = 20.dp) },
            modifier = Modifier.fillMaxWidth(),
            onClick = onScanUsb,
        )

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Deadzone dos analógicos",
            color = OberTvColors.TextSecondary,
            fontSize = 13.sp,
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf(0.05f to "5%", 0.08f to "8%", 0.12f to "12%").forEach { (dz, text) ->
                val selected = kotlin.math.abs(state.calibration.stickDeadzone - dz) < 0.005f
                DeadzoneChip(
                    label = text,
                    selected = selected,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onCalibrationChanged(state.calibration.copy(stickDeadzone = dz))
                    },
                )
            }
        }
    }
}

@Composable
private fun DeadzoneChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)

    val bg = when {
        focused -> OberTvColors.AccentFocused
        selected -> OberTvColors.Accent
        else -> OberTvColors.SurfaceElevated
    }
    val borderColor = if (focused) OberTvColors.TextPrimary else OberTvColors.Border

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(if (focused) 2.dp else 1.dp, borderColor), shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = OberTvColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ControllerSlotsCard(slots: List<AssignedSlotInfo>) {
    val connectedCount = slots.count { it.isConnected }
    TvSectionCard(
        title = "Controles Conectados (P1–P4)",
        trailingBadge = "$connectedCount / 4 ATIVOS",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            slots.forEach { slot ->
                val desc = slot.descriptor
                val shape = RoundedCornerShape(9.dp)
                val border = if (slot.isConnected) OberTvColors.Accent else OberTvColors.Border
                val bg = if (slot.isConnected) OberTvColors.SurfaceElevated else OberTvColors.Background

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(bg)
                        .border(1.dp, border, shape)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (slot.isConnected) OberTvColors.Accent else OberTvColors.Surface),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = slot.label,
                                color = OberTvColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = desc?.displayName ?: "Slot disponível",
                                color = if (slot.isConnected) OberTvColors.TextPrimary else OberTvColors.TextMuted,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (desc != null) {
                                    transportLabel(desc.transport)
                                } else {
                                    "Conecte controle Bluetooth, 2.4 GHz ou USB"
                                },
                                color = OberTvColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (slot.isConnected) OberTvColors.StatusConnected else OberTvColors.StatusIdle),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricsCard(state: BridgeUiState) {
    val m = state.metrics
    TvSectionCard(
        title = "Telemetria em Tempo Real",
        trailingBadge = "LOW-LATENCY",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricTile(
                label = "PING (SRTT)",
                value = String.format(Locale.US, "%.2f ms", m.srttMs),
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = "JITTER",
                value = String.format(Locale.US, "%.2f ms", m.jitterMs),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricTile(
                label = "PERDA / DROPS",
                value = String.format(Locale.US, "%.2f%% (%d)", m.lossRatePct, m.droppedSnapshots),
                modifier = Modifier.weight(1f),
            )
            MetricTile(
                label = "ENVIADOS",
                value = "${m.sentPackets}",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(9.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(OberTvColors.Background)
            .border(1.dp, OberTvColors.Border, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            color = OberTvColors.TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = value,
            color = OberTvColors.TextPrimary,
            fontSize = 18.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

fun transportLabel(transport: ControllerTransport): String = when (transport) {
    ControllerTransport.BLUETOOTH -> "Bluetooth"
    ControllerTransport.USB_24GHZ_DONGLE -> "Dongle 2.4 GHz"
    ControllerTransport.USB_WIRED -> "USB com fio"
    ControllerTransport.USB_HOST_HID -> "USB Host HID (ativo no Modo HDMI)"
}
