package com.ahmadelmacho.nida.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles

@Composable
fun OdometerClock(
    totalSeconds: Long,
    modifier: Modifier = Modifier,
    digitStyle: TextStyle = NidaTextStyles.tabularDisplay,
    unitStyle: TextStyle = NidaTextStyles.tabularTitle
) {
    val palette = LocalNidaPalette.current
    val clamped = totalSeconds.coerceAtLeast(0L)
    val hours = clamped / 3600L
    val minutes = (clamped % 3600L) / 60L
    val seconds = clamped % 60L

    val hoursText = hours.toString()
    val minutesText = "%02d".format(minutes)
    val secondsText = "%02d".format(seconds)

    Row(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "$hours hours, $minutes minutes, $seconds seconds"
        },
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.Start
    ) {
        hoursText.forEach { digit ->
            OdometerDigit(
                digit = digit,
                style = digitStyle,
                color = palette.ink
            )
        }
        Text(
            text = "h",
            style = unitStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal),
            color = palette.ink3,
            modifier = Modifier.padding(start = 2.dp, end = 10.dp, bottom = 5.dp)
        )

        minutesText.forEach { digit ->
            OdometerDigit(
                digit = digit,
                style = digitStyle,
                color = palette.ink
            )
        }
        Text(
            text = "m",
            style = unitStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal),
            color = palette.ink3,
            modifier = Modifier.padding(start = 2.dp, end = 10.dp, bottom = 5.dp)
        )

        secondsText.forEach { digit ->
            OdometerDigit(
                digit = digit,
                style = digitStyle,
                color = palette.accent
            )
        }
        Text(
            text = "s",
            style = unitStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal),
            color = palette.ink3,
            modifier = Modifier.padding(start = 2.dp, bottom = 5.dp)
        )
    }
}

@Composable
private fun OdometerDigit(
    digit: Char,
    style: TextStyle,
    color: androidx.compose.ui.graphics.Color
) {
    AnimatedContent(
        targetState = digit,
        transitionSpec = {
            (slideInVertically(animationSpec = tween(260)) { height -> height / 2 } +
                fadeIn(animationSpec = tween(220))) togetherWith
                (slideOutVertically(animationSpec = tween(260)) { height -> -height / 2 } +
                    fadeOut(animationSpec = tween(180)))
        },
        label = "odometer_digit"
    ) { char ->
        Text(
            text = char.toString(),
            style = style,
            color = color
        )
    }
}
