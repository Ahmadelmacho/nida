package com.ahmadelmacho.nida.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.WbTwilight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmadelmacho.nida.R
import com.ahmadelmacho.nida.model.DaySchedule
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerEntry
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.model.SolarPoint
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
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private data class PrayerWindowProgress(
    val startLabel: String,
    val endLabel: String,
    val ratio: Float
)

private fun computeWindowProgress(schedule: DaySchedule): PrayerWindowProgress? {
    val next = schedule.nextPrayer ?: return null
    val endMs = next.timestampMs
    if (endMs <= 0L) return null
    val nowMs = endMs - schedule.secondsToNext.coerceAtLeast(0L) * 1000L
    val todayNext = schedule.prayers.firstOrNull { it.isNext }

    val startMs: Long
    val startLabel: String
    if (todayNext == null) {
        val isha = schedule.prayers.firstOrNull { it.id == PrayerId.ISHA }
        if (isha != null && isha.timestampMs in 1L..nowMs && isha.timestampMs < endMs) {
            startMs = isha.timestampMs
            startLabel = "${isha.name} ${isha.formattedTime}"
        } else {
            val offsetMs = if (next.minutesFromMidnight.isFinite()) {
                (next.minutesFromMidnight * 60_000.0).roundToLong()
            } else {
                0L
            }
            startMs = endMs - offsetMs
            startLabel = "Midnight"
        }
    } else {
        val previous = schedule.prayers.lastOrNull { it.timestampMs in 1L..nowMs && it.timestampMs < endMs }
        if (previous != null) {
            startMs = previous.timestampMs
            startLabel = "${previous.name} ${previous.formattedTime}"
        } else {
            val offsetMs = if (next.minutesFromMidnight.isFinite()) {
                (next.minutesFromMidnight * 60_000.0).roundToLong()
            } else {
                0L
            }
            startMs = endMs - offsetMs
            startLabel = "Midnight"
        }
    }

    val spanMs = endMs - startMs
    if (spanMs <= 0L) return null
    val ratio = ((nowMs - startMs).toDouble() / spanMs.toDouble()).coerceIn(0.0, 1.0).toFloat()
    return PrayerWindowProgress(
        startLabel = startLabel,
        endLabel = "${next.name} ${next.formattedTime}",
        ratio = ratio
    )
}

private fun formatDaylightLabel(curve: List<SolarPoint>): String? {
    if (curve.size < 2) return null
    val sorted = curve.sortedBy { it.minutes }
    var total = 0.0
    for (index in 1 until sorted.size) {
        val prev = sorted[index - 1]
        val curr = sorted[index]
        if (!prev.altitudeDeg.isFinite() || !curr.altitudeDeg.isFinite()) return null
        val dt = (curr.minutes - prev.minutes).toDouble()
        if (dt <= 0.0) continue
        total += when {
            prev.altitudeDeg >= 0.0 && curr.altitudeDeg >= 0.0 -> dt
            prev.altitudeDeg < 0.0 && curr.altitudeDeg > 0.0 ->
                dt * (curr.altitudeDeg / (curr.altitudeDeg - prev.altitudeDeg))
            prev.altitudeDeg > 0.0 && curr.altitudeDeg < 0.0 ->
                dt * (prev.altitudeDeg / (prev.altitudeDeg - curr.altitudeDeg))
            else -> 0.0
        }
    }
    if (!total.isFinite()) return null
    val rounded = total.roundToInt()
    if (rounded <= 0 || rounded > 1440) return null
    return "${rounded / 60}h ${"%02d".format(rounded % 60)}m daylight"
}

