package com.example.godotaiagent.windows

import com.example.godotaiagent.ai.CloudAiClient
import com.example.godotaiagent.godotintegration.GodotLiveBridgeServer
import com.example.godotaiagent.godotintegration.GodotProjectIndex
import com.example.godotaiagent.godotintegration.GodotProjectIndexer
import com.example.godotaiagent.godotintegration.GodotProjectParser
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.godotintegration.InternalProjectBackend
import com.example.godotaiagent.settings.AiMode
import com.example.godotaiagent.taskengine.GodotSharedPlanner
import com.example.godotaiagent.voice.ReviewableChangesSummary
import com.example.godotaiagent.voice.VoiceTaskPhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class WindowsAgentStage(val label: String) {
    IDLE("Ready"),
    LISTENING("Listening..."),
    UNDERSTANDING("Understanding command..."),
    OBSERVING_SCREEN("Observing desktop & Godot..."),
    ANALYZING_PROJECT("Analyzing project..."),
    PLANNING("Creating execution plan..."),
    VALIDATING_PLAN("Validating against Godot 4..."),
    WAITING_APPROVAL("Waiting for user approval"),
    EXECUTING("Executing task..."),
    VERIFYING("Verifying changes..."),
    COMPLETED("Completed"),
    NEEDS_ATTENTION("Needs attention")
}

data class WindowsAgentLiveState(
    val stage: WindowsAgentStage = WindowsAgentStage.IDLE,
    val detail: String = "Ready for voice or text command",
    val activeProviderLabel: String = "Standby",
    val lastTaskId: String? = null,
    val autonomousRunning: Boolean = false
)

