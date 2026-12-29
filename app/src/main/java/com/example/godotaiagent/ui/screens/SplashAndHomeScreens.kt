package com.example.godotaiagent.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.godotaiagent.core.DeviceCapabilities
import com.example.godotaiagent.core.database.ProjectEntity
import com.example.godotaiagent.core.database.TaskHistoryEntity
import com.example.godotaiagent.godotintegration.LiveGodotEditorState
import com.example.godotaiagent.screenagent.GodotScreenAgentService
import com.example.godotaiagent.settings.AppSettingsState
import com.example.godotaiagent.taskengine.AgentLiveState
import com.example.godotaiagent.ui.components.DarkPanelCard
import com.example.godotaiagent.ui.components.GlowVoiceButton
import com.example.godotaiagent.ui.components.GodotAiTopBar
import com.example.godotaiagent.ui.components.StatusPillBadge
import com.example.godotaiagent.voice.VoiceSessionState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.SlateCard
import com.example.ui.theme.SlateElevated
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val scale = remember { Animatable(0.82f) }
    val alpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        scale.animateTo(1f, animationSpec = tween(420, easing = FastOutSlowInEasing))
        alpha.animateTo(1f, animationSpec = tween(360))
        delay(550)
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(DeepNavy, MidnightSurface, DeepNavy)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .scale(scale.value)
                .alpha(alpha.value)
                .padding(24.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.ic_godot_ai_logo),
                contentDescription = "Godot AI Agent Logo",
                modifier = Modifier.size(92.dp)
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Godot AI Agent",
                style = MaterialTheme.typography.displaySmall,
                color = TextPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Voice • Task Planner • Godot 4.x Engine",
                style = MaterialTheme.typography.bodyMedium,
                color = ElectricCyan
            )
        }
    }
}

