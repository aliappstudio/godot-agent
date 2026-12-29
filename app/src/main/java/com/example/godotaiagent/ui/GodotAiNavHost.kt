package com.example.godotaiagent.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.godotaiagent.ui.screens.AboutAndHelpScreen
import com.example.godotaiagent.ui.screens.AiChatScreen
import com.example.godotaiagent.ui.screens.AiProviderSettingsScreen
import com.example.godotaiagent.ui.screens.CreateProjectDialog
import com.example.godotaiagent.ui.screens.FloatingAssistantSettingsScreen
import com.example.godotaiagent.ui.screens.HomeDashboardScreen
import com.example.godotaiagent.ui.screens.LiveVoiceModeScreen
import com.example.godotaiagent.ui.screens.LocalModelManagerScreen
import com.example.godotaiagent.ui.screens.ProjectManagerScreen
import com.example.godotaiagent.ui.screens.SettingsHubScreen
import com.example.godotaiagent.ui.screens.SplashScreen
import com.example.godotaiagent.ui.screens.TaskHistoryScreen
import com.example.godotaiagent.ui.screens.VoiceSettingsScreen
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightSurface
import com.example.ui.theme.TextSecondary

object Routes {
    const val SPLASH = "splash"
    const val HOME = "home"
    const val CHAT = "chat"
    const val LIVE_VOICE = "live_voice"
    const val PROJECTS = "projects"
    const val SETTINGS_HUB = "settings_hub"
    const val AI_PROVIDER = "ai_provider_settings"
    const val LOCAL_MODELS = "local_models"
    const val VOICE_SETTINGS = "voice_settings"
    const val FLOATING_SETTINGS = "floating_settings"
    const val TASK_HISTORY = "task_history"
    const val ABOUT_HELP = "about_help"
}

private data class TopTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

