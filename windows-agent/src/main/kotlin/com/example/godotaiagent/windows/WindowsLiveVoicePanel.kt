package com.example.godotaiagent.windows

import com.example.godotaiagent.godotintegration.GodotProjectIndex
import com.example.godotaiagent.voice.ReviewableChangesSummary
import com.example.godotaiagent.voice.VoiceOrbState
import com.example.godotaiagent.voice.VoiceTaskPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RadialGradientPaint
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.ImageIcon
import javax.swing.JButton
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.Timer
import javax.swing.border.EmptyBorder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-window immersive Live Voice Mode interface for Windows Desktop, mirroring the Android
 * ChatGPT-style conversational experience with animated Java2D AI orb, waveform, and live Godot task execution.
 */
class WindowsLiveVoicePanel(
    private val parentFrame: () -> JFrame?,
    private val settingsStore: WindowsSettingsStore,
    private val projectRegistry: WindowsProjectRegistry,
    private val agentEngine: WindowsAgentEngine,
    private val voiceManager: WindowsVoiceManager,
    private val onBackToProject: () -> Unit
) : JPanel(BorderLayout(12, 12)) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private var voiceJob: Job? = null
    private var listenLoopJob: Job? = null

    private var sessionActive = false
    private var isMuted = false
    private var orbState = VoiceOrbState.IDLE
    private var taskPhase = VoiceTaskPhase.IDLE
    private var audioLevel = 0f
    private var reviewChanges: ReviewableChangesSummary? = null
    private val turnHistory = mutableListOf<Pair<String, String>>()

    private val projectLabel = JLabel("Project: Loading...").apply {
        foreground = WindowsTheme.TextPrimary
        font = WindowsTheme.HeadingFont
    }
    private val phaseBadge = JLabel("STANDBY").apply {
        foreground = WindowsTheme.CyanAccent
        font = WindowsTheme.HeadingFont
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Color(0x00, 0xE5, 0xFF, 110)),
            EmptyBorder(4, 12, 4, 12)
        )
    }
    private val orbTitleLabel = JLabel("Ready").apply {
        foreground = WindowsTheme.TextPrimary
        font = WindowsTheme.TitleFont.deriveFont(22f)
        alignmentX = 0.5f
    }
    private val captionLabel = JLabel("Speak naturally — say \"Create a player character\" or \"Check for errors\"").apply {
        foreground = WindowsTheme.TextSecondary
        font = WindowsTheme.BodyFont.deriveFont(14f)
        alignmentX = 0.5f
    }
    private val reviewBtn = JButton("Review Changes").apply {
        isVisible = false
        background = Color(0x0B, 0x2F, 0x24)
        foreground = WindowsTheme.EmeraldOk
        font = WindowsTheme.HeadingFont
        addActionListener { openReviewDialog() }
    }
    private val muteBtn = JButton("Mute Mic").apply {
        background = WindowsTheme.BgCard
        foreground = WindowsTheme.TextPrimary
        font = WindowsTheme.BodyFont
        addActionListener { toggleMute() }
    }
    private val micInterruptBtn = JButton("Speak / Interrupt").apply {
        background = WindowsTheme.CyanAccent
        foreground = Color(0x06, 0x10, 0x1C)
        font = WindowsTheme.HeadingFont
        addActionListener { interruptAndListen() }
    }
    private val stopBtn = JButton("Stop").apply {
        background = WindowsTheme.BgCard
        foreground = WindowsTheme.RedError
        font = WindowsTheme.BodyFont
        addActionListener { stopSession() }
    }
    private val quickInputField = JTextField(26).apply {
        background = WindowsTheme.BgInput
        foreground = WindowsTheme.TextPrimary
        font = WindowsTheme.BodyFont
        toolTipText = "Optional spoken-turn fallback input (press Enter to speak/execute)"
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(WindowsTheme.BorderSubtle),
            EmptyBorder(6, 10, 6, 10)
        )
    }

    private var animTick = 0.0
    private val logoImage = WindowsTheme.createAppLogoImage(78, WindowsTheme.CyanAccent, includeGlow = false)

    private val orbCanvas = object : JPanel() {
        init {
            isOpaque = false
            preferredSize = Dimension(320, 270)
        }

        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val maxR = minOf(w, h) * 0.44f

            // Background drifting particles
            for (i in 0 until 20) {
                val bx = ((i * 137.5) % 100.0) / 100.0 * w
                val by = ((i * 69.3) % 100.0) / 100.0 * h
                val dx = cos(animTick * 0.03 + i) * 10.0
                val dy = sin(animTick * 0.025 + i) * 12.0
                g2.color = if (i % 2 == 0) Color(0x00, 0xE5, 0xFF, 70) else Color(0x8B, 0x5C, 0xF6, 70)
                val r = if (i % 3 == 0) 4 else 2
                g2.fillOval((bx + dx).toInt(), (by + dy).toInt(), r, r)
            }

            val accent = when (orbState) {
                VoiceOrbState.LISTENING -> Color(0x00, 0xE5, 0xFF)
                VoiceOrbState.THINKING -> Color(0x8B, 0x5C, 0xF6)
                VoiceOrbState.EXECUTING_TASK -> Color(0x10, 0xB9, 0x81)
                VoiceOrbState.SPEAKING -> Color(0x38, 0xBD, 0xF8)
                VoiceOrbState.MUTED, VoiceOrbState.ERROR -> Color(0xF5, 0x9E, 0x0B)
                VoiceOrbState.IDLE -> Color(0x00, 0xE5, 0xFF)
            }

            // Outer radial aura
            g2.paint = RadialGradientPaint(
                cx, cy, maxR,
                floatArrayOf(0f, 0.55f, 1f),
                arrayOf(
                    Color(accent.red, accent.green, accent.blue, 95),
                    Color(0x8B, 0x5C, 0xF6, 40),
                    Color(0x07, 0x0C, 0x18, 0)
                )
            )
            g2.fill(Ellipse2D.Float(cx - maxR, cy - maxR, maxR * 2, maxR * 2))

            val pulse = (1.0 + 0.05 * sin(animTick * 0.08) + audioLevel * 0.16).toFloat()
            val innerR = maxR * 0.58f * pulse

            // Halo ring
            g2.stroke = BasicStroke(5f)
            g2.paint = GradientPaint(cx - innerR, cy - innerR, WindowsTheme.CyanAccent, cx + innerR, cy + innerR, WindowsTheme.VioletAccent)
            g2.draw(Ellipse2D.Float(cx - innerR, cy - innerR, innerR * 2, innerR * 2))

            // Secondary orbital ring
            val midR = maxR * 0.78f * (0.95f + 0.05f * cos(animTick * 0.06).toFloat())
            g2.stroke = BasicStroke(2f)
            g2.color = Color(accent.red, accent.green, accent.blue, 140)
            if (orbState == VoiceOrbState.THINKING || orbState == VoiceOrbState.EXECUTING_TASK) {
                val rot = g2.create() as Graphics2D
                rot.rotate(animTick * 0.04, cx.toDouble(), cy.toDouble())
                rot.draw(Ellipse2D.Float(cx - midR, cy - midR * 0.45f, midR * 2, midR * 0.9f))
                rot.rotate(-animTick * 0.07, cx.toDouble(), cy.toDouble())
                rot.color = Color(0x8B, 0x5C, 0xF6, 170)
                rot.draw(Ellipse2D.Float(cx - midR * 0.9f, cy - midR * 0.4f, midR * 1.8f, midR * 0.8f))
                rot.dispose()
            } else {
                g2.draw(Ellipse2D.Float(cx - midR, cy - midR, midR * 2, midR * 2))
            }

            // Inner dark core + centered Godot AI icon
            g2.color = Color(0x07, 0x13, 0x29)
            g2.fill(Ellipse2D.Float(cx - innerR * 0.88f, cy - innerR * 0.88f, innerR * 1.76f, innerR * 1.76f))
            val imgSize = (innerR * 1.15f).toInt().coerceIn(52, 92)
            g2.drawImage(logoImage, (cx - imgSize / 2f).toInt(), (cy - imgSize / 2f).toInt(), imgSize, imgSize, null)
            g2.dispose()
        }
    }

    private val waveformCanvas = object : JPanel() {
        init {
            isOpaque = false
            preferredSize = Dimension(640, 62)
            maximumSize = Dimension(780, 64)
        }

        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)

            val bars = 34
            val barW = 7f
            val gap = 5f
            val totalW = bars * barW + (bars - 1) * gap
            val startX = (width - totalW) / 2f
            val midY = height / 2f

            val intensity = when (orbState) {
                VoiceOrbState.LISTENING -> (0.28f + audioLevel * 0.95f).coerceIn(0.24f, 1f)
                VoiceOrbState.SPEAKING -> 0.7f
                VoiceOrbState.THINKING, VoiceOrbState.EXECUTING_TASK -> 0.45f
                VoiceOrbState.MUTED -> 0.08f
                else -> 0.16f
            }

            for (i in 0 until bars) {
                val norm = i.toFloat() / (bars - 1)
                val centerWeight = (1f - abs(norm - 0.5f) * 1.6f).coerceAtLeast(0.18f)
                val wave = abs(sin(animTick * 0.12 + i * 0.55)).toFloat()
                val h = height * 0.14f + height * 0.76f * intensity * centerWeight * (0.35f + 0.65f * wave)
                g2.color = if (norm < 0.5f) Color(0x00, 0xE5, 0xFF, 215) else Color(0x8B, 0x5C, 0xF6, 215)
                val x = startX + i * (barW + gap)
                g2.fill(RoundRectangle2D.Float(x, midY - h / 2f, barW, h, barW, barW))
            }
            g2.dispose()
        }
    }

    init {
        background = Color(0x04, 0x08, 0x14)
        border = EmptyBorder(18, 24, 18, 24)

        // Top Bar
        val topBar = JPanel(BorderLayout(12, 0)).apply { isOpaque = false }
        val brandPanel = JPanel(FlowLayout(FlowLayout.LEFT, 10, 0)).apply {
            isOpaque = false
            add(JLabel(ImageIcon(WindowsTheme.createAppLogoImage(32, WindowsTheme.CyanAccent, includeGlow = false))))
            add(JLabel("GODOT AI AGENT — LIVE VOICE MODE").apply {
                foreground = WindowsTheme.TextPrimary
                font = WindowsTheme.TitleFont.deriveFont(15f)
            })
        }
        val projectActions = JPanel(FlowLayout(FlowLayout.RIGHT, 8, 0)).apply {
            isOpaque = false
            add(projectLabel)
            add(JButton("Select Folder...").apply {
                background = WindowsTheme.BgCard
                foreground = WindowsTheme.CyanAccent
                font = WindowsTheme.BodyFont
                addActionListener { chooseGodotProjectFolder() }
            })
        }
        topBar.add(brandPanel, BorderLayout.WEST)
        topBar.add(projectActions, BorderLayout.EAST)

        // Center Hero Stack
        val centerCol = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(Box.createVerticalGlue())
            add(orbCanvas.apply { alignmentX = 0.5f })
            add(Box.createVerticalStrut(10))
            add(JPanel(FlowLayout(FlowLayout.CENTER)).apply { isOpaque = false; add(phaseBadge) })
            add(Box.createVerticalStrut(4))
            add(orbTitleLabel)
            add(Box.createVerticalStrut(6))
            add(captionLabel)
            add(Box.createVerticalStrut(8))
            add(JPanel(FlowLayout(FlowLayout.CENTER)).apply { isOpaque = false; add(reviewBtn) })
            add(Box.createVerticalStrut(10))
            add(waveformCanvas.apply { alignmentX = 0.5f })
            add(Box.createVerticalGlue())
        }

        // Bottom Controls
        val bottomCol = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
        }
        val controlsRow = JPanel(FlowLayout(FlowLayout.CENTER, 16, 6)).apply {
            isOpaque = false
            add(muteBtn)
            add(micInterruptBtn)
            add(stopBtn)
            add(JButton("Back to Project").apply {
                background = WindowsTheme.BgCard
                foreground = WindowsTheme.CyanAccent
                font = WindowsTheme.HeadingFont
                addActionListener {
                    stopSession()
                    onBackToProject()
                }
            })
        }
        val fallbackBar = JPanel(FlowLayout(FlowLayout.CENTER, 8, 4)).apply {
            isOpaque = false
            add(quickInputField)
            val sendBtn = JButton("Speak / Send").apply {
                background = WindowsTheme.BgCard
                foreground = WindowsTheme.TextPrimary
                addActionListener {
                    val text = quickInputField.text.trim()
                    if (text.isNotEmpty()) {
                        quickInputField.text = ""
                        interruptAndSubmitText(text)
                    }
                }
            }
            quickInputField.addActionListener { sendBtn.doClick() }
            add(sendBtn)
        }
        bottomCol.add(controlsRow)
        bottomCol.add(fallbackBar)

        add(topBar, BorderLayout.NORTH)
        add(centerCol, BorderLayout.CENTER)
        add(bottomCol, BorderLayout.SOUTH)

        // Smooth 30fps animation timer
        Timer(33) {
            animTick += 1.0
            if (orbState == VoiceOrbState.SPEAKING) {
                audioLevel = (0.35f + 0.35f * abs(sin(animTick * 0.18)).toFloat())
            }
            orbCanvas.repaint()
            waveformCanvas.repaint()
        }.start()

        scope.launch {
            voiceManager.state.collectLatest { vs ->
                if (!isMuted && !vs.isSpeaking) {
                    audioLevel = vs.waveformLevel
                }
            }
        }
        scope.launch {
            settingsStore.state.collectLatest {
                refreshProjectHeader()
            }
        }
    }

    fun startSession() {
        sessionActive = true
        isMuted = false
        muteBtn.text = "Mute Mic"
        refreshProjectHeader()
        beginListeningCycle()
    }

    fun stopSession() {
        sessionActive = false
        listenLoopJob?.cancel()
        voiceJob?.cancel()
        voiceManager.stopSpeaking()
        voiceManager.cancelRecognition()
        setOrbAndPhase(VoiceOrbState.IDLE, VoiceTaskPhase.IDLE, "Voice session paused")
    }

    private fun toggleMute() {
        if (!sessionActive) return
        isMuted = !isMuted
        if (isMuted) {
            listenLoopJob?.cancel()
            voiceManager.cancelRecognition()
            muteBtn.text = "Unmute"
            setOrbAndPhase(VoiceOrbState.MUTED, VoiceTaskPhase.IDLE, "Microphone muted — click Unmute or type below")
        } else {
            muteBtn.text = "Mute Mic"
            beginListeningCycle()
        }
    }

    private fun interruptAndListen() {
        listenLoopJob?.cancel()
        voiceJob?.cancel()
        voiceManager.stopSpeaking()
        voiceManager.cancelRecognition()
        if (!sessionActive) sessionActive = true
        isMuted = false
        muteBtn.text = "Mute Mic"
        beginListeningCycle()
    }

    private fun interruptAndSubmitText(text: String) {
        listenLoopJob?.cancel()
        voiceJob?.cancel()
        voiceManager.stopSpeaking()
        voiceManager.cancelRecognition()
        if (!sessionActive) sessionActive = true
        handleUtterance(text)
    }

    private fun beginListeningCycle() {
        listenLoopJob?.cancel()
        listenLoopJob = scope.launch {
            if (!sessionActive || isMuted) return@launch
            setOrbAndPhase(VoiceOrbState.LISTENING, VoiceTaskPhase.LISTENING, "Listening naturally...")
            val res = voiceManager.recognizeOnce(timeoutSeconds = 7)
            if (!sessionActive || isMuted) return@launch
            res.onSuccess { spoken ->
                handleUtterance(spoken)
            }.onFailure { err ->
                val msg = err.message.orEmpty()
                if (msg.contains("only available on Windows", ignoreCase = true)) {
                    setOrbAndPhase(VoiceOrbState.IDLE, VoiceTaskPhase.IDLE, "Use the input box below on non-Windows hosts or click Speak on Windows x64")
                } else {
                    delay(300)
                    if (sessionActive && !isMuted) beginListeningCycle()
                }
            }
        }
    }

    private fun handleUtterance(transcript: String) {
        val clean = transcript.trim()
        if (clean.isEmpty()) return

        val lower = clean.lowercase()
        if (lower == "stop" || lower == "cancel" || lower == "never mind" || lower == "wait") {
            voiceManager.stopSpeaking()
            val ack = "Okay, cancelled that. What should I do next?"
            setOrbAndPhase(VoiceOrbState.SPEAKING, VoiceTaskPhase.IDLE, ack)
            scope.launch {
                if (settingsStore.state.value.ttsEnabled) voiceManager.speakSuspended(ack)
                if (sessionActive && !isMuted) beginListeningCycle()
            }
            return
        }

        voiceJob?.cancel()
        voiceJob = scope.launch {
            setOrbAndPhase(VoiceOrbState.THINKING, VoiceTaskPhase.UNDERSTANDING, "\"$clean\"")
            val result = agentEngine.processVoiceConversationTurn(
                rawTranscript = clean,
                recentTurns = turnHistory,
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
                    setOrbAndPhase(nextOrb, phase, detail)
                },
                onSpeakCue = { cue ->
                    if (sessionActive && settingsStore.state.value.ttsEnabled) {
                        voiceManager.speakAsync(cue)
                    }
                }
            )

            turnHistory.add("USER" to clean)
            turnHistory.add("AGENT" to result.spokenReply)
            while (turnHistory.size > 12) turnHistory.removeAt(0)

            reviewChanges = result.reviewSummary ?: reviewChanges
            reviewBtn.isVisible = reviewChanges != null
            if (reviewChanges != null) {
                reviewBtn.text = "Review Changes (${reviewChanges!!.modifiedFiles.size})"
            }
            refreshProjectHeader()

            setOrbAndPhase(
                if (result.task.status == "COMPLETED") VoiceOrbState.SPEAKING else VoiceOrbState.ERROR,
                if (result.task.status == "COMPLETED") VoiceTaskPhase.COMPLETED else VoiceTaskPhase.ERROR,
                result.spokenReply
            )

            if (sessionActive && settingsStore.state.value.ttsEnabled) {
                voiceManager.speakSuspended(result.spokenReply)
            }
            if (sessionActive && !isMuted && System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                beginListeningCycle()
            } else if (sessionActive) {
                setOrbAndPhase(VoiceOrbState.LISTENING, VoiceTaskPhase.LISTENING, result.spokenReply)
            }
        }
    }

    private fun setOrbAndPhase(orb: VoiceOrbState, phase: VoiceTaskPhase, caption: String) {
        orbState = orb
        taskPhase = phase
        orbTitleLabel.text = orb.title
        phaseBadge.text = phase.label
        captionLabel.text = "<html><div style='text-align:center;width:620px;'>$caption</div></html>"
    }

    private fun refreshProjectHeader() {
        scope.launch {
            val index: GodotProjectIndex? = agentEngine.loadActiveProjectIndex()
            val proj = projectRegistry.projects.value.firstOrNull { it.id == settingsStore.state.value.activeProjectId }
            projectLabel.text = if (index != null) {
                "${index.projectName} (${index.godotVersion}) • ${index.scenes.size} scenes, ${index.scripts.size} scripts"
            } else {
                proj?.name ?: "No Godot project selected"
            }
        }
    }

    private fun chooseGodotProjectFolder() {
        val chooser = JFileChooser().apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
        if (chooser.showOpenDialog(parentFrame()) == JFileChooser.APPROVE_OPTION) {
            scope.launch {
                projectRegistry.openProjectFolder(chooser.selectedFile)
                    .onSuccess { entry ->
                        settingsStore.update { it.copy(activeProjectId = entry.id) }
                        refreshProjectHeader()
                    }
                    .onFailure { err ->
                        JOptionPane.showMessageDialog(parentFrame(), err.message, "Invalid Godot Folder", JOptionPane.ERROR_MESSAGE)
                    }
            }
        }
    }

    private fun openReviewDialog() {
        val rev = reviewChanges ?: return
        val area = JTextArea(
            buildString {
                appendLine(rev.title)
                appendLine("Verification: ${rev.verificationStatus}")
                appendLine("Runtime testing is still pending.")
                appendLine()
                appendLine("Modified Files:")
                rev.modifiedFiles.forEach { appendLine("• res://$it") }
                if (rev.codePreview.isNotBlank()) {
                    appendLine()
                    appendLine("--- ${rev.codePreviewPath} ---")
                    appendLine(rev.codePreview)
                }
            }
        ).apply {
            isEditable = false
            background = WindowsTheme.BgInput
            foreground = WindowsTheme.TextPrimary
            font = WindowsTheme.MonoFont
        }
        val scroll = JScrollPane(area).apply { preferredSize = Dimension(680, 420) }
        val options = if (rev.canUndo) arrayOf("Undo Last Change", "Close") else arrayOf("Close")
        val choice = JOptionPane.showOptionDialog(
            parentFrame(),
            scroll,
            "Review Modified Files",
            JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE,
            null,
            options,
            options.last()
        )
        if (rev.canUndo && choice == 0) {
            interruptAndSubmitText("Undo the last change")
        }
    }
}
