package com.example.godotaiagent.ui.screens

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
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.godotaiagent.core.DeviceCapabilities
import com.example.godotaiagent.core.database.TaskHistoryEntity
import com.example.godotaiagent.ui.components.CodePreviewCard
import com.example.godotaiagent.ui.components.DarkPanelCard
import com.example.godotaiagent.ui.components.GodotAiTopBar
import com.example.godotaiagent.ui.components.StatusPillBadge
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.SlateCard
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

// Screen 9 — Task History
@Composable
fun TaskHistoryScreen(
    tasks: List<TaskHistoryEntity>,
    onBack: () -> Unit,
    onRestoreBackup: (TaskHistoryEntity) -> Unit,
    onApproveTask: (String) -> Unit,
    onRejectTask: (String) -> Unit
) {
    var filter by remember { mutableStateOf("ALL") }
    var expandedId by remember { mutableStateOf<String?>(null) }

    val filtered = remember(tasks, filter) {
        when (filter) {
            "COMPLETED" -> tasks.filter { it.status == "COMPLETED" || it.status == "PARTIALLY_COMPLETED" }
            "PENDING" -> tasks.filter { it.status == "WAITING_APPROVAL" || it.status == "IN_PROGRESS" }
            "FAILED" -> tasks.filter { it.status == "FAILED" }
            else -> tasks
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "Task History",
            subtitle = "Execution Plans, Verification & Backups",
            onBack = onBack
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("ALL" to "All", "COMPLETED" to "Completed", "PENDING" to "Pending", "FAILED" to "Failed").forEach { (key, label) ->
                FilterChip(
                    selected = filter == key,
                    onClick = { filter = key },
                    label = { Text(label) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (filtered.isEmpty()) {
                item {
                    DarkPanelCard {
                        Text(
                            text = "No tasks match the selected filter.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            } else {
                items(filtered, key = { it.id }) { task ->
                    val expanded = expandedId == task.id
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SlateCard,
                        border = BorderStroke(1.dp, SubtleBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedId = if (expanded) null else task.id }
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = task.id,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan
                                )
                                StatusPillBadge(
                                    text = if (task.isRestored) "RESTORED" else task.status,
                                    accentColor = when {
                                        task.isRestored -> NeonViolet
                                        task.status == "COMPLETED" -> EmeraldSuccess
                                        task.status == "FAILED" -> CrimsonError
                                        task.status == "WAITING_APPROVAL" -> NeonViolet
                                        else -> AmberWarning
                                    }
                                )
                            }

                            Text(
                                text = task.userCommand,
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary
                            )
                            Text(
                                text = "${task.projectName} • ${task.providerUsed} • Verify: ${task.verificationStatus}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )

                            if (expanded) {
                                Text(
                                    text = "Plan: ${task.planSummary}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary
                                )
                                if (task.modifiedFiles.isNotBlank()) {
                                    Text(
                                        text = "Modified Files: ${task.modifiedFiles}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ElectricCyan
                                    )
                                }
                                Text(
                                    text = task.resultSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                if (task.errorDetails.isNotBlank()) {
                                    Text(
                                        text = "Error: ${task.errorDetails}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CrimsonError
                                    )
                                }
                                if (task.codePreview.isNotBlank()) {
                                    CodePreviewCard(
                                        filePath = task.modifiedFiles.substringBefore(",").trim().ifBlank { null },
                                        code = task.codePreview
                                    )
                                }

                                if (task.status == "WAITING_APPROVAL") {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { onApproveTask(task.id) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Approve")
                                        }
                                        OutlinedButton(
                                            onClick = { onRejectTask(task.id) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Reject")
                                        }
                                    }
                                } else if (!task.backupId.isNullOrBlank() && !task.isRestored) {
                                    OutlinedButton(
                                        onClick = { onRestoreBackup(task) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("restore_task_${task.id}")
                                    ) {
                                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Undo / Restore Backup Snapshot")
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

// Screen 10 — About and Help
@Composable
fun AboutAndHelpScreen(
    capabilities: DeviceCapabilities,
    onBack: () -> Unit,
    onClearHistory: () -> Unit,
    onClearSecretsAndBackups: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        GodotAiTopBar(
            title = "About, Help & Privacy",
            subtitle = "Godot AI Agent v1.0",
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
                        Text("Godot AI Agent", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                        Text(
                            text = "Native Kotlin + Jetpack Compose AI assistant for creating, editing, validating, and managing Godot projects directly on Android.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                        Text(
                            text = "Supported Godot Versions: Godot 4.0 – 4.4+ (primary .tscn format=3, config_version=5, GDScript 2.0) and Godot 3.x detection & compatibility checks.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ElectricCyan
                        )
                        Text(
                            text = "Installed Godot App: ${capabilities.installedGodotLabel ?: "Not detected on device"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Godot Editor Integration Reality", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            text = "Android isolates each app's private memory and UI. Having overlay permission does NOT let Godot AI Agent click inside or inspect the official Godot Android Editor's private memory directly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Text(
                            text = "Instead, Godot AI Agent operates directly on your project files (via Storage Access Framework or app workspace) with automatic backups, static validation, and an optional companion EditorPlugin (res://addons/godot_ai_agent_bridge/) that tells Godot Editor to scan & reload modified files.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Permissions & Privacy Policy", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            text = "• Microphone (RECORD_AUDIO): Used strictly when you tap the mic button. No hidden background recording.\n" +
                                "• Display Over Other Apps (SYSTEM_ALERT_WINDOW): Optional, used only for the compact ~40dp floating logo and mini-window.\n" +
                                "• Storage Access Framework: Grants access solely to the Godot project folder or model file you choose.\n" +
                                "• API Keys: Encrypted at rest with Android Keystore AES-256-GCM and never logged.\n" +
                                "• Cloud Consent: Project context is only sent to your chosen Cloud AI provider after you explicitly enable consent.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            item {
                DarkPanelCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Data Deletion Controls", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        OutlinedButton(
                            onClick = onClearHistory,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("clear_history_btn")
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clear Chat & Task History")
                        }
                        OutlinedButton(
                            onClick = onClearSecretsAndBackups,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonError),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("clear_keys_backups_btn")
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Wipe Stored API Keys & Backups")
                        }
                    }
                }
            }
        }
    }
}
