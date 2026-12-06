package com.ahmadelmacho.nida.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmadelmacho.nida.R
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerEntry
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.model.ThemeMode
import com.ahmadelmacho.nida.ui.components.OdometerClock
import com.ahmadelmacho.nida.ui.components.PrayerCheckButton
import com.ahmadelmacho.nida.ui.components.QiblaCompassSheet
import com.ahmadelmacho.nida.ui.components.SnoozeBanner
import com.ahmadelmacho.nida.ui.components.SolarArcCanvas
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import com.ahmadelmacho.nida.ui.theme.formatClockMinutes
import com.ahmadelmacho.nida.ui.theme.formatShortCountdown
import com.ahmadelmacho.nida.ui.theme.lookupPrayerMark
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private fun rowStatusLabel(prayer: PrayerEntry): String = when {
    prayer.isMuted -> "Muted"
    prayer.isNext -> "Next"
    prayer.isPast -> "Passed"
    else -> ""
}

private fun markSpeechLabel(prayerName: String, mark: PrayerMark?): String = when (mark) {
    null -> "Mark $prayerName prayer"
    PrayerMark.ON_TIME -> "$prayerName marked on time, tap to change"
    PrayerMark.LATE -> "$prayerName marked late, tap to change"
    PrayerMark.MISSED -> "$prayerName marked missed, tap to change"
}

