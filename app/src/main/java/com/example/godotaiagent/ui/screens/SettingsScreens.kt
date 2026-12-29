package com.example.godotaiagent.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.godotaiagent.ai.ConnectionTestResult
import com.example.godotaiagent.core.DeviceCapabilities
import com.example.godotaiagent.core.database.LocalModelEntity
import com.example.godotaiagent.godotintegration.LiveGodotEditorState
import com.example.godotaiagent.screenagent.GodotScreenAgentService
import com.example.godotaiagent.screenagent.MediaProjectionHolder
import com.example.godotaiagent.settings.AiMode
import com.example.godotaiagent.settings.AiProviderType
import com.example.godotaiagent.settings.AppSettingsState
import com.example.godotaiagent.settings.FloatingEdgeSnap
import com.example.godotaiagent.ui.components.DarkPanelCard
import com.example.godotaiagent.ui.components.GodotAiTopBar
import com.example.godotaiagent.ui.components.StatusPillBadge
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.SlateCard
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun SettingsHubScreen(
    settings: AppSettingsState,
    onOpenAiProviderSettings: () -> Unit,
    onOpenLocalModels: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenFloatingSettings: () -> Unit,
    onOpenTaskHistory: () -> Unit,
    onOpenAbout: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "Settings & Modules",
            subtitle = "${settings.aiMode.label} • ${settings.selectedProvider.displayName}"
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                SettingsRowTile(
                    icon = Icons.Default.Cloud,
                    title = "AI Provider & Mode",
                    subtitle = "${settings.aiMode.label} • ${settings.selectedProvider.displayName}",
                    tag = "hub_ai_provider",
                    onClick = onOpenAiProviderSettings
                )
            }
            item {
                SettingsRowTile(
                    icon = Icons.Default.Memory,
                    title = "Local Model Manager",
                    subtitle = "Import GGUF / TFLite & check device RAM compatibility",
                    tag = "hub_local_models",
                    onClick = onOpenLocalModels
                )
            }
            item {
                SettingsRowTile(
                    icon = Icons.Default.Mic,
                    title = "Voice Command Settings",
                    subtitle = "Language (${settings.voiceLanguageTag}) • TTS ${if (settings.ttsEnabled) "On" else "Off"}",
                    tag = "hub_voice_settings",
                    onClick = onOpenVoiceSettings
                )
            }
            item {
                SettingsRowTile(
                    icon = Icons.Default.PictureInPictureAlt,
                    title = "Floating Mini Assistant",
                    subtitle = if (settings.floatingEnabled) "Enabled (${settings.floatingIconSizeDp}dp badge)" else "Disabled",
                    tag = "hub_floating_settings",
                    onClick = onOpenFloatingSettings
                )
            }
            item {
                SettingsRowTile(
                    icon = Icons.Default.History,
                    title = "Task History & Backups",
                    subtitle = "View executed plans, verification results, and restore backups",
                    tag = "hub_task_history",
                    onClick = onOpenTaskHistory
                )
            }
            item {
                SettingsRowTile(
                    icon = Icons.Default.Info,
                    title = "About, Help & Privacy",
                    subtitle = "Supported Godot versions, limitations & data deletion",
                    tag = "hub_about",
                    onClick = onOpenAbout
                )
            }
        }
    }
}

@Composable
private fun SettingsRowTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = SlateCard,
        border = BorderStroke(1.dp, SubtleBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = TextSecondary)
        }
    }
}

