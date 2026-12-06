package com.ahmadelmacho.nida.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.ahmadelmacho.nida.model.DaySchedule
import com.ahmadelmacho.nida.model.SolarPoint
import com.ahmadelmacho.nida.model.TimeFormat
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import com.ahmadelmacho.nida.ui.theme.formatClockMinutes
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DAY_MINUTES = 1440f
private const val MIN_ALTITUDE_SPAN = 10.0

private fun altitudeAt(curve: List<SolarPoint>, minutes: Double): Double {
    if (curve.isEmpty()) return 0.0
    if (minutes <= curve.first().minutes) return curve.first().altitudeDeg
    for (index in 1 until curve.size) {
        val after = curve[index]
        if (minutes <= after.minutes) {
            val before = curve[index - 1]
            val span = after.minutes - before.minutes
            val ratio = if (span == 0) 1.0 else (minutes - before.minutes) / span.toDouble()
            return before.altitudeDeg + (after.altitudeDeg - before.altitudeDeg) * ratio
        }
    }
    return curve.last().altitudeDeg
}

private fun describeAltitude(altitudeDeg: Double): String {
    val degrees = abs(altitudeDeg).roundToInt()
    return if (altitudeDeg >= 0.0) {
        "sun ${degrees}° above horizon"
    } else {
        "sun ${degrees}° below horizon"
    }
}

private fun tickLabel(minutes: Int, timeFormat: TimeFormat): String {
    val hour = (minutes / 60) % 24
    if (timeFormat == TimeFormat.H24) {
        return "%02d".format(minutes / 60)
    }
    val h12 = if (hour % 12 == 0) 12 else hour % 12
    val period = if (hour < 12) "AM" else "PM"
    return "$h12 $period"
}

