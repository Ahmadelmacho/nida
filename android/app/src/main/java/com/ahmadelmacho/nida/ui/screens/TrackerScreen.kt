package com.ahmadelmacho.nida.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerMark
import com.ahmadelmacho.nida.ui.components.PrayerCheckButton
import com.ahmadelmacho.nida.ui.components.PrayerCheckCircle
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import com.ahmadelmacho.nida.ui.theme.lookupPrayerMark
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val DAY_MONTH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_MONTH_YEAR_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val WEEKDAY_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

private fun markLabel(mark: PrayerMark?): String = when (mark) {
    null -> "Not marked"
    PrayerMark.ON_TIME -> "On time"
    PrayerMark.LATE -> "Late"
    PrayerMark.MISSED -> "Missed"
}

@Composable
fun TrackerScreen(
    state: NidaUiState,
    controller: NidaController,
    modifier: Modifier = Modifier
) {
    val palette = LocalNidaPalette.current
    val haptic = LocalHapticFeedback.current
    val todayDate = remember(state.schedule?.dateIso) {
        runCatching {
            state.schedule?.dateIso?.let { LocalDate.parse(it) } ?: LocalDate.now()
        }.getOrElse { LocalDate.now() }
    }
    val todayIso = remember(todayDate) { todayDate.toString() }

    var weekOffset by remember { mutableIntStateOf(0) }
    val weekDays = remember(todayDate, weekOffset) {
        val anchor = todayDate.plusWeeks(weekOffset.toLong())
        val monday = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        List(7) { index -> monday.plusDays(index.toLong()) }
    }

    val fromIso = remember(weekDays, todayDate) {
        val first = weekDays.first()
        (if (first.isBefore(todayDate)) first else todayDate).toString()
    }
    val toIso = remember(weekDays, todayDate) {
        val last = weekDays.last()
        (if (last.isAfter(todayDate)) last else todayDate).toString()
    }

    LaunchedEffect(fromIso, toIso) {
        controller.loadTrackerRange(fromIso, toIso)
    }

    val blocked = state.trackerLoading || state.trackerError != null
    val trackerSchedule = if (blocked) null else state.schedule

    var onTimeCount = 0
    var lateCount = 0
    var missedCount = 0
    weekDays.forEach { day ->
        val iso = day.toString()
        PrayerId.obligatory.forEach { prayer ->
            when (lookupPrayerMark(state.trackerMarks, iso, prayer, trackerSchedule)) {
                PrayerMark.ON_TIME -> onTimeCount++
                PrayerMark.LATE -> lateCount++
                PrayerMark.MISSED -> missedCount++
                null -> Unit
            }
        }
    }

    val weekLabel = "${weekDays.first().format(DAY_MONTH_FMT)} to ${weekDays.last().format(DAY_MONTH_YEAR_FMT)}"

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp)
    ) {
        item {
        Text(
            text = "Prayer Tracker",
            style = MaterialTheme.typography.headlineMedium,
            color = palette.ink
        )
        Text(
            text = "$onTimeCount on time · $lateCount late · $missedCount missed",
            style = NidaTextStyles.tabularSmall,
            color = palette.ink2,
            modifier = Modifier.padding(top = 4.dp)
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = weekLabel,
            style = NidaTextStyles.tabularCaption,
            color = palette.ink3
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { weekOffset -= 1 },
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text(
                    text = "Previous",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink
                )
            }
            OutlinedButton(
                onClick = { weekOffset = 0 },
                enabled = weekOffset != 0,
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text(
                    text = "This week",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (weekOffset == 0) palette.ink3 else palette.ink
                )
            }
            OutlinedButton(
                onClick = { weekOffset += 1 },
                enabled = weekOffset < 0,
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text(
                    text = "Next",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (weekOffset >= 0) palette.ink3 else palette.ink
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = "Today",
            style = MaterialTheme.typography.titleMedium,
            color = palette.ink,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        HorizontalDivider(color = palette.border)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            PrayerId.obligatory.forEach { prayer ->
                val mark = lookupPrayerMark(state.trackerMarks, todayIso, prayer, trackerSchedule)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .alpha(if (blocked) 0.4f else 1f)
                        .clickable(
                            enabled = !blocked,
                            role = Role.Button
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            controller.cyclePrayerMark(todayIso, prayer)
                        }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    PrayerCheckCircle(status = mark, circleSize = 36.dp)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = prayer.displayName,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.ink,
                        maxLines = 1
                    )
                    Text(
                        text = markLabel(mark),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.ink2,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = palette.border)

        if (state.trackerError != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = state.trackerError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.missed,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { controller.loadTrackerRange(fromIso, toIso) }) {
                    Text(
                        text = "Try again",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accent
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Weekly grid",
            style = MaterialTheme.typography.titleMedium,
            color = palette.ink,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        val labelWidth = 64.dp

        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.width(labelWidth))
                weekDays.forEach { day ->
                    val isToday = day == todayDate
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(if (isToday) palette.accentSoft else palette.bg)
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = day.format(WEEKDAY_FMT),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isToday) palette.accent else palette.ink3,
                            maxLines = 1
                        )
                        Text(
                            text = day.dayOfMonth.toString(),
                            style = NidaTextStyles.tabularCaption.copy(
                                fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium
                            ),
                            color = if (isToday) palette.accent else palette.ink2,
                            maxLines = 1
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.border)

            PrayerId.obligatory.forEach { prayer ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = prayer.displayName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = palette.ink,
                        maxLines = 1,
                        modifier = Modifier
                            .width(labelWidth)
                            .padding(end = 6.dp)
                    )
                    weekDays.forEach { day ->
                        val iso = day.toString()
                        val isToday = day == todayDate
                        val isFuture = day.isAfter(todayDate)
                        val mark = lookupPrayerMark(state.trackerMarks, iso, prayer, trackerSchedule)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (isToday) palette.accentSoft else palette.bg),
                            contentAlignment = Alignment.Center
                        ) {
                            PrayerCheckButton(
                                status = mark,
                                label = "${prayer.displayName} on $iso, ${markLabel(mark)}",
                                enabled = !blocked && !isFuture,
                                onClick = { controller.cyclePrayerMark(iso, prayer) },
                                circleSize = 22.dp,
                                touchSize = 44.dp
                            )
                        }
                    }
                }
                HorizontalDivider(color = palette.border)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(PrayerMark.ON_TIME, PrayerMark.LATE, PrayerMark.MISSED).forEach { mark ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PrayerCheckCircle(status = mark, circleSize = 16.dp)
                    Text(
                        text = mark.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2
                    )
                }
            }
        }
        }
    }
}