@Composable
fun TodayScreen(
    state: NidaUiState,
    controller: NidaController,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null
) {
    val palette = LocalNidaPalette.current
    val haptic = LocalHapticFeedback.current
    val schedule = state.schedule
    var qiblaOpen by remember { mutableStateOf(false) }

    LaunchedEffect(schedule?.dateIso) {
        val dateIso = schedule?.dateIso ?: return@LaunchedEffect
        controller.loadTrackerRange(dateIso, dateIso)
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var scheduleReceivedAtMs by remember(schedule) { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(schedule?.dateIso) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp)
    ) {
        item {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.nida_logo),
                    contentDescription = "Nida logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Nida",
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.ink
                        )
                        if (state.settings.showArabicNames) {
                            Text(
                                text = "نداء",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.accent
                            )
                        }
                    }
                    Text(
                        text = buildString {
                            append(state.settings.location.city)
                            if (schedule != null && schedule.hijriLabel.isNotBlank()) {
                                append(" · ")
                                append(schedule.hijriLabel)
                            }
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }

            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val nextMode = if (palette.isDark) ThemeMode.LIGHT else ThemeMode.DARK
                    controller.updateSettings { it.copy(theme = nextMode) }
                },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (palette.isDark) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                    contentDescription = if (palette.isDark) "Switch to light theme" else "Switch to dark theme",
                    tint = palette.ink2
                )
            }
        }

        if (schedule == null) {
            Spacer(modifier = Modifier.height(32.dp))
            val settingsLoaded = state.settings.onboarded || state.voices.isNotEmpty()
            if (settingsLoaded) {
                Text(
                    text = "Prayer times unavailable",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.ink
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Prayer times are unavailable for this location and date. Check calculation method or high-latitude rule in Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2
                )
                if (onOpenSettings != null) {
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onOpenSettings()
                        },
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text(
                            text = "Open Settings",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.accent
                        )
                    }
                }
            } else {
                Text(
                    text = "Calculating today's prayer schedule...",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink2
                )
            }
            return@item
        }

        val elapsedSinceScheduleSec = ((nowMs - scheduleReceivedAtMs) / 1000L).coerceAtLeast(0L)
        val next = schedule.nextPrayer
        val liveSecondsToNext = if (next != null) {
            val fromTimestamp = ((next.timestampMs - nowMs) / 1000L)
            if (next.timestampMs > 0L && fromTimestamp >= 0L) {
                fromTimestamp
            } else {
                (schedule.secondsToNext - elapsedSinceScheduleSec).coerceAtLeast(0L)
            }
        } else {
            0L
        }
        val liveNowMinutes = (schedule.nowMinutes + elapsedSinceScheduleSec / 60.0).coerceIn(0.0, 1440.0)

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = if (next != null) "Next prayer at ${next.formattedTime}" else "Today is complete",
            style = NidaTextStyles.tabularSmall,
            color = palette.ink2
        )

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = next?.name ?: "All prayers complete",
                style = MaterialTheme.typography.displaySmall,
                color = palette.ink
            )
            if (next != null && state.settings.showArabicNames) {
                Text(
                    text = next.arabicName,
                    style = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp),
                    color = palette.ink2,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }

        if (next != null) {
            Spacer(modifier = Modifier.height(10.dp))
            OdometerClock(totalSeconds = liveSecondsToNext)
        }

        Spacer(modifier = Modifier.height(12.dp))

        val nextRule = next?.let { state.settings.rules[it.id] }
        val earlyAlertText = when {
            next != null && next.isMuted -> "Muted for today"
            next != null &&
                nextRule != null &&
                nextRule.action != PrayerAlertAction.OFF &&
                nextRule.preReminderMinutes > 0 -> {
                val alertAt = formatClockMinutes(
                    next.minutesFromMidnight - nextRule.preReminderMinutes,
                    state.settings.timeFormat
                )
                "Early alert ${nextRule.preReminderMinutes}m before ($alertAt)"
            }
            else -> "No early alert"
        }

        val compassShort = schedule.qiblaCompass.replace(Regex("^\\d+(?:\\.\\d+)?°\\s*"), "").ifBlank {
            schedule.qiblaCompass
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = earlyAlertText,
                style = NidaTextStyles.tabularSmall,
                color = palette.ink2,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    qiblaOpen = true
                },
                shape = RoundedCornerShape(999.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Explore,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Qibla ${schedule.qiblaDegrees.roundToInt()}° $compassShort",
                        style = NidaTextStyles.tabularCaption,
                        color = palette.ink
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        SolarArcCanvas(
            schedule = schedule,
            nowMinutes = liveNowMinutes,
            timeFormat = state.settings.timeFormat
        )

        if (state.activeSnoozes.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
            SnoozeBanner(
                activeSnoozes = state.activeSnoozes,
                onCancel = controller::cancelSnooze
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (state.audioState.isPlaying) {
                val isPrayerAudio = state.audioState.prayerId != null
                Button(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        controller.stopAudio()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.bg
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(
                        text = if (isPrayerAudio) "Stop adhan" else "Stop preview",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                if (isPrayerAudio) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            controller.snoozeActive(5)
                        },
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(
                            text = "Snooze 5m",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.ink
                        )
                    }
                }
            } else {
                OutlinedButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        controller.testAdhan(next?.id ?: PrayerId.DHUHR)
                    },
                    border = BorderStroke(1.dp, palette.border),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(
                        text = "Test adhan",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.ink
                    )
                }

                if (next != null) {
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            controller.toggleMutePrayer(next.id)
                        },
                        border = BorderStroke(1.dp, if (next.isMuted) palette.accent else palette.border),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text(
                            text = if (next.isMuted) "Unmute ${next.name}" else "Mute ${next.name}",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (next.isMuted) palette.accent else palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        val voiceId = if (next?.id == PrayerId.FAJR) state.settings.fajrVoiceId else state.settings.regularVoiceId
        val voiceName = state.voices.firstOrNull { it.id == voiceId }?.name ?: "Default voice"
        Text(
            text = "$voiceName · ${state.settings.method.label}",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink3,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp, bottom = 14.dp)
        )

        HorizontalDivider(color = palette.border)
        }

        if (schedule != null) {
        val elapsedSinceScheduleSec = ((nowMs - scheduleReceivedAtMs) / 1000L).coerceAtLeast(0L)
        val next = schedule.nextPrayer
        val liveSecondsToNext = if (next != null) {
            val fromTimestamp = ((next.timestampMs - nowMs) / 1000L)
            if (next.timestampMs > 0L && fromTimestamp >= 0L) {
                fromTimestamp
            } else {
                (schedule.secondsToNext - elapsedSinceScheduleSec).coerceAtLeast(0L)
            }
        } else {
            0L
        }
        val trackerDisabled = state.trackerLoading || state.trackerError != null
        items(schedule.prayers, key = { it.id.name }) { prayer ->
            val trackable = prayer.id != PrayerId.SUNRISE
            val mark = if (trackable) lookupPrayerMark(state.trackerMarks, schedule.dateIso, prayer.id) else null
            val rowBg = if (prayer.isNext) palette.accentSoft else palette.bg
            val statusLabel = rowStatusLabel(prayer)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(rowBg)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (trackable) {
                    PrayerCheckButton(
                        status = mark,
                        label = markSpeechLabel(prayer.name, mark),
                        enabled = !trackerDisabled,
                        onClick = { controller.cyclePrayerMark(schedule.dateIso, prayer.id) },
                        circleSize = 24.dp,
                        touchSize = 48.dp
                    )
                } else {
                    Spacer(modifier = Modifier.width(48.dp))
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .alpha(if (prayer.isPast && !prayer.isNext) 0.58f else 1f)
                        .semantics {
                            contentDescription = if (prayer.isPast) {
                                "${prayer.name} at ${prayer.formattedTime}, passed"
                            } else {
                                "${prayer.name} at ${prayer.formattedTime}, ${if (prayer.isMuted) "muted" else "active"}, tap to toggle mute"
                            }
                        }
                        .clickable(
                            enabled = !prayer.isPast,
                            role = Role.Button
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            controller.toggleMutePrayer(prayer.id)
                        }
                        .padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = prayer.name,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = if (prayer.isNext) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (prayer.isNext) palette.accent else palette.ink
                        )
                        if (state.settings.showArabicNames) {
                            Text(
                                text = prayer.arabicName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.ink3
                            )
                        }
                    }

                    if (statusLabel.isNotEmpty()) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = when {
                                prayer.isMuted -> palette.missed
                                prayer.isNext -> palette.accent
                                else -> palette.ink3
                            },
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    }

                    Text(
                        text = prayer.formattedTime,
                        style = NidaTextStyles.tabularBody.copy(
                            fontWeight = if (prayer.isNext) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = if (prayer.isNext) palette.ink else palette.ink2
                    )
                }
            }
            HorizontalDivider(color = palette.border)
        }

        item {
        if (state.trackerError != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = state.trackerError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.missed,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { controller.loadTrackerRange(schedule.dateIso, schedule.dateIso) }
                ) {
                    Text(
                        text = "Retry",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accent
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = if (next != null) {
                "${next.name} in ${formatShortCountdown(liveSecondsToNext)} · Tap an upcoming row to mute"
            } else {
                "All prayers complete for today"
            },
            style = NidaTextStyles.tabularSmall,
            color = palette.ink3
        )
        }
        }
    }

    if (qiblaOpen && schedule != null) {
        QiblaCompassSheet(
            schedule = schedule,
            location = state.settings.location,
            onDismiss = { qiblaOpen = false }
        )
    }
}