@Composable
fun SolarArcCanvas(
    schedule: DaySchedule,
    nowMinutes: Double,
    timeFormat: TimeFormat,
    modifier: Modifier = Modifier
) {
    val palette = LocalNidaPalette.current
    val curve = remember(schedule.solarCurve) {
        schedule.solarCurve.sortedBy { it.minutes }
    }
    var scrubMinutes by remember(schedule.dateIso) { mutableStateOf<Double?>(null) }

    if (curve.size < 2) {
        Text(
            text = "Sun path is not available for this day.",
            style = NidaTextStyles.tabularSmall,
            color = palette.ink3,
            modifier = modifier.padding(vertical = 8.dp)
        )
        return
    }

    val clampedNow = nowMinutes.coerceIn(0.0, 1440.0)
    val nowAltitude = altitudeAt(curve, clampedNow)
    val probeMinutes = scrubMinutes
    val probeAltitude = probeMinutes?.let { altitudeAt(curve, it) }
    val nearestPrayer = probeMinutes?.let { target ->
        schedule.prayers.minByOrNull { abs(it.minutesFromMidnight - target) }
    }

    val readoutText = if (probeMinutes != null && probeAltitude != null) {
        buildString {
            append(formatClockMinutes(probeMinutes, timeFormat))
            append(" · ")
            append(describeAltitude(probeAltitude))
            if (nearestPrayer != null) {
                append(" · ")
                append(nearestPrayer.name)
                append(" ")
                append(nearestPrayer.formattedTime)
            }
        }
    } else {
        "Now ${formatClockMinutes(clampedNow, timeFormat)} · ${describeAltitude(nowAltitude)}"
    }

    val semanticSummary = if (probeMinutes != null && probeAltitude != null) {
        buildString {
            append("Sun path scrubbed to ")
            append(formatClockMinutes(probeMinutes, timeFormat))
            append(", ")
            append(describeAltitude(probeAltitude))
            if (nearestPrayer != null) {
                append(", nearest prayer ")
                append(nearestPrayer.name)
                append(" at ")
                append(nearestPrayer.formattedTime)
            }
        }
    } else {
        "Sun path at ${formatClockMinutes(clampedNow, timeFormat)}, ${describeAltitude(nowAltitude)}"
    }

    val topAlt = remember(curve) { max(curve.maxOf { it.altitudeDeg }, MIN_ALTITUDE_SPAN) }
    val bottomAlt = remember(curve) { min(curve.minOf { it.altitudeDeg }, -MIN_ALTITUDE_SPAN) }
    val tickMinutes = remember { listOf(0, 360, 720, 1080, 1440) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = semanticSummary
                stateDescription = if (probeMinutes != null) "Scrubbed time" else "Live time"
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = readoutText,
                style = NidaTextStyles.tabularCaption,
                color = if (probeMinutes != null) palette.accent else palette.ink2,
                modifier = Modifier.weight(1f)
            )
            if (probeMinutes != null) {
                TextButton(
                    onClick = { scrubMinutes = null }
                ) {
                    Text(
                        text = "Live",
                        style = NidaTextStyles.tabularCaption,
                        color = palette.accent
                    )
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .semantics {
                    contentDescription = "$semanticSummary. Drag horizontally to inspect sun position."
                }
                .pointerInput(schedule.dateIso) {
                    detectTapGestures { offset ->
                        if (size.width > 0) {
                            val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            scrubMinutes = (ratio * DAY_MINUTES).toDouble()
                        }
                    }
                }
                .pointerInput(schedule.dateIso) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (size.width > 0) {
                                val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                scrubMinutes = (ratio * DAY_MINUTES).toDouble()
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            if (size.width > 0) {
                                val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                scrubMinutes = (ratio * DAY_MINUTES).toDouble()
                            }
                        }
                    )
                }
        ) {
            val padTop = 12.dp.toPx()
            val padBottom = 10.dp.toPx()
            val plotHeight = (size.height - padTop - padBottom).coerceAtLeast(1f)
            val width = size.width

            fun xOf(minutes: Double): Float = ((minutes / 1440.0) * width).toFloat()
            fun yOf(altitudeDeg: Double): Float {
                val fraction = ((topAlt - altitudeDeg) / (topAlt - bottomAlt)).toFloat()
                return padTop + fraction * plotHeight
            }

            val horizonY = yOf(0.0)

            val fullPath = Path().apply {
                curve.forEachIndexed { index, point ->
                    val px = xOf(point.minutes.toDouble())
                    val py = yOf(point.altitudeDeg)
                    if (index == 0) moveTo(px, py) else lineTo(px, py)
                }
            }

            val fillPath = Path().apply {
                addPath(fullPath)
                lineTo(width, horizonY)
                lineTo(0f, horizonY)
                close()
            }

            clipRect(left = 0f, top = 0f, right = width, bottom = horizonY) {
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            palette.accent.copy(alpha = if (palette.isDark) 0.16f else 0.14f),
                            palette.accent.copy(alpha = 0.02f)
                        ),
                        startY = padTop,
                        endY = horizonY
                    )
                )
            }

            drawLine(
                color = palette.border,
                start = Offset(0f, horizonY),
                end = Offset(width, horizonY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            )

            val sunPoint = SolarPoint(clampedNow.roundToInt(), nowAltitude)
            val elapsedPoints = buildList {
                curve.forEach { if (it.minutes < clampedNow) add(it) }
                add(sunPoint)
            }
            val upcomingPoints = buildList {
                add(sunPoint)
                curve.forEach { if (it.minutes > clampedNow) add(it) }
            }

            if (upcomingPoints.size >= 2) {
                val upcomingPath = Path().apply {
                    upcomingPoints.forEachIndexed { index, pt ->
                        val px = xOf(pt.minutes.toDouble())
                        val py = yOf(pt.altitudeDeg)
                        if (index == 0) moveTo(px, py) else lineTo(px, py)
                    }
                }
                drawPath(
                    path = upcomingPath,
                    color = palette.fieldBorder,
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            if (elapsedPoints.size >= 2) {
                val elapsedPath = Path().apply {
                    elapsedPoints.forEachIndexed { index, pt ->
                        val px = xOf(pt.minutes.toDouble())
                        val py = yOf(pt.altitudeDeg)
                        if (index == 0) moveTo(px, py) else lineTo(px, py)
                    }
                }
                drawPath(
                    path = elapsedPath,
                    color = palette.accent,
                    style = Stroke(
                        width = 2.25.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            schedule.prayers.forEach { prayer ->
                val px = xOf(prayer.minutesFromMidnight)
                val py = yOf(altitudeAt(curve, prayer.minutesFromMidnight))
                val fill = when {
                    prayer.isNext -> palette.accent
                    prayer.isPast -> palette.ink3
                    else -> palette.bg
                }
                val stroke = when {
                    prayer.isNext -> palette.accent
                    prayer.isPast -> palette.ink3
                    else -> palette.ink2
                }
                drawCircle(
                    color = fill,
                    radius = if (prayer.isNext) 4.dp.toPx() else 3.dp.toPx(),
                    center = Offset(px, py)
                )
                drawCircle(
                    color = stroke,
                    radius = if (prayer.isNext) 4.dp.toPx() else 3.dp.toPx(),
                    center = Offset(px, py),
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }

            val sunX = xOf(clampedNow)
            val sunY = yOf(nowAltitude)
            drawCircle(
                color = palette.accent.copy(alpha = 0.24f),
                radius = 9.dp.toPx(),
                center = Offset(sunX, sunY)
            )
            drawCircle(
                color = palette.accent,
                radius = 4.5.dp.toPx(),
                center = Offset(sunX, sunY)
            )
            drawCircle(
                color = palette.bg,
                radius = 1.5.dp.toPx(),
                center = Offset(sunX, sunY)
            )

            if (probeMinutes != null && probeAltitude != null) {
                val px = xOf(probeMinutes)
                val py = yOf(probeAltitude)
                drawLine(
                    color = palette.ink2.copy(alpha = 0.65f),
                    start = Offset(px, padTop - 4.dp.toPx()),
                    end = Offset(px, size.height - padBottom + 2.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
                drawCircle(
                    color = palette.ink,
                    radius = 4.dp.toPx(),
                    center = Offset(px, py)
                )
                drawCircle(
                    color = palette.bg,
                    radius = 2.dp.toPx(),
                    center = Offset(px, py)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp)
                .clearAndSetSemantics {},
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            tickMinutes.forEach { minutes ->
                Text(
                    text = tickLabel(minutes, timeFormat),
                    style = NidaTextStyles.tabularCaption,
                    color = palette.ink3
                )
            }
        }
    }
}
