package com.example.godotaiagent.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.godotaiagent.core.database.ChatMessageEntity
import com.example.godotaiagent.core.database.ProjectEntity
import com.example.godotaiagent.godotintegration.GodotFileEntry
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.godotintegration.ProjectValidationReport
import com.example.godotaiagent.godotintegration.ValidationSeverity
import com.example.godotaiagent.settings.AppSettingsState
import com.example.godotaiagent.taskengine.AgentLiveState
import com.example.godotaiagent.taskengine.AgentStage
import com.example.godotaiagent.ui.components.CodePreviewCard
import com.example.godotaiagent.ui.components.DarkPanelCard
import com.example.godotaiagent.ui.components.GodotAiTopBar
import com.example.godotaiagent.ui.components.LiveWaveformBars
import com.example.godotaiagent.ui.components.StatusPillBadge
import com.example.godotaiagent.voice.VoiceSessionState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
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

@Composable
fun AiChatScreen(
    settings: AppSettingsState,
    activeProject: ProjectEntity?,
    messages: List<ChatMessageEntity>,
    voiceState: VoiceSessionState,
    agentState: AgentLiveState,
    prefillCommand: String?,
    onClearPrefill: () -> Unit,
    onSendCommand: (String) -> Unit,
    onMicClick: (onTranscribed: (String) -> Unit) -> Unit,
    onStopMic: () -> Unit,
    onApproveTask: (String) -> Unit,
    onRejectTask: (String) -> Unit,
    onStopAutonomous: () -> Unit = {}
) {
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(prefillCommand) {
        if (!prefillCommand.isNullOrBlank()) {
            inputText = prefillCommand
            onClearPrefill()
        }
    }

    LaunchedEffect(voiceState.finalText) {
        if (voiceState.finalText.isNotBlank()) {
            inputText = voiceState.finalText
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "AI Agent Workspace",
            subtitle = "${activeProject?.name ?: "No project selected"} • ${settings.aiMode.label}"
        )

        // Live Task Progress Banner when active
        if (agentState.stage != AgentStage.IDLE) {
            Surface(
                color = MidnightSurface,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = agentState.stage.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = ElectricCyan
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = agentState.activeProviderLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                            if (agentState.autonomousRunning) {
                                TextButton(
                                    onClick = onStopAutonomous,
                                    modifier = Modifier.testTag("stop_autonomous_btn")
                                ) {
                                    Text("Stop", color = CrimsonError)
                                }
                            }
                        }
                    }
                    Text(
                        text = agentState.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 2
                    )
                    if (agentState.stage in listOf(
                            AgentStage.UNDERSTANDING,
                            AgentStage.OBSERVING_SCREEN,
                            AgentStage.ANALYZING_PROJECT,
                            AgentStage.PLANNING,
                            AgentStage.VALIDATING_PLAN,
                            AgentStage.EXECUTING,
                            AgentStage.VERIFYING
                        )
                    ) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = ElectricCyan,
                            trackColor = SlateElevated
                        )
                    }
                }
            }
        }

        // Chat History
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    DarkPanelCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Godot AI Agent Ready",
                                style = MaterialTheme.typography.titleMedium,
                                color = ElectricCyan
                            )
                            Text(
                                text = "Speak or type a development request. Every file change is planned, validated against your Godot version, backed up, and verified.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary
                            )
                            Text(
                                text = "Try:\n• \"Add a CharacterBody2D player\"\n• \"Add a joystick on the left and jump and attack buttons on the right\"\n• \"Check my project for errors\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary
                            )
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                val isUser = msg.role == "USER"
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
                ) {
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (isUser) 16.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 16.dp
                        ),
                        color = if (isUser) CyanContainer else SlateCard,
                        border = BorderStroke(
                            1.dp,
                            if (isUser) ElectricCyan.copy(alpha = 0.5f) else SubtleBorder
                        ),
                        modifier = Modifier.fillMaxWidth(if (isUser) 0.84f else 0.95f)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!isUser && !msg.providerLabel.isNullOrBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = msg.providerLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ElectricCyan
                                    )
                                    msg.verificationBadge?.let { badge ->
                                        StatusPillBadge(
                                            text = badge,
                                            accentColor = if (badge.contains("error", true)) AmberWarning else EmeraldSuccess
                                        )
                                    }
                                }
                            }

                            Text(
                                text = msg.content,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary
                            )

                            if (!msg.codeSnippet.isNullOrBlank()) {
                                CodePreviewCard(
                                    filePath = msg.codeFilePath,
                                    code = msg.codeSnippet
                                )
                            }

                            if (msg.requiresApproval && !msg.approvalResolved && msg.taskId != null) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Button(
                                        onClick = { onApproveTask(msg.taskId) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = EmeraldSuccess,
                                            contentColor = DeepNavy
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("approve_task_${msg.taskId}")
                                    ) {
                                        Text("Approve & Apply")
                                    }
                                    OutlinedButton(
                                        onClick = { onRejectTask(msg.taskId) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("reject_task_${msg.taskId}")
                                    ) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Voice Waveform Banner while listening
        if (voiceState.isListening) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MidnightSurface)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatusPillBadge(text = "Listening", accentColor = ElectricCyan)
                LiveWaveformBars(
                    active = true,
                    rmsLevel = voiceState.rmsLevel,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onStopMic) {
                    Text("Stop", color = CrimsonError)
                }
            }
        }

        // Input Composer (allows voice transcription correction before sending!)
        Surface(
            color = MidnightSurface,
            border = BorderStroke(1.dp, SubtleBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = {
                        if (voiceState.isListening) {
                            onStopMic()
                        } else {
                            onMicClick { recognized -> inputText = recognized }
                        }
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (voiceState.isListening) NeonViolet else SlateCard)
                        .testTag("chat_mic_button")
                ) {
                    Icon(
                        imageVector = if (voiceState.isListening) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = if (voiceState.isListening) "Stop listening" else "Voice input",
                        tint = if (voiceState.isListening) Color.White else ElectricCyan
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Type or dictate Godot task...", maxLines = 1) },
                    maxLines = 3,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chat_command_input")
                )

                IconButton(
                    onClick = {
                        val trimmed = inputText.trim()
                        if (trimmed.isNotEmpty()) {
                            inputText = ""
                            onSendCommand(trimmed)
                        }
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ElectricCyan)
                        .testTag("chat_send_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Execute command",
                        tint = DeepNavy
                    )
                }
            }
        }
    }
}

