package com.obertv.uitv.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.obertv.uitv.components.SlidersVectorIcon
import com.obertv.uitv.components.TvChoiceChip
import com.obertv.uitv.components.TvNavTab
import com.obertv.uitv.components.TvPillButton
import com.obertv.uitv.components.UsbVectorIcon
import com.obertv.uitv.theme.OberTvColors
import com.obertv.uitv.theme.OberTvType
import java.util.Locale
import kotlin.math.abs

data class OberTvActions(
    val onStartHdmiBackgroundMode: () -> Unit,
    val onStopBridge: () -> Unit,
    val onXboxHostChanged: (String) -> Unit,
    val onDiscoverLan: () -> Unit,
    val onRequestBatteryOptimizationExemption: () -> Unit,
    val onScanUsbControllers: () -> Unit,
    val onCalibrationChanged: (InputCalibrationConfig) -> Unit,
)

private enum class TvTab {
    DASHBOARD,
    SETTINGS,
}

/**
 * Interface principal 16:9 para Android TV / Google TV (sem scroll no painel principal).
 * Layout inspirado em consoles modernos: hierarquia tipográfica clara, camadas tonais sóbrias,
 * foco animado para D-Pad e acento slate-blue controlado (#46638A).
 */
@Composable
fun OberTvDashboardScreen(
    state: BridgeUiState,
    actions: OberTvActions,
) {
    var activeTab by remember { mutableStateOf(TvTab.DASHBOARD) }
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { primaryFocusRequester.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(OberTvColors.CanvasAmbient, OberTvColors.Canvas),
                )
            )
            .padding(horizontal = 44.dp, vertical = 26.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopNavigationBar(
                state = state,
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
            )

            Spacer(modifier = Modifier.height(22.dp))

            when (activeTab) {
                TvTab.DASHBOARD -> DashboardStage(
                    state = state,
                    actions = actions,
                    primaryFocusRequester = primaryFocusRequester,
                    onOpenSettings = { activeTab = TvTab.SETTINGS },
                )

                TvTab.SETTINGS -> SettingsStage(
                    state = state,
                    actions = actions,
                )
            }
        }
    }
}

