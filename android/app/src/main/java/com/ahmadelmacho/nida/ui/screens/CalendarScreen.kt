package com.ahmadelmacho.nida.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import java.time.LocalDate

private fun compactTime(formatted: String): String =
    formatted.replace(" AM", "a").replace(" PM", "p")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalendarScreen(
    state: NidaUiState,
    controller: NidaController,
    modifier: Modifier = Modifier
) {
    val palette = LocalNidaPalette.current
    var showAllOccasions by remember { mutableStateOf(false) }

    val scheduleDate = remember(state.schedule?.dateIso) {
        state.schedule?.dateIso?.let { iso -> runCatching { LocalDate.parse(iso) }.getOrNull() }
    }
    val effectiveToday = scheduleDate ?: LocalDate.now()
    val todayIso = state.schedule?.dateIso ?: effectiveToday.toString()

    val availableWidthDp = LocalConfiguration.current.screenWidthDp - 40f
    val fontScale = LocalDensity.current.fontScale
    val useCompactTable = availableWidthDp >= 316f * fontScale
    val dayColWidth = (50f * fontScale.coerceAtMost(1.25f)).dp

    LaunchedEffect(state.monthSchedule == null, effectiveToday) {
        if (state.monthSchedule == null) {
            controller.loadMonth(effectiveToday.year, effectiveToday.monthValue)
        }
    }

    val visibleOccasions = remember(state.occasions, showAllOccasions) {
        if (showAllOccasions) state.occasions else state.occasions.take(4)
    }

    val monthSchedule = state.monthSchedule

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 28.dp)
    ) {
        item {
            Text(
                text = "Calendar",
                style = MaterialTheme.typography.headlineMedium,
                color = palette.ink
            )
            Text(
                text = "${state.settings.location.city} · ${state.settings.method.label}",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier.padding(top = 4.dp, bottom = 18.dp)
            )
        }

        if (state.occasions.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Upcoming Islamic occasions",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.ink
                    )
                    if (state.occasions.size > 4) {
                        TextButton(onClick = { showAllOccasions = !showAllOccasions }) {
                            Text(
                                text = if (showAllOccasions) "Show less" else "View all (${state.occasions.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.accent
                            )
                        }
                    }
                }
                HorizontalDivider(color = palette.border)
            }

            items(visibleOccasions, key = { it.id }) { occasion ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (occasion.isToday) palette.accentSoft else palette.bg)
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = occasion.name,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                color = if (occasion.isToday) palette.accent else palette.ink
                            )
                            if (state.settings.showArabicNames && occasion.arabicName.isNotBlank()) {
                                Text(
                                    text = occasion.arabicName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = palette.ink3
                                )
                            }
                        }
                        Text(
                            text = "${occasion.hijriLabel} · ${occasion.gregorianLabel}",
                            style = NidaTextStyles.tabularCaption,
                            color = palette.ink2,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }

                    val badge = when {
                        occasion.isToday -> "Today"
                        occasion.daysUntil == 1L -> "Tomorrow"
                        occasion.daysUntil > 1L -> "in ${occasion.daysUntil}d"
                        else -> ""
                    }
                    if (badge.isNotEmpty()) {
                        Text(
                            text = badge,
                            style = NidaTextStyles.tabularCaption.copy(fontWeight = FontWeight.SemiBold),
                            color = if (occasion.isToday) palette.accent else palette.ink2
                        )
                    }
                }
                HorizontalDivider(color = palette.border)
            }

            item {
                Spacer(modifier = Modifier.height(22.dp))
            }
        }

        item {
            Text(
                text = monthSchedule?.monthLabel ?: "${state.monthYear}-${"%02d".format(state.monthNumber)}",
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink
            )
            if (monthSchedule != null && monthSchedule.hijriSpan.isNotBlank()) {
                Text(
                    text = monthSchedule.hijriSpan,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val current = LocalDate.of(state.monthYear, state.monthNumber, 1).minusMonths(1)
                        controller.loadMonth(current.year, current.monthValue)
                    },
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
                    onClick = {
                        controller.loadMonth(effectiveToday.year, effectiveToday.monthValue)
                    },
                    border = BorderStroke(1.dp, palette.border),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Text(
                        text = "Today",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = {
                        val current = LocalDate.of(state.monthYear, state.monthNumber, 1).plusMonths(1)
                        controller.loadMonth(current.year, current.monthValue)
                    },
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
                        color = palette.ink
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (useCompactTable) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Day",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.ink3,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.width(dayColWidth)
                    )
                    listOf("Fajr", "Dhuhr", "Asr", "Magh", "Isha").forEach { col ->
                        Text(
                            text = col,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink3,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            HorizontalDivider(color = palette.border)
        }

        if (monthSchedule == null) {
            item {
                Text(
                    text = "Loading monthly timetable...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink3,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
            }
        } else {
            items(monthSchedule.days, key = { it.dateIso }) { day ->
                val isToday = day.dateIso == todayIso
                val rowBg = if (isToday) palette.accentSoft else palette.bg
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rowBg)
                        .padding(vertical = 8.dp)
                ) {
                    if (useCompactTable) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Column(modifier = Modifier.width(dayColWidth)) {
                                Text(
                                    text = "${day.dayNumber} ${day.weekdayShort}",
                                    style = NidaTextStyles.tabularCaption.copy(
                                        fontSize = 11.sp,
                                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (isToday) palette.accent else palette.ink,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    text = day.hijriShort,
                                    style = NidaTextStyles.tabularCaption.copy(fontSize = 10.sp),
                                    color = palette.ink3,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            listOf(day.fajr, day.dhuhr, day.asr, day.maghrib, day.isha).forEach { timeStr ->
                                Text(
                                    text = compactTime(timeStr),
                                    style = NidaTextStyles.tabularCaption.copy(
                                        fontSize = 11.sp,
                                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal
                                    ),
                                    color = if (isToday) palette.ink else palette.ink2,
                                    textAlign = TextAlign.End,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${day.dayNumber} ${day.weekdayShort}",
                                style = NidaTextStyles.tabularSmall.copy(
                                    fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (isToday) palette.accent else palette.ink,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = day.hijriShort,
                                style = NidaTextStyles.tabularCaption,
                                color = palette.ink3,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                "Fajr" to day.fajr,
                                "Dhuhr" to day.dhuhr,
                                "Asr" to day.asr,
                                "Magh" to day.maghrib,
                                "Isha" to day.isha
                            ).forEach { (label, timeStr) ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = palette.ink3,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    Text(
                                        text = compactTime(timeStr),
                                        style = NidaTextStyles.tabularCaption.copy(
                                            fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        color = if (isToday) palette.ink else palette.ink2,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    if (!day.occasion.isNullOrBlank()) {
                        Text(
                            text = day.occasion,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                HorizontalDivider(color = palette.border)
            }
        }
    }
}
