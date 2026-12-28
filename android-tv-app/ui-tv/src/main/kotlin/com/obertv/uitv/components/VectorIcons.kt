package com.obertv.uitv.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Ícones vetoriais geométricos de alta precisão para 1080p/4K Android TV.
 */
@Composable
fun GamepadVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.085f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val body = Path().apply {
            moveTo(w * 0.24f, h * 0.24f)
            lineTo(w * 0.76f, h * 0.24f)
            cubicTo(w * 0.88f, h * 0.24f, w * 0.94f, h * 0.36f, w * 0.91f, h * 0.56f)
            lineTo(w * 0.88f, h * 0.72f)
            cubicTo(w * 0.86f, h * 0.81f, w * 0.77f, h * 0.82f, w * 0.72f, h * 0.75f)
            lineTo(w * 0.64f, h * 0.65f)
            lineTo(w * 0.36f, h * 0.65f)
            lineTo(w * 0.28f, h * 0.75f)
            cubicTo(w * 0.23f, h * 0.82f, w * 0.14f, h * 0.81f, w * 0.12f, h * 0.72f)
            lineTo(w * 0.09f, h * 0.56f)
            cubicTo(w * 0.06f, h * 0.36f, w * 0.12f, h * 0.24f, w * 0.24f, h * 0.24f)
            close()
        }
        drawPath(body, color = tint, style = stroke)

        // D-Pad esquerda
        drawLine(tint, Offset(w * 0.24f, h * 0.45f), Offset(w * 0.38f, h * 0.45f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.31f, h * 0.38f), Offset(w * 0.31f, h * 0.52f), strokeWidth = sw, cap = StrokeCap.Round)

        // Botões direita
        val dotR = w * 0.048f
        drawCircle(tint, radius = dotR, center = Offset(w * 0.67f, h * 0.40f))
        drawCircle(tint, radius = dotR, center = Offset(w * 0.75f, h * 0.49f))
    }
}

@Composable
fun HdmiVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.088f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val port = Path().apply {
            moveTo(w * 0.14f, h * 0.30f)
            lineTo(w * 0.86f, h * 0.30f)
            lineTo(w * 0.86f, h * 0.56f)
            lineTo(w * 0.76f, h * 0.72f)
            lineTo(w * 0.24f, h * 0.72f)
            lineTo(w * 0.14f, h * 0.56f)
            close()
        }
        drawPath(port, color = tint, style = stroke)
        drawLine(tint, Offset(w * 0.30f, h * 0.50f), Offset(w * 0.70f, h * 0.50f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
fun NetworkVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.14f
        val heights = floatArrayOf(0.28f, 0.48f, 0.68f, 0.88f)
        heights.forEachIndexed { i, frac ->
            val left = w * (0.10f + i * 0.22f)
            val bh = h * frac
            drawRoundRect(
                color = tint,
                topLeft = Offset(left, h * 0.92f - bh),
                size = Size(barW, bh),
                cornerRadius = CornerRadius(barW * 0.45f, barW * 0.45f),
            )
        }
    }
}

@Composable
fun ShieldVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.088f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        val shield = Path().apply {
            moveTo(w * 0.50f, h * 0.12f)
            lineTo(w * 0.82f, h * 0.24f)
            lineTo(w * 0.82f, h * 0.52f)
            cubicTo(w * 0.82f, h * 0.72f, w * 0.66f, h * 0.84f, w * 0.50f, h * 0.90f)
            cubicTo(w * 0.34f, h * 0.84f, w * 0.18f, h * 0.72f, w * 0.18f, h * 0.52f)
            lineTo(w * 0.18f, h * 0.24f)
            close()
        }
        drawPath(shield, color = tint, style = stroke)
        drawLine(tint, Offset(w * 0.37f, h * 0.52f), Offset(w * 0.47f, h * 0.62f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.47f, h * 0.62f), Offset(w * 0.65f, h * 0.40f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
fun UsbVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.088f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.28f, h * 0.14f),
            size = Size(w * 0.44f, h * 0.28f),
            cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
            style = stroke,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.20f, h * 0.42f),
            size = Size(w * 0.60f, h * 0.30f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = stroke,
        )
        drawLine(tint, Offset(w * 0.50f, h * 0.72f), Offset(w * 0.50f, h * 0.88f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
fun SlidersVectorIcon(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = this.size.minDimension * 0.088f
        val r = w * 0.085f

        drawLine(tint, Offset(w * 0.14f, h * 0.30f), Offset(w * 0.86f, h * 0.30f), strokeWidth = sw, cap = StrokeCap.Round)
        drawCircle(tint, radius = r, center = Offset(w * 0.36f, h * 0.30f))

        drawLine(tint, Offset(w * 0.14f, h * 0.70f), Offset(w * 0.86f, h * 0.70f), strokeWidth = sw, cap = StrokeCap.Round)
        drawCircle(tint, radius = r, center = Offset(w * 0.66f, h * 0.70f))
    }
}
