package com.example.godotaiagent.core

import android.content.Context
import com.example.godotaiagent.ai.CloudAiClient
import com.example.godotaiagent.core.database.AppDatabase
import com.example.godotaiagent.godotintegration.GodotBackupManager
import com.example.godotaiagent.godotintegration.GodotLiveBridgeServer
import com.example.godotaiagent.localmodels.LocalModelRepository
import com.example.godotaiagent.projectmanager.ProjectRepository
import com.example.godotaiagent.settings.SettingsRepository
import com.example.godotaiagent.taskengine.GodotAgentEngine
import com.example.godotaiagent.voice.VoiceCommandManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database = AppDatabase.create(appContext)
    val cryptoManager = KeystoreCryptoManager()
    val deviceInspector = DeviceCapabilityInspector(appContext)
    val settingsRepository = SettingsRepository(appContext, cryptoManager)
    val backupManager = GodotBackupManager(appContext)
    val liveBridgeServer = GodotLiveBridgeServer().apply { start() }
    val projectRepository = ProjectRepository(
        context = appContext,
        projectDao = database.projectDao(),
        backupManager = backupManager
    )
    val cloudAiClient = CloudAiClient()
    val localModelRepository = LocalModelRepository(
        context = appContext,
        dao = database.localModelDao(),
        capabilityInspector = deviceInspector
    )
    val voiceManager = VoiceCommandManager(appContext)
    val agentEngine = GodotAgentEngine(
        context = appContext,
        projectRepository = projectRepository,
        settingsRepository = settingsRepository,
        cloudAiClient = cloudAiClient,
        localModelRepository = localModelRepository,
        liveBridgeServer = liveBridgeServer,
        deviceInspector = deviceInspector,
        taskHistoryDao = database.taskHistoryDao(),
        chatMessageDao = database.chatMessageDao()
    )
}