// Screen 5 — AI Provider Settings
@Composable
fun AiProviderSettingsScreen(
    settings: AppSettingsState,
    testResult: ConnectionTestResult?,
    isTesting: Boolean,
    onBack: () -> Unit,
    onSelectMode: (AiMode) -> Unit,
    onSelectProvider: (AiProviderType) -> Unit,
    onSaveCredentials: (AiProviderType, String?, String, String) -> Unit,
    onTestConnection: (AiProviderType, String?, String, String) -> Unit,
    onUpdateGenParams: (Float, Int) -> Unit,
    onToggleCloudConsent: (Boolean) -> Unit,
    onOpenLocalModels: () -> Unit
) {
    val activeProvider = settings.selectedProvider
    val cfg = settings.providerConfigs[activeProvider]
    var apiKeyInput by remember(activeProvider) { mutableStateOf("") }
    var modelInput by remember(activeProvider, cfg?.model) {
        mutableStateOf(cfg?.model ?: activeProvider.defaultModel)
    }
    var urlInput by remember(activeProvider, cfg?.customBaseUrl) {
        mutableStateOf(cfg?.customBaseUrl ?: activeProvider.defaultBaseUrl)
    }
    var tempState by remember(settings.temperature) { mutableFloatStateOf(settings.temperature) }

    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "AI Provider Settings",
            subtitle = "Keystore-Encrypted Credentials",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AI Operating Mode", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        AiMode.entries.forEach { mode ->
                            val selected = mode == settings.aiMode
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) CyanContainer else MidnightSurface,
                                border = BorderStroke(1.dp, if (selected) ElectricCyan else SubtleBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectMode(mode) }
                                    .testTag("ai_mode_${mode.name}")
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(mode.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                    Text(mode.subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenLocalModels,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open Local Model Manager")
                        }
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Cloud AI Provider", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AiProviderType.entries.take(3).forEach { p ->
                                FilterChip(
                                    selected = p == activeProvider,
                                    onClick = { onSelectProvider(p) },
                                    label = { Text(p.displayName.substringAfter(" "), maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AiProviderType.entries.drop(3).forEach { p ->
                                FilterChip(
                                    selected = p == activeProvider,
                                    onClick = { onSelectProvider(p) },
                                    label = { Text(p.displayName.substringBefore(" "), maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Text(
                            text = "Stored Key: ${cfg?.maskedKey ?: "Not configured"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (cfg?.hasKey == true) EmeraldSuccess else TextSecondary
                        )

                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            label = { Text("Enter new ${activeProvider.displayName} API key") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("provider_api_key_input")
                        )

                        OutlinedTextField(
                            value = modelInput,
                            onValueChange = { modelInput = it },
                            label = { Text("Model ID") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("provider_model_input")
                        )

                        if (activeProvider == AiProviderType.CUSTOM_OPENAI || activeProvider == AiProviderType.OPENROUTER) {
                            OutlinedTextField(
                                value = urlInput,
                                onValueChange = { urlInput = it },
                                label = { Text("Base URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    onSaveCredentials(
                                        activeProvider,
                                        apiKeyInput.takeIf { it.isNotBlank() },
                                        modelInput,
                                        urlInput
                                    )
                                    apiKeyInput = ""
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_provider_btn")
                            ) {
                                Text("Save Key")
                            }
                            OutlinedButton(
                                enabled = !isTesting,
                                onClick = {
                                    onTestConnection(
                                        activeProvider,
                                        apiKeyInput.takeIf { it.isNotBlank() },
                                        modelInput,
                                        urlInput
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("test_connection_btn")
                            ) {
                                Text(if (isTesting) "Testing..." else "Test Connection")
                            }
                        }

                        val statusText = testResult?.message ?: cfg?.connectionStatus.orEmpty()
                        val isOk = testResult?.success ?: statusText.startsWith("Connected")
                        StatusPillBadge(
                            text = statusText.ifBlank { "Not tested" },
                            accentColor = if (isOk) EmeraldSuccess else AmberWarning
                        )

                        Text(
                            text = "Note: Provider availability, model names, pricing, and rate limits depend on your external provider account.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Generation & Privacy", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            text = "Temperature: ${"%.2f".format(tempState)} • Max Tokens: ${settings.maxTokens}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Slider(
                            value = tempState,
                            onValueChange = { tempState = it },
                            valueRange = 0f..1.2f,
                            onValueChangeFinished = {
                                onUpdateGenParams(tempState, settings.maxTokens)
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Allow Project Context Sharing",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "Consent to send scene/file lists to your selected Cloud AI provider during Cloud or Hybrid tasks.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                            Switch(
                                checked = settings.cloudContextConsentGranted,
                                onCheckedChange = onToggleCloudConsent,
                                modifier = Modifier.testTag("cloud_consent_switch")
                            )
                        }
                    }
                }
            }
        }
    }
}

// Screen 6 — Local Model Manager
@Composable
fun LocalModelManagerScreen(
    models: List<LocalModelEntity>,
    capabilities: DeviceCapabilities,
    onBack: () -> Unit,
    onImportModelUri: (Uri) -> Unit,
    onAttemptLoad: (LocalModelEntity) -> Unit,
    onUnload: (LocalModelEntity) -> Unit,
    onDelete: (LocalModelEntity) -> Unit
) {
    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportModelUri(uri)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "Local Model Manager",
            subtitle = "On-Device Inspection & Runtime Check",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                DarkPanelCard(borderColor = ElectricCyan.copy(alpha = 0.35f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Device Hardware Profile", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            text = "Total RAM: ${capabilities.totalRamMb} MB • Free RAM: ${capabilities.availableRamMb} MB",
                            style = MaterialTheme.typography.bodySmall,
                            color = ElectricCyan
                        )
                        Text(
                            text = "CPU: ${capabilities.cpuCores} cores (${capabilities.primaryAbi}) • Android ${capabilities.androidVersion}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Text(
                            text = "Runtime Check: No native C++ GGUF/llama.cpp library is bundled in this APK. Imported GGUF files are inspected for header & RAM compatibility honestly; deterministic Godot planning still runs offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AmberWarning
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = { fileLauncher.launch(arrayOf("*/*")) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("import_local_model_btn")
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import Local Model (.gguf / .tflite / .task)")
                        }
                    }
                }
            }

            if (models.isEmpty()) {
                item {
                    DarkPanelCard {
                        Text(
                            text = "No local model files imported. Select a .gguf, .tflite, or .task file to inspect its architecture, quantization, and device memory fit.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                items(models, key = { it.id }) { mdl ->
                    val sizeMb = mdl.fileSizeBytes / (1024L * 1024L)
                    DarkPanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(mdl.displayName, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                    Text(
                                        text = "${mdl.format} • ${sizeMb}MB • Arch: ${mdl.architecture} • Quant: ${mdl.quantization}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                                IconButton(onClick = { onDelete(mdl) }) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete model", tint = TextSecondary)
                                }
                            }
                            StatusPillBadge(
                                text = if (mdl.isLoaded) "Loaded" else mdl.compatibilityStatus,
                                accentColor = when {
                                    mdl.isLoaded -> EmeraldSuccess
                                    mdl.compatibilityStatus == "UNSUPPORTED" -> CrimsonError
                                    else -> AmberWarning
                                }
                            )
                            Text(
                                text = "Estimated RAM needed: ~${mdl.estimatedRamMb} MB\n${mdl.statusNote}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!mdl.isLoaded) {
                                    OutlinedButton(
                                        onClick = { onAttemptLoad(mdl) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Check / Load")
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { onUnload(mdl) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Unload")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Screen 7 — Voice Settings
@Composable
fun VoiceSettingsScreen(
    settings: AppSettingsState,
    capabilities: DeviceCapabilities,
    onBack: () -> Unit,
    onUpdateVoiceSettings: (String, Boolean, Float, Boolean) -> Unit,
    onTestTts: () -> Unit
) {
    val context = LocalContext.current
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
    }

    val languages = listOf("en-US" to "English (US)", "en-GB" to "English (UK)", "hi-IN" to "Hindi (India)", "es-ES" to "Spanish", "ja-JP" to "Japanese")
    var speed by remember(settings.ttsSpeed) { mutableFloatStateOf(settings.ttsSpeed) }

    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "Voice Settings",
            subtitle = "Speech-to-Text & Voice Output",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Microphone & Speech Service", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Microphone Permission", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                            StatusPillBadge(
                                text = if (micGranted) "Granted" else "Not Granted",
                                accentColor = if (micGranted) EmeraldSuccess else AmberWarning
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("OS Speech Recognizer", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                            StatusPillBadge(
                                text = if (capabilities.speechRecognitionAvailable) "Available" else "Unavailable",
                                accentColor = if (capabilities.speechRecognitionAvailable) EmeraldSuccess else CrimsonError
                            )
                        }
                        if (!micGranted) {
                            Button(
                                onClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("grant_mic_permission_btn")
                            ) {
                                Text("Grant Microphone Permission")
                            }
                        }
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Recognition Language", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        languages.forEach { (tag, label) ->
                            val selected = tag == settings.voiceLanguageTag
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) CyanContainer else MidnightSurface,
                                border = BorderStroke(1.dp, if (selected) ElectricCyan else SubtleBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onUpdateVoiceSettings(tag, settings.ttsEnabled, settings.ttsSpeed, settings.confirmBeforeExecute)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                    Text(tag, style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                                }
                            }
                        }
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Voice Response (TTS)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text("Speak task summaries aloud after execution", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            Switch(
                                checked = settings.ttsEnabled,
                                onCheckedChange = {
                                    onUpdateVoiceSettings(settings.voiceLanguageTag, it, settings.ttsSpeed, settings.confirmBeforeExecute)
                                }
                            )
                        }
                        Text("Voice Speed: ${"%.2fx".format(speed)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Slider(
                            value = speed,
                            onValueChange = { speed = it },
                            valueRange = 0.75f..1.5f,
                            onValueChangeFinished = {
                                onUpdateVoiceSettings(settings.voiceLanguageTag, settings.ttsEnabled, speed, settings.confirmBeforeExecute)
                            }
                        )
                        OutlinedButton(
                            onClick = onTestTts,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Test Voice Output")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Confirm Before Executing", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text("Always ask for approval before writing scene/script changes", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            Switch(
                                checked = settings.confirmBeforeExecute,
                                onCheckedChange = {
                                    onUpdateVoiceSettings(settings.voiceLanguageTag, settings.ttsEnabled, settings.ttsSpeed, it)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// Screen 8 — Floating Assistant & Autonomous Screen Settings
@Composable
fun FloatingAssistantSettingsScreen(
    settings: AppSettingsState,
    liveBridgeState: LiveGodotEditorState,
    mediaProjectionActive: Boolean,
    onBack: () -> Unit,
    onUpdateFloating: (Boolean, Int, FloatingEdgeSnap, Boolean) -> Unit
) {
    val context = LocalContext.current
    val canOverlay = Settings.canDrawOverlays(context)
    val accessibilityEnabled = GodotScreenAgentService.isServiceEnabledInSettings(context)
    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            MediaProjectionHolder.startWithConsent(context, result.resultCode, result.data!!)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "Floating & Screen Agent",
            subtitle = "Overlay, Screen Vision & Live Godot Bridge",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                DarkPanelCard(borderColor = ElectricCyan.copy(alpha = 0.35f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Display Over Other Apps", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            StatusPillBadge(
                                text = if (canOverlay) "Granted" else "Required",
                                accentColor = if (canOverlay) EmeraldSuccess else AmberWarning
                            )
                        }
                        Text(
                            text = "Displays only a compact ~40dp circular Godot AI badge along the screen edge. Tapping it opens a small mini-window without blocking the Godot editor.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        if (!canOverlay) {
                            Button(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                    context.startActivity(intent)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("open_overlay_permission_btn")
                            ) {
                                Text("Enable Overlay Permission in System Settings")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Enable Floating Icon", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text("Show compact edge-snapped assistant badge", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            Switch(
                                checked = settings.floatingEnabled && canOverlay,
                                onCheckedChange = {
                                    onUpdateFloating(it, settings.floatingIconSizeDp, settings.floatingEdgeSnap, settings.floatingAutoListen)
                                },
                                modifier = Modifier.testTag("floating_enable_switch")
                            )
                        }
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Badge Size (${settings.floatingIconSizeDp}dp)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(36, 40, 44).forEach { sz ->
                                FilterChip(
                                    selected = settings.floatingIconSizeDp == sz,
                                    onClick = {
                                        onUpdateFloating(settings.floatingEnabled, sz, settings.floatingEdgeSnap, settings.floatingAutoListen)
                                    },
                                    label = { Text("${sz}dp") }
                                )
                            }
                        }

                        Text("Screen Edge Snap", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FloatingEdgeSnap.entries.forEach { snap ->
                                FilterChip(
                                    selected = settings.floatingEdgeSnap == snap,
                                    onClick = {
                                        onUpdateFloating(settings.floatingEnabled, settings.floatingIconSizeDp, snap, settings.floatingAutoListen)
                                    },
                                    label = { Text(snap.name) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-Listen When Mini Window Opens", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text("Starts speech recognition only when you explicitly tap the floating logo", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            Switch(
                                checked = settings.floatingAutoListen,
                                onCheckedChange = {
                                    onUpdateFloating(settings.floatingEnabled, settings.floatingIconSizeDp, settings.floatingEdgeSnap, it)
                                }
                            )
                        }
                    }
                }
            }

            item {
                DarkPanelCard(borderColor = NeonViolet.copy(alpha = 0.45f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Autonomous Screen Vision & Taps", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            StatusPillBadge(
                                text = if (accessibilityEnabled) "Active" else "Off",
                                accentColor = if (accessibilityEnabled) EmeraldSuccess else AmberWarning
                            )
                        }
                        Text(
                            text = "Enables reading active app UI trees, taking on-demand screenshots, and dispatching requested taps/swipes across apps and Godot.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        OutlinedButton(
                            onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_accessibility_settings_btn")
                        ) {
                            Text(if (accessibilityEnabled) "Manage Accessibility Service" else "Enable Screen Agent Accessibility Service")
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Live Screen Capture (MediaProjection)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            StatusPillBadge(
                                text = if (mediaProjectionActive) "Streaming" else "Idle",
                                accentColor = if (mediaProjectionActive) EmeraldSuccess else TextSecondary
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (mediaProjectionActive) {
                                    MediaProjectionHolder.stop()
                                } else {
                                    val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    projectionLauncher.launch(mgr.createScreenCaptureIntent())
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("toggle_media_projection_btn")
                        ) {
                            Text(if (mediaProjectionActive) "Stop Screen Capture" else "Grant Screen Vision Capture")
                        }
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Godot Live Editor Bridge", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            StatusPillBadge(
                                text = if (liveBridgeState.godotConnected) "Connected" else if (liveBridgeState.serverRunning) "Listening :17420" else "Stopped",
                                accentColor = if (liveBridgeState.godotConnected) EmeraldSuccess else ElectricCyan
                            )
                        }
                        Text(
                            text = if (liveBridgeState.godotConnected) {
                                "Scene: ${liveBridgeState.currentScenePath.ifBlank { "Open" }} (${liveBridgeState.liveNodes.size} live nodes)\nLast Ack: ${liveBridgeState.lastAckMessage}"
                            } else {
                                "Bridge server listens on 127.0.0.1:17420. Enable 'Godot AI Agent Bridge' in Godot Editor -> Project Settings -> Plugins for real-time node addition & play control."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }
    }
}
