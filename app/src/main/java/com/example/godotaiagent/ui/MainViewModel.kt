package com.example.godotaiagent.ui

import android.app.Application
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.godotaiagent.GodotAiAgentApp
import com.example.godotaiagent.ai.ConnectionTestResult
import com.example.godotaiagent.core.DeviceCapabilities
import com.example.godotaiagent.core.database.ChatMessageEntity
import com.example.godotaiagent.core.database.LocalModelEntity
import com.example.godotaiagent.core.database.ProjectEntity
import com.example.godotaiagent.core.database.TaskHistoryEntity
import com.example.godotaiagent.floatingassistant.FloatingAssistantService
import com.example.godotaiagent.godotintegration.GodotFileEntry
import com.example.godotaiagent.godotintegration.GodotProjectIndex
import com.example.godotaiagent.godotintegration.GodotProjectIndexer
import com.example.godotaiagent.godotintegration.GodotProjectParser
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.godotintegration.LiveGodotEditorState
import com.example.godotaiagent.godotintegration.ProjectValidationReport
import com.example.godotaiagent.screenagent.GodotScreenAgentService
import com.example.godotaiagent.screenagent.MediaProjectionHolder
import com.example.godotaiagent.settings.AiMode
import com.example.godotaiagent.settings.AiProviderType
import com.example.godotaiagent.settings.AppSettingsState
import com.example.godotaiagent.settings.FloatingEdgeSnap
import com.example.godotaiagent.taskengine.AgentLiveState
import com.example.godotaiagent.voice.LiveVoiceConversationState
import com.example.godotaiagent.voice.RealtimeVoiceSocket
import com.example.godotaiagent.voice.VoiceOrbState
import com.example.godotaiagent.voice.VoiceSessionState
import com.example.godotaiagent.voice.VoiceTaskPhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as GodotAiAgentApp
    private val container = app.container

    val settingsState: StateFlow<AppSettingsState> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettingsState())

    val projectsState: StateFlow<List<ProjectEntity>> = container.projectRepository.projectsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProjectState: StateFlow<ProjectEntity?> = combine(
        projectsState,
        settingsState
    ) { projects, settings ->
        projects.firstOrNull { it.id == settings.activeProjectId } ?: projects.firstOrNull()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val tasksState: StateFlow<List<TaskHistoryEntity>> = container.database.taskHistoryDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val chatMessagesState: StateFlow<List<ChatMessageEntity>> = container.database.chatMessageDao()
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val localModelsState: StateFlow<List<LocalModelEntity>> = container.localModelRepository.modelsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val voiceState: StateFlow<VoiceSessionState> = container.voiceManager.state
    val agentLiveState: StateFlow<AgentLiveState> = container.agentEngine.liveState
    val liveBridgeState: StateFlow<LiveGodotEditorState> = container.liveBridgeServer.state
    val mediaProjectionActive: StateFlow<Boolean> = MediaProjectionHolder.isActive
    val activeForegroundApp: StateFlow<String> = GodotScreenAgentService.activePackage

    private val _deviceCapabilities = MutableStateFlow(container.deviceInspector.inspect())
    val deviceCapabilities: StateFlow<DeviceCapabilities> = _deviceCapabilities.asStateFlow()

    private val _projectIndexState = MutableStateFlow<GodotProjectIndex?>(null)
    val projectIndexState: StateFlow<GodotProjectIndex?> = _projectIndexState.asStateFlow()

    private val _liveVoiceState = MutableStateFlow(LiveVoiceConversationState())
    val liveVoiceState: StateFlow<LiveVoiceConversationState> = _liveVoiceState.asStateFlow()

    private var voiceTurnJob: Job? = null
    private var rearmJob: Job? = null
    private var realtimeVoiceSocket: RealtimeVoiceSocket? = null

    init {
        viewModelScope.launch {
            val starter = container.projectRepository.ensureStarterProjectIfEmpty()
            if (starter != null && settingsState.value.activeProjectId == null) {
                container.settingsRepository.setActiveProjectId(starter.id)
                loadProjectDetails(starter)
            }
        }
        viewModelScope.launch {
            voiceState.collect { vs ->
                val current = _liveVoiceState.value
                if (current.sessionActive) {
                    val nextOrb = when {
                        current.isMuted -> VoiceOrbState.MUTED
                        vs.isSpeaking -> VoiceOrbState.SPEAKING
                        current.orbState == VoiceOrbState.THINKING || current.orbState == VoiceOrbState.EXECUTING_TASK -> current.orbState
                        vs.isListening -> VoiceOrbState.LISTENING
                        else -> current.orbState
                    }
                    _liveVoiceState.value = current.copy(
                        audioLevel = if (current.isMuted) 0f else if (vs.isSpeaking) 0.42f else vs.rmsLevel,
                        userTranscript = if (vs.partialText.isNotBlank()) vs.partialText else current.userTranscript,
                        orbState = nextOrb
                    )
                }
            }
        }
    }

    private val _selectedProjectFiles = MutableStateFlow<List<GodotFileEntry>>(emptyList())
    val selectedProjectFiles: StateFlow<List<GodotFileEntry>> = _selectedProjectFiles.asStateFlow()

    private val _openedFilePreview = MutableStateFlow<Pair<String, String>?>(null)
    val openedFilePreview: StateFlow<Pair<String, String>?> = _openedFilePreview.asStateFlow()

    private val _validationReport = MutableStateFlow<ProjectValidationReport?>(null)
    val validationReport: StateFlow<ProjectValidationReport?> = _validationReport.asStateFlow()

    private val _connectionTestResult = MutableStateFlow<ConnectionTestResult?>(null)
    val connectionTestResult: StateFlow<ConnectionTestResult?> = _connectionTestResult.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun refreshCapabilities() {
        _deviceCapabilities.value = container.deviceInspector.inspect()
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun createProject(name: String, template: GodotTemplateType) {
        viewModelScope.launch {
            val res = container.projectRepository.createInternalProject(name, template)
            res.fold(
                onSuccess = { project ->
                    container.settingsRepository.setActiveProjectId(project.id)
                    loadProjectDetails(project)
                    _statusMessage.value = "Created '${project.name}' (${project.godotVersion})"
                },
                onFailure = { err ->
                    _statusMessage.value = err.message ?: "Failed to create project"
                }
            )
        }
    }

    fun importSafProject(uri: Uri) {
        viewModelScope.launch {
            val res = container.projectRepository.importSafProject(uri)
            res.fold(
                onSuccess = { project ->
                    container.settingsRepository.setActiveProjectId(project.id)
                    loadProjectDetails(project)
                    _statusMessage.value = "Imported '${project.name}' (${project.godotVersion})"
                },
                onFailure = { err ->
                    _statusMessage.value = err.message ?: "Unable to import selected folder"
                }
            )
        }
    }

    fun selectActiveProject(project: ProjectEntity) {
        viewModelScope.launch {
            container.projectRepository.touchOpened(project)
            container.settingsRepository.setActiveProjectId(project.id)
            loadProjectDetails(project)
        }
    }

    fun loadProjectDetails(project: ProjectEntity) {
        viewModelScope.launch {
            val entries = container.projectRepository.listFiles(project)
            _selectedProjectFiles.value = entries
            _validationReport.value = container.projectRepository.validateProject(project)
            val godotText = container.projectRepository.readFile(project, "project.godot")
            if (godotText != null) {
                val meta = GodotProjectParser.parse(godotText)
                _projectIndexState.value = GodotProjectIndexer.buildIndex(meta, entries)
            }
        }
    }

    fun openFileInProject(project: ProjectEntity, relativePath: String) {
        viewModelScope.launch {
            val content = container.projectRepository.readFile(project, relativePath)
            _openedFilePreview.value = relativePath to (content ?: "<Binary or unreadable file>")
        }
    }

    fun closeFilePreview() {
        _openedFilePreview.value = null
    }

    fun renameProject(project: ProjectEntity, newName: String) {
        viewModelScope.launch {
            val res = container.projectRepository.renameProject(project, newName)
            res.fold(
                onSuccess = { _statusMessage.value = "Renamed project to '${it.name}'" },
                onFailure = { _statusMessage.value = it.message ?: "Rename failed" }
            )
        }
    }

    fun validateProject(project: ProjectEntity) {
        viewModelScope.launch {
            val report = container.projectRepository.validateProject(project)
            _validationReport.value = report
            _statusMessage.value = report.statusLabel
        }
    }

    fun installCompanionPlugin(project: ProjectEntity) {
        viewModelScope.launch {
            val res = container.projectRepository.installBridgePlugin(project)
            res.fold(
                onSuccess = {
                    loadProjectDetails(project)
                    _statusMessage.value = it
                },
                onFailure = { _statusMessage.value = it.message }
            )
        }
    }

    fun createManualBackup(project: ProjectEntity) {
        viewModelScope.launch {
            val res = container.projectRepository.createManualBackup(project)
            res.fold(
                onSuccess = { _statusMessage.value = "Backup snapshot saved ($it)" },
                onFailure = { _statusMessage.value = it.message }
            )
        }
    }

    fun removeProjectFromList(project: ProjectEntity) {
        viewModelScope.launch {
            container.projectRepository.deleteProjectEntry(project)
            if (settingsState.value.activeProjectId == project.id) {
                container.settingsRepository.setActiveProjectId(null)
            }
            _statusMessage.value = "Removed '${project.name}' from recent projects"
        }
    }

    fun launchInstalledGodotEditor() {
        val pkg = _deviceCapabilities.value.installedGodotPackage
        if (pkg == null) {
            _statusMessage.value = "Godot Engine Android app is not installed on this device."
            return
        }
        if (!container.deviceInspector.launchGodotEditor(pkg)) {
            _statusMessage.value = "Could not launch Godot Editor ($pkg)."
        }
    }

    fun stopAutonomousAgent() {
        container.agentEngine.stopAutonomousLoop()
    }

    fun submitAgentCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val project = activeProjectState.value
            val settings = settingsState.value
            val task = container.agentEngine.processCommand(trimmed, project, settings)
            if (project != null) {
                _selectedProjectFiles.value = container.projectRepository.listFiles(project)
            }
            if (settings.ttsEnabled) {
                val spoken = if (task.status == "COMPLETED") {
                    "Done. ${task.planSummary}"
                } else {
                    task.resultSummary.lineSequence().firstOrNull().orEmpty()
                }
                container.voiceManager.speak(spoken, settings.voiceLanguageTag, settings.ttsSpeed)
            }
        }
    }

    fun approvePendingTask(taskId: String) {
        viewModelScope.launch {
            val res = container.agentEngine.approvePendingTask(taskId)
            if (res != null) {
                activeProjectState.value?.let { loadProjectDetails(it) }
                _statusMessage.value = res.verificationStatus
            }
        }
    }

    fun rejectPendingTask(taskId: String) {
        viewModelScope.launch {
            container.agentEngine.rejectPendingTask(taskId)
        }
    }

    fun restoreTaskBackup(task: TaskHistoryEntity) {
        viewModelScope.launch {
            val res = container.agentEngine.restoreTaskBackup(task)
            res.fold(
                onSuccess = { msg ->
                    activeProjectState.value?.let { loadProjectDetails(it) }
                    _statusMessage.value = msg
                },
                onFailure = { _statusMessage.value = it.message ?: "Restore failed" }
            )
        }
    }

    fun startVoiceRecognition(autoSubmit: Boolean = false, onRecognized: ((String) -> Unit)? = null) {
        val lang = settingsState.value.voiceLanguageTag
        container.agentEngine.updateListeningState(true)
        container.voiceManager.startListening(lang) { text ->
            container.agentEngine.updateListeningState(false)
            onRecognized?.invoke(text)
            if (autoSubmit) {
                submitAgentCommand(text)
            }
        }
    }

    fun stopVoiceRecognition() {
        container.voiceManager.stopListening()
        container.agentEngine.updateListeningState(false)
    }

    fun testTtsVoice() {
        val settings = settingsState.value
        container.voiceManager.speak(
            "Godot AI Agent voice output is active and ready.",
            settings.voiceLanguageTag,
            settings.ttsSpeed
        )
    }

    fun startLiveVoiceSession() {
        rearmJob?.cancel()
        voiceTurnJob?.cancel()
        container.voiceManager.stopSpeaking()
        container.voiceManager.cancelListening()
        container.voiceManager.stopPcmAudioStream()
        realtimeVoiceSocket?.disconnect()
        realtimeVoiceSocket = null

        viewModelScope.launch {
            activeProjectState.value?.let { loadProjectDetails(it) }
            val settings = settingsState.value
            val openAiKey = container.settingsRepository.getDecryptedApiKey(AiProviderType.OPENAI)
            val openAiModel = settings.providerConfigs[AiProviderType.OPENAI]?.model.orEmpty()
            val useRealtimeWs = settings.aiMode == AiMode.CLOUD &&
                settings.selectedProvider == AiProviderType.OPENAI &&
                settings.cloudContextConsentGranted &&
                openAiKey.isNotBlank() &&
                openAiModel.contains("realtime", ignoreCase = true)

            val channelLabel = when {
                useRealtimeWs -> "OpenAI Realtime Audio Stream"
                settings.aiMode == AiMode.LOCAL -> "On-Device Speech + Godot Builder"
                else -> "${settings.selectedProvider.displayName} Streaming Voice"
            }

            _liveVoiceState.value = LiveVoiceConversationState(
                sessionActive = true,
                orbState = VoiceOrbState.LISTENING,
                taskPhase = VoiceTaskPhase.LISTENING,
                taskDetail = "Listening naturally...",
                isMuted = false,
                streamingChannelLabel = channelLabel,
                realtimeConnected = useRealtimeWs,
                reviewChanges = _liveVoiceState.value.reviewChanges,
                turnHistory = _liveVoiceState.value.turnHistory
            )

            if (useRealtimeWs) {
                startOpenAiRealtimeLoop(openAiKey, openAiModel)
            } else {
                beginContinuousVoiceRecognitionLoop(delayMs = 80L)
            }
        }
    }

    fun stopLiveVoiceSession() {
        rearmJob?.cancel()
        voiceTurnJob?.cancel()
        container.voiceManager.stopSpeaking()
        container.voiceManager.cancelListening()
        container.voiceManager.stopPcmAudioStream()
        realtimeVoiceSocket?.disconnect()
        realtimeVoiceSocket = null
        container.agentEngine.updateListeningState(false)
        _liveVoiceState.value = _liveVoiceState.value.copy(
            sessionActive = false,
            orbState = VoiceOrbState.IDLE,
            taskPhase = VoiceTaskPhase.IDLE,
            taskDetail = "Voice session paused",
            audioLevel = 0f,
            vadSpeechDetected = false,
            realtimeConnected = false
        )
    }

    fun toggleLiveVoiceMute() {
        val current = _liveVoiceState.value
        if (!current.sessionActive) return
        val nextMuted = !current.isMuted
        if (nextMuted) {
            rearmJob?.cancel()
            container.voiceManager.cancelListening()
            container.voiceManager.stopPcmAudioStream()
            _liveVoiceState.value = current.copy(
                isMuted = true,
                orbState = VoiceOrbState.MUTED,
                taskPhase = VoiceTaskPhase.IDLE,
                taskDetail = "Microphone muted — tap Unmute to resume",
                audioLevel = 0f
            )
        } else {
            _liveVoiceState.value = current.copy(
                isMuted = false,
                orbState = VoiceOrbState.LISTENING,
                taskPhase = VoiceTaskPhase.LISTENING,
                taskDetail = "Listening..."
            )
            if (current.realtimeConnected) {
                viewModelScope.launch {
                    val settings = settingsState.value
                    val openAiKey = container.settingsRepository.getDecryptedApiKey(AiProviderType.OPENAI)
                    val openAiModel = settings.providerConfigs[AiProviderType.OPENAI]?.model ?: "gpt-4o-realtime-preview"
                    startOpenAiRealtimeLoop(openAiKey, openAiModel)
                }
            } else {
                beginContinuousVoiceRecognitionLoop(delayMs = 80L)
            }
        }
    }

    fun interruptAndHandleVoiceInput(spokenOrTyped: String? = null) {
        rearmJob?.cancel()
        voiceTurnJob?.cancel()
        container.voiceManager.stopSpeaking()
        realtimeVoiceSocket?.cancelResponse()
        container.agentEngine.stopAutonomousLoop()

        val current = _liveVoiceState.value
        if (!current.sessionActive) return

        if (!spokenOrTyped.isNullOrBlank()) {
            submitVoiceTranscript(spokenOrTyped)
            return
        }

        _liveVoiceState.value = current.copy(
            isMuted = false,
            orbState = VoiceOrbState.LISTENING,
            taskPhase = VoiceTaskPhase.LISTENING,
            taskDetail = "Interrupted — listening for your new instruction...",
            userTranscript = ""
        )
        if (!current.realtimeConnected) {
            beginContinuousVoiceRecognitionLoop(delayMs = 60L)
        }
    }

    fun submitVoiceTranscript(transcript: String) {
        val clean = transcript.trim()
        if (clean.isEmpty()) return

        val lower = clean.lowercase()
        if (lower == "stop" || lower == "cancel" || lower == "never mind" || lower == "wait") {
            rearmJob?.cancel()
            voiceTurnJob?.cancel()
            container.voiceManager.stopSpeaking()
            realtimeVoiceSocket?.cancelResponse()
            val ack = "Okay, cancelled that. What would you like me to do next?"
            _liveVoiceState.value = _liveVoiceState.value.copy(
                orbState = VoiceOrbState.SPEAKING,
                taskPhase = VoiceTaskPhase.IDLE,
                taskDetail = "Cancelled current action",
                userTranscript = clean,
                assistantUtterance = ack
            )
            speakThenRearm(ack)
            return
        }

        voiceTurnJob?.cancel()
        voiceTurnJob = viewModelScope.launch {
            val current = _liveVoiceState.value
            val project = activeProjectState.value
            val settings = settingsState.value

            _liveVoiceState.value = current.copy(
                orbState = VoiceOrbState.THINKING,
                taskPhase = VoiceTaskPhase.UNDERSTANDING,
                taskDetail = "Understanding: \"$clean\"",
                userTranscript = clean,
                assistantUtterance = ""
            )

            val result = container.agentEngine.processVoiceConversationTurn(
                rawTranscript = clean,
                initialProject = project,
                settings = settings,
                recentTurns = current.turnHistory,
                onPhaseUpdate = { phase, detail ->
                    val nextOrb = when (phase) {
                        VoiceTaskPhase.LISTENING -> VoiceOrbState.LISTENING
                        VoiceTaskPhase.UNDERSTANDING,
                        VoiceTaskPhase.INSPECTING,
                        VoiceTaskPhase.PLANNING -> VoiceOrbState.THINKING
                        VoiceTaskPhase.EDITING,
                        VoiceTaskPhase.VERIFYING -> VoiceOrbState.EXECUTING_TASK
                        VoiceTaskPhase.COMPLETED -> VoiceOrbState.SPEAKING
                        VoiceTaskPhase.ERROR -> VoiceOrbState.ERROR
                        VoiceTaskPhase.IDLE -> VoiceOrbState.IDLE
                    }
                    _liveVoiceState.value = _liveVoiceState.value.copy(
                        orbState = nextOrb,
                        taskPhase = phase,
                        taskDetail = detail
                    )
                },
                onSpeakCue = { cue ->
                    if (_liveVoiceState.value.sessionActive && settings.ttsEnabled) {
                        container.voiceManager.speak(
                            text = cue,
                            languageTag = settings.voiceLanguageTag,
                            speed = settings.ttsSpeed,
                            queueMode = android.speech.tts.TextToSpeech.QUEUE_ADD
                        )
                    }
                }
            )

            activeProjectState.value?.let { loadProjectDetails(it) }

            val updatedTurns = (_liveVoiceState.value.turnHistory + ("USER" to clean) + ("AGENT" to result.spokenReply))
                .takeLast(12)

            _liveVoiceState.value = _liveVoiceState.value.copy(
                orbState = if (result.task.status == "COMPLETED") VoiceOrbState.SPEAKING else VoiceOrbState.ERROR,
                taskPhase = if (result.task.status == "COMPLETED") VoiceTaskPhase.COMPLETED else VoiceTaskPhase.ERROR,
                taskDetail = if (result.task.status == "COMPLETED") "Completed" else (result.task.errorDetails.ifBlank { "Needs attention" }),
                assistantUtterance = result.spokenReply,
                reviewChanges = result.reviewSummary ?: _liveVoiceState.value.reviewChanges,
                turnHistory = updatedTurns
            )

            if (_liveVoiceState.value.sessionActive) {
                if (settings.ttsEnabled) {
                    speakThenRearm(result.spokenReply, queueAdd = true)
                } else {
                    beginContinuousVoiceRecognitionLoop(delayMs = 500L)
                }
            }
        }
    }

    fun undoLastChangeFromVoice() {
        val review = _liveVoiceState.value.reviewChanges
        if (review == null) {
            submitVoiceTranscript("Undo the last change")
            return
        }
        viewModelScope.launch {
            val task = tasksState.value.firstOrNull { it.id == review.taskId }
            if (task != null) {
                val res = container.agentEngine.restoreTaskBackup(task)
                val msg = res.getOrElse { it.message ?: "Unable to undo last change" }
                activeProjectState.value?.let { loadProjectDetails(it) }
                _liveVoiceState.value = _liveVoiceState.value.copy(
                    reviewChanges = null,
                    assistantUtterance = msg,
                    taskPhase = VoiceTaskPhase.COMPLETED,
                    taskDetail = msg
                )
                if (_liveVoiceState.value.sessionActive && settingsState.value.ttsEnabled) {
                    speakThenRearm(msg)
                }
            } else {
                submitVoiceTranscript("Undo the last change")
            }
        }
    }

    private fun speakThenRearm(text: String, queueAdd: Boolean = false) {
        val settings = settingsState.value
        container.voiceManager.speak(
            text = text,
            languageTag = settings.voiceLanguageTag,
            speed = settings.ttsSpeed,
            queueMode = if (queueAdd) android.speech.tts.TextToSpeech.QUEUE_ADD else android.speech.tts.TextToSpeech.QUEUE_FLUSH,
            onDone = {
                val state = _liveVoiceState.value
                if (state.sessionActive && !state.isMuted && !state.realtimeConnected) {
                    beginContinuousVoiceRecognitionLoop(delayMs = 260L)
                }
            }
        )
    }

    private fun beginContinuousVoiceRecognitionLoop(delayMs: Long = 220L) {
        rearmJob?.cancel()
        rearmJob = viewModelScope.launch {
            delay(delayMs)
            val live = _liveVoiceState.value
            if (!live.sessionActive || live.isMuted || live.realtimeConnected) return@launch

            val lang = settingsState.value.voiceLanguageTag
            _liveVoiceState.value = _liveVoiceState.value.copy(
                orbState = VoiceOrbState.LISTENING,
                taskPhase = VoiceTaskPhase.LISTENING,
                taskDetail = "Listening naturally..."
            )
            container.voiceManager.startListening(
                languageTag = lang,
                onSpeechStarted = {
                    if (container.voiceManager.state.value.isSpeaking) {
                        container.voiceManager.stopSpeaking()
                    }
                },
                onError = { code, msg ->
                    val current = _liveVoiceState.value
                    if (!current.sessionActive || current.isMuted) return@startListening
                    val transient = code == android.speech.SpeechRecognizer.ERROR_NO_MATCH ||
                        code == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                        code == android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                    if (transient) {
                        beginContinuousVoiceRecognitionLoop(delayMs = 350L)
                    } else {
                        _liveVoiceState.value = current.copy(
                            orbState = VoiceOrbState.ERROR,
                            taskPhase = VoiceTaskPhase.ERROR,
                            taskDetail = msg
                        )
                    }
                },
                onResult = { recognized ->
                    if (_liveVoiceState.value.sessionActive) {
                        submitVoiceTranscript(recognized)
                    }
                }
            )
        }
    }

    private fun startOpenAiRealtimeLoop(apiKey: String, model: String) {
        val socket = RealtimeVoiceSocket()
        realtimeVoiceSocket = socket
        val indexPrompt = _projectIndexState.value?.toSummaryPrompt().orEmpty()
        val instructions = """
            You are Godot AI Agent in live voice mode. Be concise and helpful for Godot development.
            $indexPrompt
        """.trimIndent()

        socket.connect(
            apiKey = apiKey,
            model = model,
            systemInstructions = instructions,
            listener = object : RealtimeVoiceSocket.Listener {
                override fun onConnected() {
                    container.voiceManager.startPcmAudioStream { bytes, rms, vad ->
                        if (_liveVoiceState.value.sessionActive && !_liveVoiceState.value.isMuted) {
                            socket.sendPcm16Audio(bytes)
                            _liveVoiceState.value = _liveVoiceState.value.copy(
                                audioLevel = rms,
                                vadSpeechDetected = vad
                            )
                        }
                    }
                }

                override fun onSpeechStarted() {
                    socket.cancelResponse()
                    container.voiceManager.stopPcmPlayback()
                    _liveVoiceState.value = _liveVoiceState.value.copy(
                        orbState = VoiceOrbState.LISTENING,
                        taskPhase = VoiceTaskPhase.LISTENING,
                        taskDetail = "Listening...",
                        vadSpeechDetected = true
                    )
                }

                override fun onSpeechStopped() {
                    _liveVoiceState.value = _liveVoiceState.value.copy(
                        orbState = VoiceOrbState.THINKING,
                        taskPhase = VoiceTaskPhase.UNDERSTANDING,
                        vadSpeechDetected = false
                    )
                }

                override fun onUserTranscript(text: String) {
                    _liveVoiceState.value = _liveVoiceState.value.copy(userTranscript = text)
                    val lower = text.lowercase()
                    val isEditOrCheck = lower.contains("create") || lower.contains("add") ||
                        lower.contains("make") || lower.contains("undo") ||
                        lower.contains("check") || lower.contains("error") ||
                        lower.contains("faster") || lower.contains("jump") ||
                        lower.contains("player") || lower.contains("scene") ||
                        lower.contains("script")
                    if (isEditOrCheck) {
                        viewModelScope.launch {
                            val res = container.agentEngine.processVoiceConversationTurn(
                                rawTranscript = text,
                                initialProject = activeProjectState.value,
                                settings = settingsState.value,
                                recentTurns = _liveVoiceState.value.turnHistory,
                                onPhaseUpdate = { phase, detail ->
                                    _liveVoiceState.value = _liveVoiceState.value.copy(
                                        taskPhase = phase,
                                        taskDetail = detail,
                                        orbState = if (phase == VoiceTaskPhase.EDITING || phase == VoiceTaskPhase.VERIFYING) {
                                            VoiceOrbState.EXECUTING_TASK
                                        } else _liveVoiceState.value.orbState
                                    )
                                },
                                onSpeakCue = {}
                            )
                            activeProjectState.value?.let { loadProjectDetails(it) }
                            _liveVoiceState.value = _liveVoiceState.value.copy(
                                reviewChanges = res.reviewSummary ?: _liveVoiceState.value.reviewChanges
                            )
                        }
                    }
                }

                override fun onAssistantTextDelta(delta: String) {
                    val cur = _liveVoiceState.value
                    _liveVoiceState.value = cur.copy(
                        orbState = VoiceOrbState.SPEAKING,
                        assistantUtterance = (cur.assistantUtterance + delta).takeLast(500)
                    )
                }

                override fun onAssistantAudioPcm24k(pcmBytes: ByteArray) {
                    _liveVoiceState.value = _liveVoiceState.value.copy(orbState = VoiceOrbState.SPEAKING)
                    container.voiceManager.playPcm24kAudioChunk(pcmBytes)
                }

                override fun onResponseDone(fullText: String) {
                    val turns = (_liveVoiceState.value.turnHistory +
                        ("USER" to _liveVoiceState.value.userTranscript) +
                        ("AGENT" to fullText)).takeLast(12)
                    _liveVoiceState.value = _liveVoiceState.value.copy(
                        orbState = VoiceOrbState.LISTENING,
                        taskPhase = VoiceTaskPhase.LISTENING,
                        turnHistory = turns
                    )
                }

                override fun onError(message: String) {
                    // Automatically degrade cleanly to SpeechRecognizer + Streaming Cloud/Local pipeline
                    container.voiceManager.stopPcmAudioStream()
                    realtimeVoiceSocket?.disconnect()
                    realtimeVoiceSocket = null
                    _liveVoiceState.value = _liveVoiceState.value.copy(
                        realtimeConnected = false,
                        streamingChannelLabel = "On-Device Speech + Streaming AI (Fallback)"
                    )
                    beginContinuousVoiceRecognitionLoop(delayMs = 150L)
                }

                override fun onClosed() = Unit
            }
        )
    }

    override fun onCleared() {
        super.onCleared()
        stopLiveVoiceSession()
    }

    fun setAiMode(mode: AiMode) {
        viewModelScope.launch { container.settingsRepository.setAiMode(mode) }
    }

    fun setSelectedProvider(provider: AiProviderType) {
        _connectionTestResult.value = null
        viewModelScope.launch { container.settingsRepository.setSelectedProvider(provider) }
    }

    fun saveProviderConfig(
        provider: AiProviderType,
        apiKey: String?,
        model: String,
        baseUrl: String
    ) {
        viewModelScope.launch {
            container.settingsRepository.saveProviderCredentials(provider, apiKey, model, baseUrl)
            _statusMessage.value = "${provider.displayName} configuration encrypted and saved"
        }
    }

    fun testProviderConnection(
        provider: AiProviderType,
        pendingKeyInput: String?,
        model: String,
        baseUrl: String
    ) {
        viewModelScope.launch {
            _isTestingConnection.value = true
            val keyToUse = if (!pendingKeyInput.isNullOrBlank()) {
                pendingKeyInput.trim()
            } else {
                container.settingsRepository.getDecryptedApiKey(provider)
            }
            val result = container.cloudAiClient.testConnection(provider, keyToUse, model, baseUrl)
            _connectionTestResult.value = result
            container.settingsRepository.updateConnectionTestResult(
                provider = provider,
                statusMessage = result.message,
                testedAt = System.currentTimeMillis()
            )
            _isTestingConnection.value = false
        }
    }

    fun updateGenerationParams(temperature: Float, maxTokens: Int) {
        viewModelScope.launch {
            container.settingsRepository.setGenerationParams(temperature, maxTokens)
        }
    }

    fun setCloudConsent(granted: Boolean) {
        viewModelScope.launch { container.settingsRepository.setCloudConsent(granted) }
    }

    fun setVoiceSettings(
        languageTag: String,
        ttsEnabled: Boolean,
        ttsSpeed: Float,
        confirmBeforeExecute: Boolean
    ) {
        viewModelScope.launch {
            container.settingsRepository.setVoiceSettings(
                languageTag,
                ttsEnabled,
                ttsSpeed,
                confirmBeforeExecute
            )
        }
    }

    fun setFloatingSettings(
        enabled: Boolean,
        iconSizeDp: Int,
        edgeSnap: FloatingEdgeSnap,
        autoListen: Boolean
    ) {
        viewModelScope.launch {
            val canOverlay = Settings.canDrawOverlays(app)
            val actualEnabled = enabled && canOverlay
            container.settingsRepository.setFloatingSettings(
                actualEnabled,
                iconSizeDp,
                edgeSnap,
                autoListen
            )
            if (actualEnabled) {
                FloatingAssistantService.start(app)
            } else {
                FloatingAssistantService.stop(app)
                if (enabled && !canOverlay) {
                    _statusMessage.value = "Grant 'Display over other apps' permission first to enable the floating icon."
                }
            }
        }
    }

    fun importLocalModel(uri: Uri) {
        viewModelScope.launch {
            val res = container.localModelRepository.importModelUri(uri)
            res.fold(
                onSuccess = { _statusMessage.value = "Inspected '${it.displayName}' (${it.format})" },
                onFailure = { _statusMessage.value = it.message ?: "Failed to import model" }
            )
        }
    }

    fun attemptLoadLocalModel(model: LocalModelEntity) {
        viewModelScope.launch {
            val res = container.localModelRepository.attemptLoadModel(model)
            res.fold(
                onSuccess = { _statusMessage.value = it },
                onFailure = { _statusMessage.value = it.message ?: "Model runtime unavailable" }
            )
        }
    }

    fun unloadLocalModel(model: LocalModelEntity) {
        viewModelScope.launch {
            container.localModelRepository.unloadModel(model)
        }
    }

    fun deleteLocalModel(model: LocalModelEntity) {
        viewModelScope.launch {
            container.localModelRepository.deleteModel(model)
            _statusMessage.value = "Removed '${model.displayName}'"
        }
    }

    fun clearChatAndTaskHistory() {
        viewModelScope.launch {
            container.database.chatMessageDao().clearAll()
            container.database.taskHistoryDao().clearAll()
            _statusMessage.value = "Cleared chat and task history"
        }
    }

    fun clearAllEncryptedKeysAndBackups() {
        viewModelScope.launch {
            container.settingsRepository.clearAllApiKeys()
            container.backupManager.clearAllBackups()
            _statusMessage.value = "Deleted stored API keys and project backups"
        }
    }
}
