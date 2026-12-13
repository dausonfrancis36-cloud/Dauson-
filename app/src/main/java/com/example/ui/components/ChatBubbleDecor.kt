package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.domain.model.BubbleStyle
import com.example.domain.model.ChatBackgroundStyle
import kotlin.math.min

class TailedBubbleShape(
    private val isOutgoing: Boolean,
    private val cornerRadius: Dp,
    private val showTail: Boolean,
    private val tailWidth: Dp = 7.dp
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val tailPx = with(density) { tailWidth.toPx() }.coerceAtMost(size.width * 0.25f)
        val maxRadius = min(size.width - tailPx, size.height) / 2f
        val r = with(density) { cornerRadius.toPx() }.coerceIn(4f, maxRadius.coerceAtLeast(4f))

        val path = Path()
        if (isOutgoing) {
            val bodyRight = (size.width - tailPx).coerceAtLeast(r * 2f)
            if (!showTail) {
                path.addRoundRect(
                    RoundRect(
                        rect = Rect(0f, 0f, bodyRight, size.height),
                        topLeft = CornerRadius(r, r),
                        topRight = CornerRadius(min(r, 8f * density.density), min(r, 8f * density.density)),
                        bottomRight = CornerRadius(min(r, 8f * density.density), min(r, 8f * density.density)),
                        bottomLeft = CornerRadius(r, r)
                    )
                )
            } else {
                val tailTipX = size.width
                val tailBaseY = size.height
                val tailAttachY = (size.height - r * 0.9f).coerceAtLeast(r)
                path.moveTo(r, 0f)
                path.lineTo(bodyRight - r, 0f)
                path.quadraticTo(bodyRight, 0f, bodyRight, r)
                path.lineTo(bodyRight, tailAttachY)
                path.quadraticTo(bodyRight, tailBaseY - 2f, tailTipX, tailBaseY)
                path.quadraticTo(bodyRight - tailPx * 0.35f, tailBaseY, bodyRight - r * 0.65f, tailBaseY)
                path.lineTo(r, tailBaseY)
                path.quadraticTo(0f, tailBaseY, 0f, tailBaseY - r)
                path.lineTo(0f, r)
                path.quadraticTo(0f, 0f, r, 0f)
                path.close()
            }
        } else {
            val bodyLeft = tailPx.coerceAtMost(size.width - r * 2f).coerceAtLeast(0f)
            if (!showTail) {
                path.addRoundRect(
                    RoundRect(
                        rect = Rect(bodyLeft, 0f, size.width, size.height),
                        topLeft = CornerRadius(min(r, 8f * density.density), min(r, 8f * density.density)),
                        topRight = CornerRadius(r, r),
                        bottomRight = CornerRadius(r, r),
                        bottomLeft = CornerRadius(min(r, 8f * density.density), min(r, 8f * density.density))
                    )
                )
            } else {
                val tailTipX = 0f
                val tailBaseY = size.height
                val tailAttachY = (size.height - r * 0.9f).coerceAtLeast(r)
                path.moveTo(bodyLeft + r, 0f)
                path.lineTo(size.width - r, 0f)
                path.quadraticTo(size.width, 0f, size.width, r)
                path.lineTo(size.width, tailBaseY - r)
                path.quadraticTo(size.width, tailBaseY, size.width - r, tailBaseY)
                path.lineTo(bodyLeft + r * 0.65f, tailBaseY)
                path.quadraticTo(bodyLeft + tailPx * 0.35f, tailBaseY, tailTipX, tailBaseY)
                path.quadraticTo(bodyLeft, tailBaseY - 2f, bodyLeft, tailAttachY)
                path.lineTo(bodyLeft, r)
                path.quadraticTo(bodyLeft, 0f, bodyLeft + r, 0f)
                path.close()
            }
        }
        return Outline.Generic(path)
    }
}