private fun rowStatusLabel(prayer: PrayerEntry): String = when {
    prayer.isPast -> "Passed"
    prayer.isMuted -> "Muted"
    prayer.isNext -> "Next"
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

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "top_bar") {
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
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, palette.border, RoundedCornerShape(10.dp))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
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
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (schedule != null) {
                        val compassShort = schedule.qiblaCompass.replace(Regex("^\\d+(?:\\.\\d+)?°\\s*"), "").ifBlank {
                            schedule.qiblaCompass
                        }
                        val qiblaDegrees = if (schedule.qiblaDegrees.isFinite()) schedule.qiblaDegrees.roundToInt() else 0
                        Surface(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                qiblaOpen = true
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = palette.surface,
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clearAndSetSemantics {
                                    contentDescription = "Open Qibla compass, $qiblaDegrees degrees $compassShort"
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Explore,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "$qiblaDegrees° $compassShort",
                                    style = NidaTextStyles.tabularCaption,
                                    color = palette.ink
                                )
                            }
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = palette.surface,
                        border = BorderStroke(1.dp, palette.border)
                    ) {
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
                                tint = palette.ink2,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }

        if (schedule == null) {
            item(key = "empty_schedule") {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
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
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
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
                    }
                }
            }
            return@LazyColumn
        }

        val next = schedule.nextPrayer
        val liveSecondsToNext = schedule.secondsToNext.coerceAtLeast(0L)
        val liveNowMinutes = schedule.nowMinutes.coerceIn(0.0, 1440.0)
        val windowProgress = computeWindowProgress(schedule)
        val nextRule = next?.let { state.settings.rules[it.id] }
        val earlyAlertText = when {
            next == null -> null
            next.isMuted -> "Muted for today"
            nextRule != null && nextRule.action == PrayerAlertAction.OFF -> "Alert off"
            nextRule != null && nextRule.preReminderMinutes > 0 -> {
                val alertAt = formatClockMinutes(
                    next.minutesFromMidnight - nextRule.preReminderMinutes,
                    state.settings.timeFormat
                )
                "Early alert ${nextRule.preReminderMinutes}m before ($alertAt)"
            }
            else -> "No early alert"
        }

        item(key = "hero_card") {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    palette.accent.copy(alpha = if (palette.isDark) 0.11f else 0.08f),
                                    Color.Transparent
                                )
                            )
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (next != null) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(palette.accent)
                                )
                            }
                            Text(
                                text = if (next != null) "Next prayer at ${next.formattedTime}" else "Today is complete",
                                style = NidaTextStyles.tabularSmall,
                                color = palette.ink2
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = next?.name ?: "All prayers complete",
                                style = MaterialTheme.typography.displaySmall,
                                color = palette.ink
                            )
                            if (next != null && state.settings.showArabicNames) {
                                Text(
                                    text = next.arabicName,
                                    style = MaterialTheme.typography.headlineMedium.copy(fontSize = 22.sp),
                                    color = palette.ink2,
                                    modifier = Modifier.padding(bottom = 2.dp)
                                )
                            }
                        }

                        if (next != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OdometerClock(totalSeconds = liveSecondsToNext)
                        }

                        if (windowProgress != null) {
                            val progressPct = (windowProgress.ratio * 100).roundToInt()
                            Spacer(modifier = Modifier.height(14.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clearAndSetSemantics {
                                        contentDescription = "Time elapsed toward next prayer, $progressPct percent, from ${windowProgress.startLabel} to ${windowProgress.endLabel}"
                                    }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(palette.border.copy(alpha = 0.75f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(windowProgress.ratio.coerceIn(0.03f, 1f))
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(
                                                Brush.horizontalGradient(
                                                    colors = listOf(
                                                        palette.accent.copy(alpha = 0.55f),
                                                        palette.accent
                                                    )
                                                )
                                            )
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = windowProgress.startLabel,
                                        style = NidaTextStyles.tabularCaption,
                                        color = palette.ink3,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "$progressPct%",
                                        style = NidaTextStyles.tabularCaption,
                                        color = palette.ink2,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = windowProgress.endLabel,
                                        style = NidaTextStyles.tabularCaption,
                                        color = palette.ink3,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.End
                                    )
                                }
                            }
                        }

                        if (earlyAlertText != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = earlyAlertText,
                                style = NidaTextStyles.tabularSmall,
                                color = palette.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = palette.border)
                        Spacer(modifier = Modifier.height(12.dp))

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
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text(
                                        text = if (isPrayerAudio) "Stop adhan" else "Stop preview",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (isPrayerAudio) {
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            controller.snoozeActive(5)
                                        },
                                        border = BorderStroke(1.dp, palette.border),
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text(
                                            text = "Snooze 5m",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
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
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.VolumeUp,
                                        contentDescription = null,
                                        tint = palette.ink2,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Test adhan",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                if (next != null) {
                                    OutlinedButton(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            controller.toggleMutePrayer(next.id)
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (next.isMuted) palette.accent else palette.border
                                        ),
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (next.isMuted) {
                                                Icons.Outlined.NotificationsOff
                                            } else {
                                                Icons.Outlined.NotificationsActive
                                            },
                                            contentDescription = null,
                                            tint = if (next.isMuted) palette.accent else palette.ink2,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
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
                    }
                }
            }
        }

        if (state.activeSnoozes.isNotEmpty()) {
            item(key = "snooze_banner") {
                SnoozeBanner(
                    activeSnoozes = state.activeSnoozes,
                    onCancel = controller::cancelSnooze
                )
            }
        }

        val trackerDisabled = state.trackerLoading || state.trackerError != null
        val trackerSchedule = if (trackerDisabled) null else schedule
        val prayedCount = schedule.prayers
            .filter { it.id != PrayerId.SUNRISE }
            .count { prayer ->
                val mark = lookupPrayerMark(state.trackerMarks, schedule.dateIso, prayer.id, trackerSchedule)
                mark == PrayerMark.ON_TIME || mark == PrayerMark.LATE
            }

        item(key = "prayers_card") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Today's prayers",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.ink2
                    )
                    if (!trackerDisabled) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (prayedCount == 5) palette.onTime.copy(alpha = 0.14f) else palette.surface,
                            border = BorderStroke(
                                1.dp,
                                if (prayedCount == 5) palette.onTime.copy(alpha = 0.4f) else palette.border
                            )
                        ) {
                            Text(
                                text = "$prayedCount / 5 prayed",
                                style = NidaTextStyles.tabularCaption,
                                color = if (prayedCount == 5) palette.onTime else palette.ink2,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        schedule.prayers.forEach { prayer ->
                            val trackable = prayer.id != PrayerId.SUNRISE
                            val mark = if (trackable) {
                                lookupPrayerMark(state.trackerMarks, schedule.dateIso, prayer.id, trackerSchedule)
                            } else {
                                null
                            }
                            val statusLabel = rowStatusLabel(prayer)
                            val rowShape = RoundedCornerShape(13.dp)
                            val isDimmed = prayer.isPast && !prayer.isNext

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(if (prayer.isNext) palette.accentSoft else Color.Transparent)
                                    .then(
                                        if (prayer.isNext) {
                                            Modifier.border(
                                                1.dp,
                                                palette.accent.copy(alpha = 0.42f),
                                                rowShape
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(vertical = 2.dp),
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
                                    Box(
                                        modifier = Modifier.size(48.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.WbTwilight,
                                            contentDescription = null,
                                            tint = palette.ink3,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clearAndSetSemantics {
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
                                        .padding(end = 10.dp, top = 6.dp, bottom = 6.dp),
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
                                            color = if (isDimmed) palette.ink2 else palette.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (state.settings.showArabicNames) {
                                            Text(
                                                text = prayer.arabicName,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (prayer.isNext) palette.ink2 else palette.ink3,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    if (statusLabel.isNotEmpty()) {
                                        if (!prayer.isPast && (prayer.isNext || prayer.isMuted)) {
                                            val pillColor = if (prayer.isMuted) {
                                                palette.missed.copy(alpha = 0.14f)
                                            } else {
                                                palette.accent.copy(alpha = 0.18f)
                                            }
                                            val textColor = if (prayer.isMuted) palette.missed else palette.accent
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = pillColor,
                                                modifier = Modifier.padding(end = 10.dp)
                                            ) {
                                                Text(
                                                    text = statusLabel,
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    color = textColor,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = statusLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = palette.ink3,
                                                maxLines = 1,
                                                modifier = Modifier.padding(end = 10.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = prayer.formattedTime,
                                        style = NidaTextStyles.tabularBody.copy(
                                            fontWeight = if (prayer.isNext) FontWeight.SemiBold else FontWeight.Medium,
                                            textDecoration = if (!prayer.isPast && prayer.isMuted) {
                                                TextDecoration.LineThrough
                                            } else {
                                                TextDecoration.None
                                            }
                                        ),
                                        color = when {
                                            isDimmed -> palette.ink2
                                            prayer.isMuted -> palette.ink3
                                            prayer.isNext -> palette.accent
                                            else -> palette.ink
                                        },
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                if (state.trackerError != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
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
            }
        }

        item(key = "solar_card") {
            val daylightLabel = formatDaylightLabel(schedule.solarCurve)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Sun path",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.ink
                        )
                        if (daylightLabel != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = palette.bg,
                                border = BorderStroke(1.dp, palette.border)
                            ) {
                                Text(
                                    text = daylightLabel,
                                    style = NidaTextStyles.tabularCaption,
                                    color = palette.ink2,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    SolarArcCanvas(
                        schedule = schedule,
                        nowMinutes = liveNowMinutes,
                        timeFormat = state.settings.timeFormat
                    )
                }
            }
        }

        item(key = "today_footer") {
            val voiceId = if (next?.id == PrayerId.FAJR) state.settings.fajrVoiceId else state.settings.regularVoiceId
            val voiceName = state.voices.firstOrNull { it.id == voiceId }?.name ?: "Default voice"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "$voiceName · ${state.settings.method.label}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
