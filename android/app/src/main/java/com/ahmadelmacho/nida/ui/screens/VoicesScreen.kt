package com.ahmadelmacho.nida.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahmadelmacho.nida.model.NidaController
import com.ahmadelmacho.nida.model.NidaUiState
import com.ahmadelmacho.nida.model.VoiceCatalogItem
import com.ahmadelmacho.nida.ui.theme.LocalNidaPalette
import com.ahmadelmacho.nida.ui.theme.NidaTextStyles
import com.ahmadelmacho.nida.ui.theme.formatSizeKb
import kotlin.math.roundToInt

private enum class VoiceFilter(val label: String) {
    ALL("All"),
    REGULAR("Regular"),
    FAJR("Fajr"),
    CUSTOM("Custom")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicesScreen(
    state: NidaUiState,
    controller: NidaController,
    modifier: Modifier = Modifier
) {
    val palette = LocalNidaPalette.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    var selectedFilter by rememberSaveable { mutableStateOf(VoiceFilter.ALL) }
    var importSheetOpen by rememberSaveable { mutableStateOf(false) }
    var importUriString by rememberSaveable { mutableStateOf<String?>(null) }
    var importName by rememberSaveable { mutableStateOf("") }
    var importKind by rememberSaveable { mutableStateOf("regular") }
    val pendingUri = importUriString?.let { Uri.parse(it) }

    val openAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importUriString = uri.toString()
            val resolvedName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()
            importName = resolvedName?.substringBeforeLast('.')?.ifBlank { "Custom adhan" } ?: "Custom adhan"
            importSheetOpen = true
        }
    }

    val installedVoices = remember(state.voices) {
        state.voices.filter { it.bundled || it.downloaded || it.custom }
    }
    val regularOptions = remember(installedVoices) {
        installedVoices.filter { it.kind == "regular" || it.custom }
    }
    val fajrOptions = remember(installedVoices) {
        installedVoices.filter { it.kind == "fajr" || it.kind == "regular" || it.custom }
    }
    val duaOptions = remember(installedVoices) {
        installedVoices.filter { it.kind == "dua" || it.custom }
    }

    val filteredVoices = remember(state.voices, selectedFilter) {
        when (selectedFilter) {
            VoiceFilter.ALL -> state.voices
            VoiceFilter.REGULAR -> state.voices.filter { it.kind == "regular" }
            VoiceFilter.FAJR -> state.voices.filter { it.kind == "fajr" }
            VoiceFilter.CUSTOM -> state.voices.filter { it.custom }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bg),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 28.dp)
    ) {
        item {
            Text(
                text = "Adhan Voices",
                style = MaterialTheme.typography.headlineMedium,
                color = palette.ink
            )
            Text(
                text = "Choose bundled voices, download more, or import your own audio.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
            )
        }

        item {
            VoiceAssignmentRow(
                label = "Regular adhan",
                selectedId = state.settings.regularVoiceId,
                options = regularOptions,
                onSelect = { id -> controller.updateSettings { it.copy(regularVoiceId = id) } }
            )
            HorizontalDivider(color = palette.border)
            VoiceAssignmentRow(
                label = "Fajr adhan",
                selectedId = state.settings.fajrVoiceId,
                options = fajrOptions,
                onSelect = { id -> controller.updateSettings { it.copy(fajrVoiceId = id) } }
            )
            HorizontalDivider(color = palette.border)
            VoiceAssignmentRow(
                label = "After adhan Dua",
                selectedId = state.settings.duaVoiceId,
                options = duaOptions,
                onSelect = { id -> controller.updateSettings { it.copy(duaVoiceId = id) } }
            )
            HorizontalDivider(color = palette.border)
        }

        item {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Volume",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink
                )
                Text(
                    text = "${state.settings.volume}%",
                    style = NidaTextStyles.tabularSmall,
                    color = palette.ink2
                )
            }
            Slider(
                value = state.settings.volume.toFloat(),
                onValueChange = { value ->
                    controller.updateSettings { it.copy(volume = value.roundToInt().coerceIn(0, 100)) }
                },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(
                    thumbColor = palette.accent,
                    activeTrackColor = palette.accent,
                    inactiveTrackColor = palette.border
                )
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "3s fade-in",
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.ink
                    )
                    Text(
                        text = "Gradually raise volume when adhan begins",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2
                    )
                }
                Switch(
                    checked = state.settings.fadeInSeconds > 0,
                    onCheckedChange = { enabled ->
                        controller.updateSettings { it.copy(fadeInSeconds = if (enabled) 3 else 0) }
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedButton(
                onClick = { openAudioLauncher.launch(arrayOf("audio/*")) },
                border = BorderStroke(1.dp, palette.border),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AudioFile,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    text = "Import audio file",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VoiceFilter.entries.forEach { tab ->
                    val selected = selectedFilter == tab
                    Surface(
                        onClick = { selectedFilter = tab },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) palette.accentSoft else palette.surface,
                        border = BorderStroke(1.dp, if (selected) palette.accent else palette.border)
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) palette.accent else palette.ink2,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = palette.border)
        }

        if (filteredVoices.isEmpty()) {
            item {
                Text(
                    text = if (selectedFilter == VoiceFilter.CUSTOM) {
                        "No custom audio files imported yet."
                    } else {
                        "No voices match this filter."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink3,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
            }
        } else {
            items(filteredVoices, key = { it.id }) { voice ->
                val isPlayingThis = state.audioState.isPlaying && state.audioState.voiceId == voice.id
                val progress = state.downloadProgress[voice.id]
                val isInstalled = voice.bundled || voice.downloaded || voice.custom
                val isInUse = voice.id == state.settings.regularVoiceId ||
                    voice.id == state.settings.fajrVoiceId ||
                    voice.id == state.settings.duaVoiceId

                Column(modifier = Modifier.fillMaxWidth()) {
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
                                    controller.previewVoice(voice.id)
                                }
                            },
                            enabled = isInstalled,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = if (isPlayingThis) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlayingThis) "Stop ${voice.name}" else "Play ${voice.name}",
                                tint = when {
                                    !isInstalled -> palette.ink3
                                    isPlayingThis -> palette.accent
                                    else -> palette.ink
                                }
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        ) {
                            Text(
                                text = voice.name,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isInUse) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = palette.ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sizeLabel = formatSizeKb(voice.sizeKb)
                            val meta = buildString {
                                append(voice.origin)
                                if (sizeLabel.isNotEmpty()) {
                                    append(" · ")
                                    append(sizeLabel)
                                }
                                if (voice.bundled) {
                                    append(" · Bundled")
                                }
                            }
                            Text(
                                text = meta,
                                style = NidaTextStyles.tabularCaption,
                                color = palette.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }

                        when {
                            progress != null -> {
                                Text(
                                    text = "$progress%",
                                    style = NidaTextStyles.tabularCaption,
                                    color = palette.accent,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                            }

                            !isInstalled -> {
                                TextButton(onClick = { controller.downloadVoice(voice.id) }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = null,
                                        tint = palette.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.size(4.dp))
                                    Text(
                                        text = "Download",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.accent
                                    )
                                }
                            }

                            else -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isInUse) {
                                        Text(
                                            text = "In use",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.accent,
                                            modifier = Modifier.padding(horizontal = 8.dp)
                                        )
                                    } else {
                                        TextButton(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                controller.updateSettings { current ->
                                                    when (voice.kind) {
                                                        "fajr" -> current.copy(fajrVoiceId = voice.id)
                                                        "dua" -> current.copy(duaVoiceId = voice.id)
                                                        else -> current.copy(regularVoiceId = voice.id)
                                                    }
                                                }
                                            }
                                        ) {
                                            Text(
                                                text = "Use",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = palette.ink
                                            )
                                        }
                                    }

                                    if (!voice.bundled) {
                                        IconButton(
                                            onClick = { controller.deleteVoice(voice.id) },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete ${voice.name}",
                                                tint = palette.ink3
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { (progress / 100f).coerceIn(0f, 1f) },
                            color = palette.accent,
                            trackColor = palette.border,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                        )
                    }

                    HorizontalDivider(color = palette.border)
                }
            }
        }
    }

    if (importSheetOpen && pendingUri != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = {
                importSheetOpen = false
                importUriString = null
            },
            sheetState = sheetState,
            containerColor = palette.surfaceRaised,
            contentColor = palette.ink
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "Import custom audio",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.ink
                )
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedTextField(
                    value = importName,
                    onValueChange = { importName = it },
                    label = { Text("Voice name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Use for",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.ink2,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("regular" to "Regular", "fajr" to "Fajr", "dua" to "Dua").forEach { (key, label) ->
                        val active = importKind == key
                        Surface(
                            onClick = { importKind = key },
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) palette.accentSoft else palette.surface,
                            border = BorderStroke(1.dp, if (active) palette.accent else palette.border)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (active) palette.accent else palette.ink,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = {
                        val uri = pendingUri
                        if (uri != null && importName.isNotBlank()) {
                            controller.importCustomVoice(uri, importName.trim(), importKind)
                            importSheetOpen = false
                            importUriString = null
                        }
                    },
                    enabled = importName.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.bg
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(
                        text = "Import voice",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceAssignmentRow(
    label: String,
    selectedId: String,
    options: List<VoiceCatalogItem>,
    onSelect: (String) -> Unit
) {
    val palette = LocalNidaPalette.current
    var expanded by remember { mutableStateOf(false) }
    val selectedName = options.firstOrNull { it.id == selectedId }?.name ?: "Select voice"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = true }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = palette.ink2
            )
            Text(
                text = selectedName,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Choose $label",
            tint = palette.ink2
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = palette.surfaceRaised
        ) {
            options.forEach { voice ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = voice.name,
                            color = if (voice.id == selectedId) palette.accent else palette.ink
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(voice.id)
                    }
                )
            }
        }
    }
}