private val topTabs = listOf(
    TopTab(Routes.HOME, "Home", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    TopTab(Routes.CHAT, "AI Chat", Icons.Filled.Chat, Icons.Outlined.Chat, "nav_chat"),
    TopTab(Routes.PROJECTS, "Projects", Icons.Filled.Folder, Icons.Outlined.Folder, "nav_projects"),
    TopTab(Routes.SETTINGS_HUB, "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
)

@Composable
fun GodotAiRoot(vm: MainViewModel = viewModel()) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    val settings by vm.settingsState.collectAsStateWithLifecycle()
    val projects by vm.projectsState.collectAsStateWithLifecycle()
    val activeProject by vm.activeProjectState.collectAsStateWithLifecycle()
    val tasks by vm.tasksState.collectAsStateWithLifecycle()
    val chatMessages by vm.chatMessagesState.collectAsStateWithLifecycle()
    val localModels by vm.localModelsState.collectAsStateWithLifecycle()
    val voiceState by vm.voiceState.collectAsStateWithLifecycle()
    val liveVoiceState by vm.liveVoiceState.collectAsStateWithLifecycle()
    val projectIndexState by vm.projectIndexState.collectAsStateWithLifecycle()
    val agentState by vm.agentLiveState.collectAsStateWithLifecycle()
    val liveBridgeState by vm.liveBridgeState.collectAsStateWithLifecycle()
    val mediaProjectionActive by vm.mediaProjectionActive.collectAsStateWithLifecycle()
    val capabilities by vm.deviceCapabilities.collectAsStateWithLifecycle()
    val projectFiles by vm.selectedProjectFiles.collectAsStateWithLifecycle()
    val openedFilePreview by vm.openedFilePreview.collectAsStateWithLifecycle()
    val validationReport by vm.validationReport.collectAsStateWithLifecycle()
    val testResult by vm.connectionTestResult.collectAsStateWithLifecycle()
    val isTesting by vm.isTestingConnection.collectAsStateWithLifecycle()
    val statusMessage by vm.statusMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var prefillChatCommand by remember { mutableStateOf<String?>(null) }
    var showQuickCreateDialog by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            pendingMicAction?.invoke()
        }
        pendingMicAction = null
    }

    val voiceSafFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            vm.importSafProject(uri)
        }
    }

    fun requestMicThen(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingMicAction = action
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(activeProject?.id) {
        activeProject?.let { vm.loadProjectDetails(it) }
    }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.clearStatusMessage()
        }
    }

    val showTopLevelNav = currentRoute in setOf(
        Routes.HOME,
        Routes.CHAT,
        Routes.PROJECTS,
        Routes.SETTINGS_HUB
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepNavy)
    ) {
        val useRail = maxWidth >= 600.dp && showTopLevelNav

        Scaffold(
            containerColor = DeepNavy,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = if (showTopLevelNav || currentRoute == Routes.LIVE_VOICE) {
                WindowInsets(0, 0, 0, 0)
            } else {
                WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
            },
            bottomBar = {
                if (showTopLevelNav && !useRail) {
                    NavigationBar(containerColor = MidnightSurface) {
                        topTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ElectricCyan,
                                    selectedTextColor = ElectricCyan,
                                    indicatorColor = CyanContainer,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                ),
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(containerColor = MidnightSurface) {
                        topTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = ElectricCyan,
                                    selectedTextColor = ElectricCyan,
                                    indicatorColor = CyanContainer,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary
                                )
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = navController,
                        startDestination = Routes.SPLASH
                    ) {
                        composable(Routes.SPLASH) {
                            SplashScreen(
                                onFinished = {
                                    navController.navigate(Routes.HOME) {
                                        popUpTo(Routes.SPLASH) { inclusive = true }
                                    }
                                }
                            )
                        }

                        composable(Routes.HOME) {
                            HomeDashboardScreen(
                                settings = settings,
                                activeProject = activeProject,
                                recentProjects = projects,
                                recentTasks = tasks,
                                voiceState = voiceState,
                                agentState = agentState,
                                liveBridgeState = liveBridgeState,
                                mediaProjectionActive = mediaProjectionActive,
                                capabilities = capabilities,
                                onStartLiveVoice = {
                                    requestMicThen {
                                        vm.startLiveVoiceSession()
                                        navController.navigate(Routes.LIVE_VOICE)
                                    }
                                },
                                onVoiceMicToggle = {
                                    if (voiceState.isListening) {
                                        vm.stopVoiceRecognition()
                                    } else {
                                        requestMicThen {
                                            vm.startVoiceRecognition(autoSubmit = true) {
                                                navController.navigate(Routes.CHAT)
                                            }
                                        }
                                    }
                                },
                                onOpenChatWithCommand = { cmd ->
                                    prefillChatCommand = cmd
                                    navController.navigate(Routes.CHAT)
                                },
                                onOpenProjectManager = {
                                    navController.navigate(Routes.PROJECTS)
                                },
                                onCreateProjectClick = { showQuickCreateDialog = true },
                                onSelectProject = { vm.selectActiveProject(it) },
                                onLaunchGodotEditor = { vm.launchInstalledGodotEditor() },
                                onOpenScreenAgentSettings = { navController.navigate(Routes.FLOATING_SETTINGS) },
                                onOpenTaskHistory = { navController.navigate(Routes.TASK_HISTORY) },
                                onOpenSettingsHub = { navController.navigate(Routes.SETTINGS_HUB) }
                            )
                        }

                        composable(Routes.LIVE_VOICE) {
                            LiveVoiceModeScreen(
                                liveState = liveVoiceState,
                                activeProject = activeProject,
                                projectIndex = projectIndexState,
                                recentProjects = projects,
                                onToggleMute = { vm.toggleLiveVoiceMute() },
                                onMicInterruptOrListen = {
                                    requestMicThen {
                                        if (liveVoiceState.sessionActive) {
                                            vm.interruptAndHandleVoiceInput()
                                        } else {
                                            vm.startLiveVoiceSession()
                                        }
                                    }
                                },
                                onStopConversation = { vm.stopLiveVoiceSession() },
                                onBackToProject = {
                                    vm.stopLiveVoiceSession()
                                    navController.popBackStack()
                                },
                                onOpenSettings = {
                                    vm.stopLiveVoiceSession()
                                    navController.navigate(Routes.VOICE_SETTINGS)
                                },
                                onSelectProject = { vm.selectActiveProject(it) },
                                onImportProjectFolder = { voiceSafFolderLauncher.launch(null) },
                                onUndoLastChange = { vm.undoLastChangeFromVoice() }
                            )
                        }

                        composable(Routes.CHAT) {
                            AiChatScreen(
                                settings = settings,
                                activeProject = activeProject,
                                messages = chatMessages,
                                voiceState = voiceState,
                                agentState = agentState,
                                prefillCommand = prefillChatCommand,
                                onClearPrefill = { prefillChatCommand = null },
                                onSendCommand = { vm.submitAgentCommand(it) },
                                onMicClick = { onTranscribed ->
                                    requestMicThen {
                                        vm.startVoiceRecognition(
                                            autoSubmit = false,
                                            onRecognized = onTranscribed
                                        )
                                    }
                                },
                                onStopMic = { vm.stopVoiceRecognition() },
                                onApproveTask = { vm.approvePendingTask(it) },
                                onRejectTask = { vm.rejectPendingTask(it) },
                                onStopAutonomous = { vm.stopAutonomousAgent() }
                            )
                        }

                        composable(Routes.PROJECTS) {
                            ProjectManagerScreen(
                                projects = projects,
                                activeProject = activeProject,
                                projectFiles = projectFiles,
                                validationReport = validationReport,
                                openedFilePreview = openedFilePreview,
                                onCreateProject = { name, tpl -> vm.createProject(name, tpl) },
                                onImportSafUri = { uri -> vm.importSafProject(uri) },
                                onSelectProject = { vm.selectActiveProject(it) },
                                onRenameProject = { proj, newName -> vm.renameProject(proj, newName) },
                                onValidateProject = { vm.validateProject(it) },
                                onInstallBridgePlugin = { vm.installCompanionPlugin(it) },
                                onCreateBackup = { vm.createManualBackup(it) },
                                onDeleteProject = { vm.removeProjectFromList(it) },
                                onOpenFile = { proj, rel -> vm.openFileInProject(proj, rel) },
                                onCloseFilePreview = { vm.closeFilePreview() }
                            )
                        }

                        composable(Routes.SETTINGS_HUB) {
                            SettingsHubScreen(
                                settings = settings,
                                onOpenAiProviderSettings = { navController.navigate(Routes.AI_PROVIDER) },
                                onOpenLocalModels = { navController.navigate(Routes.LOCAL_MODELS) },
                                onOpenVoiceSettings = { navController.navigate(Routes.VOICE_SETTINGS) },
                                onOpenFloatingSettings = { navController.navigate(Routes.FLOATING_SETTINGS) },
                                onOpenTaskHistory = { navController.navigate(Routes.TASK_HISTORY) },
                                onOpenAbout = { navController.navigate(Routes.ABOUT_HELP) }
                            )
                        }

                        composable(Routes.AI_PROVIDER) {
                            AiProviderSettingsScreen(
                                settings = settings,
                                testResult = testResult,
                                isTesting = isTesting,
                                onBack = { navController.popBackStack() },
                                onSelectMode = { vm.setAiMode(it) },
                                onSelectProvider = { vm.setSelectedProvider(it) },
                                onSaveCredentials = { p, key, model, url ->
                                    vm.saveProviderConfig(p, key, model, url)
                                },
                                onTestConnection = { p, key, model, url ->
                                    vm.testProviderConnection(p, key, model, url)
                                },
                                onUpdateGenParams = { t, m -> vm.updateGenerationParams(t, m) },
                                onToggleCloudConsent = { vm.setCloudConsent(it) },
                                onOpenLocalModels = { navController.navigate(Routes.LOCAL_MODELS) }
                            )
                        }

                        composable(Routes.LOCAL_MODELS) {
                            LocalModelManagerScreen(
                                models = localModels,
                                capabilities = capabilities,
                                onBack = { navController.popBackStack() },
                                onImportModelUri = { vm.importLocalModel(it) },
                                onAttemptLoad = { vm.attemptLoadLocalModel(it) },
                                onUnload = { vm.unloadLocalModel(it) },
                                onDelete = { vm.deleteLocalModel(it) }
                            )
                        }

                        composable(Routes.VOICE_SETTINGS) {
                            VoiceSettingsScreen(
                                settings = settings,
                                capabilities = capabilities,
                                onBack = { navController.popBackStack() },
                                onUpdateVoiceSettings = { lang, tts, spd, confirm ->
                                    vm.setVoiceSettings(lang, tts, spd, confirm)
                                },
                                onTestTts = { vm.testTtsVoice() }
                            )
                        }

                        composable(Routes.FLOATING_SETTINGS) {
                            FloatingAssistantSettingsScreen(
                                settings = settings,
                                liveBridgeState = liveBridgeState,
                                mediaProjectionActive = mediaProjectionActive,
                                onBack = { navController.popBackStack() },
                                onUpdateFloating = { en, sz, snap, auto ->
                                    vm.setFloatingSettings(en, sz, snap, auto)
                                }
                            )
                        }

                        composable(Routes.TASK_HISTORY) {
                            TaskHistoryScreen(
                                tasks = tasks,
                                onBack = { navController.popBackStack() },
                                onRestoreBackup = { vm.restoreTaskBackup(it) },
                                onApproveTask = { vm.approvePendingTask(it) },
                                onRejectTask = { vm.rejectPendingTask(it) }
                            )
                        }

                        composable(Routes.ABOUT_HELP) {
                            AboutAndHelpScreen(
                                capabilities = capabilities,
                                onBack = { navController.popBackStack() },
                                onClearHistory = { vm.clearChatAndTaskHistory() },
                                onClearSecretsAndBackups = { vm.clearAllEncryptedKeysAndBackups() }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQuickCreateDialog) {
        CreateProjectDialog(
            onDismiss = { showQuickCreateDialog = false },
            onConfirm = { name, tpl ->
                showQuickCreateDialog = false
                vm.createProject(name, tpl)
                navController.navigate(Routes.PROJECTS)
            }
        )
    }
}
