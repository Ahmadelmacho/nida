package com.ahmadelmacho.nida.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.ui.screens.CalendarScreen
import com.ahmadelmacho.nida.ui.screens.OnboardingScreen
import com.ahmadelmacho.nida.ui.screens.SettingsScreen
import com.ahmadelmacho.nida.ui.screens.TodayScreen
import com.ahmadelmacho.nida.ui.screens.TrackerScreen
import com.ahmadelmacho.nida.ui.screens.VoicesScreen
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTheme

private enum class NidaTab(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
) {
    TODAY("Today", Icons.Outlined.Schedule, Icons.Rounded.Schedule),
    TRACKER("Tracker", Icons.Outlined.CheckCircle, Icons.Rounded.CheckCircle),
    VOICES("Voices", Icons.Outlined.GraphicEq, Icons.Rounded.GraphicEq),
    CALENDAR("Calendar", Icons.Outlined.CalendarMonth, Icons.Rounded.CalendarMonth),
    SETTINGS("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings)
}

@Composable
fun NidaApp(
    controller: NidaController
) {
    val state by controller.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    var activeTab by rememberSaveable { mutableStateOf(NidaTab.TODAY) }
    var promptedNotifications by rememberSaveable { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        controller.refreshPermissions()
    }

    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.refreshPermissions()
                Lifecycle.Event.ON_STOP -> controller.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(state.settings.onboarded, state.notificationsGranted, promptedNotifications) {
        if (
            state.settings.onboarded &&
            !state.notificationsGranted &&
            !promptedNotifications &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            promptedNotifications = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val message = state.statusMessage
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            controller.clearStatusMessage()
        }
    }

    NidaTheme(themeMode = state.settings.theme) {
        val palette = LocalNidaPalette.current
        val haptic = LocalHapticFeedback.current

        if (!state.settings.onboarded) {
            Scaffold(
                containerColor = palette.bg,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = palette.surfaceRaised,
                            contentColor = palette.ink,
                            actionColor = palette.accent
                        )
                    }
                }
            ) { innerPadding ->
                OnboardingScreen(
                    state = state,
                    controller = controller,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        } else {
            Scaffold(
                containerColor = palette.bg,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = palette.surfaceRaised,
                            contentColor = palette.ink,
                            actionColor = palette.accent
                        )
                    }
                },
                bottomBar = {
                    Column {
                        if (state.audioState.isPlaying && activeTab != NidaTab.TODAY) {
                            val playingName = state.audioState.voiceName?.takeIf { it.isNotBlank() } ?: "Adhan"
                            HorizontalDivider(color = palette.border)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.surfaceRaised)
                                    .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GraphicEq,
                                        contentDescription = null,
                                        tint = palette.accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Playing $playingName",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        controller.stopAudio()
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .height(48.dp)
                                ) {
                                    Text(
                                        text = "Stop",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accent
                                    )
                                }
                            }
                        }
                        Box {
                            NavigationBar(
                                containerColor = palette.surface,
                                contentColor = palette.ink,
                                tonalElevation = 0.dp
                            ) {
                                NidaTab.entries.forEach { tab ->
                                    val selected = activeTab == tab
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = {
                                            if (!selected) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                activeTab = tab
                                            }
                                        },
                                        icon = {
                                            if (tab == NidaTab.SETTINGS && state.updateState.info?.available == true) {
                                                BadgedBox(
                                                    badge = { Badge(containerColor = palette.accent) }
                                                ) {
                                                    Icon(
                                                        imageVector = if (selected) tab.selectedIcon else tab.icon,
                                                        contentDescription = tab.label
                                                    )
                                                }
                                            } else {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.icon,
                                                    contentDescription = tab.label
                                                )
                                            }
                                        },
                                        label = { Text(text = tab.label) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = palette.accent,
                                            selectedTextColor = palette.accent,
                                            indicatorColor = palette.accentSoft,
                                            unselectedIconColor = palette.ink2,
                                            unselectedTextColor = palette.ink2
                                        )
                                    )
                                }
                            }
                            HorizontalDivider(color = palette.border)
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (activeTab) {
                        NidaTab.TODAY -> TodayScreen(
                            state = state,
                            controller = controller,
                            onOpenSettings = { activeTab = NidaTab.SETTINGS }
                        )
                        NidaTab.TRACKER -> TrackerScreen(state = state, controller = controller)
                        NidaTab.VOICES -> VoicesScreen(state = state, controller = controller)
                        NidaTab.CALENDAR -> CalendarScreen(state = state, controller = controller)
                        NidaTab.SETTINGS -> SettingsScreen(state = state, controller = controller)
                    }
                }
            }
        }
    }
}
