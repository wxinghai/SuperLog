package com.xinghai.starlog.ai.voice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 极简云感 IM 风格的按住录音光晕浮层（纯浅色适配）。
 * 带有浅色半透明遮罩，确保前景提示与底层消息保持高对比度。
 */
@Composable
fun VoiceOverlay(
    state: VoiceUiState,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val cancelling = state.phase == VoicePhase.Cancelling
    val finalizing = state.phase == VoicePhase.Finalizing

    val appear by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(if (visible) 220 else 180),
        label = "overlayAppear",
    )

    val cancelMix by animateFloatAsState(
        targetValue = if (cancelling) 1f else 0f,
        animationSpec = tween(160),
        label = "cancelMix",
    )

    val coreAlpha by animateFloatAsState(
        targetValue = if (cancelling) 0f else 1f,
        animationSpec = tween(160),
        label = "coreAlpha",
    )

    if (appear <= 0.01f) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = appear }
            .background(Color(0xCCF4F6FA)),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(GlowHeight)
                .graphicsLayer { scaleX = 2.2f },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawHaloOuter(cancelMix)
            }

            if (coreAlpha > 0.01f) {
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = coreAlpha },
                ) {
                    drawHaloCore(
                        centerXFraction = state.spotX,
                        centerYFraction = state.spotY,
                    )
                }
            }
        }

        val minutes = state.elapsedSeconds / 60
        val seconds = state.elapsedSeconds % 60
        val timeText = "%02d:%02d".format(minutes, seconds)
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color.White.copy(alpha = 0.92f),
            border = BorderStroke(
                1.dp,
                if (cancelling) Color(0x40EF4444) else Color(0x332563EB),
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = TimerBottomPadding),
        ) {
            Text(
                text = when {
                    cancelling -> "准备取消"
                    finalizing -> "正在识别…"
                    else -> "$timeText · 正在聆听"
                },
                color = if (cancelling) CancelInk else Wave,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }

        Text(
            text = when {
                cancelling -> "松手取消"
                finalizing -> "正在识别…"
                else -> "松开发送 · 上移取消"
            },
            color = if (cancelling) CancelInk else Ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = HintBottomPadding),
        )

        WaveBand(
            level = state.level,
            cancelling = cancelling,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 28.dp)
                .padding(bottom = WaveBottomPadding)
                .height(22.dp),
        )
    }
}

private val GlowHeight = 300.dp
private val TimerBottomPadding = 208.dp
private val HintBottomPadding = 172.dp
private val WaveBottomPadding = 52.dp

private val Ink = Color(0xFF0F172A)
private val CancelInk = Color(0xFFEF4444)
private val Wave = Color(0xFF2563EB)
private val CancelWave = Color(0xFFEF4444)

private fun DrawScope.drawHaloOuter(cancelMix: Float) {
    val w = size.width
    val h = size.height
    val rx = w * 0.44f
    val ry = h
    val center = Offset(w / 2f, h)

    val colors = listOf(
        lerp(Color(0xFF93C5FD), Color(0xFFFCA5A5), cancelMix),
        lerp(Color(0xFFA5F3FC), Color(0xFFFDBA74), cancelMix),
        lerp(Color(0xFFBFDBFE), Color(0xFFFECACA), cancelMix),
        lerp(Color(0xFFDBEAFE), Color(0xFFFEE2E2), cancelMix),
        lerp(Color(0xFFEFF6FF), Color(0xFFFEF2F2), cancelMix),
        Color.Transparent,
    )
    val stops = listOf(0f, 0.32f, 0.52f, 0.70f, 0.84f, 1f)

    drawOvalGradient(center, rx, ry, colors, stops)
}

private fun DrawScope.drawHaloCore(centerXFraction: Float, centerYFraction: Float) {
    val w = size.width
    val h = size.height
    val cx = w * centerXFraction
    val cy = h * centerYFraction

    val rx = w * 0.17f
    val ry = h * 0.62f

    drawOvalGradient(
        center = Offset(cx, cy),
        rx = rx,
        ry = ry,
        colors = listOf(
            Color(0xCC2563EB),
            Color(0x993B82F6),
            Color(0x6606B6D4),
            Color(0x3360A5FA),
            Color(0x14DBEAFE),
            Color.Transparent,
        ),
        stops = listOf(0f, 0.30f, 0.55f, 0.74f, 0.88f, 1f),
    )
}

private fun DrawScope.drawOvalGradient(
    center: Offset,
    rx: Float,
    ry: Float,
    colors: List<Color>,
    stops: List<Float>,
) {
    if (rx <= 0f || ry <= 0f) return
    val scaleY = ry / rx

    withTransform({
        translate(center.x, center.y)
        scale(1f, scaleY, pivot = Offset.Zero)
    }) {
        val colorStops = colors.mapIndexed { index, color ->
            stops[index] to color
        }.toTypedArray()

        drawCircle(
            brush = Brush.radialGradient(
                colorStops = colorStops,
                center = Offset.Zero,
                radius = rx,
            ),
            radius = rx,
            center = Offset.Zero,
        )
    }
}

private fun lerp(start: Color, stop: Color, fraction: Float): Color =
    androidx.compose.ui.graphics.lerp(start, stop, fraction)

@Composable
private fun WaveBand(
    level: Float,
    cancelling: Boolean,
    modifier: Modifier = Modifier,
) {
    val smoothed by animateFloatAsState(
        targetValue = level.coerceIn(0f, 1f),
        animationSpec = tween(90),
        label = "waveLevel",
    )

    Canvas(modifier) {
        val count = 40
        val barWidth = 3.dp.toPx()
        val gap = 7.dp.toPx()
        val totalWidth = count * barWidth + (count - 1) * gap
        val startX = (size.width - totalWidth) / 2f
        val centerY = size.height / 2f
        val color = if (cancelling) CancelWave else Wave

        repeat(count) { i ->
            val edge = kotlin.math.abs(i - (count - 1) / 2f) / ((count - 1) / 2f)
            val shape = 1f - edge * 0.72f
            val scale = (0.12f + smoothed * 0.88f) * shape
            val barHeight = (size.height * scale).coerceAtLeast(2.dp.toPx())

            val alpha = (0.30f + smoothed * 0.70f) * (1f - edge * 0.45f)
            drawRoundRect(
                color = color.copy(alpha = alpha.coerceIn(0.2f, 1f)),
                topLeft = Offset(
                    x = startX + i * (barWidth + gap),
                    y = centerY - barHeight / 2f,
                ),
                size = Size(barWidth, barHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
            )
        }
    }
}
