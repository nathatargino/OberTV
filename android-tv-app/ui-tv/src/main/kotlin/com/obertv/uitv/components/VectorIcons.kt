package com.obertv.uitv.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Ícones vetoriais minimalistas e limpos (sem emojis) desenhados para nitidez em 1080p/4K TV.
 */
@Composable
fun GamepadVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = this.size.minDimension * 0.09f, cap = StrokeCap.Round)
        val w = this.size.width
        val h = this.size.height

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.08f, h * 0.24f),
            size = Size(w * 0.84f, h * 0.52f),
            cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
            style = stroke,
        )
        // D-Pad esquerda
        drawLine(tint, Offset(w * 0.24f, h * 0.50f), Offset(w * 0.40f, h * 0.50f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.32f, h * 0.42f), Offset(w * 0.32f, h * 0.58f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        // Botões direita
        val r = w * 0.055f
        drawCircle(tint, radius = r, center = Offset(w * 0.68f, h * 0.44f))
        drawCircle(tint, radius = r, center = Offset(w * 0.76f, h * 0.54f))
    }
}

@Composable
fun HdmiVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = this.size.minDimension * 0.09f, cap = StrokeCap.Round)
        val w = this.size.width
        val h = this.size.height

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.26f),
            size = Size(w * 0.76f, h * 0.48f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = stroke,
        )
        drawLine(tint, Offset(w * 0.28f, h * 0.50f), Offset(w * 0.72f, h * 0.50f), strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}

@Composable
fun NetworkVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.14f
        val heights = floatArrayOf(0.28f, 0.48f, 0.68f, 0.86f)
        heights.forEachIndexed { i, frac ->
            val left = w * (0.12f + i * 0.21f)
            val bh = h * frac
            drawRoundRect(
                color = tint,
                topLeft = Offset(left, h * 0.92f - bh),
                size = Size(barW, bh),
                cornerRadius = CornerRadius(barW * 0.35f, barW * 0.35f),
            )
        }
    }
}

@Composable
fun ShieldVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = this.size.minDimension * 0.09f, cap = StrokeCap.Round)
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.18f, h * 0.14f),
            size = Size(w * 0.64f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.18f, w * 0.18f),
            style = stroke,
        )
        drawLine(tint, Offset(w * 0.36f, h * 0.52f), Offset(w * 0.47f, h * 0.63f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.47f, h * 0.63f), Offset(w * 0.66f, h * 0.38f), strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}