@Composable
private fun TopNavigationBar(
    state: BridgeUiState,
    activeTab: TvTab,
    onSelectTab: (TvTab) -> Unit,
) {
    val (statusLabel, statusDot, statusTint) = when (state.connectionStatus) {
        BridgeConnectionStatus.CONNECTED -> Triple(
            "Xbox conectado",
            OberTvColors.StatusConnected,
            OberTvColors.StatusConnectedTint,
        )

        BridgeConnectionStatus.WAITING_FOR_XBOX -> Triple(
            "Aguardando Xbox",
            OberTvColors.AccentSoft,
            OberTvColors.AccentTint,
        )

        BridgeConnectionStatus.RECOVERING_NETWORK -> Triple(
            "Recuperando rede",
            OberTvColors.StatusWarning,
            OberTvColors.StatusWarningTint,
        )

        BridgeConnectionStatus.ERROR -> Triple(
            "Erro de rede",
            OberTvColors.StatusDanger,
            OberTvColors.StatusDangerSurface,
        )

        BridgeConnectionStatus.STOPPED -> Triple(
            "Inativo",
            OberTvColors.StatusIdle,
            OberTvColors.Surface,
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Marca + Navegação principal
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(OberTvColors.Accent),
                    contentAlignment = Alignment.Center,
                ) {
                    GamepadVectorIcon(tint = OberTvColors.TextPrimary, size = 20.dp)
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "OberTV",
                    style = OberTvType.BrandTitle,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvNavTab(
                    label = "Painel",
                    selected = activeTab == TvTab.DASHBOARD,
                    leadingIcon = { tint -> HdmiVectorIcon(tint = tint, size = 16.dp) },
                    onClick = { onSelectTab(TvTab.DASHBOARD) },
                )
                TvNavTab(
                    label = "Ajustes",
                    selected = activeTab == TvTab.SETTINGS,
                    leadingIcon = { tint -> SlidersVectorIcon(tint = tint, size = 16.dp) },
                    onClick = { onSelectTab(TvTab.SETTINGS) },
                )
            }
        }

        // Indicador de estado compacto à direita
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.hdmiBackgroundMode && state.serviceRunning) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(OberTvColors.AccentTint)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "Modo HDMI",
                        color = OberTvColors.AccentSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(statusTint)
                    .border(1.dp, OberTvColors.HairlineSubtle, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusDot),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = statusLabel,
                    color = OberTvColors.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun DashboardStage(
    state: BridgeUiState,
    actions: OberTvActions,
    primaryFocusRequester: FocusRequester,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        // Esquerda: Palco principal de pareamento/HDMI + Faixa limpa de telemetria
        Column(
            modifier = Modifier
                .weight(1.18f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ConnectionHeroPanel(
                state = state,
                actions = actions,
                primaryFocusRequester = primaryFocusRequester,
                onOpenSettings = onOpenSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )

            TelemetryBar(
                state = state,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Direita: Deck P1–P4 sem scroll, espaçamento uniforme
        ControllersDeck(
            slots = state.slots,
            modifier = Modifier
                .weight(0.82f)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun ConnectionHeroPanel(
    state: BridgeUiState,
    actions: OberTvActions,
    primaryFocusRequester: FocusRequester,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)

    val headline = when (state.connectionStatus) {
        BridgeConnectionStatus.CONNECTED ->
            "Conectado ao Xbox"

        BridgeConnectionStatus.WAITING_FOR_XBOX ->
            "Aguardando conexão do Xbox"

        BridgeConnectionStatus.RECOVERING_NETWORK ->
            "Reconectando à rede local"

        BridgeConnectionStatus.ERROR ->
            "Falha ao iniciar servidor"

        BridgeConnectionStatus.STOPPED ->
            "Pronto para o Modo HDMI"
    }

    val subcopy = when (state.connectionStatus) {
        BridgeConnectionStatus.CONNECTED ->
            "Sessão ativa com ${state.connectedXboxIp ?: "Xbox"}. Você já pode alternar a TV para a entrada HDMI."

        BridgeConnectionStatus.WAITING_FOR_XBOX ->
            "No app Oberon do Xbox, informe o IP abaixo e conecte antes de mudar para o HDMI."

        BridgeConnectionStatus.RECOVERING_NETWORK ->
            "Verificando Wi-Fi ou Ethernet. A reconexão acontece automaticamente."

        BridgeConnectionStatus.ERROR ->
            state.statusMessage

        BridgeConnectionStatus.STOPPED ->
            "Mantém controles USB, 2.4 GHz e o servidor Oberon ativos em segundo plano durante o jogo."
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(OberTvColors.Surface)
            .border(1.dp, OberTvColors.Hairline, shape),
    ) {
        // Faixa arquitetural sutil no topo (acento controlado #46638A)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(
                    if (state.connectionStatus == BridgeConnectionStatus.CONNECTED) {
                        OberTvColors.StatusConnected
                    } else {
                        OberTvColors.Accent
                    }
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Bloco 1: Estado principal
            Column {
                Text(
                    text = if (state.serviceRunning) "Ponte em execução" else "Servidor Oberon",
                    color = OberTvColors.AccentSoft,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = headline,
                    style = OberTvType.HeroTitle,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subcopy,
                    style = OberTvType.Body,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Bloco 2: IP da TV em escala legível do sofá
            Column {
                Text(
                    text = "Endereço para parear no Xbox",
                    style = OberTvType.Caption,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = state.tvLanIp,
                        style = OberTvType.DisplayIp,
                    )
                    Box(
                        modifier = Modifier
                            .padding(bottom = 5.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(OberTvColors.SurfaceElevated)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = ":${state.wsPort}",
                            color = OberTvColors.TextSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Bloco 3: Ação principal + ação contextual secundária
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!state.serviceRunning) {
                    TvPillButton(
                        label = "Iniciar em segundo plano (Modo HDMI)",
                        primary = true,
                        leadingIcon = { tint -> HdmiVectorIcon(tint = tint, size = 20.dp) },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(primaryFocusRequester),
                        onClick = actions.onStartHdmiBackgroundMode,
                    )
                } else {
                    TvPillButton(
                        label = "Encerrar Modo HDMI",
                        destructive = true,
                        leadingIcon = { tint -> HdmiVectorIcon(tint = tint, size = 20.dp) },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(primaryFocusRequester),
                        onClick = actions.onStopBridge,
                    )
                }

                if (!state.batteryOptimizationExempt) {
                    TvPillButton(
                        label = "Bateria",
                        subtitle = "Desativar limite",
                        leadingIcon = { tint -> ShieldVectorIcon(tint = tint, size = 18.dp) },
                        onClick = actions.onRequestBatteryOptimizationExemption,
                    )
                } else {
                    TvPillButton(
                        label = "USB",
                        subtitle = "Autorizar",
                        leadingIcon = { tint -> UsbVectorIcon(tint = tint, size = 18.dp) },
                        onClick = actions.onScanUsbControllers,
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryBar(
    state: BridgeUiState,
    modifier: Modifier = Modifier,
) {
    val m = state.metrics
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = modifier
            .height(74.dp)
            .clip(shape)
            .background(OberTvColors.Surface)
            .border(1.dp, OberTvColors.Hairline, shape)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TelemetryItem(
            label = "Ping",
            value = String.format(Locale.US, "%.1f ms", m.srttMs),
            modifier = Modifier.weight(1f),
        )
        VerticalHairline()
        TelemetryItem(
            label = "Jitter",
            value = String.format(Locale.US, "%.1f ms", m.jitterMs),
            modifier = Modifier.weight(1f),
        )
        VerticalHairline()
        TelemetryItem(
            label = "Perda",
            value = String.format(Locale.US, "%.1f%%", m.lossRatePct),
            modifier = Modifier.weight(1f),
        )
        VerticalHairline()
        TelemetryItem(
            label = "Pacotes",
            value = formatCompactCount(m.sentPackets),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun TelemetryItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = OberTvType.Caption,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            style = OberTvType.MetricValue,
            maxLines = 1,
        )
    }
}

@Composable
private fun VerticalHairline() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(30.dp)
            .background(OberTvColors.Hairline),
    )
}

@Composable
private fun ControllersDeck(
    slots: List<AssignedSlotInfo>,
    modifier: Modifier = Modifier,
) {
    val connectedCount = slots.count { it.isConnected }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Controles",
                style = OberTvType.SectionTitle,
            )
            Text(
                text = "$connectedCount de 4 conectados",
                color = if (connectedCount > 0) OberTvColors.AccentSoft else OberTvColors.TextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            slots.forEach { slot ->
                PlayerSlotTile(
                    slot = slot,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PlayerSlotTile(
    slot: AssignedSlotInfo,
    modifier: Modifier = Modifier,
) {
    val desc = slot.descriptor
    val active = slot.isConnected
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(if (active) OberTvColors.SurfaceElevated else OberTvColors.SurfaceMuted)
            .border(
                width = 1.dp,
                color = if (active) OberTvColors.Accent.copy(alpha = 0.55f) else OberTvColors.HairlineSubtle,
                shape = shape,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Badge P1..P4
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (active) OberTvColors.Accent else OberTvColors.Surface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = slot.label,
                color = if (active) OberTvColors.TextPrimary else OberTvColors.TextMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = desc?.displayName ?: "Slot disponível",
                color = if (active) OberTvColors.TextPrimary else OberTvColors.TextMuted,
                fontSize = 15.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = if (desc != null) transportLabel(desc.transport) else "Aguardando USB, 2.4 GHz ou Bluetooth",
                color = if (active) OberTvColors.TextSecondary else OberTvColors.TextMuted.copy(alpha = 0.7f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        GamepadVectorIcon(
            tint = if (active) OberTvColors.StatusConnected else OberTvColors.TextMuted.copy(alpha = 0.35f),
            size = 22.dp,
        )
    }
}

@Composable
private fun SettingsStage(
    state: BridgeUiState,
    actions: OberTvActions,
) {
    val fieldInteraction = remember { MutableInteractionSource() }
    val fieldFocused by fieldInteraction.collectIsFocusedAsState()

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        // Coluna 1: Energia + Hardware USB
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsSurface(
                title = "Persistência no Modo HDMI",
                badge = if (state.batteryOptimizationExempt) "Configurado" else "Recomendado",
                badgeColor = if (state.batteryOptimizationExempt) OberTvColors.StatusConnected else OberTvColors.StatusWarning,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = if (state.batteryOptimizationExempt) {
                        "A otimização de bateria já está desativada para o OberTV. O serviço permanece ativo ao alternar o HDMI."
                    } else {
                        "Desative a economia de bateria para impedir que o sistema encerre a ponte de controles em segundo plano."
                    },
                    style = OberTvType.Body,
                )
                Spacer(modifier = Modifier.height(14.dp))
                TvPillButton(
                    label = if (state.batteryOptimizationExempt) {
                        "Revisar otimização de bateria"
                    } else {
                        "Desativar economia de bateria"
                    },
                    primary = !state.batteryOptimizationExempt,
                    leadingIcon = { tint -> ShieldVectorIcon(tint = tint, size = 18.dp) },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = actions.onRequestBatteryOptimizationExemption,
                )
            }

            SettingsSurface(
                title = "Controles USB e Dongles 2.4 GHz",
                badge = "USB Host HID",
                badgeColor = OberTvColors.AccentSoft,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Autorize controles conectados na porta USB da TV para leitura direta em background mesmo após trocar para o HDMI.",
                    style = OberTvType.Body,
                )
                Spacer(modifier = Modifier.height(14.dp))
                TvPillButton(
                    label = "Verificar e autorizar controles USB",
                    leadingIcon = { tint -> UsbVectorIcon(tint = tint, size = 18.dp) },
                    modifier = Modifier.fillMaxWidth(),
                    onClick = actions.onScanUsbControllers,
                )
            }
        }

        // Coluna 2: Calibração + Rede LAN
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsSurface(
                title = "Calibração dos Analógicos",
                badge = "Deadzone ${(state.calibration.stickDeadzone * 100).toInt()}%",
                badgeColor = OberTvColors.AccentSoft,
                modifier = Modifier.weight(1f),
            ) {
                Text(text = "Zona morta radial", style = OberTvType.Caption)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    listOf(0.05f to "5%", 0.08f to "8%", 0.12f to "12%").forEach { (dz, label) ->
                        TvChoiceChip(
                            label = label,
                            selected = abs(state.calibration.stickDeadzone - dz) < 0.005f,
                            modifier = Modifier.weight(1f),
                            onClick = { actions.onCalibrationChanged(state.calibration.copy(stickDeadzone = dz)) },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(text = "Curva de resposta", style = OberTvType.Caption)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    listOf(1.0f to "Linear", 1.3f to "Suave", 1.6f to "Precisão").forEach { (exp, label) ->
                        TvChoiceChip(
                            label = label,
                            selected = abs(state.calibration.responseExponent - exp) < 0.05f,
                            modifier = Modifier.weight(1f),
                            onClick = { actions.onCalibrationChanged(state.calibration.copy(responseExponent = exp)) },
                        )
                    }
                }
            }

            SettingsSurface(
                title = "Rede Local e Sonda UDP",
                badge = "Porta ${state.udpPort}",
                badgeColor = OberTvColors.TextSecondary,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "IP opcional do Xbox para diagnóstico contínuo de ping e jitter:",
                    style = OberTvType.Body,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(OberTvColors.Canvas)
                            .border(
                                width = if (fieldFocused) 2.dp else 1.dp,
                                color = if (fieldFocused) OberTvColors.FocusRing else OberTvColors.Hairline,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        BasicTextField(
                            value = state.xboxHostInput,
                            onValueChange = actions.onXboxHostChanged,
                            singleLine = true,
                            interactionSource = fieldInteraction,
                            cursorBrush = SolidColor(OberTvColors.AccentBright),
                            textStyle = TextStyle(
                                color = OberTvColors.TextPrimary,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                            ),
                            decorationBox = { inner ->
                                if (state.xboxHostInput.isEmpty()) {
                                    Text(
                                        text = "Ex.: 192.168.1.40",
                                        color = OberTvColors.TextMuted,
                                        fontSize = 14.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                inner()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    TvPillButton(
                        label = "Buscar LAN",
                        leadingIcon = { tint -> NetworkVectorIcon(tint = tint, size = 16.dp) },
                        onClick = actions.onDiscoverLan,
                    )
                }

                if (state.discoveredPeers.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.discoveredPeers.joinToString("  •  "),
                        color = OberTvColors.AccentSoft,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSurface(
    title: String,
    badge: String,
    badgeColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(OberTvColors.Surface)
            .border(1.dp, OberTvColors.Hairline, shape)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = OberTvType.SectionTitle,
                )
                Text(
                    text = badge,
                    color = badgeColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

fun formatCompactCount(count: Long): String = when {
    count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0)
    count >= 1_000L -> String.format(Locale.US, "%.1fk", count / 1_000.0)
    else -> count.toString()
}

fun transportLabel(transport: ControllerTransport): String = when (transport) {
    ControllerTransport.BLUETOOTH -> "Bluetooth"
    ControllerTransport.USB_24GHZ_DONGLE -> "Dongle 2.4 GHz"
    ControllerTransport.USB_WIRED -> "USB com fio"
    ControllerTransport.USB_HOST_HID -> "USB Host HID (ativo no Modo HDMI)"
}
