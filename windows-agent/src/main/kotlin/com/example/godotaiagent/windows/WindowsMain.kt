package com.example.godotaiagent.windows

import com.example.godotaiagent.ai.CloudAiClient
import com.example.godotaiagent.godotintegration.GodotLiveBridgeServer
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.localmodels.GgufHeaderParser
import com.example.godotaiagent.settings.AiMode
import com.example.godotaiagent.settings.AiProviderType
import com.example.godotaiagent.settings.FloatingEdgeSnap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GraphicsEnvironment
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.io.File
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListModel
import javax.swing.ImageIcon
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.border.EmptyBorder

class WindowsMainApp {
    val settingsStore = WindowsSettingsStore()
    val projectRegistry = WindowsProjectRegistry()
    val cloudAiClient = CloudAiClient()
    val liveBridgeServer = GodotLiveBridgeServer(GodotLiveBridgeServer.PORT)
    val screenAgent = WindowsScreenAgent()
    val voiceManager = WindowsVoiceManager()
    val agentEngine = WindowsAgentEngine(
        settingsStore = settingsStore,
        projectRegistry = projectRegistry,
        cloudAiClient = cloudAiClient,
        liveBridgeServer = liveBridgeServer,
        screenAgent = screenAgent,
        voiceManager = voiceManager
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private var frame: JFrame? = null
    private var floatingAssistant: WindowsFloatingAssistant? = null

    fun launchUi() {
        WindowsTheme.install()
        liveBridgeServer.start()

        scope.launch {
            val starter = projectRegistry.ensureStarterProjectIfEmpty()
            if (settingsStore.state.value.activeProjectId == null) {
                settingsStore.update { it.copy(activeProjectId = starter.id) }
            }
            if (settingsStore.state.value.godotExecutablePath.isBlank()) {
                val detected = projectRegistry.detectGodotExecutables().firstOrNull()
                if (!detected.isNullOrBlank()) {
                    settingsStore.update { it.copy(godotExecutablePath = detected) }
                }
            }
        }

        val mainFrame = buildMainFrame()
        frame = mainFrame

        val floating = WindowsFloatingAssistant(
            agentEngine = agentEngine,
            settingsStore = settingsStore,
            onOpenMainApp = {
                mainFrame.isVisible = true
                mainFrame.toFront()
                mainFrame.requestFocus()
            }
        )
        floatingAssistant = floating
        floating.start()
        installSystemTray(mainFrame)
        mainFrame.isVisible = true
    }

    private fun buildMainFrame(): JFrame {
        val f = JFrame("Godot AI Agent — Desktop Edition").apply {
            defaultCloseOperation = JFrame.HIDE_ON_CLOSE
            minimumSize = Dimension(1040, 700)
            setSize(1180, 760)
            setLocationRelativeTo(null)
            iconImage = WindowsTheme.createAppLogoImage(64, WindowsTheme.CyanAccent, includeGlow = false)
            layout = BorderLayout()
        }

        val cardLayout = CardLayout()
        val contentArea = JPanel(cardLayout).apply { background = WindowsTheme.BgDeep }

        val sidebar = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = WindowsTheme.BgSurface
            preferredSize = Dimension(228, 700)
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, WindowsTheme.BorderSubtle),
                EmptyBorder(16, 12, 16, 12)
            )
        }

        lateinit var liveVoicePanel: WindowsLiveVoicePanel

        fun navigateTo(cardName: String) {
            if (cardName == "LIVE_VOICE") {
                sidebar.isVisible = false
                cardLayout.show(contentArea, "LIVE_VOICE")
                liveVoicePanel.startSession()
            } else {
                liveVoicePanel.stopSession()
                sidebar.isVisible = true
                cardLayout.show(contentArea, cardName)
            }
            contentArea.revalidate()
            contentArea.repaint()
        }

        liveVoicePanel = WindowsLiveVoicePanel(
            parentFrame = { frame },
            settingsStore = settingsStore,
            projectRegistry = projectRegistry,
            agentEngine = agentEngine,
            voiceManager = voiceManager,
            onBackToProject = { navigateTo("HOME") }
        )

        val homePanel = buildHomePanel { navigateTo(it) }
        val agentPanel = buildAgentChatPanel()
        val projectsPanel = buildProjectsPanel()
        val floatingScreenPanel = buildFloatingAndScreenPanel()
        val aiProvidersPanel = buildProvidersAndGgufPanel()
        val historyPanel = buildHistoryPanel()

        contentArea.add(homePanel, "HOME")
        contentArea.add(liveVoicePanel, "LIVE_VOICE")
        contentArea.add(agentPanel, "AGENT")
        contentArea.add(projectsPanel, "PROJECTS")
        contentArea.add(floatingScreenPanel, "FLOATING")
        contentArea.add(aiProvidersPanel, "PROVIDERS")
        contentArea.add(historyPanel, "HISTORY")

        val brandRow = JPanel(FlowLayout(FlowLayout.LEFT, 10, 4)).apply {
            isOpaque = false
            alignmentX = 0f
            maximumSize = Dimension(220, 48)
            add(JLabel(ImageIcon(WindowsTheme.createAppLogoImage(34, WindowsTheme.CyanAccent, includeGlow = false))))
            add(JLabel("Godot AI Agent").apply {
                font = WindowsTheme.TitleFont.deriveFont(15f)
                foreground = WindowsTheme.TextPrimary
            })
        }
        sidebar.add(brandRow)
        sidebar.add(Box.createVerticalStrut(14))

        val startVoiceSidebarBtn = primaryButton("START VOICE") { navigateTo("LIVE_VOICE") }.apply {
            alignmentX = 0f
            maximumSize = Dimension(204, 42)
        }
        sidebar.add(startVoiceSidebarBtn)
        sidebar.add(Box.createVerticalStrut(10))

        val navItems = listOf(
            "Home" to "HOME",
            "AI Agent & Live Chat" to "AGENT",
            "Projects & Files" to "PROJECTS",
            "Floating & Screen Eye" to "FLOATING",
            "AI Providers & GGUF" to "PROVIDERS",
            "History & Backups" to "HISTORY"
        )
        navItems.forEach { (label, key) ->
            val btn = JButton(label).apply {
                alignmentX = 0f
                maximumSize = Dimension(204, 40)
                horizontalAlignment = JButton.LEFT
                background = WindowsTheme.BgCard
                foreground = WindowsTheme.TextPrimary
                font = WindowsTheme.BodyFont
                addActionListener { navigateTo(key) }
            }
            sidebar.add(btn)
            sidebar.add(Box.createVerticalStrut(8))
        }

        sidebar.add(Box.createVerticalGlue())
        val bridgeBadge = JLabel("Bridge: 127.0.0.1:17420").apply {
            foreground = WindowsTheme.TextSecondary
            font = WindowsTheme.BodyFont.deriveFont(11f)
            alignmentX = 0f
        }
        val stateBadge = JLabel("Status: Ready").apply {
            foreground = WindowsTheme.CyanAccent
            font = WindowsTheme.BodyFont.deriveFont(11f)
            alignmentX = 0f
        }
        sidebar.add(bridgeBadge)
        sidebar.add(Box.createVerticalStrut(4))
        sidebar.add(stateBadge)

        scope.launch {
            liveBridgeServer.state.collectLatest { st ->
                bridgeBadge.text = if (st.godotConnected) {
                    "Bridge LIVE (${st.liveNodes.size} nodes)"
                } else {
                    "Bridge: 127.0.0.1:17420"
                }
                bridgeBadge.foreground = if (st.godotConnected) WindowsTheme.EmeraldOk else WindowsTheme.TextSecondary
            }
        }
        scope.launch {
            agentEngine.liveState.collectLatest { st ->
                stateBadge.text = "${st.stage.label}: ${st.detail.take(26)}"
            }
        }

        f.add(sidebar, BorderLayout.WEST)
        f.add(contentArea, BorderLayout.CENTER)
        return f
    }

    private fun buildHomePanel(onNavigate: (String) -> Unit): JPanel {
        val panel = JPanel(BorderLayout(16, 16)).apply {
            background = WindowsTheme.BgDeep
            border = EmptyBorder(24, 24, 24, 24)
        }
        val hero = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = WindowsTheme.BgCard
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(WindowsTheme.BorderSubtle),
                EmptyBorder(20, 20, 20, 20)
            )
            add(JLabel("Godot AI Agent — Windows x64 Desktop").apply {
                font = WindowsTheme.TitleFont.deriveFont(22f)
                foreground = WindowsTheme.TextPrimary
            })
            add(Box.createVerticalStrut(6))
            add(JLabel("Autonomous Godot 4 developer with real-time EditorPlugin bridge, transparent 40dp floating assistant, Windows SAPI voice, and explicit-consent screen vision.").apply {
                foreground = WindowsTheme.TextSecondary
                font = WindowsTheme.BodyFont
            })
            add(Box.createVerticalStrut(14))
            val quickRow = JPanel(FlowLayout(FlowLayout.LEFT, 10, 0)).apply { isOpaque = false }
            quickRow.add(primaryButton("START VOICE") { onNavigate("LIVE_VOICE") })
            quickRow.add(secondaryButton("Build Complete 2D Platformer") {
                onNavigate("AGENT")
                scope.launch {
                    agentEngine.processCommand("Create a complete 2D platformer game with player, enemy, coins, HUD, pause menu and mobile controls")
                }
            })
            quickRow.add(secondaryButton("Launch Godot Editor") { launchConfiguredGodot() })
            quickRow.add(secondaryButton("Open Projects") { onNavigate("PROJECTS") })
            quickRow.add(secondaryButton("Configure AI Keys") { onNavigate("PROVIDERS") })
            add(quickRow)
        }

        val infoArea = JTextArea().apply {
            isEditable = false
            background = WindowsTheme.BgSurface
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.BodyFont
            lineWrap = true
            wrapStyleWord = true
            border = EmptyBorder(14, 14, 14, 14)
        }
        scope.launch {
            settingsStore.state.collectLatest { s ->
                val proj = projectRegistry.projects.value.firstOrNull { it.id == s.activeProjectId }
                infoArea.text = buildString {
                    appendLine("Active Godot Project: ${proj?.name ?: "Initializing..."} (${proj?.rootPath ?: "-"})")
                    appendLine("Godot Version: ${proj?.godotVersion ?: "-"} | Validation: ${proj?.lastValidationSummary ?: "-"}")
                    appendLine("AI Mode: ${s.aiMode.label} | Provider: ${s.selectedProvider.displayName} (${s.providerConfigs[s.selectedProvider]?.model})")
                    appendLine("Godot Executable: ${s.godotExecutablePath.ifBlank { "Not detected yet — select in Projects & Files" }}")
                    appendLine("Desktop Screen Eye Consent: ${if (s.screenConsentGranted) "GRANTED" else "OFF (requires explicit opt-in)"}")
                    appendLine("Live Editor Bridge URL: http://127.0.0.1:${GodotLiveBridgeServer.PORT}")
                }
            }
        }

        panel.add(hero, BorderLayout.NORTH)
        panel.add(JScrollPane(infoArea), BorderLayout.CENTER)
        return panel
    }

    private fun buildAgentChatPanel(): JPanel {
        val panel = JPanel(BorderLayout(12, 12)).apply {
            background = WindowsTheme.BgDeep
            border = EmptyBorder(18, 18, 18, 18)
        }

        val topBar = JPanel(BorderLayout()).apply { isOpaque = false }
        val liveBanner = JLabel("Agent Standby").apply {
            foreground = WindowsTheme.CyanAccent
            font = WindowsTheme.HeadingFont
        }
        val stopBtn = secondaryButton("Stop Autonomous Loop") { agentEngine.stopAutonomousLoop() }
        topBar.add(liveBanner, BorderLayout.WEST)
        topBar.add(stopBtn, BorderLayout.EAST)

        val chatDisplay = JTextArea().apply {
            isEditable = false
            background = WindowsTheme.BgSurface
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.MonoFont
            lineWrap = true
            wrapStyleWord = true
            border = EmptyBorder(12, 12, 12, 12)
        }

        val pendingPanel = JPanel(FlowLayout(FlowLayout.LEFT, 8, 4)).apply {
            background = WindowsTheme.BgCard
            isVisible = false
        }
        var currentPendingTaskId: String? = null
        val approveBtn = primaryButton("Approve & Write Files") {
            currentPendingTaskId?.let { id -> scope.launch { agentEngine.approvePendingTask(id) } }
        }
        val rejectBtn = secondaryButton("Reject") {
            currentPendingTaskId?.let { id -> agentEngine.rejectPendingTask(id) }
        }
        pendingPanel.add(JLabel("Approval required before editing files:").apply { foreground = WindowsTheme.AmberWarn })
        pendingPanel.add(approveBtn)
        pendingPanel.add(rejectBtn)

        val inputBar = JPanel(BorderLayout(8, 0)).apply { isOpaque = false }
        val cmdInput = JTextField().apply {
            background = WindowsTheme.BgInput
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.BodyFont
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(WindowsTheme.BorderSubtle),
                EmptyBorder(8, 12, 8, 12)
            )
        }
        val voiceBtn = secondaryButton("Voice (Mic)") {
            scope.launch {
                agentEngine.updateListeningState(true)
                val res = voiceManager.recognizeOnce()
                agentEngine.updateListeningState(false)
                res.onSuccess { spoken -> agentEngine.processCommand(spoken) }
                    .onFailure { err -> JOptionPane.showMessageDialog(frame, err.message, "Voice Input", JOptionPane.INFORMATION_MESSAGE) }
            }
        }
        val sendBtn = primaryButton("Execute") {
            val txt = cmdInput.text.trim()
            if (txt.isNotBlank()) {
                cmdInput.text = ""
                scope.launch { agentEngine.processCommand(txt) }
            }
        }
        cmdInput.addActionListener { sendBtn.doClick() }
        inputBar.add(voiceBtn, BorderLayout.WEST)
        inputBar.add(cmdInput, BorderLayout.CENTER)
        inputBar.add(sendBtn, BorderLayout.EAST)

        val southWrap = JPanel(BorderLayout(6, 6)).apply {
            isOpaque = false
            add(pendingPanel, BorderLayout.NORTH)
            add(inputBar, BorderLayout.SOUTH)
        }

        scope.launch {
            agentEngine.liveState.collectLatest { st ->
                liveBanner.text = "[${st.stage.label}] ${st.detail} (${st.activeProviderLabel})"
            }
        }
        scope.launch {
            agentEngine.chatMessages.collectLatest { msgs ->
                chatDisplay.text = msgs.joinToString("\n\n────────────────────────────────────────\n\n") { m ->
                    buildString {
                        append("[${m.role}]")
                        if (m.providerLabel.isNotBlank()) append(" (${m.providerLabel})")
                        if (!m.verificationBadge.isNullOrBlank()) append(" • ${m.verificationBadge}")
                        append("\n").append(m.content)
                        if (!m.codeSnippet.isNullOrBlank()) {
                            append("\n\n--- ${m.codeFilePath ?: "preview"} ---\n").append(m.codeSnippet)
                        }
                    }
                }
                chatDisplay.caretPosition = chatDisplay.document.length
                val approvalMsg = msgs.lastOrNull { it.requiresApproval }
                currentPendingTaskId = approvalMsg?.taskId
                pendingPanel.isVisible = currentPendingTaskId != null &&
                    agentEngine.liveState.value.stage == WindowsAgentStage.WAITING_APPROVAL
            }
        }

        panel.add(topBar, BorderLayout.NORTH)
        panel.add(JScrollPane(chatDisplay), BorderLayout.CENTER)
        panel.add(southWrap, BorderLayout.SOUTH)
        return panel
    }

    private fun buildProjectsPanel(): JPanel {
        val panel = JPanel(BorderLayout(12, 12)).apply {
            background = WindowsTheme.BgDeep
            border = EmptyBorder(18, 18, 18, 18)
        }

        val topActions = JPanel(FlowLayout(FlowLayout.LEFT, 8, 4)).apply { isOpaque = false }
        val projectSelector = JComboBox<String>()
        val godotExeField = JTextField(28).apply {
            background = WindowsTheme.BgInput
            foreground = WindowsTheme.TextPrimary
        }

        val fileModel = DefaultListModel<String>()
        val fileList = JList(fileModel).apply {
            background = WindowsTheme.BgSurface
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.MonoFont
            selectionMode = ListSelectionModel.SINGLE_SELECTION
        }
        val filePreview = JTextArea().apply {
            isEditable = false
            background = WindowsTheme.BgInput
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.MonoFont
            border = EmptyBorder(10, 10, 10, 10)
        }

        fun refreshProjectFiles(entry: WindowsProjectEntry?) {
            fileModel.clear()
            if (entry == null) return
            scope.launch {
                val files = projectRegistry.getBackend(entry).listAllFiles().filter { !it.isDirectory }
                files.forEach { fileModel.addElement(it.relativePath) }
            }
        }

        fileList.addListSelectionListener { e ->
            if (!e.valueIsAdjusting) {
                val selectedRel = fileList.selectedValue ?: return@addListSelectionListener
                val active = projectRegistry.projects.value.firstOrNull { it.id == settingsStore.state.value.activeProjectId }
                    ?: return@addListSelectionListener
                scope.launch {
                    filePreview.text = projectRegistry.getBackend(active).readText(selectedRel).orEmpty()
                    filePreview.caretPosition = 0
                }
            }
        }

        topActions.add(JLabel("Active Project:").apply { foreground = WindowsTheme.TextPrimary })
        topActions.add(projectSelector)
        topActions.add(primaryButton("New Project") {
            val name = JOptionPane.showInputDialog(frame, "Project Name:", "NeonRunner")
            if (!name.isNullOrBlank()) {
                scope.launch {
                    projectRegistry.createProject(name, GodotTemplateType.PLATFORMER_2D).onSuccess { created ->
                        settingsStore.update { it.copy(activeProjectId = created.id) }
                    }
                }
            }
        })
        topActions.add(secondaryButton("Open Folder") {
            val chooser = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
            if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                scope.launch {
                    projectRegistry.openProjectFolder(chooser.selectedFile)
                        .onSuccess { p -> settingsStore.update { it.copy(activeProjectId = p.id) } }
                        .onFailure { err -> JOptionPane.showMessageDialog(frame, err.message, "Invalid Godot Folder", JOptionPane.ERROR_MESSAGE) }
                }
            }
        })
        topActions.add(secondaryButton("Validate") {
            scope.launch {
                val active = projectRegistry.projects.value.firstOrNull { it.id == settingsStore.state.value.activeProjectId }
                    ?: return@launch
                val rep = projectRegistry.validateProject(active)
                JOptionPane.showMessageDialog(frame, "${rep.statusLabel}\nScenes: ${rep.sceneCount}, Scripts: ${rep.scriptCount}", "Godot Static Check", JOptionPane.INFORMATION_MESSAGE)
            }
        })

        val godotRow = JPanel(FlowLayout(FlowLayout.LEFT, 8, 4)).apply { isOpaque = false }
        godotRow.add(JLabel("Godot 4 .exe:").apply { foreground = WindowsTheme.TextSecondary })
        godotRow.add(godotExeField)
        godotRow.add(secondaryButton("Browse .exe") {
            val chooser = JFileChooser()
            if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                val p = chooser.selectedFile.absolutePath
                godotExeField.text = p
                settingsStore.update { it.copy(godotExecutablePath = p) }
            }
        })
        godotRow.add(primaryButton("Launch Godot") {
            settingsStore.update { it.copy(godotExecutablePath = godotExeField.text.trim()) }
            launchConfiguredGodot()
        })

        val northCol = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(topActions)
            add(godotRow)
        }

        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, JScrollPane(fileList), JScrollPane(filePreview)).apply {
            dividerLocation = 310
        }

        var updatingSelector = false
        projectSelector.addActionListener {
            if (updatingSelector) return@addActionListener
            val idx = projectSelector.selectedIndex
            val list = projectRegistry.projects.value
            if (idx in list.indices) {
                val picked = list[idx]
                settingsStore.update { it.copy(activeProjectId = picked.id) }
                refreshProjectFiles(picked)
            }
        }

        scope.launch {
            projectRegistry.projects.collectLatest { list ->
                updatingSelector = true
                projectSelector.removeAllItems()
                list.forEach { projectSelector.addItem("${it.name} (${it.godotVersion})") }
                val activeIdx = list.indexOfFirst { it.id == settingsStore.state.value.activeProjectId }.coerceAtLeast(0)
                if (list.isNotEmpty()) {
                    projectSelector.selectedIndex = activeIdx
                    refreshProjectFiles(list[activeIdx])
                }
                updatingSelector = false
            }
        }
        scope.launch {
            settingsStore.state.collectLatest { s ->
                if (godotExeField.text != s.godotExecutablePath) {
                    godotExeField.text = s.godotExecutablePath
                }
            }
        }

        panel.add(northCol, BorderLayout.NORTH)
        panel.add(split, BorderLayout.CENTER)
        return panel
    }

    private fun buildFloatingAndScreenPanel(): JPanel {
        val panel = JPanel(GridBagLayout()).apply {
            background = WindowsTheme.BgDeep
            border = EmptyBorder(24, 24, 24, 24)
        }
        val gbc = GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            anchor = GridBagConstraints.WEST
            insets = Insets(6, 6, 6, 6)
            fill = GridBagConstraints.HORIZONTAL
            weightx = 1.0
        }

        val floatingCheck = JCheckBox("Enable compact 44x44 floating AI logo").apply { isOpaque = false; foreground = WindowsTheme.TextPrimary }
        val snapCombo = JComboBox(FloatingEdgeSnap.entries.toTypedArray())
        val voiceCheck = JCheckBox("Enable Windows SAPI voice commands & microphone meter").apply { isOpaque = false; foreground = WindowsTheme.TextPrimary }
        val ttsCheck = JCheckBox("Speak completed action summaries via Windows TTS").apply { isOpaque = false; foreground = WindowsTheme.TextPrimary }
        val screenConsentCheck = JCheckBox("Allow Desktop Screen Understanding & Robot Automation (Explicit Consent)").apply {
            isOpaque = false
            foreground = WindowsTheme.AmberWarn
            font = WindowsTheme.HeadingFont
        }
        val confirmCheck = JCheckBox("Always ask approval before writing Godot project files").apply { isOpaque = false; foreground = WindowsTheme.TextPrimary }

        val saveBtn = primaryButton("Apply Floating, Voice & Screen Settings") {
            val floatOn = floatingCheck.isSelected
            settingsStore.update {
                it.copy(
                    floatingEnabled = floatOn,
                    floatingEdgeSnap = snapCombo.selectedItem as FloatingEdgeSnap,
                    voiceEnabled = voiceCheck.isSelected,
                    ttsEnabled = ttsCheck.isSelected,
                    screenConsentGranted = screenConsentCheck.isSelected,
                    confirmBeforeExecute = confirmCheck.isSelected
                )
            }
            floatingAssistant?.updateVisibility(floatOn)
            JOptionPane.showMessageDialog(frame, "Desktop assistant settings saved.", "Saved", JOptionPane.INFORMATION_MESSAGE)
        }

        scope.launch {
            settingsStore.state.collectLatest { s ->
                floatingCheck.isSelected = s.floatingEnabled
                snapCombo.selectedItem = s.floatingEdgeSnap
                voiceCheck.isSelected = s.voiceEnabled
                ttsCheck.isSelected = s.ttsEnabled
                screenConsentCheck.isSelected = s.screenConsentGranted
                confirmCheck.isSelected = s.confirmBeforeExecute
            }
        }

        listOf(
            JLabel("Floating Assistant, Voice & Screen Vision").apply { font = WindowsTheme.TitleFont; foreground = WindowsTheme.TextPrimary },
            floatingCheck,
            JLabel("Floating Edge Snap:").apply { foreground = WindowsTheme.TextSecondary },
            snapCombo,
            voiceCheck,
            ttsCheck,
            screenConsentCheck,
            confirmCheck,
            saveBtn
        ).forEachIndexed { idx, comp ->
            gbc.gridy = idx
            panel.add(comp, gbc)
        }
        return panel
    }

    private fun buildProvidersAndGgufPanel(): JPanel {
        val panel = JPanel(BorderLayout(12, 12)).apply {
            background = WindowsTheme.BgDeep
            border = EmptyBorder(20, 20, 20, 20)
        }

        val form = JPanel(GridBagLayout()).apply {
            background = WindowsTheme.BgSurface
            border = EmptyBorder(16, 16, 16, 16)
        }
        val gbc = GridBagConstraints().apply {
            gridx = 0
            gridy = 0
            insets = Insets(6, 6, 6, 6)
            fill = GridBagConstraints.HORIZONTAL
            anchor = GridBagConstraints.WEST
            weightx = 1.0
        }

        val modeCombo = JComboBox(AiMode.entries.toTypedArray())
        val providerCombo = JComboBox(AiProviderType.entries.toTypedArray())
        val keyField = JPasswordField(32)
        val modelField = JTextField(28)
        val baseUrlField = JTextField(32)
        val contextConsentCheck = JCheckBox("Allow sending Godot project context & explicit-consent screen snapshots to Cloud AI").apply {
            isOpaque = false
            foreground = WindowsTheme.TextPrimary
        }
        val statusLabel = JLabel("Status: Not tested").apply { foreground = WindowsTheme.TextSecondary }
        val ggufLabel = JLabel("GGUF: None imported").apply { foreground = WindowsTheme.TextSecondary }

        fun loadProviderFields(provider: AiProviderType) {
            val cfg = settingsStore.state.value.providerConfigs[provider]
            modelField.text = cfg?.model ?: provider.defaultModel
            baseUrlField.text = cfg?.customBaseUrl ?: provider.defaultBaseUrl
            keyField.text = ""
            statusLabel.text = "Key: ${cfg?.maskedKey?.ifBlank { "Not set" }} | ${cfg?.connectionStatus}"
        }

        providerCombo.addActionListener {
            loadProviderFields(providerCombo.selectedItem as AiProviderType)
        }

        val saveBtn = primaryButton("Save Encrypted Key & Settings") {
            val provider = providerCombo.selectedItem as AiProviderType
            val rawKey = String(keyField.password)
            settingsStore.saveProviderConfig(
                provider = provider,
                newPlainApiKey = if (rawKey.isBlank()) null else rawKey,
                model = modelField.text.trim(),
                baseUrl = baseUrlField.text.trim()
            )
            settingsStore.update {
                it.copy(
                    aiMode = modeCombo.selectedItem as AiMode,
                    selectedProvider = provider,
                    cloudContextConsentGranted = contextConsentCheck.isSelected
                )
            }
            keyField.text = ""
            loadProviderFields(provider)
        }

        val testBtn = secondaryButton("Test Connection") {
            val provider = providerCombo.selectedItem as AiProviderType
            val typed = String(keyField.password).trim()
            val keyToUse = typed.ifBlank { settingsStore.getDecryptedApiKey(provider) }
            statusLabel.text = "Testing ${provider.displayName}..."
            scope.launch {
                val res = cloudAiClient.testConnection(
                    provider = provider,
                    apiKey = keyToUse,
                    model = modelField.text.trim(),
                    baseUrl = baseUrlField.text.trim()
                )
                settingsStore.updateConnectionStatus(provider, res.message)
                statusLabel.text = res.message
                statusLabel.foreground = if (res.success) WindowsTheme.EmeraldOk else WindowsTheme.RedError
            }
        }

        val importGgufBtn = secondaryButton("Inspect / Import Local .gguf") {
            val chooser = JFileChooser()
            if (chooser.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION) {
                val file = chooser.selectedFile
                val parsed = file.inputStream().use { GgufHeaderParser.inspect(it, file.name) }
                val summary = if (parsed.isValidGguf) {
                    "Valid GGUF v${parsed.formatVersion} | ${parsed.modelName} | Arch=${parsed.architecture} | Tensors=${parsed.tensorCount} | Quant=${parsed.quantizationHint}"
                } else {
                    "Invalid GGUF header in ${file.name}"
                }
                settingsStore.update {
                    it.copy(localGgufPath = file.absolutePath, localGgufSummary = summary)
                }
            }
        }

        val btnRow = JPanel(FlowLayout(FlowLayout.LEFT, 8, 0)).apply {
            isOpaque = false
            add(saveBtn)
            add(testBtn)
            add(importGgufBtn)
        }

        scope.launch {
            settingsStore.state.collectLatest { s ->
                modeCombo.selectedItem = s.aiMode
                providerCombo.selectedItem = s.selectedProvider
                contextConsentCheck.isSelected = s.cloudContextConsentGranted
                ggufLabel.text = "Local GGUF: ${s.localGgufSummary}"
            }
        }
        loadProviderFields(settingsStore.state.value.selectedProvider)

        val rows = listOf(
            JLabel("AI Engine Mode:").apply { foreground = WindowsTheme.TextSecondary },
            modeCombo,
            JLabel("Cloud Provider:").apply { foreground = WindowsTheme.TextSecondary },
            providerCombo,
            JLabel("API Key (Stored encrypted via Windows DPAPI; leave blank to keep existing):").apply { foreground = WindowsTheme.TextSecondary },
            keyField,
            JLabel("Model ID:").apply { foreground = WindowsTheme.TextSecondary },
            modelField,
            JLabel("Base URL:").apply { foreground = WindowsTheme.TextSecondary },
            baseUrlField,
            contextConsentCheck,
            btnRow,
            statusLabel,
            ggufLabel
        )
        rows.forEachIndexed { idx, c ->
            gbc.gridy = idx
            form.add(c, gbc)
        }
        panel.add(form, BorderLayout.NORTH)
        return panel
    }

    private fun buildHistoryPanel(): JPanel {
        val panel = JPanel(BorderLayout(12, 12)).apply {
            background = WindowsTheme.BgDeep
            border = EmptyBorder(18, 18, 18, 18)
        }
        val listModel = DefaultListModel<String>()
        val list = JList(listModel).apply {
            background = WindowsTheme.BgSurface
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.BodyFont
        }
        val detailArea = JTextArea().apply {
            isEditable = false
            background = WindowsTheme.BgInput
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.MonoFont
            lineWrap = true
            wrapStyleWord = true
        }
        val restoreBtn = primaryButton("Restore Backup Snapshot") {
            val idx = list.selectedIndex
            val records = agentEngine.taskHistory.value
            if (idx in records.indices) {
                val rec = records[idx]
                scope.launch {
                    agentEngine.restoreTaskBackup(rec).fold(
                        onSuccess = { msg -> JOptionPane.showMessageDialog(frame, msg, "Restored", JOptionPane.INFORMATION_MESSAGE) },
                        onFailure = { err -> JOptionPane.showMessageDialog(frame, err.message, "Restore Unavailable", JOptionPane.WARNING_MESSAGE) }
                    )
                }
            }
        }
        list.addListSelectionListener { e ->
            if (!e.valueIsAdjusting) {
                val idx = list.selectedIndex
                val records = agentEngine.taskHistory.value
                if (idx in records.indices) {
                    val r = records[idx]
                    detailArea.text = "Task: ${r.userCommand}\nStatus: ${r.status} | Verification: ${r.verificationStatus}\nProvider: ${r.providerUsed}\nFiles: ${r.modifiedFiles}\nBackup: ${r.backupId ?: "None"}\n\n${r.resultSummary}"
                }
            }
        }
        scope.launch {
            agentEngine.taskHistory.collectLatest { recs ->
                listModel.clear()
                recs.forEach { r -> listModel.addElement("[${r.status}] ${r.userCommand.take(60)}") }
            }
        }
        panel.add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, JScrollPane(list), JScrollPane(detailArea)).apply {
            dividerLocation = 340
        }, BorderLayout.CENTER)
        panel.add(restoreBtn, BorderLayout.SOUTH)
        return panel
    }

    private fun launchConfiguredGodot() {
        val s = settingsStore.state.value
        val active = projectRegistry.projects.value.firstOrNull { it.id == s.activeProjectId }
            ?: projectRegistry.projects.value.firstOrNull()
        val exe = s.godotExecutablePath.ifBlank { projectRegistry.detectGodotExecutables().firstOrNull().orEmpty() }
        if (exe.isBlank() || active == null) {
            JOptionPane.showMessageDialog(frame, "Select a valid Godot 4 .exe path in Projects & Files first.", "Godot Executable Missing", JOptionPane.WARNING_MESSAGE)
            return
        }
        projectRegistry.launchGodotEditor(exe, File(active.rootPath)).onFailure { err ->
            JOptionPane.showMessageDialog(frame, err.message, "Launch Failed", JOptionPane.ERROR_MESSAGE)
        }
    }

    private fun installSystemTray(mainFrame: JFrame) {
        if (!SystemTray.isSupported()) return
        runCatching {
            val tray = SystemTray.getSystemTray()
            val menu = PopupMenu().apply {
                add(MenuItem("Open Godot AI Agent").apply {
                    addActionListener {
                        mainFrame.isVisible = true
                        mainFrame.toFront()
                    }
                })
                add(MenuItem("Toggle Floating Logo").apply {
                    addActionListener {
                        val next = !settingsStore.state.value.floatingEnabled
                        settingsStore.update { it.copy(floatingEnabled = next) }
                        floatingAssistant?.updateVisibility(next)
                    }
                })
                addSeparator()
                add(MenuItem("Exit").apply {
                    addActionListener {
                        floatingAssistant?.dispose()
                        liveBridgeServer.stop()
                        System.exit(0)
                    }
                })
            }
            val icon = TrayIcon(WindowsTheme.createAppLogoImage(16, WindowsTheme.CyanAccent, includeGlow = false), "Godot AI Agent", menu).apply {
                isImageAutoSize = true
                addActionListener {
                    mainFrame.isVisible = true
                    mainFrame.toFront()
                }
            }
            tray.add(icon)
        }
    }

    private fun primaryButton(text: String, onClick: () -> Unit): JButton = JButton(text).apply {
        background = WindowsTheme.CyanAccent
        foreground = Color(0x06, 0x10, 0x1C)
        font = WindowsTheme.HeadingFont
        addActionListener { onClick() }
    }

    private fun secondaryButton(text: String, onClick: () -> Unit): JButton = JButton(text).apply {
        background = WindowsTheme.BgCard
        foreground = WindowsTheme.TextPrimary
        font = WindowsTheme.BodyFont
        addActionListener { onClick() }
    }
}

fun main(args: Array<String>) {
    if (args.contains("--headless-check") || GraphicsEnvironment.isHeadless()) {
        val bridge = GodotLiveBridgeServer(0)
        bridge.start()
        Thread.sleep(150)
        bridge.stop()
        println("Godot AI Agent Windows core check passed (headless mode).")
        return
    }
    SwingUtilities.invokeLater {
        WindowsMainApp().launchUi()
    }
}
