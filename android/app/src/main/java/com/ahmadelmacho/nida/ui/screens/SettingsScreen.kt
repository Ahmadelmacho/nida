package com.ahmadelmacho.nida.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.ahmadelmacho.nida.BuildConfig
import com.ahmadelmacho.nida.core.UpdateChecker
import com.ahmadelmacho.nida.model.CalculationMethodId
import com.ahmadelmacho.nida.model.HighLatitudeRuleId
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.MadhabId
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.model.PrayerAlertAction
import com.ahmadelmacho.nida.model.PrayerId
import com.ahmadelmacho.nida.model.PrayerNotificationRule
import com.ahmadelmacho.nida.model.ThemeMode
import com.ahmadelmacho.nida.model.TimeFormat
import com.ahmadelmacho.nida.ui.components.AccountSyncCard
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import com.ahmadelmacho.nida.ui.theme.formatCoordinates
import java.time.ZoneId

private const val GITHUB_URL = "https://github.com/Ahmadelmacho/nida"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: NidaUiState,
    controller: NidaController,
    modifier: Modifier = Modifier
) {
    val palette = LocalNidaPalette.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settings = state.settings

    var cityQuery by remember { mutableStateOf("") }
    var manualOpen by remember { mutableStateOf(false) }
    var manualLat by remember(settings.location.latitude) { mutableStateOf(settings.location.latitude.toString()) }
    var manualLng by remember(settings.location.longitude) { mutableStateOf(settings.location.longitude.toString()) }
    var manualTz by remember(settings.location.timezone) { mutableStateOf(settings.location.timezone) }
    var manualError by remember { mutableStateOf<String?>(null) }

    var methodSheetOpen by remember { mutableStateOf(false) }
    var highLatSheetOpen by remember { mutableStateOf(false) }
    var editingPrayer by remember { mutableStateOf<PrayerId?>(null) }
    var notificationPromptAttempted by rememberSaveable { mutableStateOf(false) }
    var rationaleBeforePrompt by remember { mutableStateOf(false) }

    fun openNotificationSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        val fallback = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
        runCatching { context.startActivity(intent) }
            .onFailure { runCatching { context.startActivity(fallback) } }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            controller.detectLocationByDevice()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        controller.refreshPermissions()
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = context.findSettingsActivity()
            val rationaleAfter = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(
                    activity,
                    Manifest.permission.POST_NOTIFICATIONS
                )
            if (!rationaleBeforePrompt && !rationaleAfter) {
                openNotificationSettings()
            }
        }
    }

    LaunchedEffect(cityQuery) {
        val trimmed = cityQuery.trim()
        if (trimmed.length >= 2) {
            controller.searchCities(trimmed)
        } else {
            controller.clearCityResults()
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp)
    ) {
        item {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium,
            color = palette.ink
        )
        Text(
            text = "Account, location, prayer alerts, and device permissions.",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            modifier = Modifier.padding(top = 4.dp, bottom = 20.dp)
        )

        SectionTitle("Account & Sync")
        AccountSyncCard(
            syncState = state.syncState,
            controller = controller
        )
        Spacer(modifier = Modifier.height(24.dp))

        SectionTitle("Location")

        Text(
            text = "${settings.location.city}, ${settings.location.country}",
            style = MaterialTheme.typography.titleMedium,
            color = palette.ink
        )
        Text(
            text = "${formatCoordinates(settings.location.latitude, settings.location.longitude)} · ${settings.location.timezone}",
            style = NidaTextStyles.tabularSmall,
            color = palette.ink2,
            modifier = Modifier.padding(top = 2.dp, bottom = 12.dp)
        )

        OutlinedTextField(
            value = cityQuery,
            onValueChange = { cityQuery = it },
            label = { Text("Search city") },
            singleLine = true,
            trailingIcon = {
                when {
                    state.searchingCities -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = palette.accent
                        )
                    }

                    cityQuery.isNotEmpty() -> {
                        IconButton(onClick = {
                            cityQuery = ""
                            controller.clearCityResults()
                        }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search",
                                tint = palette.ink2
                            )
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (state.cityResults.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(color = palette.border)
            state.cityResults.take(6).forEach { result ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            controller.updateSettings { current ->
                                current.copy(
                                    location = LocationConfig(
                                        city = result.name,
                                        country = result.country,
                                        latitude = result.latitude,
                                        longitude = result.longitude,
                                        timezone = result.timezone
                                    )
                                )
                            }
                            cityQuery = ""
                            controller.clearCityResults()
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = result.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.ink
                        )
                        val place = listOfNotNull(result.admin1?.takeIf { it.isNotBlank() }, result.country)
                            .joinToString(", ")
                        Text(
                            text = "$place · ${result.timezone}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = palette.border)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = { controller.detectLocationByIp() },
                enabled = !state.detectingLocation,
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Public,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = if (state.detectingLocation) "Detecting..." else "Detect by IP",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink
                )
            }

            OutlinedButton(
                onClick = {
                    val hasPerm = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasPerm) {
                        controller.detectLocationByDevice()
                    } else {
                        locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                },
                enabled = !state.detectingLocation,
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.MyLocation,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = "Use GPS",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink
                )
            }
        }

        TextButton(
            onClick = { manualOpen = !manualOpen },
            modifier = Modifier.padding(top = 4.dp)
        ) {
            Text(
                text = if (manualOpen) "Hide manual coordinates" else "Edit coordinates manually",
                style = MaterialTheme.typography.labelLarge,
                color = palette.accent
            )
        }

        if (manualOpen) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = manualLat,
                    onValueChange = {
                        manualLat = it
                        manualError = null
                    },
                    label = { Text("Latitude") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = manualLng,
                    onValueChange = {
                        manualLng = it
                        manualError = null
                    },
                    label = { Text("Longitude") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = manualTz,
                onValueChange = {
                    manualTz = it
                    manualError = null
                },
                label = { Text("IANA Timezone (e.g. Asia/Dubai)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (manualError != null) {
                Text(
                    text = manualError ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.missed,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    val lat = manualLat.trim().toDoubleOrNull()
                    val lng = manualLng.trim().toDoubleOrNull()
                    val tz = manualTz.trim()
                    val validTz = tz.isNotBlank() && runCatching { ZoneId.of(tz) }.isSuccess
                    when {
                        lat == null || !lat.isFinite() || lat !in -90.0..90.0 -> {
                            manualError = "Latitude must be between -90 and 90."
                        }
                        lng == null || !lng.isFinite() || lng !in -180.0..180.0 -> {
                            manualError = "Longitude must be between -180 and 180."
                        }
                        !validTz -> {
                            manualError = "Enter a valid IANA timezone (e.g. Asia/Dubai)."
                        }
                        else -> {
                            manualError = null
                            controller.updateSettings { current ->
                                current.copy(
                                    location = current.location.copy(
                                        latitude = lat,
                                        longitude = lng,
                                        timezone = tz
                                    )
                                )
                            }
                            manualOpen = false
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.bg
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(text = "Save coordinates", style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HorizontalDivider(color = palette.border)

        SettingsNavRow(
            title = "Calculation method",
            value = settings.method.label,
            onClick = { methodSheetOpen = true }
        )
        HorizontalDivider(color = palette.border)

        Column(modifier = Modifier.padding(vertical = 12.dp)) {
            Text(
                text = "Asr madhab",
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            SegmentedChoiceRow(
                options = MadhabId.entries.map { it to it.label },
                selected = settings.madhab,
                onSelect = { madhab -> controller.updateSettings { it.copy(madhab = madhab) } }
            )
        }
        HorizontalDivider(color = palette.border)

        SettingsNavRow(
            title = "High-latitude rule",
            value = settings.highLatitudeRule.label,
            onClick = { highLatSheetOpen = true }
        )
        HorizontalDivider(color = palette.border)

        Spacer(modifier = Modifier.height(24.dp))
        SectionTitle("Per-prayer alerts")
        HorizontalDivider(color = palette.border)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = settings.notificationsOnly,
                    role = Role.Switch,
                    onValueChange = { checked ->
                        controller.updateSettings { it.copy(notificationsOnly = checked) }
                    }
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "System notifications instead of adhan",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink
                )
                Text(
                    text = "Use Android system notifications instead of playing adhan audio at prayer times",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2
                )
            }
            Switch(
                checked = settings.notificationsOnly,
                onCheckedChange = null
            )
        }
        HorizontalDivider(color = palette.border)

        PrayerId.entries.forEach { prayer ->
            val rule = settings.rules[prayer] ?: PrayerNotificationRule()
            val summary = buildString {
                append(rule.action.label)
                if (rule.preReminderMinutes > 0) {
                    append(" · ${rule.preReminderMinutes}m early")
                }
                if (prayer != PrayerId.SUNRISE && rule.iqamahMinutes > 0) {
                    append(" · Iqamah +${rule.iqamahMinutes}m")
                }
                if (rule.offsetMinutes != 0) {
                    val sign = if (rule.offsetMinutes > 0) "+" else ""
                    append(" · ${sign}${rule.offsetMinutes}m")
                }
            }
            SettingsNavRow(
                title = if (settings.showArabicNames) "${prayer.displayName}  ${prayer.arabicName}" else prayer.displayName,
                value = summary,
                onClick = { editingPrayer = prayer }
            )
            HorizontalDivider(color = palette.border)
        }

        Spacer(modifier = Modifier.height(24.dp))
        SectionTitle("App and permissions")

        Column(modifier = Modifier.padding(vertical = 12.dp)) {
            Text(
                text = "Theme",
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            SegmentedChoiceRow(
                options = ThemeMode.entries.map { it to it.label },
                selected = settings.theme,
                onSelect = { theme -> controller.updateSettings { it.copy(theme = theme) } }
            )
        }
        HorizontalDivider(color = palette.border)

        Column(modifier = Modifier.padding(vertical = 12.dp)) {
            Text(
                text = "Time format",
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            SegmentedChoiceRow(
                options = TimeFormat.entries.map { it to it.label },
                selected = settings.timeFormat,
                onSelect = { fmt -> controller.updateSettings { it.copy(timeFormat = fmt) } }
            )
        }
        HorizontalDivider(color = palette.border)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = settings.showArabicNames,
                    role = Role.Switch,
                    onValueChange = { checked ->
                        controller.updateSettings { it.copy(showArabicNames = checked) }
                    }
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "Show Arabic names",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink
                )
                Text(
                    text = "Display Arabic prayer names and headings",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2
                )
            }
            Switch(
                checked = settings.showArabicNames,
                onCheckedChange = null
            )
        }
        HorizontalDivider(color = palette.border)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = settings.persistentNotification,
                    role = Role.Switch,
                    onValueChange = { checked ->
                        controller.updateSettings { it.copy(persistentNotification = checked) }
                    }
                )
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "Persistent prayer notification",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink
                )
                Text(
                    text = "Keep a live next-prayer countdown in the notification shade and lock screen",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2
                )
            }
            Switch(
                checked = settings.persistentNotification,
                onCheckedChange = null
            )
        }
        HorizontalDivider(color = palette.border)

        PermissionStatusRow(
            title = "Notifications permission",
            subtitle = if (state.notificationsGranted) {
                "Granted for prayer alerts"
            } else {
                "Required to deliver adhan and early reminders"
            },
            granted = state.notificationsGranted,
            actionLabel = if (!state.notificationsGranted && notificationPromptAttempted) "Settings" else null,
            onAction = {
                if (!state.notificationsGranted &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !notificationPromptAttempted
                ) {
                    val activity = context.findSettingsActivity()
                    rationaleBeforePrompt = activity != null &&
                        ActivityCompat.shouldShowRequestPermissionRationale(
                            activity,
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    notificationPromptAttempted = true
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings()
                }
            }
        )
        if (!state.notificationsGranted) {
            TextButton(
                onClick = { openNotificationSettings() },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Open notification settings",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent
                )
            }
        }
        HorizontalDivider(color = palette.border)

        PermissionStatusRow(
            title = "Exact alarms permission",
            subtitle = if (state.canScheduleExactAlarms) {
                "Granted for on-time adhan scheduling"
            } else {
                "Allow exact alarms so prayers ring on the minute"
            },
            granted = state.canScheduleExactAlarms,
            onAction = {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:${context.packageName}")
                    )
                } else {
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    )
                }
                runCatching { context.startActivity(intent) }
            }
        )
        HorizontalDivider(color = palette.border)

        Spacer(modifier = Modifier.height(14.dp))

        OutlinedButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                controller.sendTestNotification()
            },
            border = BorderStroke(1.dp, palette.border),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.NotificationsActive,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.size(8.dp))
            Text(
                text = "Send test notification",
                style = MaterialTheme.typography.labelLarge,
                color = palette.ink
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        SectionTitle("App updates")

        val update = state.updateState
        val updateInfo = update.info
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Nida v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.ink
                        )
                        val statusText = when {
                            update.checking -> "Checking GitHub Releases…"
                            update.downloading -> {
                                val total = update.totalBytes
                                if (total != null && total > 0L) {
                                    val pct = update.downloadPercent ?: 0
                                    "Downloading ${UpdateChecker.formatBytes(update.downloadedBytes)} of ${UpdateChecker.formatBytes(total)} ($pct%)"
                                } else {
                                    "Downloading ${UpdateChecker.formatBytes(update.downloadedBytes)}…"
                                }
                            }
                            updateInfo?.available == true -> {
                                val size = updateInfo.apkSizeBytes?.let { " · ${UpdateChecker.formatBytes(it)}" } ?: ""
                                "v${updateInfo.latestVersion ?: "new"} is ready$size"
                            }
                            updateInfo != null -> "You are on the latest version"
                            else -> "Check GitHub Releases for new versions"
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (updateInfo?.available == true) palette.accent else palette.ink2
                        )
                    }
                    if (updateInfo?.available == true) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.accentSoft,
                            border = BorderStroke(1.dp, palette.accent)
                        ) {
                            Text(
                                text = "Update",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.accent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                if (update.downloading) {
                    val pct = update.downloadPercent
                    if (pct != null) {
                        LinearProgressIndicator(
                            progress = { pct / 100f },
                            color = palette.accent,
                            trackColor = palette.border,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(
                            color = palette.accent,
                            trackColor = palette.border,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (!update.error.isNullOrBlank()) {
                    Text(
                        text = update.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.missed
                    )
                }

                if (updateInfo?.available == true && !updateInfo.notes.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.surfaceRaised,
                        border = BorderStroke(1.dp, palette.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = updateInfo.notes,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink2,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (updateInfo?.available == true) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                controller.downloadAndInstallUpdate()
                            },
                            enabled = !update.downloading,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accent,
                                contentColor = palette.bg
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text(
                                text = if (update.downloading) "Downloading…" else "Download & install",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            controller.checkForUpdates(manual = true)
                        },
                        enabled = !update.checking && !update.downloading,
                        border = BorderStroke(1.dp, palette.border),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(if (updateInfo?.available == true) 0.7f else 1f)
                            .height(46.dp)
                    ) {
                        Text(
                            text = if (update.checking) "Checking…" else "Check for updates",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.ink
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = palette.border)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)))
                    }
                }
                .padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "About Nida (GitHub)",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink
                )
                Text(
                    text = "github.com/Ahmadelmacho/nida",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = "Open GitHub",
                tint = palette.ink2
            )
        }
        HorizontalDivider(color = palette.border)
        }
    }

    if (methodSheetOpen) {
        SelectionBottomSheet(
            title = "Calculation method",
            items = CalculationMethodId.entries.map { it to it.label },
            selected = settings.method,
            onSelect = { chosen ->
                controller.updateSettings { it.copy(method = chosen) }
                methodSheetOpen = false
            },
            onDismiss = { methodSheetOpen = false }
        )
    }

    if (highLatSheetOpen) {
        SelectionBottomSheet(
            title = "High-latitude rule",
            items = HighLatitudeRuleId.entries.map { it to it.label },
            selected = settings.highLatitudeRule,
            onSelect = { chosen ->
                controller.updateSettings { it.copy(highLatitudeRule = chosen) }
                highLatSheetOpen = false
            },
            onDismiss = { highLatSheetOpen = false }
        )
    }

    val prayerToEdit = editingPrayer
    if (prayerToEdit != null) {
        val currentRule = settings.rules[prayerToEdit] ?: PrayerNotificationRule()
        PrayerRuleSheet(
            prayer = prayerToEdit,
            rule = currentRule,
            onUpdate = { updated ->
                controller.updateSettings { current ->
                    val nextRules = current.rules.toMutableMap()
                    nextRules[prayerToEdit] = updated
                    current.copy(rules = nextRules)
                }
            },
            onDismiss = { editingPrayer = null }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    val palette = LocalNidaPalette.current
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        color = palette.accent,
        modifier = Modifier.padding(bottom = 10.dp)
    )
}

