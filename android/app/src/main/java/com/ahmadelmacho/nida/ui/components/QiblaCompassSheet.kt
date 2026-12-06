package com.ahmadelmacho.nida.ui.components

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahmadelmacho.nida.model.DaySchedule
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import com.ahmadelmacho.nida.ui.theme.formatCoordinates
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private fun normalizeAngle(degrees: Float): Float {
    val mod = degrees % 360f
    return if (mod < 0f) mod + 360f else mod
}

private fun shortestDelta(fromDeg: Float, toDeg: Float): Float {
    var diff = (toDeg - fromDeg + 540f) % 360f - 180f
    if (diff < -180f) diff += 360f
    return diff
}

private fun currentDisplayRotation(context: Context): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val rotation = runCatching { context.display?.rotation }.getOrNull()
        if (rotation != null) return rotation
    }
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    return displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
}

private fun computeDisplayAzimuth(
    context: Context,
    rotationMatrix: FloatArray,
    remappedMatrix: FloatArray,
    orientation: FloatArray,
    declinationDeg: Float
): Float {
    val (axisX, axisY) = when (currentDisplayRotation(context)) {
        Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
    }
    val matrix = if (axisX == SensorManager.AXIS_X && axisY == SensorManager.AXIS_Y) {
        rotationMatrix
    } else if (SensorManager.remapCoordinateSystem(rotationMatrix, axisX, axisY, remappedMatrix)) {
        remappedMatrix
    } else {
        rotationMatrix
    }
    SensorManager.getOrientation(matrix, orientation)
    return Math.toDegrees(orientation[0].toDouble()).toFloat() + declinationDeg
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QiblaCompassSheet(
    schedule: DaySchedule,
    location: LocationConfig,
    onDismiss: () -> Unit
) {
    val palette = LocalNidaPalette.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var hasLiveSensor by remember { mutableStateOf(false) }
    var azimuthDeg by remember { mutableFloatStateOf(0f) }
    var continuousAzimuth by remember { mutableFloatStateOf(0f) }
    var needsCalibration by remember { mutableStateOf(false) }

    DisposableEffect(context, location.latitude, location.longitude) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (sensorManager == null) {
            onDispose {}
        } else {
            val rawDeclination = runCatching {
                GeomagneticField(
                    location.latitude.toFloat(),
                    location.longitude.toFloat(),
                    0f,
                    System.currentTimeMillis()
                ).declination
            }.getOrDefault(0f)
            val declinationDeg = if (rawDeclination.isFinite()) rawDeclination else 0f

            val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val magnetSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

            val gravity = FloatArray(3)
            val geomagnetic = FloatArray(3)
            var hasGravity = false
            var hasMagnet = false
            val rotationMatrix = FloatArray(9)
            val remappedMatrix = FloatArray(9)
            val orientation = FloatArray(3)
            var filteredAzimuth = 0f
            var unwrappedAzimuth = 0f
            var initialized = false

            fun pushAzimuth(rawDeg: Float) {
                val normalized = normalizeAngle(rawDeg)
                if (!initialized) {
                    initialized = true
                    filteredAzimuth = normalized
                    unwrappedAzimuth = normalized
                } else {
                    val step = shortestDelta(filteredAzimuth, normalized) * 0.18f
                    filteredAzimuth = normalizeAngle(filteredAzimuth + step)
                    unwrappedAzimuth += step
                }
                azimuthDeg = filteredAzimuth
                continuousAzimuth = unwrappedAzimuth
                hasLiveSensor = true
            }

            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    when (event.sensor.type) {
                        Sensor.TYPE_ROTATION_VECTOR -> {
                            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                            pushAzimuth(
                                computeDisplayAzimuth(
                                    context = context,
                                    rotationMatrix = rotationMatrix,
                                    remappedMatrix = remappedMatrix,
                                    orientation = orientation,
                                    declinationDeg = declinationDeg
                                )
                            )
                        }

                        Sensor.TYPE_ACCELEROMETER -> {
                            System.arraycopy(event.values, 0, gravity, 0, 3)
                            hasGravity = true
                            if (hasMagnet && SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) {
                                pushAzimuth(
                                    computeDisplayAzimuth(
                                        context = context,
                                        rotationMatrix = rotationMatrix,
                                        remappedMatrix = remappedMatrix,
                                        orientation = orientation,
                                        declinationDeg = declinationDeg
                                    )
                                )
                            }
                        }

                        Sensor.TYPE_MAGNETIC_FIELD -> {
                            System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                            hasMagnet = true
                            if (hasGravity && SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)) {
                                pushAzimuth(
                                    computeDisplayAzimuth(
                                        context = context,
                                        rotationMatrix = rotationMatrix,
                                        remappedMatrix = remappedMatrix,
                                        orientation = orientation,
                                        declinationDeg = declinationDeg
                                    )
                                )
                            }
                        }
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                    if (sensor == null) return
                    if (sensor.type == Sensor.TYPE_MAGNETIC_FIELD || sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                        needsCalibration = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                            accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
                    }
                }
            }

            if (rotationSensor != null) {
                sensorManager.registerListener(listener, rotationSensor, SensorManager.SENSOR_DELAY_UI)
            } else if (accelSensor != null && magnetSensor != null) {
                sensorManager.registerListener(listener, accelSensor, SensorManager.SENSOR_DELAY_UI)
                sensorManager.registerListener(listener, magnetSensor, SensorManager.SENSOR_DELAY_UI)
            }

            onDispose {
                sensorManager.unregisterListener(listener)
            }
        }
    }

    val qiblaTarget = schedule.qiblaDegrees.toFloat()
    val compassDirection = schedule.qiblaCompass.replace(Regex("^\\d+(?:\\.\\d+)?°\\s*"), "").ifBlank {
        schedule.qiblaCompass
    }
    val bearingLabel = "Qibla ${qiblaTarget.roundToInt()}° $compassDirection"
    val diffFromQibla = abs(shortestDelta(azimuthDeg, qiblaTarget))
    val isAligned = hasLiveSensor && !needsCalibration && diffFromQibla <= 5f

    var wasAligned by remember { mutableStateOf(false) }
    LaunchedEffect(isAligned) {
        if (isAligned && !wasAligned) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        wasAligned = isAligned
    }

    val dialRotation by animateFloatAsState(
        targetValue = if (hasLiveSensor) -continuousAzimuth else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "qibla_dial_rotation"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceRaised,
        contentColor = palette.ink
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "Qibla direction",
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.align(Alignment.Start)
            )
            Text(
                text = if (hasLiveSensor) {
                    "Hold your phone flat and turn until the brass needle aligns with the top index."
                } else {
                    "Static bearing measured clockwise from true north."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier
                    .align(Alignment.Start)
                    .padding(top = 4.dp)
            )

            Spacer(modifier = Modifier.height(20.dp))

            Canvas(
                modifier = Modifier
                    .size(220.dp)
                    .semantics {
                        contentDescription = "Compass dial showing $bearingLabel"
                    }
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val ringRadius = size.minDimension * 0.43f
                val activeColor = if (isAligned) palette.onTime else palette.accent

                drawLine(
                    color = activeColor,
                    start = Offset(center.x, center.y - ringRadius - 14.dp.toPx()),
                    end = Offset(center.x, center.y - ringRadius - 4.dp.toPx()),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round
                )

                rotate(degrees = dialRotation, pivot = center) {
                    drawCircle(
                        color = palette.border,
                        radius = ringRadius,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )

                    for (index in 0 until 24) {
                        val angleDeg = index * 15f
                        val rad = angleDeg * (PI / 180.0)
                        val isCardinal = angleDeg % 90f == 0f
                        val isMajor = angleDeg % 30f == 0f
                        val tickLen = when {
                            isCardinal -> 12.dp.toPx()
                            isMajor -> 7.dp.toPx()
                            else -> 4.dp.toPx()
                        }
                        val outer = Offset(
                            x = center.x + (ringRadius * sin(rad)).toFloat(),
                            y = center.y - (ringRadius * cos(rad)).toFloat()
                        )
                        val inner = Offset(
                            x = center.x + ((ringRadius - tickLen) * sin(rad)).toFloat(),
                            y = center.y - ((ringRadius - tickLen) * cos(rad)).toFloat()
                        )
                        drawLine(
                            color = if (index == 0) palette.missed else if (isMajor) palette.ink2 else palette.border,
                            start = outer,
                            end = inner,
                            strokeWidth = if (isCardinal) 2.dp.toPx() else 1.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }

                    rotate(degrees = qiblaTarget, pivot = center) {
                        drawLine(
                            color = activeColor,
                            start = center,
                            end = Offset(center.x, center.y - ringRadius + 24.dp.toPx()),
                            strokeWidth = 2.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        val kaabaSize = 12.dp.toPx()
                        drawRect(
                            color = activeColor,
                            topLeft = Offset(
                                x = center.x - kaabaSize / 2f,
                                y = center.y - ringRadius + 10.dp.toPx()
                            ),
                            size = Size(kaabaSize, kaabaSize)
                        )
                    }
                }

                drawCircle(
                    color = palette.ink,
                    radius = 4.dp.toPx(),
                    center = center
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = bearingLabel,
                style = NidaTextStyles.tabularTitle.copy(fontWeight = FontWeight.SemiBold),
                color = if (isAligned) palette.onTime else palette.ink
            )

            Text(
                text = when {
                    needsCalibration -> "Move phone in a figure-8 to calibrate compass"
                    isAligned -> "Aligned with Qibla"
                    hasLiveSensor -> "Heading ${azimuthDeg.roundToInt()}° · Turn ${diffFromQibla.roundToInt()}°"
                    else -> "Compass sensor unavailable on this device"
                },
                style = NidaTextStyles.tabularSmall,
                color = when {
                    needsCalibration -> palette.accent
                    isAligned -> palette.onTime
                    else -> palette.ink2
                },
                modifier = Modifier.padding(top = 2.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = palette.border)
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = location.city,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2
                )
                Text(
                    text = formatCoordinates(location.latitude, location.longitude),
                    style = NidaTextStyles.tabularSmall,
                    color = palette.ink
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = "Close",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink
                )
            }
        }
    }
}