@Composable
fun ProjectManagerScreen(
    projects: List<ProjectEntity>,
    activeProject: ProjectEntity?,
    projectFiles: List<GodotFileEntry>,
    validationReport: ProjectValidationReport?,
    openedFilePreview: Pair<String, String>?,
    onCreateProject: (String, GodotTemplateType) -> Unit,
    onImportSafUri: (android.net.Uri) -> Unit,
    onSelectProject: (ProjectEntity) -> Unit,
    onRenameProject: (ProjectEntity, String) -> Unit,
    onValidateProject: (ProjectEntity) -> Unit,
    onInstallBridgePlugin: (ProjectEntity) -> Unit,
    onCreateBackup: (ProjectEntity) -> Unit,
    onDeleteProject: (ProjectEntity) -> Unit,
    onOpenFile: (ProjectEntity, String) -> Unit,
    onCloseFilePreview: () -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ProjectEntity?>(null) }

    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onImportSafUri(uri)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "Project Manager",
            subtitle = "Godot 4.x / 3.x & SAF Scoped Storage",
            actions = {
                IconButton(
                    onClick = { safFolderLauncher.launch(null) },
                    modifier = Modifier.testTag("pm_import_saf_button")
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = "Import SAF folder", tint = ElectricCyan)
                }
                IconButton(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.testTag("pm_create_project_button")
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "Create new project", tint = ElectricCyan)
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { showCreateDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pm_new_btn")
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create Project")
                    }
                    OutlinedButton(
                        onClick = { safFolderLauncher.launch(null) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pm_import_btn")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import SAF")
                    }
                }
            }

            if (projects.isEmpty()) {
                item {
                    DarkPanelCard {
                        Text(
                            text = "No projects yet. Create a Godot 4.3 template project in app storage or import an existing Godot folder via Android Storage Access Framework.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                item {
                    Text(
                        text = "Projects (${projects.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }
                items(projects, key = { it.id }) { proj ->
                    val isSelected = proj.id == activeProject?.id
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) SlateElevated else SlateCard,
                        border = BorderStroke(1.dp, if (isSelected) ElectricCyan else SubtleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectProject(proj) }
                            .testTag("project_card_${proj.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = proj.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isSelected) {
                                        StatusPillBadge("Active", ElectricCyan)
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "${proj.godotVersion} • ${proj.storageType} • Main: ${proj.mainScene}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = proj.lastValidationSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (proj.errorCount > 0) AmberWarning else EmeraldSuccess
                                )
                            }
                            IconButton(onClick = { renameTarget = proj }) {
                                Icon(Icons.Default.Edit, contentDescription = "Rename project", tint = TextSecondary)
                            }
                            IconButton(onClick = { onDeleteProject(proj) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "Remove from list", tint = TextSecondary)
                            }
                        }
                    }
                }
            }

            // Active Project Details, Validation & File Explorer
            if (activeProject != null) {
                item {
                    DarkPanelCard(borderColor = ElectricCyan.copy(alpha = 0.35f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "Active Project Tools — ${activeProject.name}",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onValidateProject(activeProject) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("pm_validate_btn")
                                ) {
                                    Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Validate", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { onCreateBackup(activeProject) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("pm_backup_btn")
                                ) {
                                    Icon(Icons.Default.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Backup", maxLines = 1)
                                }
                            }
                            OutlinedButton(
                                onClick = { onInstallBridgePlugin(activeProject) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("pm_install_plugin_btn")
                            ) {
                                Icon(Icons.Default.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Install Godot Editor Bridge Plugin (res://addons/)")
                            }

                            validationReport?.let { report ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MidnightSurface,
                                    border = BorderStroke(1.dp, SubtleBorder)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = report.statusLabel,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (report.errorCount > 0) AmberWarning else EmeraldSuccess
                                        )
                                        Text(
                                            text = "Scenes: ${report.sceneCount} • Scripts: ${report.scriptCount} • Assets: ${report.assetCount}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextSecondary
                                        )
                                        report.issues.take(6).forEach { issue ->
                                            Text(
                                                text = "• [${issue.severity}] ${issue.filePath}: ${issue.message}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = when (issue.severity) {
                                                    ValidationSeverity.ERROR -> CrimsonError
                                                    ValidationSeverity.WARNING -> AmberWarning
                                                    ValidationSeverity.INFO -> TextSecondary
                                                }
                                            )
                                        }
                                        Text(
                                            text = report.runtimeTestNotice,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = "Project Files (${projectFiles.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                }

                items(projectFiles, key = { it.relativePath }) { entry ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = SlateCard,
                        border = BorderStroke(1.dp, SubtleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !entry.isDirectory) {
                                onOpenFile(activeProject, entry.relativePath)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (entry.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                                contentDescription = null,
                                tint = if (entry.isDirectory) ElectricCyan else TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = entry.resPath,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!entry.isDirectory) {
                                Text(
                                    text = "${entry.sizeBytes} B",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateProjectDialog(
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, template ->
                showCreateDialog = false
                onCreateProject(name, template)
            }
        )
    }

    renameTarget?.let { target ->
        var newName by remember(target) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = SlateCard,
            title = { Text("Rename Godot Project", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameProject(target, newName)
                    renameTarget = null
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    openedFilePreview?.let { (path, content) ->
        AlertDialog(
            onDismissRequest = onCloseFilePreview,
            containerColor = SlateCard,
            title = { Text("res://$path", style = MaterialTheme.typography.titleMedium, color = ElectricCyan) },
            text = {
                Box(modifier = Modifier.heightIn(max = 360.dp)) {
                    CodePreviewCard(filePath = "res://$path", code = content)
                }
            },
            confirmButton = {
                TextButton(onClick = onCloseFilePreview) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
fun CreateProjectDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, GodotTemplateType) -> Unit
) {
    var name by remember { mutableStateOf("Platformer Quest") }
    var selectedTemplate by remember { mutableStateOf(GodotTemplateType.PLATFORMER_2D) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SlateCard,
        title = { Text("New Godot 4.3 Project", color = TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_project_name_input")
                )
                Text(
                    text = "Template",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
                GodotTemplateType.entries.forEach { tpl ->
                    val chosen = tpl == selectedTemplate
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (chosen) CyanContainer else MidnightSurface,
                        border = BorderStroke(1.dp, if (chosen) ElectricCyan else SubtleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedTemplate = tpl }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tpl.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text(tpl.subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            if (chosen) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, selectedTemplate) },
                modifier = Modifier.testTag("create_project_confirm_btn")
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