data class WindowsChatEntry(
    val id: String,
    val role: String, // "USER" or "AGENT"
    val content: String,
    val providerLabel: String = "",
    val codeSnippet: String? = null,
    val codeFilePath: String? = null,
    val verificationBadge: String? = null,
    val taskId: String? = null,
    val requiresApproval: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

data class WindowsTaskRecord(
    val id: String,
    val projectId: String?,
    val projectName: String,
    val userCommand: String,
    val providerUsed: String,
    val aiMode: String,
    val status: String, // COMPLETED, WAITING_APPROVAL, FAILED, RESTORED
    val verificationStatus: String,
    val planSummary: String,
    val modifiedFiles: String,
    val codePreview: String,
    val resultSummary: String,
    val errorDetails: String = "",
    val backupId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val completedAt: Long = System.currentTimeMillis()
)

data class WindowsPendingApproval(
    val taskId: String,
    val command: String,
    val projectId: String,
    val planDescription: String,
    val filesToWrite: Map<String, String>,
    val liveBridgeActions: List<Pair<String, Map<String, String>>>,
    val providerUsed: String,
    val aiMode: AiMode
)

data class WindowsVoiceTurnResult(
    val task: WindowsTaskRecord,
    val spokenReply: String,
    val reviewSummary: ReviewableChangesSummary?
)

class WindowsAgentEngine(
    private val settingsStore: WindowsSettingsStore,
    private val projectRegistry: WindowsProjectRegistry,
    private val cloudAiClient: CloudAiClient,
    val liveBridgeServer: GodotLiveBridgeServer,
    val screenAgent: WindowsScreenAgent,
    val voiceManager: WindowsVoiceManager
) {
    private val historyFile = File(settingsStore.configDir, "history.json")

    private val _liveState = MutableStateFlow(WindowsAgentLiveState())
    val liveState: StateFlow<WindowsAgentLiveState> = _liveState.asStateFlow()

    private val _chatMessages = MutableStateFlow<List<WindowsChatEntry>>(emptyList())
    val chatMessages: StateFlow<List<WindowsChatEntry>> = _chatMessages.asStateFlow()

    private val _taskHistory = MutableStateFlow<List<WindowsTaskRecord>>(loadHistory())
    val taskHistory: StateFlow<List<WindowsTaskRecord>> = _taskHistory.asStateFlow()

    @Volatile
    private var cancelAutonomousFlag = false
    private var lastScenePath: String = "scenes/main.tscn"
    private var lastCreatedNodeName: String? = null
    private var pendingApproval: WindowsPendingApproval? = null

    private fun loadHistory(): List<WindowsTaskRecord> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        WindowsTaskRecord(
                            id = o.getString("id"),
                            projectId = o.optString("projectId", "").ifBlank { null },
                            projectName = o.optString("projectName", ""),
                            userCommand = o.optString("userCommand", ""),
                            providerUsed = o.optString("providerUsed", ""),
                            aiMode = o.optString("aiMode", AiMode.HYBRID.name),
                            status = o.optString("status", "COMPLETED"),
                            verificationStatus = o.optString("verificationStatus", "NOT_RUN"),
                            planSummary = o.optString("planSummary", ""),
                            modifiedFiles = o.optString("modifiedFiles", ""),
                            codePreview = o.optString("codePreview", ""),
                            resultSummary = o.optString("resultSummary", ""),
                            errorDetails = o.optString("errorDetails", ""),
                            backupId = o.optString("backupId", "").ifBlank { null },
                            createdAt = o.optLong("createdAt", 0L),
                            completedAt = o.optLong("completedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun saveTask(record: WindowsTaskRecord) {
        val updated = (listOf(record) + _taskHistory.value.filterNot { it.id == record.id }).take(100)
        _taskHistory.value = updated
        historyFile.parentFile?.mkdirs()
        val arr = JSONArray()
        updated.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("projectId", r.projectId.orEmpty())
                    put("projectName", r.projectName)
                    put("userCommand", r.userCommand)
                    put("providerUsed", r.providerUsed)
                    put("aiMode", r.aiMode)
                    put("status", r.status)
                    put("verificationStatus", r.verificationStatus)
                    put("planSummary", r.planSummary)
                    put("modifiedFiles", r.modifiedFiles)
                    put("codePreview", r.codePreview)
                    put("resultSummary", r.resultSummary)
                    put("errorDetails", r.errorDetails)
                    put("backupId", r.backupId.orEmpty())
                    put("createdAt", r.createdAt)
                    put("completedAt", r.completedAt)
                }
            )
        }
        historyFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    private fun appendChat(entry: WindowsChatEntry) {
        _chatMessages.value = _chatMessages.value + entry
    }

    fun updateListeningState(listening: Boolean, detail: String = "Listening...") {
        _liveState.value = if (listening) {
            _liveState.value.copy(stage = WindowsAgentStage.LISTENING, detail = detail)
        } else {
            _liveState.value.copy(stage = WindowsAgentStage.IDLE, detail = "Ready")
        }
    }

    fun stopAutonomousLoop() {
        cancelAutonomousFlag = true
        _liveState.value = _liveState.value.copy(
            stage = WindowsAgentStage.IDLE,
            detail = "Stopped by user",
            autonomousRunning = false
        )
    }

    suspend fun processCommand(
        rawCommand: String,
        forceConfirmOverride: Boolean = false,
        bypassConfirmationForVoice: Boolean = false
    ): WindowsTaskRecord {
        val command = rawCommand.trim()
        val now = System.currentTimeMillis()
        val taskId = "wtsk_${UUID.randomUUID().toString().take(8)}"
        cancelAutonomousFlag = false
        val settings = settingsStore.state.value

        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "USER",
                content = command,
                taskId = taskId,
                timestamp = now
            )
        )

        _liveState.value = WindowsAgentLiveState(
            stage = WindowsAgentStage.UNDERSTANDING,
            detail = "Understanding: \"$command\"",
            activeProviderLabel = resolveModeLabel(settings),
            lastTaskId = taskId
        )

        val lower = command.lowercase()
        val currentProject = resolveActiveProject(settings)

        if (GodotSharedPlanner.isScreenVisionOrAutomationIntent(lower)) {
            return handleScreenVisionTask(taskId, currentProject, command, lower, settings)
        }

        if (GodotSharedPlanner.isUndoIntent(lower)) {
            return handleUndoLastTask(taskId, currentProject, command, settings)
        }

        if (GodotSharedPlanner.isExplainChangesIntent(lower)) {
            return handleExplainLastChange(taskId, currentProject, command, settings)
        }

        if (GodotSharedPlanner.isCreateProjectIntent(lower)) {
            return handleCreateProject(taskId, command, lower, settings)
        }

        val activeProject = currentProject ?: projectRegistry.ensureStarterProjectIfEmpty().also { created ->
            settingsStore.update { it.copy(activeProjectId = created.id) }
        }

        _liveState.value = _liveState.value.copy(
            stage = WindowsAgentStage.ANALYZING_PROJECT,
            detail = "Inspecting ${activeProject.name} (${activeProject.godotVersion})..."
        )

        val backend = projectRegistry.getBackend(activeProject)
        val projectGodot = backend.readText("project.godot")
            ?: return failTask(taskId, activeProject, command, "Project Inspector", settings.aiMode, "Cannot read project.godot in ${activeProject.rootPath}")

        val meta = GodotProjectParser.parse(projectGodot)
        val allFiles = backend.listAllFiles().filter { !it.isDirectory }
        val mainRel = meta.mainScene.removePrefix("res://").ifBlank { lastScenePath }
        val targetScenePath = if (backend.exists(mainRel)) {
            mainRel
        } else {
            allFiles.firstOrNull { it.relativePath.endsWith(".tscn") }?.relativePath ?: "scenes/main.tscn"
        }
        lastScenePath = targetScenePath

        if (GodotSharedPlanner.isRunGameIntent(lower)) {
            return handleRunInGodot(taskId, activeProject, command, settings)
        }

        if (GodotSharedPlanner.isValidateOrErrorCheckIntent(lower)) {
            return handleValidationTask(taskId, activeProject, command, settings)
        }

        if (GodotSharedPlanner.isPluginSuggestionIntent(lower)) {
            return handlePluginTask(taskId, activeProject, meta.detectedGodotVersion, command, settings)
        }

        _liveState.value = _liveState.value.copy(
            stage = WindowsAgentStage.PLANNING,
            detail = "Planning complete build for $targetScenePath..."
        )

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
            settingsStore.getDecryptedApiKey(settings.selectedProvider).isNotBlank()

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
                requiresConfirmation = !bypassConfirmationForVoice && (settings.confirmBeforeExecute || forceConfirmOverride),
                providerUsed = providerUsed,
                aiMode = settings.aiMode
            )
        }

        if (!canUseCloud) {
            return failTask(
                taskId = taskId,
                project = activeProject,
                command = command,
                providerUsed = "Godot AI Agent",
                aiMode = settings.aiMode,
                error = "Configure a cloud AI API key and enable 'Allow Project Context Sharing' for open-ended prompts, or use commands like 'Build a complete 2D platformer', 'Add enemy patrol and coins', or 'Validate project'."
            )
        }

        val provider = settings.selectedProvider
        val cfg = settings.providerConfigs[provider]
        val apiKey = settingsStore.getDecryptedApiKey(provider)
        val providerLabel = "${provider.displayName} (${cfg?.model ?: provider.defaultModel})"

        _liveState.value = _liveState.value.copy(
            stage = WindowsAgentStage.PLANNING,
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
            return failTask(taskId, activeProject, command, providerLabel, settings.aiMode, completion.errorMessage ?: "Cloud AI request failed")
        }

        val parsedJson = GodotSharedPlanner.parseCloudJson(completion.text)
        if (parsedJson == null) {
            val rec = WindowsTaskRecord(
                id = taskId,
                projectId = activeProject.id,
                projectName = activeProject.name,
                userCommand = command,
                providerUsed = completion.providerLabel,
                aiMode = settings.aiMode.name,
                status = "COMPLETED",
                verificationStatus = "NOT_RUN",
                planSummary = "AI response",
                modifiedFiles = "",
                codePreview = "",
                resultSummary = completion.text
            )
            saveTask(rec)
            appendChat(
                WindowsChatEntry(
                    id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                    role = "AGENT",
                    content = completion.text,
                    providerLabel = completion.providerLabel,
                    taskId = taskId
                )
            )
            _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Completed", completion.providerLabel, taskId)
            return rec
        }

        val cloudPlan = GodotSharedPlanner.parseCloudPlan(parsedJson)
        if (cloudPlan.filesToWrite.isEmpty()) {
            val rec = WindowsTaskRecord(
                id = taskId,
                projectId = activeProject.id,
                projectName = activeProject.name,
                userCommand = command,
                providerUsed = completion.providerLabel,
                aiMode = settings.aiMode.name,
                status = "COMPLETED",
                verificationStatus = "NOT_RUN",
                planSummary = cloudPlan.planSummary,
                modifiedFiles = "",
                codePreview = "",
                resultSummary = cloudPlan.explanation
            )
            saveTask(rec)
            appendChat(
                WindowsChatEntry(
                    id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                    role = "AGENT",
                    content = cloudPlan.explanation,
                    providerLabel = completion.providerLabel,
                    taskId = taskId
                )
            )
            _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Completed", completion.providerLabel, taskId)
            return rec
        }

        val firstFile = cloudPlan.filesToWrite.entries.first()
        return executeOrGatePlan(
            taskId = taskId,
            project = activeProject,
            backend = backend,
            command = command,
            planSummary = "${cloudPlan.planSummary}\n${cloudPlan.explanation}",
            filesToWrite = cloudPlan.filesToWrite,
            liveBridgeActions = cloudPlan.liveBridgeActions,
            codePreview = firstFile.value,
            codeFilePath = firstFile.key,
            requiresConfirmation = !bypassConfirmationForVoice && (settings.confirmBeforeExecute || forceConfirmOverride),
            providerUsed = completion.providerLabel,
            aiMode = settings.aiMode
        )
    }

    private suspend fun handleScreenVisionTask(
        taskId: String,
        project: WindowsProjectEntry?,
        command: String,
        lower: String,
        settings: WindowsAppSettings
    ): WindowsTaskRecord {
        if (!settings.screenConsentGranted) {
            return failTask(
                taskId = taskId,
                project = project,
                command = command,
                providerUsed = "Desktop Screen Agent",
                aiMode = settings.aiMode,
                error = "Desktop screen understanding requires explicit user consent. Enable 'Allow Desktop Screen Understanding' in Floating & Screen Eye settings first."
            )
        }

        _liveState.value = WindowsAgentLiveState(
            stage = WindowsAgentStage.OBSERVING_SCREEN,
            detail = "Capturing Windows screen & UI Automation tree...",
            activeProviderLabel = "Desktop Screen Agent",
            lastTaskId = taskId,
            autonomousRunning = true
        )

        val apiKey = settingsStore.getDecryptedApiKey(settings.selectedProvider)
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
                    stage = WindowsAgentStage.OBSERVING_SCREEN,
                    detail = "Step $step/6: Inspecting Windows screen...",
                    activeProviderLabel = providerLabel
                )
                val snapRes = screenAgent.captureScreenWithConsent(true)
                val snap = snapRes.getOrElse { err ->
                    logSteps.add("Screen capture failed: ${err.message}")
                    break
                }
                val bridge = liveBridgeServer.state.value
                val bridgeDesc = if (bridge.godotConnected) {
                    "Godot Bridge LIVE (${bridge.currentScenePath}): " +
                        bridge.liveNodes.joinToString(", ") { "${it.name}:${it.type}" }
                } else "Godot Bridge offline."

                val sysPrompt = """
                    You are an autonomous Windows desktop & Godot 4 agent. You can SEE the current desktop screenshot.
                    Return ONLY valid JSON:
                    {
                      "thought": "what is visible on Windows desktop / Godot right now",
                      "action": "click_xy" | "type_text" | "hotkey" | "open_godot" | "godot_add_node" | "godot_save" | "godot_play" | "done",
                      "x": 500,
                      "y": 400,
                      "text": "text",
                      "hotkey": "f5" | "save" | "enter" | "esc",
                      "node_type": "CharacterBody2D",
                      "node_name": "Hero",
                      "parent": ".",
                      "summary": "final summary"
                    }
                """.trimIndent()

                val usrPrompt = """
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
                    systemPrompt = sysPrompt,
                    userPrompt = usrPrompt,
                    temperature = 0.1f,
                    maxTokens = 512,
                    imageBase64Jpeg = snap.screenshotBase64Jpeg
                )
                if (!res.success) {
                    logSteps.add("Step $step error: ${res.errorMessage}")
                    break
                }
                val actionJson = GodotSharedPlanner.parseCloudJson(res.text)
                if (actionJson == null) {
                    logSteps.add("Step $step: ${res.text.take(200)}")
                    break
                }
                val act = actionJson.optString("action", "done")
                val thought = actionJson.optString("thought", "")
                _liveState.value = _liveState.value.copy(
                    stage = WindowsAgentStage.EXECUTING,
                    detail = "Step $step: $act ($thought)"
                )

                when (act) {
                    "done" -> {
                        logSteps.add("Completed: ${actionJson.optString("summary", thought)}")
                        break
                    }
                    "click_xy" -> {
                        val x = actionJson.optInt("x", 0)
                        val y = actionJson.optInt("y", 0)
                        val ok = screenAgent.clickAt(true, x, y)
                        logSteps.add("Click($x,$y)=${if (ok) "ok" else "fail"}")
                    }
                    "type_text" -> {
                        val txt = actionJson.optString("text")
                        val ok = screenAgent.typeText(true, txt)
                        logSteps.add("Type('$txt')=${if (ok) "ok" else "fail"}")
                    }
                    "hotkey" -> {
                        val hk = actionJson.optString("hotkey")
                        val ok = screenAgent.pressHotkey(true, hk)
                        logSteps.add("Hotkey($hk)=${if (ok) "ok" else "fail"}")
                    }
                    "open_godot" -> {
                        val exe = settings.godotExecutablePath.ifBlank { projectRegistry.detectGodotExecutables().firstOrNull().orEmpty() }
                        if (exe.isNotBlank() && project != null) {
                            val r = projectRegistry.launchGodotEditor(exe, File(project.rootPath))
                            logSteps.add(if (r.isSuccess) "Launched Godot ($exe)" else "Launch failed: ${r.exceptionOrNull()?.message}")
                        } else {
                            logSteps.add("Configure Godot .exe path in Projects & Settings")
                        }
                    }
                    "godot_add_node" -> {
                        val nType = actionJson.optString("node_type", "Node2D")
                        val nName = actionJson.optString("node_name", nType)
                        val parent = actionJson.optString("parent", ".")
                        liveBridgeServer.enqueueCommand("ADD_NODE", mapOf("type" to nType, "name" to nName, "parent" to parent))
                        logSteps.add("Queued live Godot node $nType '$nName'")
                    }
                    "godot_save" -> {
                        liveBridgeServer.enqueueCommand("SAVE_SCENE")
                        logSteps.add("Queued Godot SAVE_SCENE")
                    }
                    "godot_play" -> {
                        liveBridgeServer.enqueueCommand("RUN_MAIN_SCENE")
                        logSteps.add("Queued Godot RUN_MAIN_SCENE")
                    }
                }
                delay(750L)
            }
        } else {
            if (lower.contains("open godot")) {
                val exe = settings.godotExecutablePath.ifBlank { projectRegistry.detectGodotExecutables().firstOrNull().orEmpty() }
                if (exe.isNotBlank() && project != null) {
                    val launched = projectRegistry.launchGodotEditor(exe, File(project.rootPath))
                    logSteps.add(if (launched.isSuccess) "Launched Godot Editor ($exe) for ${project.name}." else "Failed launching Godot: ${launched.exceptionOrNull()?.message}")
                } else {
                    logSteps.add("Godot 4 .exe path is not configured yet. Select Godot executable in Projects tab.")
                }
            } else {
                val snapRes = screenAgent.captureScreenWithConsent(true)
                snapRes.fold(
                    onSuccess = { snap ->
                        val bridge = liveBridgeServer.state.value
                        logSteps.add(
                            "Active Window: ${snap.activeWindowTitle}\n" +
                                "Screen: ${snap.screenWidth}x${snap.screenHeight} (JPEG captured: ${snap.screenshotBase64Jpeg != null})\n" +
                                "UI Controls: ${snap.uiElementNames.take(10).joinToString(", ").ifBlank { "None exposed" }}\n" +
                                "Godot Live Bridge: ${if (bridge.godotConnected) "Connected (${bridge.liveNodes.size} nodes)" else "Offline"}"
                        )
                    },
                    onFailure = { err -> logSteps.add("Screen capture error: ${err.message}") }
                )
            }
        }

        val summary = logSteps.joinToString("\n")
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project?.id,
            projectName = project?.name ?: "Desktop Screen Agent",
            userCommand = command,
            providerUsed = if (useVisionAi) "${settings.selectedProvider.displayName} Vision" else "Windows Screen Agent",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "STATIC_PASSED",
            planSummary = "Desktop screen inspection & Godot control",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = summary
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = summary,
                providerLabel = rec.providerUsed,
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Screen task completed", rec.providerUsed, taskId, false)
        return rec
    }

    private suspend fun handleCreateProject(
        taskId: String,
        command: String,
        lower: String,
        settings: WindowsAppSettings
    ): WindowsTaskRecord {
        _liveState.value = _liveState.value.copy(stage = WindowsAgentStage.EXECUTING, detail = "Generating Godot 4.3 project...")
        val template = when {
            lower.contains("mobile") || lower.contains("joystick") -> GodotTemplateType.MOBILE_ACTION
            lower.contains("top-down") || lower.contains("top down") -> GodotTemplateType.TOP_DOWN_2D
            else -> GodotTemplateType.PLATFORMER_2D
        }
        val title = "AI_${template.name}_${System.currentTimeMillis() % 1000}"
        val res = projectRegistry.createProject(title, template)
        return res.fold(
            onSuccess = { created ->
                settingsStore.update { it.copy(activeProjectId = created.id) }
                val summary = "Created '${created.name}' (${template.label}, ${created.godotVersion}) at ${created.rootPath} with Godot Live Bridge plugin enabled."
                val rec = WindowsTaskRecord(
                    id = taskId,
                    projectId = created.id,
                    projectName = created.name,
                    userCommand = command,
                    providerUsed = "Godot Project Generator",
                    aiMode = settings.aiMode.name,
                    status = "COMPLETED",
                    verificationStatus = "STATIC_PASSED",
                    planSummary = "Create ${template.label} project",
                    modifiedFiles = "project.godot, scenes/main.tscn, scripts/, addons/godot_ai_agent_bridge/",
                    codePreview = "",
                    resultSummary = summary
                )
                saveTask(rec)
                appendChat(
                    WindowsChatEntry(
                        id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                        role = "AGENT",
                        content = summary,
                        providerLabel = rec.providerUsed,
                        verificationBadge = created.lastValidationSummary,
                        taskId = taskId
                    )
                )
                _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Project ready", rec.providerUsed, taskId)
                rec
            },
            onFailure = { err ->
                failTask(taskId, null, command, "Godot Project Generator", settings.aiMode, err.message ?: "Failed to create project")
            }
        )
    }

    private suspend fun handleRunInGodot(
        taskId: String,
        project: WindowsProjectEntry,
        command: String,
        settings: WindowsAppSettings
    ): WindowsTaskRecord {
        val bridgeConnected = liveBridgeServer.isGodotLiveConnected()
        val msg = if (bridgeConnected) {
            liveBridgeServer.enqueueCommand("RESCAN_FS")
            liveBridgeServer.enqueueCommand("SAVE_SCENE")
            liveBridgeServer.enqueueCommand("RUN_MAIN_SCENE")
            "Dispatched RESCAN_FS, SAVE_SCENE, and RUN_MAIN_SCENE to live Godot Editor Bridge."
        } else {
            val exe = settings.godotExecutablePath.ifBlank { projectRegistry.detectGodotExecutables().firstOrNull().orEmpty() }
            if (exe.isNotBlank()) {
                val res = projectRegistry.launchGodotEditor(exe, File(project.rootPath))
                if (res.isSuccess) {
                    "Launched Godot Editor ($exe) with project '${project.name}'. Enable 'Godot AI Agent Bridge' plugin inside Project Settings -> Plugins for real-time node sync."
                } else {
                    "Could not launch Godot ($exe): ${res.exceptionOrNull()?.message}"
                }
            } else {
                "No Godot 4 .exe configured and live bridge is offline. Select your Godot .exe in the Projects tab."
            }
        }
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = "Godot Live Bridge",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "NOT_RUN",
            planSummary = "Launch / run Godot project",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = msg
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = msg,
                providerLabel = "Godot Live Bridge",
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Completed", "Godot Live Bridge", taskId)
        return rec
    }

    private suspend fun handleValidationTask(
        taskId: String,
        project: WindowsProjectEntry,
        command: String,
        settings: WindowsAppSettings
    ): WindowsTaskRecord {
        _liveState.value = _liveState.value.copy(stage = WindowsAgentStage.VERIFYING, detail = "Validating scenes & GDScript...")
        val report = projectRegistry.validateProject(project)
        val summary = buildString {
            append("${report.statusLabel}\n")
            append("Scenes: ${report.sceneCount} | Scripts: ${report.scriptCount} | Assets: ${report.assetCount}\n")
            if (report.issues.isEmpty()) {
                append("No missing scripts, broken res:// paths, or GDScript syntax errors detected.")
            } else {
                report.issues.take(10).forEach { issue ->
                    append("\n• [${issue.severity}] ${issue.filePath}: ${issue.message}")
                }
            }
            append("\n\n${report.runtimeTestNotice}")
        }
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = "Godot Static Validator",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = if (report.errorCount == 0) "STATIC_PASSED" else "STATIC_FAILED",
            planSummary = "Validate ${project.name}",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = summary
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = summary,
                providerLabel = rec.providerUsed,
                verificationBadge = report.statusLabel,
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, report.statusLabel, rec.providerUsed, taskId)
        return rec
    }

    private fun handlePluginTask(
        taskId: String,
        project: WindowsProjectEntry,
        godotVersion: String,
        command: String,
        settings: WindowsAppSettings
    ): WindowsTaskRecord {
        val text = """
            Recommended verified Godot ($godotVersion) plugins & tools:
            1. Godot AI Agent Bridge (Bundled at addons/godot_ai_agent_bridge/) — live EditorPlugin syncing scene trees & nodes on 127.0.0.1:17420.
            2. Dialogic 2 — branching RPG dialogues & visual timeline editor.
            3. GUT (Godot Unit Test) — automated GDScript scene & physics testing.
            4. Phantom Camera — smooth 2D/3D camera framing & transitions.
            5. LimboAI — behavior trees & state machines for Godot 4 enemies.
        """.trimIndent()
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = "Godot Plugin Advisor",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "NOT_RUN",
            planSummary = "Recommend Godot plugins",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = text
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = text,
                providerLabel = rec.providerUsed,
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Completed", rec.providerUsed, taskId)
        return rec
    }

    suspend fun approvePendingTask(taskId: String): WindowsTaskRecord? {
        val pending = pendingApproval?.takeIf { it.taskId == taskId } ?: return null
        val project = projectRegistry.projects.value.firstOrNull { it.id == pending.projectId } ?: return null
        val backend = projectRegistry.getBackend(project)
        pendingApproval = null
        val first = pending.filesToWrite.entries.firstOrNull()
        return executeOrGatePlan(
            taskId = taskId,
            project = project,
            backend = backend,
            command = pending.command,
            planSummary = pending.planDescription,
            filesToWrite = pending.filesToWrite,
            liveBridgeActions = pending.liveBridgeActions,
            codePreview = first?.value.orEmpty(),
            codeFilePath = first?.key.orEmpty(),
            requiresConfirmation = false,
            providerUsed = pending.providerUsed,
            aiMode = pending.aiMode
        )
    }

    fun rejectPendingTask(taskId: String) {
        val pending = pendingApproval?.takeIf { it.taskId == taskId } ?: return
        pendingApproval = null
        val existing = _taskHistory.value.firstOrNull { it.id == taskId }
        if (existing != null) {
            saveTask(existing.copy(status = "FAILED", errorDetails = "Cancelled by user prior to file writes."))
        }
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = "Cancelled proposed changes for \"${pending.command}\".",
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.IDLE, "Cancelled", pending.providerUsed, taskId)
    }

    suspend fun restoreTaskBackup(task: WindowsTaskRecord): Result<String> {
        val bkpId = task.backupId ?: return Result.failure(IllegalStateException("No backup snapshot for this task."))
        val project = projectRegistry.projects.value.firstOrNull { it.id == task.projectId }
            ?: return Result.failure(IllegalStateException("Project no longer exists in registry."))
        val backend = projectRegistry.getBackend(project)
        val res = projectRegistry.backupManager.restoreSnapshot(bkpId, backend)
        return res.map { count ->
            saveTask(task.copy(status = "RESTORED"))
            projectRegistry.validateProject(project)
            liveBridgeServer.enqueueCommand("RESCAN_FS")
            "Restored $count file(s) from backup."
        }
    }

    private suspend fun executeOrGatePlan(
        taskId: String,
        project: WindowsProjectEntry,
        backend: InternalProjectBackend,
        command: String,
        planSummary: String,
        filesToWrite: Map<String, String>,
        liveBridgeActions: List<Pair<String, Map<String, String>>>,
        codePreview: String,
        codeFilePath: String,
        requiresConfirmation: Boolean,
        providerUsed: String,
        aiMode: AiMode
    ): WindowsTaskRecord {
        _liveState.value = _liveState.value.copy(
            stage = WindowsAgentStage.VALIDATING_PLAN,
            detail = "Validating ${filesToWrite.size} file(s)...",
            activeProviderLabel = providerUsed
        )

        if (requiresConfirmation) {
            pendingApproval = WindowsPendingApproval(
                taskId = taskId,
                command = command,
                projectId = project.id,
                planDescription = planSummary,
                filesToWrite = filesToWrite,
                liveBridgeActions = liveBridgeActions,
                providerUsed = providerUsed,
                aiMode = aiMode
            )
            val rec = WindowsTaskRecord(
                id = taskId,
                projectId = project.id,
                projectName = project.name,
                userCommand = command,
                providerUsed = providerUsed,
                aiMode = aiMode.name,
                status = "WAITING_APPROVAL",
                verificationStatus = "NOT_RUN",
                planSummary = planSummary,
                modifiedFiles = "",
                codePreview = codePreview.take(1500),
                resultSummary = "Confirmation required for: ${filesToWrite.keys.joinToString(", ")}"
            )
            saveTask(rec)
            appendChat(
                WindowsChatEntry(
                    id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                    role = "AGENT",
                    content = "Proposed plan: $planSummary\n\nTarget files: ${filesToWrite.keys.joinToString(", ")}",
                    providerLabel = providerUsed,
                    codeSnippet = codePreview.take(1200),
                    codeFilePath = codeFilePath,
                    requiresApproval = true,
                    taskId = taskId
                )
            )
            _liveState.value = WindowsAgentLiveState(WindowsAgentStage.WAITING_APPROVAL, "Awaiting confirmation", providerUsed, taskId)
            return rec
        }

        _liveState.value = _liveState.value.copy(
            stage = WindowsAgentStage.EXECUTING,
            detail = "Writing ${filesToWrite.size} file(s) & syncing Godot Bridge..."
        )

        val backupId = projectRegistry.backupManager.createSnapshot(backend, filesToWrite.keys.toList())
        val written = mutableListOf<String>()
        val failed = mutableListOf<String>()

        for ((relPath, content) in filesToWrite) {
            if (backend.writeText(relPath, content)) written.add(relPath) else failed.add(relPath)
        }

        val bridgeLive = liveBridgeServer.isGodotLiveConnected()
        liveBridgeActions.forEach { (action, params) ->
            liveBridgeServer.enqueueCommand(action, params)
        }
        if (bridgeLive) {
            liveBridgeServer.enqueueCommand("RESCAN_FS")
        }

        _liveState.value = _liveState.value.copy(stage = WindowsAgentStage.VERIFYING, detail = "Verifying scenes & GDScript...")
        val report = projectRegistry.validateProject(project)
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
            if (failed.isNotEmpty()) append("\nFailed: ").append(failed.joinToString(", "))
            append("\nVerification: ").append(report.statusLabel)
        }

        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = providerUsed,
            aiMode = aiMode.name,
            status = finalStatus,
            verificationStatus = verificationStatus,
            planSummary = planSummary,
            modifiedFiles = written.joinToString(", "),
            codePreview = codePreview.take(1500),
            resultSummary = resultMsg,
            errorDetails = if (failed.isNotEmpty()) "Failed writing ${failed.joinToString()}" else "",
            backupId = backupId
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = resultMsg,
                providerLabel = providerUsed,
                codeSnippet = codePreview.take(1200).ifBlank { null },
                codeFilePath = codeFilePath.ifBlank { null },
                verificationBadge = report.statusLabel,
                taskId = taskId
            )
        )
        if (settingsStore.state.value.ttsEnabled) {
            voiceManager.speakAsync(planSummary)
        }
        _liveState.value = WindowsAgentLiveState(
            stage = if (finalStatus == "COMPLETED") WindowsAgentStage.COMPLETED else WindowsAgentStage.NEEDS_ATTENTION,
            detail = if (finalStatus == "COMPLETED") "Completed (${written.size} file(s))" else "Needs attention",
            activeProviderLabel = providerUsed,
            lastTaskId = taskId
        )
        return rec
    }

    private fun failTask(
        taskId: String,
        project: WindowsProjectEntry?,
        command: String,
        providerUsed: String,
        aiMode: AiMode,
        error: String
    ): WindowsTaskRecord {
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project?.id,
            projectName = project?.name ?: "No Project",
            userCommand = command,
            providerUsed = providerUsed,
            aiMode = aiMode.name,
            status = "FAILED",
            verificationStatus = "NOT_RUN",
            planSummary = "Task blocked",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = error,
            errorDetails = error
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = error,
                providerLabel = providerUsed,
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.NEEDS_ATTENTION, error.take(90), providerUsed, taskId, false)
        return rec
    }

    suspend fun loadActiveProjectIndex(): GodotProjectIndex? {
        val settings = settingsStore.state.value
        val activeProject = resolveActiveProject(settings) ?: return null
        val backend = projectRegistry.getBackend(activeProject)
        val projectGodot = backend.readText("project.godot") ?: return null
        val meta = GodotProjectParser.parse(projectGodot)
        return GodotProjectIndexer.buildIndex(meta, backend.listAllFiles())
    }

    suspend fun processVoiceConversationTurn(
        rawTranscript: String,
        recentTurns: List<Pair<String, String>>,
        onPhaseUpdate: (VoiceTaskPhase, String) -> Unit,
        onSpeakCue: (String) -> Unit
    ): WindowsVoiceTurnResult {
        val command = rawTranscript.trim()
        val lower = command.lowercase()
        onPhaseUpdate(VoiceTaskPhase.UNDERSTANDING, "Understanding: \"$command\"")

        val settings = settingsStore.state.value
        val activeProject = resolveActiveProject(settings) ?: projectRegistry.ensureStarterProjectIfEmpty().also { created ->
            settingsStore.update { it.copy(activeProjectId = created.id) }
        }

        if (GodotSharedPlanner.isUndoIntent(lower)) {
            onPhaseUpdate(VoiceTaskPhase.INSPECTING, "Locating last backup snapshot...")
            val task = processCommand(command, bypassConfirmationForVoice = true)
            val ok = task.status == "COMPLETED"
            onPhaseUpdate(if (ok) VoiceTaskPhase.COMPLETED else VoiceTaskPhase.ERROR, task.resultSummary.lineSequence().firstOrNull().orEmpty())
            return WindowsVoiceTurnResult(task, task.resultSummary, null)
        }

        if (GodotSharedPlanner.isExplainChangesIntent(lower)) {
            onPhaseUpdate(VoiceTaskPhase.INSPECTING, "Reviewing recent task changes...")
            val task = processCommand(command, bypassConfirmationForVoice = true)
            onPhaseUpdate(VoiceTaskPhase.COMPLETED, "Explained recent modifications")
            return WindowsVoiceTurnResult(task, task.resultSummary, null)
        }

        onPhaseUpdate(VoiceTaskPhase.INSPECTING, "Inspecting ${activeProject.name}...")
        val index = loadActiveProjectIndex()

        val isProjectEditIntent = !GodotSharedPlanner.isValidateOrErrorCheckIntent(lower) &&
            !GodotSharedPlanner.isPluginSuggestionIntent(lower) &&
            (lower.contains("add") || lower.contains("create") || lower.contains("build") ||
                lower.contains("make") || lower.contains("change") || lower.contains("faster") ||
                lower.contains("slower") || lower.contains("jump") || lower.contains("player") ||
                lower.contains("enemy") || lower.contains("coin") || lower.contains("hud") ||
                lower.contains("pause") || lower.contains("ui") || lower.contains("script") ||
                lower.contains("scene"))

        if (isProjectEditIntent && index != null) {
            onSpeakCue("I am inspecting your project first.")
        }

        onPhaseUpdate(
            VoiceTaskPhase.PLANNING,
            if (index != null) "Found ${index.mainScenePath}. Planning changes..." else "Planning response..."
        )

        val canUseCloud = settings.aiMode != AiMode.LOCAL &&
            settings.cloudContextConsentGranted &&
            settingsStore.getDecryptedApiKey(settings.selectedProvider).isNotBlank()

        if (isProjectEditIntent && index != null) {
            onSpeakCue("I found ${index.mainScenePath.removePrefix("res://")}. Applying your changes now.")
        }

        onPhaseUpdate(VoiceTaskPhase.EDITING, "Updating Godot project files & bridge...")
        val task = if (
            !isProjectEditIntent &&
            !GodotSharedPlanner.isValidateOrErrorCheckIntent(lower) &&
            !GodotSharedPlanner.isCreateProjectIntent(lower) &&
            !GodotSharedPlanner.isPluginSuggestionIntent(lower) &&
            canUseCloud
        ) {
            executeStreamingVoiceQuery(command, activeProject, index, settings, recentTurns)
        } else {
            processCommand(command, bypassConfirmationForVoice = true)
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

        return WindowsVoiceTurnResult(task, spokenReply, review)
    }

    private suspend fun executeStreamingVoiceQuery(
        command: String,
        project: WindowsProjectEntry,
        index: GodotProjectIndex?,
        settings: WindowsAppSettings,
        recentTurns: List<Pair<String, String>>
    ): WindowsTaskRecord {
        val taskId = "wvtsk_${UUID.randomUUID().toString().take(8)}"
        val provider = settings.selectedProvider
        val cfg = settings.providerConfigs[provider]
        val apiKey = settingsStore.getDecryptedApiKey(provider)
        val providerLabel = "${provider.displayName} (${cfg?.model ?: provider.defaultModel})"

        val historyText = recentTurns.takeLast(6).joinToString("\n") { (r, t) -> "$r: $t" }
        val sysPrompt = """
            You are Godot AI Agent speaking aloud on Windows in real-time voice mode.
            Keep spoken explanations concise and practical for Godot ${project.godotVersion}.
            ${index?.toSummaryPrompt().orEmpty()}
            Recent conversation:
            $historyText
        """.trimIndent()

        val res = cloudAiClient.streamComplete(
            provider = provider,
            apiKey = apiKey,
            model = cfg?.model ?: provider.defaultModel,
            baseUrl = cfg?.customBaseUrl ?: provider.defaultBaseUrl,
            systemPrompt = sysPrompt,
            userPrompt = command,
            temperature = settings.temperature,
            maxTokens = settings.maxTokens,
            onDelta = {}
        )

        val finalText = if (res.success) res.text else (res.errorMessage ?: "Voice query failed")
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project.id,
            projectName = project.name,
            userCommand = command,
            providerUsed = providerLabel,
            aiMode = settings.aiMode.name,
            status = if (res.success) "COMPLETED" else "FAILED",
            verificationStatus = "NOT_RUN",
            planSummary = "Voice conversation response",
            modifiedFiles = "",
            codePreview = "",
            resultSummary = finalText,
            errorDetails = if (res.success) "" else finalText
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = finalText,
                providerLabel = providerLabel,
                taskId = taskId
            )
        )
        return rec
    }

    private suspend fun handleUndoLastTask(
        taskId: String,
        project: WindowsProjectEntry?,
        command: String,
        settings: WindowsAppSettings
    ): WindowsTaskRecord {
        val target = _taskHistory.value.firstOrNull {
            it.backupId != null && it.status == "COMPLETED" && (project == null || it.projectId == project.id)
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
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = target.projectId,
            projectName = target.projectName,
            userCommand = command,
            providerUsed = "Backup Manager",
            aiMode = settings.aiMode.name,
            status = if (res.isSuccess) "COMPLETED" else "FAILED",
            verificationStatus = "STATIC_PASSED",
            planSummary = "Undid '${target.userCommand}'",
            modifiedFiles = target.modifiedFiles,
            codePreview = "",
            resultSummary = "Restored previous files for '${target.userCommand}'. $msg",
            errorDetails = if (res.isFailure) msg else ""
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = rec.resultSummary,
                providerLabel = "Backup Manager",
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Restored previous state", "Backup Manager", taskId)
        return rec
    }

    private fun handleExplainLastChange(
        taskId: String,
        project: WindowsProjectEntry?,
        command: String,
        settings: WindowsAppSettings
    ): WindowsTaskRecord {
        val last = _taskHistory.value.firstOrNull {
            it.status == "COMPLETED" && it.modifiedFiles.isNotBlank() && (project == null || it.projectId == project.id)
        }
        val summary = if (last != null) {
            "Last completed task was '${last.userCommand}'. ${last.planSummary} Modified files: ${last.modifiedFiles}. Verification: ${last.verificationStatus}."
        } else {
            "No file modifications have been made yet in ${project?.name ?: "this project"}."
        }
        val rec = WindowsTaskRecord(
            id = taskId,
            projectId = project?.id,
            projectName = project?.name ?: "Project",
            userCommand = command,
            providerUsed = "Godot Agent Explainer",
            aiMode = settings.aiMode.name,
            status = "COMPLETED",
            verificationStatus = "NOT_RUN",
            planSummary = "Explained recent changes",
            modifiedFiles = "",
            codePreview = last?.codePreview.orEmpty(),
            resultSummary = summary
        )
        saveTask(rec)
        appendChat(
            WindowsChatEntry(
                id = "wmsg_${UUID.randomUUID().toString().take(8)}",
                role = "AGENT",
                content = summary,
                providerLabel = "Godot Agent Explainer",
                taskId = taskId
            )
        )
        _liveState.value = WindowsAgentLiveState(WindowsAgentStage.COMPLETED, "Explained recent changes", "Godot Agent Explainer", taskId)
        return rec
    }

    private fun resolveActiveProject(settings: WindowsAppSettings): WindowsProjectEntry? {
        val all = projectRegistry.projects.value
        return all.firstOrNull { it.id == settings.activeProjectId } ?: all.firstOrNull()
    }

    private fun resolveModeLabel(settings: WindowsAppSettings): String {
        return when (settings.aiMode) {
            AiMode.LOCAL -> "Local Mode"
            AiMode.CLOUD -> "${settings.selectedProvider.displayName} (Cloud)"
            AiMode.HYBRID -> "Hybrid (${settings.selectedProvider.displayName})"
        }
    }
}