@Composable
private fun SettingsNavRow(
    title: String,
    value: String,
    onClick: () -> Unit
) {
    val palette = LocalNidaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = palette.ink3
        )
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String? = null,
    onAction: () -> Unit
) {
    val palette = LocalNidaPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onAction)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Text(
            text = actionLabel ?: if (granted) "Granted" else "Enable",
            style = MaterialTheme.typography.labelLarge,
            color = if (granted) palette.onTime else palette.accent
        )
    }
}

@Composable
private fun <T> SegmentedChoiceRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val palette = LocalNidaPalette.current
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (active) palette.accentSoft else palette.surface,
                border = BorderStroke(1.dp, if (active) palette.accent else palette.border),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .selectable(
                        selected = active,
                        role = Role.RadioButton,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(value)
                        }
                    )
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) palette.accent else palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SelectionBottomSheet(
    title: String,
    items: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalNidaPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceRaised,
        contentColor = palette.ink
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)
        ) {
            item {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.ink,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                HorizontalDivider(color = palette.border)
            }
            items(items, key = { it.second }) { (value, label) ->
                val active = value == selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(value) }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = if (active) palette.accent else palette.ink,
                        modifier = Modifier.weight(1f)
                    )
                    if (active) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Selected",
                            tint = palette.accent
                        )
                    }
                }
                HorizontalDivider(color = palette.border)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PrayerRuleSheet(
    prayer: PrayerId,
    rule: PrayerNotificationRule,
    onUpdate: (PrayerNotificationRule) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalNidaPalette.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isSunrise = prayer == PrayerId.SUNRISE
    val actionOptions = if (isSunrise) {
        listOf(PrayerAlertAction.OFF, PrayerAlertAction.TOAST_ONLY, PrayerAlertAction.CHIME)
    } else {
        PrayerAlertAction.entries
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceRaised,
        contentColor = palette.ink
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp)
        ) {
            item {
            Text(
                text = "${prayer.displayName} alert",
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink
            )
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Alert action",
                style = MaterialTheme.typography.labelLarge,
                color = palette.ink2,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                actionOptions.forEach { action ->
                    val active = rule.action == action
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onUpdate(rule.copy(action = action))
                        },
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) palette.accentSoft else palette.surface,
                        border = BorderStroke(1.dp, if (active) palette.accent else palette.border)
                    ) {
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) palette.accent else palette.ink,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "Early reminder",
                style = MaterialTheme.typography.labelLarge,
                color = palette.ink2,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(0, 5, 10, 15, 30).forEach { mins ->
                    val active = rule.preReminderMinutes == mins
                    Surface(
                        onClick = { onUpdate(rule.copy(preReminderMinutes = mins)) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (active) palette.accentSoft else palette.surface,
                        border = BorderStroke(1.dp, if (active) palette.accent else palette.border)
                    ) {
                        Text(
                            text = if (mins == 0) "Off" else "${mins} min",
                            style = NidaTextStyles.tabularSmall,
                            color = if (active) palette.accent else palette.ink,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            if (!isSunrise) {
                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = "Iqamah reminder",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink2,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(0, 10, 15, 20).forEach { mins ->
                        val active = rule.iqamahMinutes == mins
                        Surface(
                            onClick = { onUpdate(rule.copy(iqamahMinutes = mins)) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) palette.accentSoft else palette.surface,
                            border = BorderStroke(1.dp, if (active) palette.accent else palette.border)
                        ) {
                            Text(
                                text = if (mins == 0) "Off" else "+${mins} min",
                                style = NidaTextStyles.tabularSmall,
                                color = if (active) palette.accent else palette.ink,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Time offset",
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.ink
                    )
                    Text(
                        text = "Adjust by -30 to +30 minutes",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            onUpdate(rule.copy(offsetMinutes = (rule.offsetMinutes - 1).coerceAtLeast(-30)))
                        },
                        enabled = rule.offsetMinutes > -30,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Remove,
                            contentDescription = "Decrease offset",
                            tint = palette.ink
                        )
                    }
                    val sign = if (rule.offsetMinutes > 0) "+" else ""
                    Text(
                        text = "${sign}${rule.offsetMinutes}m",
                        style = NidaTextStyles.tabularBody.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.ink
                    )
                    IconButton(
                        onClick = {
                            onUpdate(rule.copy(offsetMinutes = (rule.offsetMinutes + 1).coerceAtMost(30)))
                        },
                        enabled = rule.offsetMinutes < 30,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Increase offset",
                            tint = palette.ink
                        )
                    }
                }
            }

            if (!isSunrise) {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = palette.border)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = rule.playDuaAfter,
                            role = Role.Switch,
                            onValueChange = { checked -> onUpdate(rule.copy(playDuaAfter = checked)) }
                        )
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Play Dua after adhan",
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.ink,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    )
                    Switch(
                        checked = rule.playDuaAfter,
                        onCheckedChange = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = onDismiss,
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = "Done",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink
                )
            }
            }
        }
    }
}

private tailrec fun Context.findSettingsActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findSettingsActivity()
    else -> null
}
