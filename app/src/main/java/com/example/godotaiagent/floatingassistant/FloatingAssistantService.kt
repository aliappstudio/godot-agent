package com.example.godotaiagent.floatingassistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.MainActivity
import com.example.R
import com.example.godotaiagent.GodotAiAgentApp
import com.example.godotaiagent.core.database.ProjectEntity
import com.example.godotaiagent.screenagent.GodotScreenAgentService
import com.example.godotaiagent.screenagent.MediaProjectionHolder
import com.example.godotaiagent.settings.FloatingEdgeSnap
import com.example.godotaiagent.taskengine.AgentStage
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.GodotAiAgentTheme
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.SlateCard
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class FloatingAssistantService : Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    companion object {
        const val ACTION_STOP = "com.example.godotaiagent.ACTION_STOP_FLOATING"
        private const val NOTIFICATION_ID = 4041

        fun start(context: Context) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, FloatingAssistantService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingAssistantService::class.java))
        }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private lateinit var windowManager: WindowManager
    private var overlayView: ComposeView? = null
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var isExpandedState = mutableStateOf(false)
    private var activeTaskJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        createNotificationChannel()
        startForegroundSafely()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val initialX = (resources.displayMetrics.widthPixels - (56 * density)).roundToInt()
        val initialY = (resources.displayMetrics.heightPixels * 0.35f).roundToInt()

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        val container = (application as GodotAiAgentApp).container

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(this@FloatingAssistantService)
            setViewTreeViewModelStoreOwner(this@FloatingAssistantService)
            setViewTreeSavedStateRegistryOwner(this@FloatingAssistantService)
            setContent {
                GodotAiAgentTheme {
                    val settings by container.settingsRepository.settingsFlow.collectAsState(initial = null)
                    val voiceState by container.voiceManager.state.collectAsState()
                    val agentState by container.agentEngine.liveState.collectAsState()
                    val bridgeState by container.liveBridgeServer.state.collectAsState()
                    val screenAgent by GodotScreenAgentService.instance.collectAsState()
                    val projects by container.projectRepository.projectsFlow.collectAsState(initial = emptyList())
                    val activeProject = projects.firstOrNull { it.id == settings?.activeProjectId }
                        ?: projects.firstOrNull()

                    val iconSize = (settings?.floatingIconSizeDp ?: 40).dp
                    val expanded by isExpandedState

                    FloatingAssistantOverlayContent(
                        expanded = expanded,
                        iconSizeDp = iconSize.value.toInt(),
                        isListening = voiceState.isListening,
                        rmsLevel = voiceState.rmsLevel,
                        partialSpeech = voiceState.partialText,
                        agentStage = agentState.stage,
                        agentDetail = agentState.detail,
                        autonomousRunning = agentState.autonomousRunning,
                        godotConnected = bridgeState.godotConnected,
                        screenAgentEnabled = screenAgent != null,
                        projectName = activeProject?.name ?: "Neon Platformer",
                        onToggleExpand = {
                            val next = !expanded
                            isExpandedState.value = next
                            updateFocusable(next)
                            if (next && settings?.floatingAutoListen == true && !voiceState.isListening) {
                                startVoiceCapture(
                                    container = container,
                                    lang = settings?.voiceLanguageTag ?: "en-US",
                                    activeProject = activeProject
                                )
                            }
                        },
                        onDrag = { dx, dy ->
                            val lp = this@FloatingAssistantService.layoutParams
                            lp.x += dx.roundToInt()
                            lp.y += dy.roundToInt()
                            runCatching { windowManager.updateViewLayout(this, lp) }
                        },
                        onDragEnd = {
                            snapToEdge(settings?.floatingEdgeSnap ?: FloatingEdgeSnap.AUTO)
                        },
                        onMicClick = {
                            if (voiceState.isListening) {
                                container.voiceManager.stopListening()
                            } else {
                                startVoiceCapture(
                                    container = container,
                                    lang = settings?.voiceLanguageTag ?: "en-US",
                                    activeProject = activeProject
                                )
                            }
                        },
                        onSubmitText = { cmd ->
                            executeCommand(container, cmd, activeProject)
                        },
                        onCancel = {
                            container.voiceManager.cancelListening()
                            container.agentEngine.stopAutonomousLoop()
                            activeTaskJob?.cancel()
                            isExpandedState.value = false
                            updateFocusable(false)
                        },
                        onOpenFullApp = {
                            val launch = Intent(this@FloatingAssistantService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                            startActivity(launch)
                            isExpandedState.value = false
                            updateFocusable(false)
                        }
                    )
                }
            }
        }

        overlayView = composeView
        windowManager.addView(composeView, layoutParams)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startForegroundSafely() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMic = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            var fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (hasMic) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (MediaProjectionHolder.isActive.value) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val channelId = getString(R.string.floating_notification_channel_id)
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingAssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_godot_ai_logo)
            .setContentTitle(getString(R.string.floating_notification_title))
            .setContentText(getString(R.string.floating_notification_text))
            .setContentIntent(openIntent)
            .addAction(0, "Hide", stopIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                getString(R.string.floating_notification_channel_id),
                getString(R.string.floating_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateFocusable(expanded: Boolean) {
        val view = overlayView ?: return
        layoutParams.flags = if (expanded) {
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        runCatching { windowManager.updateViewLayout(view, layoutParams) }
    }

    private fun snapToEdge(snap: FloatingEdgeSnap) {
        val view = overlayView ?: return
        val screenW = resources.displayMetrics.widthPixels
        val margin = (8 * resources.displayMetrics.density).roundToInt()
        val viewW = view.width.coerceAtLeast(100)
        val targetX = when (snap) {
            FloatingEdgeSnap.LEFT -> margin
            FloatingEdgeSnap.RIGHT -> (screenW - viewW - margin).coerceAtLeast(margin)
            FloatingEdgeSnap.AUTO -> {
                if (layoutParams.x + viewW / 2 < screenW / 2) margin
                else (screenW - viewW - margin).coerceAtLeast(margin)
            }
        }
        layoutParams.x = targetX
        layoutParams.y = layoutParams.y.coerceIn(margin, (resources.displayMetrics.heightPixels - viewW - margin).coerceAtLeast(margin))
        runCatching { windowManager.updateViewLayout(view, layoutParams) }
    }

    private fun startVoiceCapture(
        container: com.example.godotaiagent.core.AppContainer,
        lang: String,
        activeProject: ProjectEntity?
    ) {
        container.agentEngine.updateListeningState(true)
        container.voiceManager.startListening(lang) { recognized ->
            executeCommand(container, recognized, activeProject)
        }
    }

    private fun executeCommand(
        container: com.example.godotaiagent.core.AppContainer,
        command: String,
        activeProject: ProjectEntity?
    ) {
        if (command.isBlank()) return
        activeTaskJob?.cancel()
        activeTaskJob = serviceScope.launch {
            val settings = container.settingsRepository.settingsFlow.first()
            val result = container.agentEngine.processCommand(command, activeProject, settings)
            if (settings.ttsEnabled) {
                val spoken = if (result.status == "COMPLETED") {
                    "Done. ${result.planSummary}"
                } else {
                    result.resultSummary
                }
                container.voiceManager.speak(spoken, settings.voiceLanguageTag, settings.ttsSpeed)
            }
        }
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

@Composable
private fun FloatingAssistantOverlayContent(
    expanded: Boolean,
    iconSizeDp: Int,
    isListening: Boolean,
    rmsLevel: Float,
    partialSpeech: String,
    agentStage: AgentStage,
    agentDetail: String,
    autonomousRunning: Boolean,
    godotConnected: Boolean,
    screenAgentEnabled: Boolean,
    projectName: String,
    onToggleExpand: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onMicClick: () -> Unit,
    onSubmitText: (String) -> Unit,
    onCancel: () -> Unit,
    onOpenFullApp: () -> Unit
) {
    if (!expanded) {
        // Compact ~40dp circular Godot AI floating badge with subtle cyan glow border
        Box(
            modifier = Modifier
                .size(iconSizeDp.dp)
                .shadow(6.dp, CircleShape, ambientColor = ElectricCyan, spotColor = ElectricCyan)
                .clip(CircleShape)
                .background(DeepNavy.copy(alpha = 0.92f))
                .border(
                    width = 1.5.dp,
                    color = when {
                        isListening || autonomousRunning -> NeonViolet
                        godotConnected -> EmeraldSuccess
                        else -> ElectricCyan
                    },
                    shape = CircleShape
                )
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragEnd = { onDragEnd() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.x, dragAmount.y)
                        }
                    )
                }
                .clickable(onClick = onToggleExpand),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_godot_ai_logo),
                contentDescription = "Open Godot AI Mini Assistant",
                modifier = Modifier.size((iconSizeDp - 4).dp)
            )
        }
    } else {
        // Compact Mini Floating Window (~292dp wide, never covers editor)
        var textInput by remember { mutableStateOf("") }
        Surface(
            modifier = Modifier
                .width(292.dp)
                .animateContentSize(),
            shape = RoundedCornerShape(18.dp),
            color = MidnightSurface.copy(alpha = 0.97f),
            tonalElevation = 8.dp,
            shadowElevation = 10.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, SubtleBorder)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Header: small AI logo, project tag, open full app, close
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragEnd = { onDragEnd() },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    onDrag(dragAmount.x, dragAmount.y)
                                }
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_godot_ai_logo),
                        contentDescription = "Godot AI Logo",
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isListening) "Listening..." else agentStage.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = when {
                                isListening || autonomousRunning -> ElectricCyan
                                agentStage == AgentStage.COMPLETED -> EmeraldSuccess
                                agentStage == AgentStage.NEEDS_ATTENTION -> Color(0xFFF59E0B)
                                else -> TextPrimary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(projectName)
                                if (godotConnected) append(" • Godot Live")
                                if (screenAgentEnabled) append(" • Screen Eye")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onOpenFullApp) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Open full app",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onCancel) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close mini assistant",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Voice waveform + Mic button row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SlateCard)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (isListening) NeonViolet else CyanContainer)
                            .border(1.dp, ElectricCyan, CircleShape)
                            .clickable(onClick = onMicClick),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (isListening) "Stop listening" else "Speak command",
                            tint = if (isListening) Color.White else ElectricCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Live waveform bars
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val weights = listOf(0.45f, 0.8f, 1.0f, 0.7f, 0.95f, 0.6f, 0.85f, 0.5f, 0.75f, 0.4f)
                        weights.forEach { w ->
                            val barFraction = if (isListening) {
                                (0.2f + rmsLevel * w).coerceIn(0.18f, 1f)
                            } else {
                                0.18f
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height((22f * barFraction).dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (isListening) ElectricCyan else SubtleBorder)
                            )
                        }
                    }
                }

                // Minimal live status / partial transcription
                Text(
                    text = if (isListening && partialSpeech.isNotBlank()) "\"$partialSpeech\"" else agentDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                // Compact quick chips: See Screen / Add Node / Stop
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SlateCard,
                        border = androidx.compose.foundation.BorderStroke(1.dp, SubtleBorder),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSubmitText("Look at screen") }
                    ) {
                        Text(
                            text = "See Screen",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            maxLines = 1
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = SlateCard,
                        border = androidx.compose.foundation.BorderStroke(1.dp, SubtleBorder),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                if (autonomousRunning) onCancel()
                                else onSubmitText("Add Player with jump button")
                            }
                    ) {
                        Text(
                            text = if (autonomousRunning) "Stop Agent" else "Add Player",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (autonomousRunning) Color(0xFFEF4444) else TextPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            maxLines = 1
                        )
                    }
                }

                // Compact text input + Send
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(DeepNavy)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(10.dp))
                        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (textInput.isEmpty()) {
                            Text(
                                text = "Ask Godot AI...",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary.copy(alpha = 0.6f)
                            )
                        }
                        BasicTextField(
                            value = textInput,
                            onValueChange = { textInput = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Normal
                            ),
                            cursorBrush = SolidColor(ElectricCyan),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IconButton(
                        onClick = {
                            val cmd = textInput.trim()
                            if (cmd.isNotEmpty()) {
                                textInput = ""
                                onSubmitText(cmd)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send command",
                            tint = ElectricCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
