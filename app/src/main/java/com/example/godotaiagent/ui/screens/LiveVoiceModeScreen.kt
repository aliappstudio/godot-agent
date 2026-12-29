package com.example.godotaiagent.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.godotaiagent.core.database.ProjectEntity
import com.example.godotaiagent.godotintegration.GodotProjectIndex
import com.example.godotaiagent.ui.components.CodePreviewCard
import com.example.godotaiagent.ui.components.StatusPillBadge
import com.example.godotaiagent.voice.LiveVoiceConversationState
import com.example.godotaiagent.voice.VoiceOrbState
import com.example.godotaiagent.voice.VoiceTaskPhase
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.SlateCard
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveVoiceModeScreen(
    liveState: LiveVoiceConversationState,
    activeProject: ProjectEntity?,
    projectIndex: GodotProjectIndex?,
    recentProjects: List<ProjectEntity>,
    onToggleMute: () -> Unit,
    onMicInterruptOrListen: () -> Unit,
    onStopConversation: () -> Unit,
    onBackToProject: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectProject: (ProjectEntity) -> Unit,
    onImportProjectFolder: () -> Unit,
    onUndoLastChange: () -> Unit
) {
    BackHandler {
        onBackToProject()
    }

    var showChangesSheet by remember { mutableStateOf(false) }
    var showProjectSheet by remember { mutableStateOf(false) }

    val smoothAudio by animateFloatAsState(
        targetValue = liveState.audioLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 90),
        label = "voice_audio_level"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "live_voice_orb")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit_angle"
    )
    val phaseWave by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )

    val primaryAccent = when (liveState.orbState) {
        VoiceOrbState.LISTENING -> ElectricCyan
        VoiceOrbState.THINKING -> NeonViolet
        VoiceOrbState.EXECUTING_TASK -> EmeraldSuccess
        VoiceOrbState.SPEAKING -> Color(0xFF38BDF8)
        VoiceOrbState.MUTED -> AmberWarning
        VoiceOrbState.ERROR -> AmberWarning
        VoiceOrbState.IDLE -> ElectricCyan
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF0A1B3B),
                        Color(0xFF050A17),
                        DeepNavy
                    ),
                    radius = 1250f
                )
            )
    ) {
        // Subtle drifting cyan/violet energy particles in background
        ParticleSpaceBackdrop(
            phase = orbitAngle,
            accent = primaryAccent,
            modifier = Modifier.fillMaxSize()
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            val compactHeight = maxHeight < 680.dp

            Column(
                modifier = Modifier
                    .widthIn(max = 620.dp)
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // 1. Top Header with App Emblem + Active Project Pill + Settings
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_godot_ai_logo),
                            contentDescription = "Godot AI Agent",
                            modifier = Modifier.size(34.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "GODOT AI AGENT",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                maxLines = 1
                            )
                            Text(
                                text = liveState.streamingChannelLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MidnightSurface.copy(alpha = 0.88f),
                            border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clickable { showProjectSheet = true }
                                .testTag("voice_active_project_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (activeProject != null) EmeraldSuccess else AmberWarning)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = activeProject?.name ?: "Select Project",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val metaSummary = if (projectIndex != null) {
                                        "${projectIndex.godotVersion} • ${projectIndex.scenes.size}S/${projectIndex.scripts.size}GD"
                                    } else {
                                        activeProject?.godotVersion ?: "Tap to choose folder"
                                    }
                                    Text(
                                        text = metaSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        fontSize = 10.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("voice_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Voice and AI Settings",
                                tint = TextSecondary
                            )
                        }
                    }
                }

                // 2. Central Animated AI Orb (Hero focal element)
                Box(
                    modifier = Modifier
                        .size(if (compactHeight) 200.dp else 250.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onMicInterruptOrListen)
                        .semantics {
                            contentDescription = "Live Voice Orb: ${liveState.orbState.title}. Tap to speak or interrupt."
                        }
                        .testTag("live_voice_orb"),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedVoiceOrbCanvas(
                        orbState = liveState.orbState,
                        audioLevel = smoothAudio,
                        orbitAngle = orbitAngle,
                        pulseScale = pulseScale,
                        accent = primaryAccent,
                        modifier = Modifier.fillMaxSize()
                    )

                    Image(
                        painter = painterResource(R.drawable.ic_godot_ai_logo),
                        contentDescription = null,
                        modifier = Modifier.size(if (compactHeight) 74.dp else 92.dp)
                    )
                }

                // 3. Minimal Status Pill + Concise Spoken Caption + Review Changes CTA
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    StatusPillBadge(
                        text = liveState.taskPhase.label,
                        accentColor = primaryAccent
                    )

                    Text(
                        text = liveState.orbState.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        textAlign = TextAlign.Center
                    )

                    val captionText = when {
                        liveState.orbState == VoiceOrbState.SPEAKING && liveState.assistantUtterance.isNotBlank() ->
                            liveState.assistantUtterance
                        liveState.userTranscript.isNotBlank() -> "\"${liveState.userTranscript}\""
                        else -> liveState.taskDetail
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MidnightSurface.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, SubtleBorder.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = captionText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }

                    AnimatedVisibility(visible = liveState.reviewChanges != null) {
                        val rev = liveState.reviewChanges
                        if (rev != null) {
                            OutlinedButton(
                                onClick = { showChangesSheet = true },
                                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = EmeraldSuccess),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("review_changes_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Review Changes (${rev.modifiedFiles.size})")
                            }
                        }
                    }
                }

                // 4. Audio-Reactive Fluid Waveform
                AudioReactiveWaveformCanvas(
                    orbState = liveState.orbState,
                    audioLevel = smoothAudio,
                    phaseWave = phaseWave,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                )

                // 5. Bottom Control Bar (Mute | Glowing Mic/Interrupt | Stop | Back to Project)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Mute / Unmute
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(
                                shape = CircleShape,
                                color = if (liveState.isMuted) AmberWarning.copy(alpha = 0.2f) else MidnightSurface,
                                border = BorderStroke(
                                    1.5.dp,
                                    if (liveState.isMuted) AmberWarning else SubtleBorder
                                ),
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onToggleMute)
                                    .testTag("live_voice_mute_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (liveState.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                        contentDescription = if (liveState.isMuted) "Unmute microphone" else "Mute microphone",
                                        tint = if (liveState.isMuted) AmberWarning else TextPrimary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (liveState.isMuted) "Muted" else "Mute",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (liveState.isMuted) AmberWarning else TextSecondary
                            )
                        }

                        // Central Glowing Mic / Interrupt Button
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .shadow(
                                    elevation = 18.dp,
                                    shape = CircleShape,
                                    ambientColor = primaryAccent,
                                    spotColor = NeonViolet
                                )
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(ElectricCyan, NeonViolet)
                                    )
                                )
                                .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                                .clickable(onClick = onMicInterruptOrListen)
                                .testTag("live_voice_mic_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Speak or tap to interrupt AI",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp)
                            )
                        }

                        // Stop Conversation
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(
                                shape = CircleShape,
                                color = MidnightSurface,
                                border = BorderStroke(1.5.dp, Color(0xFFEF4444).copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onStopConversation)
                                    .testTag("live_voice_stop_button")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = "Stop conversation",
                                        tint = Color(0xFFEF4444),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Stop",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onBackToProject,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = MidnightSurface.copy(alpha = 0.7f),
                            contentColor = TextPrimary
                        ),
                        modifier = Modifier
                            .widthIn(min = 210.dp)
                            .heightIn(min = 48.dp)
                            .testTag("live_voice_back_to_project_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Home,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Back to Project", fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    // Modal Bottom Sheet: Review Changes + Undo
    val reviewChanges = liveState.reviewChanges
    if (showChangesSheet && reviewChanges != null) {
        val rev = reviewChanges
        ModalBottomSheet(
            onDismissRequest = { showChangesSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SlateCard,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Modified Project Files",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary
                    )
                    StatusPillBadge(
                        text = rev.verificationStatus,
                        accentColor = if (rev.verificationStatus.contains("PASSED")) EmeraldSuccess else AmberWarning
                    )
                }

                Text(
                    text = rev.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )

                rev.modifiedFiles.forEach { filePath ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MidnightSurface, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "res://$filePath",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary
                        )
                    }
                }

                if (rev.codePreview.isNotBlank()) {
                    CodePreviewCard(
                        filePath = rev.codePreviewPath,
                        code = rev.codePreview,
                        modifier = Modifier.heightIn(max = 220.dp)
                    )
                }

                Text(
                    text = "Static verification completed; live Godot runtime testing on device is still pending.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AmberWarning
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (rev.canUndo) {
                        OutlinedButton(
                            onClick = {
                                showChangesSheet = false
                                onUndoLastChange()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("voice_review_undo_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Undo Change")
                        }
                    }
                    Button(
                        onClick = { showChangesSheet = false },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanContainer,
                            contentColor = ElectricCyan
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Done")
                    }
                }
            }
        }
    }

    // Modal Bottom Sheet: Switch Project or Select Godot Folder
    if (showProjectSheet) {
        ModalBottomSheet(
            onDismissRequest = { showProjectSheet = false },
            containerColor = SlateCard,
            contentColor = TextPrimary
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Active Godot Project",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary
                    )
                    Button(
                        onClick = {
                            showProjectSheet = false
                            onImportProjectFolder()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyanContainer,
                            contentColor = ElectricCyan
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("voice_select_folder_btn")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Select Folder")
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(recentProjects, key = { it.id }) { proj ->
                        val isSelected = proj.id == activeProject?.id
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MidnightSurface,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) ElectricCyan else SubtleBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectProject(proj)
                                    showProjectSheet = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = proj.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary
                                    )
                                    Text(
                                        text = "${proj.godotVersion} • ${proj.storageType}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary
                                    )
                                }
                                if (isSelected) {
                                    StatusPillBadge(text = "Active", accentColor = EmeraldSuccess)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ParticleSpaceBackdrop(
    phase: Float,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val rad = phase * (PI / 180.0)
        for (i in 0 until 24) {
            val baseX = ((i * 137.5) % 100.0) / 100.0
            val baseY = ((i * 73.1) % 100.0) / 100.0
            val driftX = (cos(rad + i) * 14f).toFloat()
            val driftY = (sin(rad * 0.8 + i) * 18f).toFloat()
            val radius = if (i % 3 == 0) 2.8f else 1.6f
            val color = if (i % 2 == 0) accent.copy(alpha = 0.28f) else NeonViolet.copy(alpha = 0.24f)
            drawCircle(
                color = color,
                radius = radius,
                center = Offset(
                    x = (baseX * size.width).toFloat() + driftX,
                    y = (baseY * size.height).toFloat() + driftY
                )
            )
        }
    }
}

@Composable
private fun AnimatedVoiceOrbCanvas(
    orbState: VoiceOrbState,
    audioLevel: Float,
    orbitAngle: Float,
    pulseScale: Float,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxR = size.minDimension / 2f
        val energy = when (orbState) {
            VoiceOrbState.LISTENING -> 0.82f + audioLevel * 0.25f
            VoiceOrbState.SPEAKING -> 0.85f + (pulseScale - 0.94f) * 2.2f
            VoiceOrbState.THINKING, VoiceOrbState.EXECUTING_TASK -> 0.78f * pulseScale
            VoiceOrbState.MUTED -> 0.65f
            else -> 0.74f * pulseScale
        }

        // Soft outer atmospheric bloom
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = 0.34f),
                    NeonViolet.copy(alpha = 0.16f),
                    Color.Transparent
                ),
                center = center,
                radius = maxR
            ),
            radius = maxR,
            center = center
        )

        // Concentric state-reactive energy halo rings
        val innerR = maxR * 0.56f * (0.94f + audioLevel * 0.18f)
        val midR = maxR * 0.72f * energy.coerceIn(0.62f, 0.94f)

        drawCircle(
            brush = Brush.sweepGradient(
                listOf(ElectricCyan, NeonViolet, Color(0xFF38BDF8), ElectricCyan),
                center = center
            ),
            radius = innerR,
            center = center,
            style = Stroke(width = 6.dp.toPx())
        )

        if (orbState == VoiceOrbState.THINKING || orbState == VoiceOrbState.EXECUTING_TASK) {
            rotate(degrees = orbitAngle, pivot = center) {
                drawOval(
                    color = ElectricCyan.copy(alpha = 0.55f),
                    topLeft = Offset(center.x - midR, center.y - midR * 0.48f),
                    size = Size(midR * 2f, midR * 0.96f),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
            rotate(degrees = -orbitAngle * 1.3f, pivot = center) {
                drawOval(
                    color = NeonViolet.copy(alpha = 0.65f),
                    topLeft = Offset(center.x - midR * 0.92f, center.y - midR * 0.42f),
                    size = Size(midR * 1.84f, midR * 0.84f),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
        } else {
            drawCircle(
                color = accent.copy(alpha = 0.35f + audioLevel * 0.35f),
                radius = midR,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
            if (orbState == VoiceOrbState.LISTENING || orbState == VoiceOrbState.SPEAKING) {
                drawCircle(
                    color = NeonViolet.copy(alpha = 0.22f + audioLevel * 0.35f),
                    radius = maxR * (0.84f + audioLevel * 0.12f).coerceAtMost(0.98f),
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
        }

        // Inner dark core backing
        drawCircle(
            brush = Brush.radialGradient(
                listOf(
                    Color(0xFF0B2248),
                    Color(0xFF071329)
                ),
                center = center,
                radius = innerR * 0.92f
            ),
            radius = innerR * 0.92f,
            center = center
        )
    }
}

@Composable
private fun AudioReactiveWaveformCanvas(
    orbState: VoiceOrbState,
    audioLevel: Float,
    phaseWave: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val bars = 34
        val barWidth = (size.width / (bars * 1.75f)).coerceIn(4f, 10f)
        val totalSpan = bars * barWidth + (bars - 1) * (barWidth * 0.72f)
        val startX = (size.width - totalSpan) / 2f
        val midY = size.height / 2f

        val intensity = when (orbState) {
            VoiceOrbState.LISTENING -> (0.28f + audioLevel * 0.95f).coerceIn(0.22f, 1f)
            VoiceOrbState.SPEAKING -> 0.68f
            VoiceOrbState.THINKING, VoiceOrbState.EXECUTING_TASK -> 0.42f
            VoiceOrbState.MUTED -> 0.08f
            else -> 0.16f
        }

        for (i in 0 until bars) {
            val normPos = (i.toFloat() / (bars - 1)) // 0..1
            val centerWeight = 1f - kotlin.math.abs(normPos - 0.5f) * 1.65f
            val wave = kotlin.math.abs(sin(phaseWave + i * 0.52f))
            val barH = (size.height * 0.14f) +
                (size.height * 0.78f * intensity * centerWeight.coerceAtLeast(0.18f) * (0.35f + 0.65f * wave))

            val barColor = if (normPos < 0.5f) {
                ElectricCyan.copy(alpha = 0.78f + normPos * 0.22f)
            } else {
                NeonViolet.copy(alpha = 0.75f + (1f - normPos) * 0.25f)
            }

            val x = startX + i * (barWidth * 1.72f)
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, midY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
