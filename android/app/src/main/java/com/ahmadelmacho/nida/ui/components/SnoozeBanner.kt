package com.ahmadelmacho.nida.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ahmadelmacho.nida.model.ActiveSnooze
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import kotlinx.coroutines.delay

@Composable
fun SnoozeBanner(
    activeSnoozes: List<ActiveSnooze>,
    onCancel: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (activeSnoozes.isEmpty()) return

    val palette = LocalNidaPalette.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(activeSnoozes) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        activeSnoozes.forEach { snooze ->
            val remainingSec = ((snooze.dueAtMs - nowMs) / 1000L).coerceAtLeast(0L)
            val mins = remainingSec / 60L
            val secs = remainingSec % 60L
            val countdown = "${mins}m ${"%02d".format(secs)}s"

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .background(palette.surface),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(palette.accent)
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${snooze.prayerName} snoozed",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.ink
                        )
                        Text(
                            text = "Rings again in $countdown",
                            style = NidaTextStyles.tabularSmall,
                            color = palette.ink2
                        )
                    }
                    TextButton(onClick = { onCancel(snooze.id) }) {
                        Text(
                            text = "Cancel",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.accent
                        )
                    }
                }
            }
        }
    }
}
