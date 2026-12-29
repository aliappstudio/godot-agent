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
import com.example.godotaiagent.voice.VoiceSessionState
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

    init {
        viewModelScope.launch {
            val starter = container.projectRepository.ensureStarterProjectIfEmpty()
            if (starter != null && settingsState.value.activeProjectId == null) {
                container.settingsRepository.setActiveProjectId(starter.id)
                loadProjectDetails(starter)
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
            _selectedProjectFiles.value = container.projectRepository.listFiles(project)
            _validationReport.value = container.projectRepository.validateProject(project)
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
