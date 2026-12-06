package com.ahmadelmacho.nida.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette

@Composable
fun PrayerCheckCircle(
    status: PrayerMark?,
    modifier: Modifier = Modifier,
    circleSize: Dp = 26.dp
) {
    val palette = LocalNidaPalette.current
    Canvas(modifier = modifier.size(circleSize)) {
        val diameter = size.minDimension
        val radius = diameter / 2f
        val strokeWidth = (diameter * 0.085f).coerceIn(1.5.dp.toPx(), 2.6.dp.toPx())
        val glyphStroke = (diameter * 0.11f).coerceIn(1.8.dp.toPx(), 3.dp.toPx())
        val center = Offset(size.width / 2f, size.height / 2f)

        when (status) {
            null -> {
                drawCircle(
                    color = palette.fieldBorder,
                    radius = radius - strokeWidth / 2f,
                    center = center,
                    style = Stroke(width = strokeWidth)
                )
            }

            PrayerMark.ON_TIME -> {
                drawCircle(
                    color = palette.onTime,
                    radius = radius,
                    center = center
                )
                val checkPath = Path().apply {
                    moveTo(size.width * 0.27f, size.height * 0.52f)
                    lineTo(size.width * 0.43f, size.height * 0.68f)
                    lineTo(size.width * 0.74f, size.height * 0.34f)
                }
                drawPath(
                    path = checkPath,
                    color = palette.bg,
                    style = Stroke(
                        width = glyphStroke,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            PrayerMark.LATE -> {
                drawCircle(
                    color = palette.accent,
                    radius = radius - strokeWidth / 2f,
                    center = center,
                    style = Stroke(width = strokeWidth)
                )
                val checkPath = Path().apply {
                    moveTo(size.width * 0.28f, size.height * 0.52f)
                    lineTo(size.width * 0.44f, size.height * 0.68f)
                    lineTo(size.width * 0.73f, size.height * 0.35f)
                }
                drawPath(
                    path = checkPath,
                    color = palette.accent,
                    style = Stroke(
                        width = glyphStroke,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            PrayerMark.MISSED -> {
                drawCircle(
                    color = palette.missed,
                    radius = radius - strokeWidth / 2f,
                    center = center,
                    style = Stroke(width = strokeWidth)
                )
                val inset = diameter * 0.33f
                drawLine(
                    color = palette.missed,
                    start = Offset(inset, inset),
                    end = Offset(diameter - inset, diameter - inset),
                    strokeWidth = glyphStroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = palette.missed,
                    start = Offset(diameter - inset, inset),
                    end = Offset(inset, diameter - inset),
                    strokeWidth = glyphStroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
fun PrayerCheckButton(
    status: PrayerMark?,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    circleSize: Dp = 26.dp,
    touchSize: Dp = 48.dp
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(touchSize)
            .clip(CircleShape)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics {
                contentDescription = label
            }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = ripple(bounded = true, radius = touchSize / 2)
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        PrayerCheckCircle(status = status, circleSize = circleSize)
    }
}
