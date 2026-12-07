package com.ahmadelmacho.nida.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ahmadelmacho.nida.R
import com.ahmadelmacho.nida.model.CalculationMethodId
import com.ahmadelmacho.nida.model.LocationConfig
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.ui.components.AccountSyncCard
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import com.ahmadelmacho.nida.ui.theme.formatCoordinates

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    state: NidaUiState,
    controller: NidaController,
    modifier: Modifier = Modifier
) {
    val palette = LocalNidaPalette.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settings = state.settings

    var step by rememberSaveable { mutableIntStateOf(1) }
    var cityQuery by rememberSaveable { mutableStateOf("") }
    var methodSheetOpen by rememberSaveable { mutableStateOf(false) }
    var signInSheetOpen by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = step == 2) {
        controller.stopAudio()
        step = 1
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
    ) {
        controller.refreshPermissions()
    }

    LaunchedEffect(cityQuery) {
        val trimmed = cityQuery.trim()
        if (trimmed.length >= 2) {
            controller.searchCities(trimmed)
        } else {
            controller.clearCityResults()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp)
            .padding(top = 24.dp, bottom = 20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.nida_logo),
                    contentDescription = "Nida logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Nida",
                        style = MaterialTheme.typography.headlineMedium,
                        color = palette.ink
                    )
                    Text(
                        text = "نداء",
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.accent
                    )
                }
            }
            Text(
                text = "Step $step of 2",
                style = NidaTextStyles.tabularSmall,
                color = palette.ink2
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            item {
            if (step == 1) {
                Text(
                    text = "Set your city and calculation method",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.ink
                )
                Text(
                    text = "Prayer times and Qibla direction are computed locally on your phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = 6.dp, bottom = 20.dp)
                )

                Text(
                    text = "${settings.location.city}, ${settings.location.country}",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.accent
                )
                Text(
                    text = "${formatCoordinates(settings.location.latitude, settings.location.longitude)} · ${settings.location.timezone}",
                    style = NidaTextStyles.tabularSmall,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = 2.dp, bottom = 14.dp)
                )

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

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = cityQuery,
                    onValueChange = { cityQuery = it },
                    label = { Text("Or search for a city") },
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
                    state.cityResults.take(5).forEach { result ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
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
                                .padding(vertical = 12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = result.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = palette.ink
                                )
                                Text(
                                    text = "${result.country} · ${result.timezone}",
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

                Spacer(modifier = Modifier.height(20.dp))
                HorizontalDivider(color = palette.border)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { methodSheetOpen = true }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Calculation method",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.ink2
                        )
                        Text(
                            text = settings.method.label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.ink,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Choose calculation method",
                        tint = palette.ink3
                    )
                }
                HorizontalDivider(color = palette.border)
                Spacer(modifier = Modifier.height(14.dp))
                TextButton(
                    onClick = { signInSheetOpen = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Already have a Nida account? Sign in to sync",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accent
                    )
                }
            } else {
                Text(
                    text = "Preview adhan voices and alerts",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.ink
                )
                Text(
                    text = "Nida comes ready with bundled voices. You can switch or download more any time.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = 6.dp, bottom = 20.dp)
                )

                val previewIds = listOf(
                    "abdul_basit" to "Regular adhan · Sheikh Abdul Basit",
                    "kuwait_fajr" to "Fajr adhan · Kuwait Fajr Adhan"
                )

                HorizontalDivider(color = palette.border)
                previewIds.forEach { (voiceId, fallbackTitle) ->
                    val catalogItem = state.voices.firstOrNull { it.id == voiceId }
                    val isPlayingThis = state.audioState.isPlaying && state.audioState.voiceId == voiceId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (isPlayingThis) {
                                    controller.stopAudio()
                                } else {
                                    controller.previewVoice(voiceId)
                                }
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = if (isPlayingThis) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlayingThis) "Stop preview" else "Play preview",
                                tint = if (isPlayingThis) palette.accent else palette.ink
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = catalogItem?.name ?: fallbackTitle,
                                style = MaterialTheme.typography.bodyLarge,
                                color = palette.ink
                            )
                            Text(
                                text = if (voiceId == "kuwait_fajr") "Default Fajr adhan" else "Default regular adhan",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.ink2
                            )
                        }
                    }
                    HorizontalDivider(color = palette.border)
                }

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = "Notifications",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.ink
                )
                Text(
                    text = if (state.notificationsGranted) {
                        "Notifications are enabled for prayer alerts."
                    } else {
                        "Allow notifications so Nida can announce each prayer and show quick stop or snooze controls."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                )

                if (!state.notificationsGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    OutlinedButton(
                        onClick = {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        border = BorderStroke(1.dp, palette.accent),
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
                            text = "Allow notifications",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.accent
                        )
                    }
                }
            }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (step == 2) {
                OutlinedButton(
                    onClick = {
                        controller.stopAudio()
                        step = 1
                    },
                    border = BorderStroke(1.dp, palette.border),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                ) {
                    Text(
                        text = "Back",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.ink
                    )
                }
            }

            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (step == 1) {
                        step = 2
                    } else {
                        controller.stopAudio()
                        controller.completeOnboarding()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.bg
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(if (step == 2) 2f else 1f)
                    .height(50.dp)
            ) {
                Text(
                    text = if (step == 1) "Continue" else "Start using Nida",
                    style = MaterialTheme.typography.labelLarge
                )
            }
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

    if (signInSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { signInSheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = palette.bg
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Sign in to Nida",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.ink
                )
                AccountSyncCard(
                    syncState = state.syncState,
                    controller = controller,
                    onSignedIn = { signInSheetOpen = false }
                )
            }
        }
    }
}