@Composable
fun HomeDashboardScreen(
    settings: AppSettingsState,
    activeProject: ProjectEntity?,
    recentProjects: List<ProjectEntity>,
    recentTasks: List<TaskHistoryEntity>,
    voiceState: VoiceSessionState,
    agentState: AgentLiveState,
    liveBridgeState: LiveGodotEditorState,
    mediaProjectionActive: Boolean,
    capabilities: DeviceCapabilities,
    onStartLiveVoice: () -> Unit,
    onVoiceMicToggle: () -> Unit,
    onOpenChatWithCommand: (String?) -> Unit,
    onOpenProjectManager: () -> Unit,
    onCreateProjectClick: () -> Unit,
    onSelectProject: (ProjectEntity) -> Unit,
    onLaunchGodotEditor: () -> Unit,
    onOpenScreenAgentSettings: () -> Unit,
    onOpenTaskHistory: () -> Unit,
    onOpenSettingsHub: () -> Unit
) {
    val context = LocalContext.current
    val screenAgentEnabled = GodotScreenAgentService.isServiceEnabledInSettings(context)
    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "Godot AI Agent",
            subtitle = "${settings.aiMode.label} • ${settings.selectedProvider.displayName}",
            actions = {
                IconButton(
                    onClick = onOpenTaskHistory,
                    modifier = Modifier.testTag("home_history_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.History,
                        contentDescription = "Task History",
                        tint = TextSecondary
                    )
                }
                IconButton(
                    onClick = onOpenSettingsHub,
                    modifier = Modifier.testTag("home_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = TextPrimary
                    )
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Greeting + Mode + Active Project Card
            item {
                DarkPanelCard(
                    borderColor = ElectricCyan.copy(alpha = 0.35f)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Ready to build in Godot",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = TextPrimary
                                )
                                Text(
                                    text = agentState.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            StatusPillBadge(
                                text = settings.aiMode.label,
                                accentColor = ElectricCyan
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MidnightSurface,
                            border = BorderStroke(1.dp, SubtleBorder)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (activeProject != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Layers,
                                            contentDescription = null,
                                            tint = ElectricCyan,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = activeProject.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${activeProject.godotVersion} • ${activeProject.lastValidationSummary}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (activeProject.errorCount > 0) AmberWarning else EmeraldSuccess,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        StatusPillBadge(
                                            text = if (liveBridgeState.godotConnected) {
                                                "Godot Live (${liveBridgeState.liveNodes.size} nodes)"
                                            } else if (liveBridgeState.serverRunning) {
                                                "Bridge :17420"
                                            } else {
                                                "Bridge Idle"
                                            },
                                            accentColor = if (liveBridgeState.godotConnected) EmeraldSuccess else ElectricCyan
                                        )
                                        StatusPillBadge(
                                            text = when {
                                                screenAgentEnabled && mediaProjectionActive -> "Screen Eye Live"
                                                screenAgentEnabled -> "Screen Agent On"
                                                else -> "Screen Eye Off"
                                            },
                                            accentColor = if (screenAgentEnabled) EmeraldSuccess else AmberWarning
                                        )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        OutlinedButton(
                                            onClick = onOpenProjectManager,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("home_inspect_project_btn")
                                        ) {
                                            Text("Inspect Files", maxLines = 1)
                                        }
                                        if (capabilities.installedGodotPackage != null) {
                                            Button(
                                                onClick = onLaunchGodotEditor,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = CyanContainer,
                                                    contentColor = ElectricCyan
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("home_launch_godot_btn")
                                            ) {
                                                Icon(
                                                    Icons.AutoMirrored.Filled.OpenInNew,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text("Open Godot", maxLines = 1)
                                            }
                                        } else {
                                            OutlinedButton(
                                                onClick = onOpenScreenAgentSettings,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("home_screen_agent_btn")
                                            ) {
                                                Icon(
                                                    Icons.Default.Extension,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text("Floating & Eye", maxLines = 1)
                                            }
                                        }
                                    }
                                } else {
                                    Text(
                                        text = "No active Godot project selected",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "Create a Godot 4.3 starter or import a project folder via Storage Access Framework.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = onCreateProjectClick,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("home_new_project_btn")
                                        ) {
                                            Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("New Project")
                                        }
                                        OutlinedButton(
                                            onClick = onOpenProjectManager,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("home_open_project_btn")
                                        ) {
                                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Open / Import")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Central Voice Assistant Control + Prominent START VOICE Experience
            item {
                DarkPanelCard(
                    borderColor = ElectricCyan.copy(alpha = 0.45f)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = onStartLiveVoice,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CyanContainer,
                                contentColor = ElectricCyan
                            ),
                            border = BorderStroke(1.5.dp, ElectricCyan.copy(alpha = 0.85f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 54.dp)
                                .testTag("start_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "START VOICE",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                        Text(
                            text = if (voiceState.isListening) "Listening (${settings.voiceLanguageTag})..." else "Speak naturally or tap START VOICE for full-screen voice conversation",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (voiceState.isListening) ElectricCyan else TextSecondary
                        )
                        GlowVoiceButton(
                            isListening = voiceState.isListening,
                            rmsLevel = voiceState.rmsLevel,
                            onClick = onVoiceMicToggle,
                            modifier = Modifier.fillMaxWidth()
                        )
                        val transcriptPreview = voiceState.partialText.ifBlank { voiceState.errorText ?: "Try: \"Create a player character in my Godot project\"" }
                        Text(
                            text = transcriptPreview,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (voiceState.errorText != null) AmberWarning else TextSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Quick Actions Grid (2 rows x 3 compact buttons)
            item {
                Text(
                    text = "Quick Actions",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickActionTile(
                            icon = Icons.Default.CreateNewFolder,
                            label = "New Project",
                            tag = "qa_new_project",
                            onClick = onCreateProjectClick,
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionTile(
                            icon = Icons.Default.FolderOpen,
                            label = "Open Project",
                            tag = "qa_open_project",
                            onClick = onOpenProjectManager,
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionTile(
                            icon = Icons.Default.AddCircleOutline,
                            label = "Full Game",
                            tag = "qa_full_platformer",
                            onClick = { onOpenChatWithCommand("Build a complete 2D platformer with player, enemy, coins, HUD, pause menu, and mobile joystick") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickActionTile(
                            icon = Icons.Default.Visibility,
                            label = "See Screen",
                            tag = "qa_see_screen",
                            onClick = { onOpenChatWithCommand("Look at screen and inspect active app") },
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionTile(
                            icon = Icons.Default.Gamepad,
                            label = "Touch HUD",
                            tag = "qa_touch_hud",
                            onClick = { onOpenChatWithCommand("Add a joystick on the left and jump and attack buttons on the right") },
                            modifier = Modifier.weight(1f)
                        )
                        QuickActionTile(
                            icon = Icons.Default.VerifiedUser,
                            label = "Check Errors",
                            tag = "qa_validate",
                            onClick = { onOpenChatWithCommand("Check my project for errors") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Recent Projects
            if (recentProjects.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Recent Projects",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                        Text(
                            text = "Manage",
                            style = MaterialTheme.typography.labelLarge,
                            color = ElectricCyan,
                            modifier = Modifier
                                .clickable(onClick = onOpenProjectManager)
                                .padding(8.dp)
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(recentProjects.take(5), key = { it.id }) { proj ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (proj.id == activeProject?.id) SlateElevated else SlateCard,
                                border = BorderStroke(
                                    1.dp,
                                    if (proj.id == activeProject?.id) ElectricCyan else SubtleBorder
                                ),
                                modifier = Modifier
                                    .widthIn(min = 180.dp, max = 230.dp)
                                    .clickable { onSelectProject(proj) }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = proj.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "${proj.godotVersion} • ${proj.storageType}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Recent AI Tasks
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent AI Tasks",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = "View All",
                        style = MaterialTheme.typography.labelLarge,
                        color = ElectricCyan,
                        modifier = Modifier
                            .clickable(onClick = onOpenTaskHistory)
                            .padding(8.dp)
                    )
                }
                if (recentTasks.isEmpty()) {
                    DarkPanelCard {
                        Text(
                            text = "No tasks run yet. Tap the mic button or open AI Chat to create scenes, GDScript, or mobile controls.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recentTasks.take(3).forEach { task ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SlateCard,
                                border = BorderStroke(1.dp, SubtleBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = onOpenTaskHistory)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = task.userCommand,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${task.projectName} • ${task.providerUsed}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    StatusPillBadge(
                                        text = task.status,
                                        accentColor = when (task.status) {
                                            "COMPLETED" -> EmeraldSuccess
                                            "FAILED" -> ColorErrorCompat
                                            "WAITING_APPROVAL" -> NeonViolet
                                            else -> AmberWarning
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val ColorErrorCompat = androidx.compose.ui.graphics.Color(0xFFEF4444)

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(82.dp)
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = RoundedCornerShape(14.dp),
        color = SlateCard,
        border = BorderStroke(1.dp, SubtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = ElectricCyan,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
