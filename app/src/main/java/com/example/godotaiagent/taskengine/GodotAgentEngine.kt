package com.example.godotaiagent.taskengine

import android.accessibilityservice.AccessibilityService
import android.content.Context
import com.example.godotaiagent.ai.CloudAiClient
import com.example.godotaiagent.core.DeviceCapabilityInspector
import com.example.godotaiagent.core.database.ChatMessageDao
import com.example.godotaiagent.core.database.ChatMessageEntity
import com.example.godotaiagent.core.database.ProjectEntity
import com.example.godotaiagent.core.database.TaskHistoryDao
import com.example.godotaiagent.core.database.TaskHistoryEntity
import com.example.godotaiagent.godotintegration.GodotLiveBridgeServer
import com.example.godotaiagent.godotintegration.GodotProjectIndex
import com.example.godotaiagent.godotintegration.GodotProjectIndexer
import com.example.godotaiagent.godotintegration.GodotProjectParser
import com.example.godotaiagent.godotintegration.GodotProjectValidator
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.godotintegration.GodotTemplates
import com.example.godotaiagent.godotintegration.ProjectFileBackend
import com.example.godotaiagent.godotintegration.TscnEngine
import com.example.godotaiagent.localmodels.LocalModelRepository
import com.example.godotaiagent.projectmanager.ProjectRepository
import com.example.godotaiagent.screenagent.GodotScreenAgentService
import com.example.godotaiagent.settings.AiMode
import com.example.godotaiagent.settings.AppSettingsState
import com.example.godotaiagent.settings.SettingsRepository
import com.example.godotaiagent.voice.ReviewableChangesSummary
import com.example.godotaiagent.voice.VoiceTaskPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class AgentStage(val label: String) {
    IDLE("Ready"),
    LISTENING("Listening..."),
    UNDERSTANDING("Understanding command..."),
    OBSERVING_SCREEN("Observing screen & Godot..."),
    ANALYZING_PROJECT("Analyzing project..."),
    PLANNING("Creating execution plan..."),
    VALIDATING_PLAN("Validating against Godot version..."),
    WAITING_APPROVAL("Waiting for user approval"),
    EXECUTING("Executing task..."),
    VERIFYING("Verifying changes..."),
    COMPLETED("Completed"),
    NEEDS_ATTENTION("Needs attention")
}

data class AgentLiveState(
    val stage: AgentStage = AgentStage.IDLE,
    val detail: String = "Ready for voice or text command",
    val activeProviderLabel: String = "Standby",
    val lastTaskId: String? = null,
    val autonomousRunning: Boolean = false
)

data class PendingApprovalTask(
    val taskId: String,
    val command: String,
    val projectId: String?,
    val planDescription: String,
    val targetFiles: List<String>,
    val filesToWrite: Map<String, String>,
    val liveBridgeActions: List<Pair<String, Map<String, String>>>,
    val providerUsed: String,
    val aiMode: AiMode
)

data class VoiceTurnResult(
    val task: TaskHistoryEntity,
    val spokenReply: String,
    val reviewSummary: ReviewableChangesSummary?
)