fun bubbleShapeFor(
    style: BubbleStyle,
    isOutgoing: Boolean,
    isFirstInGroup: Boolean,
    isLastInGroup: Boolean,
    cornerRadiusDp: Int
): Shape {
    val radius = cornerRadiusDp.dp
    val tight = (cornerRadiusDp * 0.35f).coerceIn(4f, 9f).dp
    return when (style) {
        BubbleStyle.GRADIENT -> if (isOutgoing) {
            RoundedCornerShape(
                topStart = radius,
                topEnd = if (isFirstInGroup) radius else tight,
                bottomEnd = if (isLastInGroup) tight else tight,
                bottomStart = radius
            )
        } else {
            RoundedCornerShape(
                topStart = if (isFirstInGroup) radius else tight,
                topEnd = radius,
                bottomEnd = radius,
                bottomStart = if (isLastInGroup) tight else tight
            )
        }

        BubbleStyle.SMOOTH -> {
            val softSibling = (cornerRadiusDp * 0.62f).coerceIn(8f, 16f).dp
            if (isOutgoing) {
                RoundedCornerShape(
                    topStart = radius,
                    topEnd = if (isFirstInGroup) radius else softSibling,
                    bottomEnd = if (isLastInGroup) radius else softSibling,
                    bottomStart = radius
                )
            } else {
                RoundedCornerShape(
                    topStart = if (isFirstInGroup) radius else softSibling,
                    topEnd = radius,
                    bottomEnd = radius,
                    bottomStart = if (isLastInGroup) radius else softSibling
                )
            }
        }

        BubbleStyle.CLASSIC_TAIL -> TailedBubbleShape(
            isOutgoing = isOutgoing,
            cornerRadius = radius,
            showTail = isLastInGroup
        )
    }
}

@Composable
fun Modifier.bubbleContainerStyle(
    shape: Shape,
    isOutgoing: Boolean,
    isFailed: Boolean,
    bubbleStyle: BubbleStyle,
    sentStart: Color,
    sentEnd: Color,
    receivedColor: Color,
    receivedBorderColor: Color,
    failedColor: Color
): Modifier {
    val clipped = this.clip(shape)
    return when {
        isFailed -> clipped.background(failedColor, shape)
        isOutgoing && bubbleStyle == BubbleStyle.GRADIENT -> {
            clipped.background(
                brush = Brush.linearGradient(colors = listOf(sentStart, sentEnd)),
                shape = shape
            )
        }
        isOutgoing -> clipped.background(sentStart, shape)
        else -> clipped
            .background(receivedColor, shape)
            .border(width = 1.dp, color = receivedBorderColor, shape = shape)
    }
}

fun Modifier.bubbleTailContentPadding(
    bubbleStyle: BubbleStyle,
    isOutgoing: Boolean
): Modifier = if (bubbleStyle == BubbleStyle.CLASSIC_TAIL) {
    if (isOutgoing) this.padding(end = 6.dp) else this.padding(start = 6.dp)
} else {
    this
}

fun Modifier.chatRoomBackground(
    style: ChatBackgroundStyle,
    baseColor: Color,
    glowStart: Color,
    glowEnd: Color,
    dotColor: Color
): Modifier = this.drawBehind {
    drawRect(color = baseColor)
    when (style) {
        ChatBackgroundStyle.SOLID_CLEAN -> Unit

        ChatBackgroundStyle.THEME_DEFAULT -> {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        glowStart.copy(alpha = 0.06f),
                        Color.Transparent,
                        glowEnd.copy(alpha = 0.05f)
                    )
                )
            )
        }

        ChatBackgroundStyle.SOFT_GRADIENT -> {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        glowStart.copy(alpha = 0.14f),
                        Color.Transparent,
                        glowEnd.copy(alpha = 0.12f)
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                )
            )
        }

        ChatBackgroundStyle.DOT_GRID -> {
            val spacing = 22.dp.toPx()
            val radius = 1.25.dp.toPx()
            val tint = dotColor.copy(alpha = 0.13f)
            var y = spacing * 0.6f
            var row = 0
            while (y < size.height) {
                val xOffset = if (row % 2 == 1) spacing * 0.5f else 0f
                var x = spacing * 0.5f + xOffset
                while (x < size.width) {
                    drawCircle(color = tint, radius = radius, center = Offset(x, y))
                    x += spacing
                }
                y += spacing
                row++
            }
        }

        ChatBackgroundStyle.AMBIENT_GLOW -> {
            val topGlowRadius = (size.maxDimension * 0.72f).coerceAtLeast(120f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowStart.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.12f),
                    radius = topGlowRadius
                ),
                center = Offset(size.width * 0.88f, size.height * 0.12f),
                radius = topGlowRadius
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowEnd.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.14f, size.height * 0.85f),
                    radius = topGlowRadius * 0.85f
                ),
                center = Offset(size.width * 0.14f, size.height * 0.85f),
                radius = topGlowRadius * 0.85f
            )
        }
    }
}
