package com.obertv.uitv.components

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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.obertv.uitv.theme.OberTvColors

/**
 * Botão D-Pad first com borda de foco nítida e alto contraste para Android TV.
 */
@Composable
fun TvActionButton(
    label: String,
    subtitle: String? = null,
    primary: Boolean = false,
    destructive: Boolean = false,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    val containerColor = when {
        destructive && focused -> OberTvColors.StatusError
        destructive -> Color(0xFF422227)
        primary && focused -> OberTvColors.AccentFocused
        primary -> OberTvColors.Accent
        focused -> OberTvColors.AccentSubtle
        else -> OberTvColors.SurfaceElevated
    }

    val borderColor = when {
        focused -> OberTvColors.TextPrimary
        destructive -> OberTvColors.StatusError
        primary -> OberTvColors.BorderFocused
        else -> OberTvColors.Border
    }

    val borderWidth = if (focused) 2.5.dp else 1.dp
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .border(BorderStroke(borderWidth, borderColor), shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .focusable(interactionSource = interactionSource)
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (leadingIcon != null) {
                leadingIcon(OberTvColors.TextPrimary)
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = OberTvColors.TextPrimary,
                    fontSize = if (primary) 17.sp else 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        color = if (primary) Color(0xFFD8E3F0) else OberTvColors.TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

/**
 * Painel de superfície sóbria com título de seção para organização em 2 colunas na TV.
 */
@Composable
fun TvSectionCard(
    title: String,
    trailingBadge: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(OberTvColors.Surface)
            .border(1.dp, OberTvColors.Border, shape)
            .padding(18.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title.uppercase(),
                color = OberTvColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.1.sp,
            )
            if (!trailingBadge.isNullOrBlank()) {
                Text(
                    text = trailingBadge,
                    color = OberTvColors.TextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        content()
    }
}