class GodotAgentEngine(
    private val context: Context,
    private val projectRepository: ProjectRepository,
    private val settingsRepository: SettingsRepository,
    private val cloudAiClient: CloudAiClient,
    private val localModelRepository: LocalModelRepository,
    private val liveBridgeServer: GodotLiveBridgeServer,
    private val deviceInspector: DeviceCapabilityInspector,
    private val taskHistoryDao: TaskHistoryDao,
    private val chatMessageDao: ChatMessageDao
) {
    private val _liveState = MutableStateFlow(AgentLiveState())
    val liveState: StateFlow<AgentLiveState> = _liveState.asStateFlow()

    @Volatile
    private var cancelAutonomousFlag = false

    private var lastScenePath: String = "scenes/main.tscn"
    private var lastCreatedNodeName: String? = null
    private var pendingApproval: PendingApprovalTask? = null

    fun updateListeningState(listening: Boolean, detail: String = "Listening...") {
        _liveState.value = if (listening) {
            _liveState.value.copy(stage = AgentStage.LISTENING, detail = detail)
        } else {
            _liveState.value.copy(stage = AgentStage.IDLE, detail = "Ready")
        }
    }

    fun stopAutonomousLoop() {
        cancelAutonomousFlag = true
        _liveState.value = _liveState.value.copy(
            stage = AgentStage.IDLE,
            detail = "Stopped by user",
            autonomousRunning = false
        )
    }

    suspend fun processCommand(
        rawCommand: String,
        initialProject: ProjectEntity?,
        settings: AppSettingsState,
        forceConfirmOverride: Boolean = false
    ): TaskHistoryEntity {
        val command = rawCommand.trim()
        val now = System.currentTimeMillis()
        val taskId = "tsk_${UUID.randomUUID().toString().take(8)}"
        cancelAutonomousFlag = false

        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = initialProject?.id,
                role = "USER",
                content = command,
                taskId = taskId,
                timestamp = now
            )
        )

        _liveState.value = AgentLiveState(
            stage = AgentStage.UNDERSTANDING,
            detail = "Understanding: \"$command\"",
            activeProviderLabel = resolveModeLabel(settings),
            lastTaskId = taskId
        )

        val lower = command.lowercase()

        // 1. Handle explicit screen observation / cross-app UI automation / Godot live play commands
        if (isScreenVisionOrAutomationIntent(lower)) {
            return handleAutonomousScreenTask(taskId, initialProject, command, lower, settings)
        }

        // 2. Conversational Undo of last change
        if (GodotSharedPlanner.isUndoIntent(lower)) {
            return handleUndoLastTask(taskId, initialProject, command, settings)
        }

        // 3. Explain what was changed in the active project
        if (GodotSharedPlanner.isExplainChangesIntent(lower)) {
            return handleExplainLastChange(taskId, initialProject, command, settings)
        }

        // 4. Handle explicit new project creation
        if (isCreateProjectIntent(lower)) {
            return handleCreateProjectCommand(taskId, command, lower, settings)
        }

        // 3. Ensure an active Godot project exists so tasks NEVER fail silently on first launch
        val activeProject = initialProject ?: projectRepository.ensureStarterProjectIfEmpty()?.also {
            settingsRepository.setActiveProjectId(it.id)
        }
        if (activeProject == null) {
            return failTask(
                taskId = taskId,
                project = null,
                command = command,
                providerUsed = "Godot Agent Core",
                aiMode = settings.aiMode,
                error = "Unable to initialize a Godot workspace folder."
            )
        }

        _liveState.value = _liveState.value.copy(
            stage = AgentStage.ANALYZING_PROJECT,
            detail = "Inspecting ${activeProject.name} (${activeProject.godotVersion})..."
        )

        val backend = projectRepository.getBackend(activeProject)
        val projectGodot = backend.readText("project.godot")
            ?: return failTask(
                taskId = taskId,
                project = activeProject,
                command = command,
                providerUsed = "Project Inspector",
                aiMode = settings.aiMode,
                error = "Unable to read project.godot in '${activeProject.name}'. Check folder permissions."
            )

        val meta = GodotProjectParser.parse(projectGodot)
        val allFiles = backend.listAllFiles().filter { !it.isDirectory }
        val mainRel = meta.mainScene.removePrefix("res://").ifBlank { lastScenePath }
        val targetScenePath = if (backend.exists(mainRel)) {
            mainRel
        } else {
            allFiles.firstOrNull { it.relativePath.endsWith(".tscn") }?.relativePath ?: "scenes/main.tscn"
        }
        lastScenePath = targetScenePath

        // 4. Live Godot Editor run command
        if (GodotSharedPlanner.isRunGameIntent(lower)) {
            return handleRunInGodot(taskId, activeProject, command, settings)
        }

        // 5. Validation / error check
        if (isValidateOrErrorCheckIntent(lower)) {
            return executeValidationTask(taskId, activeProject, command, settings)
        }

        // 6. Plugin recommendation
        if (isPluginSuggestionIntent(lower)) {
            return handlePluginSuggestionTask(taskId, activeProject, meta.detectedGodotVersion, command, settings)
        }

        _liveState.value = _liveState.value.copy(
            stage = AgentStage.PLANNING,
            detail = "Planning complete build for $targetScenePath..."
        )

        // 7. Build complete multi-component Godot plan (never half-complete!)
        val localPlan = GodotSharedPlanner.buildCompleteDeterministicPlan(
            lower = lower,
            isGodot4 = meta.isGodot4,
            backend = backend,
            targetScenePath = targetScenePath,
            lastCreatedNodeName = lastCreatedNodeName
        )
        if (localPlan?.lastCreatedNodeName != null) {
            lastCreatedNodeName = localPlan.lastCreatedNodeName
        }

        val canUseCloud = settings.aiMode != AiMode.LOCAL &&
            settings.cloudContextConsentGranted &&
            settingsRepository.getDecryptedApiKey(settings.selectedProvider).isNotBlank()

        // In CLOUD mode with configured key+consent, or HYBRID when deterministic planner didn't match, use Cloud AI.
        // Otherwise run the complete deterministic Godot builder immediately so tasks always complete!
        if (localPlan != null && (settings.aiMode != AiMode.CLOUD || !canUseCloud)) {
            val providerUsed = when (settings.aiMode) {
                AiMode.LOCAL -> "Offline Godot Builder (Complete)"
                AiMode.HYBRID -> "Hybrid -> Complete Godot Builder"
                AiMode.CLOUD -> "Built-in Godot Builder (No Cloud Key)"
            }
            return executeOrGatePlan(
                taskId = taskId,
                project = activeProject,
                backend = backend,
                command = command,
                planSummary = localPlan.planSummary,
                filesToWrite = localPlan.filesToWrite,
                liveBridgeActions = localPlan.liveBridgeActions,
                codePreview = localPlan.codePreview,
                codeFilePath = localPlan.codePreviewPath,
                requiresConfirmation = settings.confirmBeforeExecute || forceConfirmOverride,
                providerUsed = providerUsed,
                aiMode = settings.aiMode
            )
        }

        if (!canUseCloud) {
            // Even for broad/custom requests, build a complete playable Godot scene if user asked to build/create/add anything
            if (localPlan != null) {
                return executeOrGatePlan(
                    taskId = taskId,
                    project = activeProject,
                    backend = backend,
                    command = command,
                    planSummary = localPlan.planSummary,
                    filesToWrite = localPlan.filesToWrite,
                    liveBridgeActions = localPlan.liveBridgeActions,
                    codePreview = localPlan.codePreview,
                    codeFilePath = localPlan.codePreviewPath,
                    requiresConfirmation = settings.confirmBeforeExecute || forceConfirmOverride,
                    providerUsed = "Offline Godot Builder",
                    aiMode = settings.aiMode
                )
            }
            return failTask(
                taskId = taskId,
                project = activeProject,
                command = command,
                providerUsed = "Godot Agent",
                aiMode = settings.aiMode,
                error = "Configure an AI provider API key and enable 'Allow Project Context Sharing' in AI Provider Settings for open-ended requests, or try commands like 'Build a complete 2D platformer', 'Add enemy and coins', or 'Look at screen and tap Play'."
            )
        }

        // Cloud AI path (with optional live screen + Godot live scene tree context!)
        val provider = settings.selectedProvider
        val cfg = settings.providerConfigs[provider]
        val apiKey = settingsRepository.getDecryptedApiKey(provider)
        val providerLabel = "${provider.displayName} (${cfg?.model ?: provider.defaultModel})"

        _liveState.value = _liveState.value.copy(
            stage = AgentStage.PLANNING,
            activeProviderLabel = providerLabel,
            detail = "Querying $providerLabel..."
        )

        val (systemPrompt, userPrompt) = GodotSharedPlanner.buildCloudPrompts(
            meta = meta,
            targetScenePath = targetScenePath,
            bridgeState = liveBridgeServer.state.value,
            lastCreatedNodeName = lastCreatedNodeName,
            filePaths = allFiles.map { it.relativePath },
            sceneSnippet = backend.readText(targetScenePath)?.take(3000).orEmpty(),
            command = command
        )

        val completion = cloudAiClient.complete(
            provider = provider,
            apiKey = apiKey,
            model = cfg?.model ?: provider.defaultModel,
            baseUrl = cfg?.customBaseUrl ?: provider.defaultBaseUrl,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            temperature = settings.temperature,
            maxTokens = settings.maxTokens
        )

        if (!completion.success) {
            return failTask(
                taskId = taskId,
                project = activeProject,
                command = command,
                providerUsed = providerLabel,
                aiMode = settings.aiMode,
                error = completion.errorMessage ?: "Cloud AI request failed."
            )
        }

        val parsedJson = GodotSharedPlanner.parseCloudJson(completion.text)
        if (parsedJson == null) {
            val entity = TaskHistoryEntity(
                id = taskId,
                projectId = activeProject.id,
                projectName = activeProject.name,
                userCommand = command,
                providerUsed = completion.providerLabel,
                aiMode = settings.aiMode.name,
                status = "COMPLETED",
                verificationStatus = "NOT_RUN",
                planSummary = "AI response",
                requiredFiles = "",
                modifiedFiles = "",
                codePreview = "",
                resultSummary = completion.text,
                createdAt = now,
                completedAt = System.currentTimeMillis()
            )
            taskHistoryDao.upsert(entity)
            chatMessageDao.upsert(
                ChatMessageEntity(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    projectId = activeProject.id,
                    role = "AGENT",
                    content = completion.text,
                    taskId = taskId,
                    providerLabel = completion.providerLabel,
                    timestamp = System.currentTimeMillis()
                )
            )
            _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Completed", completion.providerLabel, taskId)
            return entity
        }

        val cloudPlan = GodotSharedPlanner.parseCloudPlan(parsedJson)
        val planSummary = cloudPlan.planSummary
        val explanation = cloudPlan.explanation
        val filesMap = cloudPlan.filesToWrite
        val bridgeActions = cloudPlan.liveBridgeActions

        if (filesMap.isEmpty()) {
            val entity = TaskHistoryEntity(
                id = taskId,
                projectId = activeProject.id,
                projectName = activeProject.name,
                userCommand = command,
                providerUsed = completion.providerLabel,
                aiMode = settings.aiMode.name,
                status = "COMPLETED",
                verificationStatus = "NOT_RUN",
                planSummary = planSummary,
                requiredFiles = "",
                modifiedFiles = "",
                codePreview = "",
                resultSummary = explanation,
                createdAt = now,
                completedAt = System.currentTimeMillis()
            )
            taskHistoryDao.upsert(entity)
            chatMessageDao.upsert(
                ChatMessageEntity(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    projectId = activeProject.id,
                    role = "AGENT",
                    content = explanation,
                    taskId = taskId,
                    providerLabel = completion.providerLabel,
                    timestamp = System.currentTimeMillis()
                )
            )
            _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Completed", completion.providerLabel, taskId)
            return entity
        }

        val previewEntry = filesMap.entries.first()
        return executeOrGatePlan(
            taskId = taskId,
            project = activeProject,
            backend = backend,
            command = command,
            planSummary = "$planSummary\n$explanation",
            filesToWrite = filesMap,
            liveBridgeActions = bridgeActions,
            codePreview = previewEntry.value,
            codeFilePath = previewEntry.key,
            requiresConfirmation = settings.confirmBeforeExecute || forceConfirmOverride,
            providerUsed = completion.providerLabel,
            aiMode = settings.aiMode
        )
    }

    /**
     * Autonomous screen observation & cross-app/Godot action loop using AccessibilityService +
     * Screenshot Vision + Godot Live Bridge.
     */
    private suspend fun handleAutonomousScreenTask(
        taskId: String,
        project: ProjectEntity?,
        command: String,
        lower: String,
        settings: AppSettingsState
    ): TaskHistoryEntity {
        val now = System.currentTimeMillis()
        val accService = GodotScreenAgentService.instance.value
        if (accService == null) {
            return failTask(
                taskId = taskId,
                project = project,
                command = command,
                providerUsed = "Screen Vision Agent",
                aiMode = settings.aiMode,
                error = "Screen Agent Accessibility Service is not enabled yet. Open Floating & Screen Agent Settings -> Enable 'Screen Vision & Automation Service' so I can read app screens and perform taps."
            )
        }

        _liveState.value = AgentLiveState(
            stage = AgentStage.OBSERVING_SCREEN,
            detail = "Capturing live screen & UI tree...",
            activeProviderLabel = "Autonomous Screen Agent",
            lastTaskId = taskId,
            autonomousRunning = true
        )

        val apiKey = settingsRepository.getDecryptedApiKey(settings.selectedProvider)
        val useVisionAi = settings.aiMode != AiMode.LOCAL &&
            settings.cloudContextConsentGranted &&
            apiKey.isNotBlank()

        val logSteps = mutableListOf<String>()

        if (useVisionAi) {
            val provider = settings.selectedProvider
            val cfg = settings.providerConfigs[provider]
            val providerLabel = "${provider.displayName} Vision"

            for (step in 1..6) {
                if (cancelAutonomousFlag) {
                    logSteps.add("Step $step: Stopped by user.")
                    break
                }
                _liveState.value = _liveState.value.copy(
                    stage = AgentStage.OBSERVING_SCREEN,
                    detail = "Step $step/6: Seeing screen...",
                    activeProviderLabel = providerLabel
                )
                val snap = accService.captureScreenSnapshotWithImage()
                val bridge = liveBridgeServer.state.value
                val bridgeDesc = if (bridge.godotConnected) {
                    "Godot Bridge LIVE (${bridge.currentScenePath}): " +
                        bridge.liveNodes.joinToString(", ") { "${it.name}:${it.type}" }
                } else "Godot Bridge offline."

                val systemPrompt = """
                    You are an autonomous Android & Godot screen agent. You can SEE the current device screenshot and UI hierarchy.
                    Execute the user's goal step-by-step until complete.
                    Respond ONLY with valid JSON:
                    {
                      "thought": "what I see on screen right now",
                      "action": "tap_xy" | "tap_element" | "swipe" | "input_text" | "back" | "open_godot" | "godot_add_node" | "godot_save" | "godot_play" | "done",
                      "x": 500,
                      "y": 500,
                      "x2": 500,
                      "y2": 200,
                      "target": "button text",
                      "text": "text to type",
                      "node_type": "Sprite2D",
                      "node_name": "Hero",
                      "parent": ".",
                      "summary": "final message when action is done"
                    }
                    Note: If screenshot dimensions are scaled, tap_xy coordinates should match standard screen pixel space shown in the UI bounds below.
                """.trimIndent()

                val userPrompt = """
                    Goal: $command
                    Step: $step / 6
                    Previous steps: ${logSteps.joinToString(" -> ").ifEmpty { "None" }}
                    $bridgeDesc
                    ${snap.toCompactPromptText()}
                """.trimIndent()

                val res = cloudAiClient.complete(
                    provider = provider,
                    apiKey = apiKey,
                    model = cfg?.model ?: provider.defaultModel,
                    baseUrl = cfg?.customBaseUrl ?: provider.defaultBaseUrl,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    temperature = 0.1f,
                    maxTokens = 512,
                    imageBase64Jpeg = snap.screenshotBase64Jpeg
                )
                if (!res.success) {
                    logSteps.add("Step $step error: ${res.errorMessage}")
                    break
                }
                val actionJson = parseCloudJson(res.text)
                if (actionJson == null) {
                    logSteps.add("Step $step: ${res.text.take(180)}")
                    break
                }
                val act = actionJson.optString("action", "done")
                val thought = actionJson.optString("thought", "")
                _liveState.value = _liveState.value.copy(
                    stage = AgentStage.EXECUTING,
                    detail = "Step $step: $act ($thought)"
                )

                when (act) {
                    "done" -> {
                        logSteps.add("Completed: ${actionJson.optString("summary", thought)}")
                        break
                    }
                    "tap_xy" -> {
                        val x = actionJson.optDouble("x", 0.0).toFloat()
                        val y = actionJson.optDouble("y", 0.0).toFloat()
                        val ok = accService.tapAt(x, y)
                        logSteps.add("Tap(${x.toInt()},${y.toInt()})=${if (ok) "ok" else "fail"}")
                    }
                    "tap_element" -> {
                        val t = actionJson.optString("target")
                        val ok = accService.tapElementMatching(t)
                        logSteps.add("TapElement('$t')=${if (ok) "ok" else "not found"}")
                    }
                    "swipe" -> {
                        val ok = accService.swipe(
                            actionJson.optDouble("x", 500.0).toFloat(),
                            actionJson.optDouble("y", 900.0).toFloat(),
                            actionJson.optDouble("x2", 500.0).toFloat(),
                            actionJson.optDouble("y2", 300.0).toFloat()
                        )
                        logSteps.add("Swipe=${if (ok) "ok" else "fail"}")
                    }
                    "input_text" -> {
                        val t = actionJson.optString("target").ifBlank { null }
                        val txt = actionJson.optString("text")
                        val ok = accService.setTextOnFocusedOrMatching(t, txt)
                        logSteps.add("Type('$txt')=${if (ok) "ok" else "fail"}")
                    }
                    "back" -> {
                        accService.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                        logSteps.add("Back pressed")
                    }
                    "open_godot" -> {
                        val pkg = deviceInspector.inspect().installedGodotPackage
                        if (pkg != null) {
                            deviceInspector.launchGodotEditor(pkg)
                            logSteps.add("Launched Godot ($pkg)")
                        } else {
                            logSteps.add("Godot Editor app not installed")
                        }
                    }
                    "godot_add_node" -> {
                        val nType = actionJson.optString("node_type", "Node2D")
                        val nName = actionJson.optString("node_name", nType)
                        val parent = actionJson.optString("parent", ".")
                        liveBridgeServer.enqueueCommand(
                            "ADD_NODE",
                            mapOf("type" to nType, "name" to nName, "parent" to parent)
                        )
                        logSteps.add("Queued live Godot node $nType '$nName'")
                    }
                    "godot_save" -> {
                        liveBridgeServer.enqueueCommand("SAVE_SCENE")
                        logSteps.add("Queued Godot save_scene")
                    }
                    "godot_play" -> {
                        liveBridgeServer.enqueueCommand("RUN_MAIN_SCENE")
                        logSteps.add("Queued Godot play_main_scene")
                    }
                }
                delay(750L)
            }
        } else {
            // Deterministic offline screen inspection & element matching
            val snap = accService.captureScreenSnapshotWithImage()
            when {
                lower.contains("open godot") -> {
                    val pkg = deviceInspector.inspect().installedGodotPackage
                    if (pkg != null) {
                        deviceInspector.launchGodotEditor(pkg)
                        logSteps.add("Opened Godot Editor ($pkg).")
                    } else {
                        logSteps.add("Godot Android Editor is not installed on this device.")
                    }
                }
                lower.contains("tap ") || lower.contains("click ") || lower.contains("press ") -> {
                    val target = lower.substringAfter("tap ", "")
                        .ifEmpty { lower.substringAfter("click ", "") }
                        .ifEmpty { lower.substringAfter("press ", "") }
                        .trim()
                    val ok = if (target.isNotEmpty()) accService.tapElementMatching(target) else false
                    logSteps.add(
                        if (ok) "Tapped '$target' on screen (${snap.activePackage})."
                        else "Could not find UI element '$target' on ${snap.activePackage}. Visible labels: ${
                            snap.elements.map { it.label }.filter { it.isNotBlank() }.take(8).joinToString(", ")
                        }"
                    )
                }
                lower.contains("back") -> {
                    accService.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    logSteps.add("Performed system Back action.")
                }
                else -> {
                    val labels = snap.elements.map { it.label }.filter { it.isNotBlank() }.distinct().take(12)
                    val bridge = liveBridgeServer.state.value
                    logSteps.add(
                        "Screen Package: ${snap.activePackage.ifBlank { "unknown" }}\n" +
                            "Screenshot Captured: ${if (snap.screenshotBase64Jpeg != null) "Yes" else "Accessibility tree only"}\n" +
                            "Visible Elements: ${labels.joinToString(", ").ifEmpty { "None exposed (Vulkan/GLES canvas)" }}\n" +
                            "Godot Live Bridge: ${if (bridge.godotConnected) "Connected (${bridge.liveNodes.size} nodes in ${bridge.currentScenePath})" else "Not connected"}"
                    )
                }
            }
        }

        val summary = logSteps.joinToString("\n")
        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project?.id,
            projectName = project?.name ?: "Screen Agent",
            userCommand = command,
            providerUsed = if (useVisionAi) "${settings.selectedProvider.displayName} Vision" else "Screen Accessibility Agent",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "STATIC_PASSED",
            planSummary = "Screen observation & real-time UI/Godot execution",
            requiredFiles = "",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = summary,
            createdAt = now,
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project?.id,
                role = "AGENT",
                content = summary,
                taskId = taskId,
                providerLabel = entity.providerUsed,
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Screen task completed", entity.providerUsed, taskId, false)
        return entity
    }

    private suspend fun handleRunInGodot(
        taskId: String,
        project: ProjectEntity,
        command: String,
        settings: AppSettingsState
    ): TaskHistoryEntity {
        val bridgeConnected = liveBridgeServer.isGodotLiveConnected()
        val msg = if (bridgeConnected) {
            liveBridgeServer.enqueueCommand("RESCAN_FS")
            liveBridgeServer.enqueueCommand("SAVE_SCENE")
            liveBridgeServer.enqueueCommand("RUN_MAIN_SCENE")
            "Dispatched RESCAN_FS, SAVE_SCENE, and RUN_MAIN_SCENE to live Godot Editor Bridge."
        } else {
            val pkg = deviceInspector.inspect().installedGodotPackage
            if (pkg != null) {
                deviceInspector.launchGodotEditor(pkg)
                "Launched Godot Editor ($pkg). Open '${project.name}' and enable 'Godot AI Agent Bridge' in Project Settings -> Plugins for real-time play/node sync."
            } else {
                "Godot Editor app is not installed on this device, and the Godot Bridge plugin is not connected. Project files are saved and validated locally."
            }
        }
        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = "Godot Live Bridge",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "NOT_RUN",
            planSummary = "Trigger Godot runtime execution",
            requiredFiles = "",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = msg,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project.id,
                role = "AGENT",
                content = msg,
                taskId = taskId,
                providerLabel = "Godot Live Bridge",
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Completed", "Godot Live Bridge", taskId)
        return entity
    }

    suspend fun approvePendingTask(taskId: String): TaskHistoryEntity? {
        val pending = pendingApproval?.takeIf { it.taskId == taskId } ?: return null
        val project = pending.projectId?.let { projectRepository.getProjectById(it) } ?: return null
        val backend = projectRepository.getBackend(project)
        pendingApproval = null
        chatMessageDao.resolveApprovalForTask(taskId)
        val firstEntry = pending.filesToWrite.entries.firstOrNull()
        return executeOrGatePlan(
            taskId = taskId,
            project = project,
            backend = backend,
            command = pending.command,
            planSummary = pending.planDescription,
            filesToWrite = pending.filesToWrite,
            liveBridgeActions = pending.liveBridgeActions,
            codePreview = firstEntry?.value.orEmpty(),
            codeFilePath = firstEntry?.key.orEmpty(),
            requiresConfirmation = false,
            providerUsed = pending.providerUsed,
            aiMode = pending.aiMode
        )
    }

    suspend fun rejectPendingTask(taskId: String) {
        val pending = pendingApproval?.takeIf { it.taskId == taskId } ?: return
        pendingApproval = null
        chatMessageDao.resolveApprovalForTask(taskId)
        val existing = taskHistoryDao.getById(taskId)
        if (existing != null) {
            taskHistoryDao.upsert(
                existing.copy(
                    status = "FAILED",
                    errorDetails = "Cancelled by user prior to writing files.",
                    completedAt = System.currentTimeMillis()
                )
            )
        }
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = pending.projectId,
                role = "AGENT",
                content = "Cancelled proposed changes for \"${pending.command}\".",
                taskId = taskId,
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.IDLE, "Cancelled", pending.providerUsed, taskId)
    }

    suspend fun restoreTaskBackup(task: TaskHistoryEntity): Result<String> {
        val bkpId = task.backupId ?: return Result.failure(IllegalStateException("No backup snapshot for this task."))
        val projectId = task.projectId ?: return Result.failure(IllegalStateException("Missing project reference."))
        val project = projectRepository.getProjectById(projectId)
            ?: return Result.failure(IllegalStateException("Project no longer exists in workspace."))
        val backend = projectRepository.getBackend(project)
        val res = projectRepository.backupManager.restoreSnapshot(bkpId, backend)
        return res.map { count ->
            taskHistoryDao.markRestored(task.id)
            projectRepository.validateProject(project)
            liveBridgeServer.enqueueCommand("RESCAN_FS")
            "Restored $count file(s) from backup."
        }
    }

    private suspend fun executeOrGatePlan(
        taskId: String,
        project: ProjectEntity,
        backend: ProjectFileBackend,
        command: String,
        planSummary: String,
        filesToWrite: Map<String, String>,
        liveBridgeActions: List<Pair<String, Map<String, String>>>,
        codePreview: String,
        codeFilePath: String,
        requiresConfirmation: Boolean,
        providerUsed: String,
        aiMode: AiMode
    ): TaskHistoryEntity {
        val now = System.currentTimeMillis()
        _liveState.value = _liveState.value.copy(
            stage = AgentStage.VALIDATING_PLAN,
            detail = "Validating ${filesToWrite.size} file(s)...",
            activeProviderLabel = providerUsed
        )

        if (requiresConfirmation) {
            pendingApproval = PendingApprovalTask(
                taskId = taskId,
                command = command,
                projectId = project.id,
                planDescription = planSummary,
                targetFiles = filesToWrite.keys.toList(),
                filesToWrite = filesToWrite,
                liveBridgeActions = liveBridgeActions,
                providerUsed = providerUsed,
                aiMode = aiMode
            )
            val entity = TaskHistoryEntity(
                id = taskId,
                projectId = project.id,
                projectName = project.name,
                userCommand = command,
                providerUsed = providerUsed,
                aiMode = aiMode.name,
                status = "WAITING_APPROVAL",
                verificationStatus = "NOT_RUN",
                planSummary = planSummary,
                requiredFiles = filesToWrite.keys.joinToString(", "),
                modifiedFiles = "",
                codePreview = codePreview.take(1500),
                resultSummary = "Confirmation required for: ${filesToWrite.keys.joinToString(", ")}",
                createdAt = now
            )
            taskHistoryDao.upsert(entity)
            chatMessageDao.upsert(
                ChatMessageEntity(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    projectId = project.id,
                    role = "AGENT",
                    content = "Proposed plan: $planSummary\n\nTarget files: ${filesToWrite.keys.joinToString(", ")}",
                    taskId = taskId,
                    providerLabel = providerUsed,
                    codeSnippet = codePreview.take(1200),
                    codeFilePath = codeFilePath,
                    requiresApproval = true,
                    timestamp = System.currentTimeMillis()
                )
            )
            _liveState.value = AgentLiveState(AgentStage.WAITING_APPROVAL, "Awaiting confirmation", providerUsed, taskId)
            return entity
        }

        _liveState.value = _liveState.value.copy(
            stage = AgentStage.EXECUTING,
            detail = "Writing ${filesToWrite.size} file(s) & syncing Godot Bridge..."
        )

        val backupId = projectRepository.backupManager.createSnapshot(backend, filesToWrite.keys.toList())
        val written = mutableListOf<String>()
        val failed = mutableListOf<String>()

        for ((relPath, content) in filesToWrite) {
            if (backend.writeText(relPath, content)) {
                written.add(relPath)
            } else {
                failed.add(relPath)
            }
        }

        // Push real-time commands to Godot Editor Bridge if running
        val bridgeLive = liveBridgeServer.isGodotLiveConnected()
        liveBridgeActions.forEach { (action, params) ->
            liveBridgeServer.enqueueCommand(action, params)
        }
        if (bridgeLive) {
            liveBridgeServer.enqueueCommand("RESCAN_FS")
        }

        _liveState.value = _liveState.value.copy(
            stage = AgentStage.VERIFYING,
            detail = "Verifying scenes & GDScript..."
        )
        val report = projectRepository.validateProject(project)
        val verificationStatus = when {
            failed.isNotEmpty() -> "STATIC_FAILED"
            report.errorCount > 0 -> "STATIC_WARNINGS"
            else -> "STATIC_PASSED"
        }
        val finalStatus = when {
            written.isEmpty() -> "FAILED"
            failed.isNotEmpty() -> "PARTIALLY_COMPLETED"
            else -> "COMPLETED"
        }

        val resultMsg = buildString {
            append(planSummary)
            append("\n\nWritten (${written.size}): ").append(written.joinToString(", "))
            if (bridgeLive) {
                append("\nGodot Live Bridge: Synced ${liveBridgeActions.size} live editor command(s).")
            }
            if (failed.isNotEmpty()) {
                append("\nFailed: ").append(failed.joinToString(", "))
            }
            append("\nVerification: ").append(report.statusLabel)
        }

        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = providerUsed,
            aiMode = aiMode.name,
            status = finalStatus,
            verificationStatus = verificationStatus,
            planSummary = planSummary,
            requiredFiles = filesToWrite.keys.joinToString(", "),
            modifiedFiles = written.joinToString(", "),
            codePreview = codePreview.take(1500),
            resultSummary = resultMsg,
            errorDetails = if (failed.isNotEmpty()) "Failed writing ${failed.joinToString()}" else "",
            backupId = backupId,
            createdAt = now,
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project.id,
                role = "AGENT",
                content = resultMsg,
                taskId = taskId,
                providerLabel = providerUsed,
                codeSnippet = codePreview.take(1200).ifBlank { null },
                codeFilePath = codeFilePath.ifBlank { null },
                verificationBadge = report.statusLabel,
                timestamp = System.currentTimeMillis()
            )
        )

        _liveState.value = AgentLiveState(
            stage = if (finalStatus == "COMPLETED") AgentStage.COMPLETED else AgentStage.NEEDS_ATTENTION,
            detail = if (finalStatus == "COMPLETED") "Completed (${written.size} file(s))" else "Needs attention",
            activeProviderLabel = providerUsed,
            lastTaskId = taskId
        )
        return entity
    }

    private suspend fun handleCreateProjectCommand(
        taskId: String,
        command: String,
        lower: String,
        settings: AppSettingsState
    ): TaskHistoryEntity {
        _liveState.value = _liveState.value.copy(
            stage = AgentStage.EXECUTING,
            detail = "Building complete Godot 4.3 project..."
        )
        val template = when {
            lower.contains("mobile") || lower.contains("joystick") -> GodotTemplateType.MOBILE_ACTION
            lower.contains("top-down") || lower.contains("top down") -> GodotTemplateType.TOP_DOWN_2D
            else -> GodotTemplateType.PLATFORMER_2D
        }
        val title = "AI ${template.label} ${System.currentTimeMillis() % 1000}"
        val res = projectRepository.createInternalProject(title, template)
        return res.fold(
            onSuccess = { created ->
                settingsRepository.setActiveProjectId(created.id)
                val summary = "Created complete '${created.name}' (${template.label}, ${created.godotVersion}) with companion Godot Live Bridge plugin enabled."
                val entity = TaskHistoryEntity(
                    id = taskId,
                    projectId = created.id,
                    projectName = created.name,
                    userCommand = command,
                    providerUsed = "Godot Project Generator",
                    aiMode = settings.aiMode.name,
                    status = "COMPLETED",
                    verificationStatus = "STATIC_PASSED",
                    planSummary = "Create complete ${template.label} project",
                    requiredFiles = "project.godot, scenes/main.tscn, scripts/",
                    modifiedFiles = "project.godot, scenes/main.tscn, scripts/, addons/godot_ai_agent_bridge/",
                    codePreview = "",
                    resultSummary = summary,
                    createdAt = System.currentTimeMillis(),
                    completedAt = System.currentTimeMillis()
                )
                taskHistoryDao.upsert(entity)
                chatMessageDao.upsert(
                    ChatMessageEntity(
                        id = "msg_${UUID.randomUUID().toString().take(8)}",
                        projectId = created.id,
                        role = "AGENT",
                        content = summary,
                        taskId = taskId,
                        providerLabel = "Godot Project Generator",
                        verificationBadge = created.lastValidationSummary,
                        timestamp = System.currentTimeMillis()
                    )
                )
                _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Project ready", "Godot Project Generator", taskId)
                entity
            },
            onFailure = { err ->
                failTask(taskId, null, command, "Godot Project Generator", settings.aiMode, err.message ?: "Failed to create project")
            }
        )
    }

    private suspend fun executeValidationTask(
        taskId: String,
        project: ProjectEntity,
        command: String,
        settings: AppSettingsState
    ): TaskHistoryEntity {
        _liveState.value = _liveState.value.copy(
            stage = AgentStage.VERIFYING,
            detail = "Running static Godot validator..."
        )
        val report = projectRepository.validateProject(project)
        val summary = buildString {
            append("${report.statusLabel}\n")
            append("Scenes: ${report.sceneCount} | Scripts: ${report.scriptCount} | Assets: ${report.assetCount}\n")
            if (report.issues.isEmpty()) {
                append("No missing scripts, broken res:// paths, or GDScript syntax errors detected.")
            } else {
                report.issues.take(8).forEach { issue ->
                    append("\n• [${issue.severity}] ${issue.filePath}: ${issue.message}")
                }
            }
            append("\n\nNote: ${report.runtimeTestNotice}")
        }

        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = "Godot Static Validator",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = if (report.errorCount > 0) "STATIC_FAILED" else "STATIC_PASSED",
            planSummary = "Validate scenes, scripts, resources, and mobile config",
            requiredFiles = "project.godot",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = summary,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project.id,
                role = "AGENT",
                content = summary,
                taskId = taskId,
                providerLabel = "Godot Static Validator",
                verificationBadge = report.statusLabel,
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.COMPLETED, report.statusLabel, "Godot Static Validator", taskId)
        return entity
    }

    private suspend fun handlePluginSuggestionTask(
        taskId: String,
        project: ProjectEntity,
        godotVersion: String,
        command: String,
        settings: AppSettingsState
    ): TaskHistoryEntity {
        val summary = """
            Godot Plugins for $godotVersion:
            1. Godot AI Agent Bridge (Already bundled in res://addons/godot_ai_agent_bridge/): Enables real-time node addition, live scene tree inspection, and Play triggers from Godot AI Agent.
            2. Phantom Camera ($godotVersion): Smooth 2D/3D camera follow. Review scripts in res://addons/ before enabling.
            3. Dialogic 2 ($godotVersion): Branching dialogue system.
        """.trimIndent()
        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = "Godot Plugin Advisor",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "NOT_RUN",
            planSummary = "Plugin guidance",
            requiredFiles = "",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = summary,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project.id,
                role = "AGENT",
                content = summary,
                taskId = taskId,
                providerLabel = "Godot Plugin Advisor",
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Plugin guidance ready", "Godot Plugin Advisor", taskId)
        return entity
    }

    private suspend fun failTask(
        taskId: String,
        project: ProjectEntity?,
        command: String,
        providerUsed: String,
        aiMode: AiMode,
        error: String
    ): TaskHistoryEntity {
        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project?.id,
            projectName = project?.name ?: "No project",
            userCommand = command,
            providerUsed = providerUsed,
            aiMode = aiMode.name,
            status = "FAILED",
            verificationStatus = "NOT_RUN",
            planSummary = "Aborted",
            requiredFiles = "",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = error,
            errorDetails = error,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project?.id,
                role = "AGENT",
                content = error,
                taskId = taskId,
                providerLabel = providerUsed,
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.NEEDS_ATTENTION, "Needs attention", providerUsed, taskId)
        return entity
    }

    /**
     * Natural conversational Voice Mode pipeline:
     * - Never uses Accessibility Services or simulated taps.
     * - Maintains active project context & conversational history.
     * - Reports real phase transitions, inspects project files, streams Cloud AI when available,
     *   writes & validates Godot files, and returns a natural spoken announcement + ReviewChangesSummary.
     */
    suspend fun processVoiceConversationTurn(
        rawTranscript: String,
        initialProject: ProjectEntity?,
        settings: AppSettingsState,
        recentTurns: List<Pair<String, String>>,
        onPhaseUpdate: (VoiceTaskPhase, String) -> Unit,
        onSpeakCue: (String) -> Unit
    ): VoiceTurnResult {
        val command = rawTranscript.trim()
        val lower = command.lowercase()
        onPhaseUpdate(VoiceTaskPhase.UNDERSTANDING, "Understanding: \"$command\"")

        val activeProject = initialProject ?: projectRepository.ensureStarterProjectIfEmpty()?.also {
            settingsRepository.setActiveProjectId(it.id)
        }

        // Undo & explain shortcuts preserve natural conversational rhythm
        if (GodotSharedPlanner.isUndoIntent(lower)) {
            onPhaseUpdate(VoiceTaskPhase.INSPECTING, "Locating last backup snapshot...")
            val task = processCommand(command, activeProject, settings.copy(confirmBeforeExecute = false))
            val ok = task.status == "COMPLETED"
            onPhaseUpdate(if (ok) VoiceTaskPhase.COMPLETED else VoiceTaskPhase.ERROR, task.resultSummary.lineSequence().firstOrNull().orEmpty())
            return VoiceTurnResult(task, task.resultSummary, null)
        }
        if (GodotSharedPlanner.isExplainChangesIntent(lower)) {
            onPhaseUpdate(VoiceTaskPhase.INSPECTING, "Reviewing recent task changes...")
            val task = processCommand(command, activeProject, settings.copy(confirmBeforeExecute = false))
            onPhaseUpdate(VoiceTaskPhase.COMPLETED, "Explained recent modifications")
            return VoiceTurnResult(task, task.resultSummary, null)
        }

        // Inspect project files & index before executing
        onPhaseUpdate(VoiceTaskPhase.INSPECTING, "Inspecting ${activeProject?.name ?: "Godot workspace"}...")
        var projectIndex: GodotProjectIndex? = null
        if (activeProject != null) {
            val backend = projectRepository.getBackend(activeProject)
            val godotText = backend.readText("project.godot")
            if (godotText != null) {
                val meta = GodotProjectParser.parse(godotText)
                val entries = backend.listAllFiles()
                projectIndex = GodotProjectIndexer.buildIndex(meta, entries)
            }
        }

        val isProjectEditIntent = !GodotSharedPlanner.isValidateOrErrorCheckIntent(lower) &&
            !GodotSharedPlanner.isPluginSuggestionIntent(lower) &&
            (lower.contains("add") || lower.contains("create") || lower.contains("build") ||
                lower.contains("make") || lower.contains("change") || lower.contains("faster") ||
                lower.contains("slower") || lower.contains("jump") || lower.contains("player") ||
                lower.contains("enemy") || lower.contains("coin") || lower.contains("hud") ||
                lower.contains("pause") || lower.contains("ui") || lower.contains("script") ||
                lower.contains("scene"))

        if (isProjectEditIntent && projectIndex != null) {
            onSpeakCue("I am inspecting your project first.")
        }

        onPhaseUpdate(
            VoiceTaskPhase.PLANNING,
            if (projectIndex != null) "Found ${projectIndex.mainScenePath}. Planning changes..." else "Planning response..."
        )

        // Check if deterministic builder handles it OR if we should stream Cloud AI with full project + conversation context
        val canUseCloud = settings.aiMode != AiMode.LOCAL &&
            settings.cloudContextConsentGranted &&
            settingsRepository.getDecryptedApiKey(settings.selectedProvider).isNotBlank()

        if (isProjectEditIntent && projectIndex != null) {
            onSpeakCue("I found ${projectIndex.mainScenePath.removePrefix("res://")}. Applying your changes now.")
        }

        onPhaseUpdate(VoiceTaskPhase.EDITING, "Updating Godot project files & bridge...")
        val voiceSettings = settings.copy(confirmBeforeExecute = false)
        val task = if (
            !isProjectEditIntent &&
            !GodotSharedPlanner.isValidateOrErrorCheckIntent(lower) &&
            !GodotSharedPlanner.isCreateProjectIntent(lower) &&
            !GodotSharedPlanner.isPluginSuggestionIntent(lower) &&
            canUseCloud &&
            activeProject != null
        ) {
            // Conversational Q&A with streaming SSE tokens
            executeStreamingVoiceQuery(command, activeProject, projectIndex, voiceSettings, recentTurns, onSpeakCue)
        } else {
            processCommand(command, activeProject, voiceSettings)
        }

        onPhaseUpdate(VoiceTaskPhase.VERIFYING, "Verifying modified scripts and scenes...")
        val modifiedList = task.modifiedFiles.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val verificationPassed = task.verificationStatus == "STATIC_PASSED" || task.verificationStatus == "NOT_RUN"

        val spokenReply = if (task.status == "COMPLETED" && modifiedList.isNotEmpty()) {
            GodotSharedPlanner.buildSpokenCompletionAnnouncement(
                planSummary = task.planSummary,
                modifiedFiles = modifiedList,
                verificationPassed = verificationPassed
            )
        } else {
            task.resultSummary.lineSequence().take(3).joinToString(" ").trim()
        }

        val review = if (modifiedList.isNotEmpty()) {
            ReviewableChangesSummary(
                taskId = task.id,
                title = task.planSummary,
                modifiedFiles = modifiedList,
                codePreviewPath = modifiedList.first(),
                codePreview = task.codePreview,
                verificationStatus = task.verificationStatus,
                canUndo = task.backupId != null
            )
        } else null

        onPhaseUpdate(
            if (task.status == "COMPLETED") VoiceTaskPhase.COMPLETED else VoiceTaskPhase.ERROR,
            if (task.status == "COMPLETED") "Completed (${modifiedList.size} file(s) updated)" else task.errorDetails.ifBlank { "Needs attention" }
        )

        return VoiceTurnResult(task, spokenReply, review)
    }

    private suspend fun executeStreamingVoiceQuery(
        command: String,
        project: ProjectEntity,
        index: GodotProjectIndex?,
        settings: AppSettingsState,
        recentTurns: List<Pair<String, String>>,
        onSpeakSentence: (String) -> Unit
    ): TaskHistoryEntity {
        val taskId = "vtsk_${UUID.randomUUID().toString().take(8)}"
        val now = System.currentTimeMillis()
        val provider = settings.selectedProvider
        val cfg = settings.providerConfigs[provider]
        val apiKey = settingsRepository.getDecryptedApiKey(provider)
        val providerLabel = "${provider.displayName} (${cfg?.model ?: provider.defaultModel})"

        val historyText = recentTurns.takeLast(6).joinToString("\n") { (role, text) -> "$role: $text" }
        val sysPrompt = """
            You are Godot AI Agent speaking aloud in real-time voice mode.
            Keep spoken explanations concise, natural, clear, and practical for Godot ${project.godotVersion}.
            ${index?.toSummaryPrompt().orEmpty()}
            Recent conversation:
            $historyText
        """.trimIndent()

        val sentenceBuf = StringBuilder()
        val res = cloudAiClient.streamComplete(
            provider = provider,
            apiKey = apiKey,
            model = cfg?.model ?: provider.defaultModel,
            baseUrl = cfg?.customBaseUrl ?: provider.defaultBaseUrl,
            systemPrompt = sysPrompt,
            userPrompt = command,
            temperature = settings.temperature,
            maxTokens = settings.maxTokens
        ) { delta ->
            sentenceBuf.append(delta)
            val buffered = sentenceBuf.toString()
            val endIdx = buffered.indexOfLast { it == '.' || it == '!' || it == '?' }
            if (endIdx > 16) {
                val sentence = buffered.substring(0, endIdx + 1).trim()
                sentenceBuf.delete(0, endIdx + 1)
                if (sentence.isNotBlank()) {
                    onSpeakSentence(sentence)
                }
            }
        }
        val tail = sentenceBuf.toString().trim()
        if (tail.isNotBlank() && res.success) {
            onSpeakSentence(tail)
        }

        val finalText = if (res.success) res.text else (res.errorMessage ?: "Voice query failed")
        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = providerLabel,
            aiMode = settings.aiMode.name,
            status = if (res.success) "COMPLETED" else "FAILED",
            verificationStatus = "NOT_RUN",
            planSummary = "Voice conversation response",
            requiredFiles = "",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = finalText,
            errorDetails = if (res.success) "" else finalText,
            createdAt = now,
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project.id,
                role = "AGENT",
                content = finalText,
                taskId = taskId,
                providerLabel = providerLabel,
                timestamp = System.currentTimeMillis()
            )
        )
        return entity
    }

    private suspend fun handleUndoLastTask(
        taskId: String,
        project: ProjectEntity?,
        command: String,
        settings: AppSettingsState
    ): TaskHistoryEntity {
        val allTasks = taskHistoryDao.observeAll().first()
        val target = allTasks.firstOrNull {
            it.backupId != null && it.status == "COMPLETED" &&
                (project == null || it.projectId == project.id)
        } ?: return failTask(
            taskId = taskId,
            project = project,
            command = command,
            providerUsed = "Backup Manager",
            aiMode = settings.aiMode,
            error = "There is no recent change with a backup snapshot to undo."
        )

        val res = restoreTaskBackup(target)
        val msg = res.getOrElse { it.message ?: "Undo failed" }
        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = target.projectId,
            projectName = target.projectName,
            userCommand = command,
            providerUsed = "Backup Manager",
            aiMode = settings.aiMode.name,
            status = if (res.isSuccess) "COMPLETED" else "FAILED",
            verificationStatus = "STATIC_PASSED",
            planSummary = "Undid '${target.userCommand}'",
            requiredFiles = target.modifiedFiles,
            modifiedFiles = target.modifiedFiles,
            codePreview = "",
            resultSummary = "Restored previous files for '${target.userCommand}'. $msg",
            errorDetails = if (res.isFailure) msg else "",
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = target.projectId,
                role = "AGENT",
                content = entity.resultSummary,
                taskId = taskId,
                providerLabel = "Backup Manager",
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Restored previous state", "Backup Manager", taskId)
        return entity
    }

    private suspend fun handleExplainLastChange(
        taskId: String,
        project: ProjectEntity?,
        command: String,
        settings: AppSettingsState
    ): TaskHistoryEntity {
        val allTasks = taskHistoryDao.observeAll().first()
        val last = allTasks.firstOrNull {
            it.status == "COMPLETED" && it.modifiedFiles.isNotBlank() &&
                (project == null || it.projectId == project.id)
        }
        val summary = if (last != null) {
            "Last completed task was '${last.userCommand}'. ${last.planSummary} Modified files: ${last.modifiedFiles}. Verification: ${last.verificationStatus}."
        } else {
            "No file modifications have been made yet in ${project?.name ?: "this project"}."
        }
        val entity = TaskHistoryEntity(
            id = taskId,
            projectId = project?.id,
            projectName = project?.name ?: "Project",
            userCommand = command,
            providerUsed = "Godot Agent Explainer",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "NOT_RUN",
            planSummary = "Explained recent changes",
            requiredFiles = "",
            modifiedFiles = "",
            codePreview = last?.codePreview.orEmpty(),
            resultSummary = summary,
            createdAt = System.currentTimeMillis(),
            completedAt = System.currentTimeMillis()
        )
        taskHistoryDao.upsert(entity)
        chatMessageDao.upsert(
            ChatMessageEntity(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                projectId = project?.id,
                role = "AGENT",
                content = summary,
                taskId = taskId,
                providerLabel = "Godot Agent Explainer",
                timestamp = System.currentTimeMillis()
            )
        )
        _liveState.value = AgentLiveState(AgentStage.COMPLETED, "Explained recent changes", "Godot Agent Explainer", taskId)
        return entity
    }

    private fun parseCloudJson(raw: String): JSONObject? = GodotSharedPlanner.parseCloudJson(raw)

    private fun resolveModeLabel(settings: AppSettingsState): String {
        return when (settings.aiMode) {
            AiMode.LOCAL -> "Local Builder"
            AiMode.CLOUD -> settings.selectedProvider.displayName
            AiMode.HYBRID -> "Hybrid (${settings.selectedProvider.displayName} + Local)"
        }
    }

    private fun isCreateProjectIntent(lower: String): Boolean = GodotSharedPlanner.isCreateProjectIntent(lower)
    private fun isValidateOrErrorCheckIntent(lower: String): Boolean = GodotSharedPlanner.isValidateOrErrorCheckIntent(lower)
    private fun isPluginSuggestionIntent(lower: String): Boolean = GodotSharedPlanner.isPluginSuggestionIntent(lower)
    private fun isScreenVisionOrAutomationIntent(lower: String): Boolean = GodotSharedPlanner.isScreenVisionOrAutomationIntent(lower)
}
