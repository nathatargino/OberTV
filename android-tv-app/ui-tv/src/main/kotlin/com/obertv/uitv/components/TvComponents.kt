package com.obertv.uitv.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obertv.uitv.theme.OberTvColors

/**
 * Botão estilo console/TV moderna (escala suave no foco + anel de foco limpo, sem visual de formulário).
 */
@Composable
fun TvPillButton(
    label: String,
    subtitle: String? = null,
    primary: Boolean = false,
    destructive: Boolean = false,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (focused) 1.025f else 1.0f,
        animationSpec = tween(durationMillis = 120),
        label = "tvButtonScale",
    )

    val bgTarget = when {
        destructive && focused -> OberTvColors.StatusDangerFocused
        destructive -> OberTvColors.StatusDangerSurface
        primary && focused -> OberTvColors.AccentBright
        primary -> OberTvColors.Accent
        focused -> OberTvColors.SurfaceInteractive
        else -> OberTvColors.SurfaceElevated
    }
    val bg by animateColorAsState(bgTarget, tween(120), label = "tvButtonBg")

    val borderTarget = when {
        focused -> OberTvColors.FocusRing
        destructive -> OberTvColors.StatusDanger.copy(alpha = 0.55f)
        primary -> OberTvColors.AccentBright.copy(alpha = 0.45f)
        else -> OberTvColors.Hairline
    }
    val borderColor by animateColorAsState(borderTarget, tween(120), label = "tvButtonBorder")

    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .border(BorderStroke(if (focused) 2.dp else 1.dp, borderColor), shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .focusable(interactionSource = interaction)
            .padding(
                horizontal = if (primary) 22.dp else 16.dp,
                vertical = if (primary) 16.dp else 12.dp,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            if (leadingIcon != null) {
                leadingIcon(OberTvColors.TextPrimary)
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column {
                Text(
                    text = label,
                    color = OberTvColors.TextPrimary,
                    fontSize = if (primary) 16.sp else 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = if (primary || focused) Color(0xFFDCE6F4) else OberTvColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

/**
 * Aba superior minimalista estilo Google TV / Xbox Dashboard.
 */
@Composable
fun TvNavTab(
    label: String,
    selected: Boolean,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (focused) 1.04f else 1.0f,
        animationSpec = tween(110),
        label = "tvTabScale",
    )

    val bg by animateColorAsState(
        targetValue = when {
            focused -> OberTvColors.SurfaceInteractive
            selected -> OberTvColors.SurfaceElevated
            else -> Color.Transparent
        },
        animationSpec = tween(110),
        label = "tvTabBg",
    )

    val textColor = when {
        focused || selected -> OberTvColors.TextPrimary
        else -> OberTvColors.TextSecondary
    }

    val shape = RoundedCornerShape(999.dp)

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .border(
                width = if (focused) 2.dp else if (selected) 1.dp else 0.dp,
                color = when {
                    focused -> OberTvColors.FocusRing
                    selected -> OberTvColors.Hairline
                    else -> Color.Transparent
                },
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            leadingIcon(textColor)
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = label,
            color = textColor,
            fontSize = 14.sp,
            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

/**
 * Opção segmentada limpa para calibração (deadzone / curva de resposta).
 */
@Composable
fun TvChoiceChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()

    val scale by animateFloatAsState(
        targetValue = if (focused) 1.03f else 1.0f,
        animationSpec = tween(110),
        label = "choiceScale",
    )
    val bg by animateColorAsState(
        targetValue = when {
            focused -> OberTvColors.AccentBright
            selected -> OberTvColors.Accent
            else -> OberTvColors.SurfaceElevated
        },
        animationSpec = tween(110),
        label = "choiceBg",
    )
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) OberTvColors.FocusRing else OberTvColors.Hairline,
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected || focused) OberTvColors.TextPrimary else OberTvColors.TextSecondary,
            fontSize = 14.sp,
            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}
