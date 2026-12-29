package com.example.godotaiagent.windows

import com.example.godotaiagent.settings.FloatingEdgeSnap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import java.awt.geom.RoundRectangle2D
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.ImageIcon
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.JWindow
import javax.swing.SwingConstants
import javax.swing.border.EmptyBorder

class WindowsFloatingAssistant(
    private val agentEngine: WindowsAgentEngine,
    private val settingsStore: WindowsSettingsStore,
    private val onOpenMainApp: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private var bubbleWindow: JWindow? = null
    private var panelWindow: JWindow? = null
    private var isPanelOpen = false

    private var currentRingColor: Color = WindowsTheme.CyanAccent
    private var currentWaveLevel: Float = 0f

    private val statusLabel = JLabel("Ready").apply {
        foreground = WindowsTheme.TextPrimary
        font = WindowsTheme.HeadingFont
    }
    private val detailLabel = JLabel("Tap mic or enter command").apply {
        foreground = WindowsTheme.TextSecondary
        font = WindowsTheme.BodyFont
    }
    private val bridgeChip = JLabel("Bridge: Offline").apply {
        foreground = WindowsTheme.AmberWarn
        font = WindowsTheme.BodyFont.deriveFont(11f)
    }
    private val commandField = JTextField().apply {
        background = WindowsTheme.BgInput
        foreground = WindowsTheme.TextPrimary
        caretColor = WindowsTheme.CyanAccent
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(WindowsTheme.BorderSubtle),
            EmptyBorder(6, 10, 6, 10)
        )
    }
    private val waveformPanel = object : JPanel() {
        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            val g2 = g as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val bars = 14
            val gap = 4
            val barW = ((width - gap * (bars - 1)) / bars).coerceAtLeast(3)
            for (i in 0 until bars) {
                val factor = 0.22f + 0.78f * currentWaveLevel * (0.5f + 0.5f * kotlin.math.sin((i + 1) * 0.9).toFloat().let { kotlin.math.abs(it) })
                val h = (height * factor).toInt().coerceIn(4, height - 2)
                val x = i * (barW + gap)
                val y = (height - h) / 2
                g2.color = if (currentWaveLevel > 0.04f) WindowsTheme.CyanAccent else WindowsTheme.BorderSubtle
                g2.fillRoundRect(x, y, barW, h, 4, 4)
            }
        }
    }.apply {
        isOpaque = false
        preferredSize = Dimension(280, 24)
        maximumSize = Dimension(400, 24)
    }

    private val bubbleCanvas = object : JPanel() {
        override fun paintComponent(g: Graphics) {
            val g2 = g as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val img = WindowsTheme.createAppLogoImage(width.coerceAtLeast(40), currentRingColor, includeGlow = true)
            g2.drawImage(img, 0, 0, width, height, null)
        }
    }.apply {
        isOpaque = false
        preferredSize = Dimension(44, 44)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        toolTipText = "Godot AI Agent (Click to open, Drag to move)"
    }

    fun start() {
        if (GraphicsEnvironment.isHeadless()) return
        createBubbleWindow()
        createMiniWindow()
        observeFlows()
        updateVisibility(settingsStore.state.value.floatingEnabled)
    }

    fun updateVisibility(visible: Boolean) {
        if (GraphicsEnvironment.isHeadless()) return
        bubbleWindow?.isVisible = visible
        if (!visible) {
            isPanelOpen = false
            panelWindow?.isVisible = false
        }
    }

    fun dispose() {
        scope.cancel()
        bubbleWindow?.dispose()
        panelWindow?.dispose()
    }

    private fun createBubbleWindow() {
        val win = JWindow().apply {
            isAlwaysOnTop = true
            background = Color(0, 0, 0, 0)
            contentPane.background = Color(0, 0, 0, 0)
            layout = BorderLayout()
            add(bubbleCanvas, BorderLayout.CENTER)
            setSize(44, 44)
        }

        val screenBounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val snap = settingsStore.state.value.floatingEdgeSnap
        val startX = if (snap == FloatingEdgeSnap.LEFT) screenBounds.x + 14 else screenBounds.x + screenBounds.width - 60
        val startY = screenBounds.y + (screenBounds.height / 2) - 22
        win.setLocation(startX, startY)

        var dragOffset: Point? = null
        var startScreenPt: Point? = null
        var dragged = false

        bubbleCanvas.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                dragOffset = Point(e.x, e.y)
                startScreenPt = e.locationOnScreen
                dragged = false
            }

            override fun mouseReleased(e: MouseEvent) {
                if (!dragged) {
                    toggleMiniWindow()
                } else {
                    snapBubbleToEdge(win)
                }
                dragOffset = null
                startScreenPt = null
            }
        })

        bubbleCanvas.addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseDragged(e: MouseEvent) {
                val off = dragOffset ?: return
                val startPt = startScreenPt ?: return
                val cur = e.locationOnScreen
                if (kotlin.math.abs(cur.x - startPt.x) > 4 || kotlin.math.abs(cur.y - startPt.y) > 4) {
                    dragged = true
                }
                win.setLocation(cur.x - off.x, cur.y - off.y)
                if (isPanelOpen) positionMiniWindowNearBubble()
            }
        })

        bubbleWindow = win
    }

    private fun snapBubbleToEdge(win: JWindow) {
        val bounds = win.graphicsConfiguration?.bounds ?: GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val snap = settingsStore.state.value.floatingEdgeSnap
        val targetX = when (snap) {
            FloatingEdgeSnap.LEFT -> bounds.x + 12
            FloatingEdgeSnap.RIGHT -> bounds.x + bounds.width - win.width - 12
            FloatingEdgeSnap.AUTO -> {
                val center = win.x + win.width / 2
                if (center < bounds.x + bounds.width / 2) bounds.x + 12 else bounds.x + bounds.width - win.width - 12
            }
        }
        val clampedY = win.y.coerceIn(bounds.y + 12, bounds.y + bounds.height - win.height - 12)
        win.setLocation(targetX, clampedY)
        if (isPanelOpen) positionMiniWindowNearBubble()
    }

    private fun createMiniWindow() {
        val rootCard = object : JPanel(BorderLayout(8, 8)) {
            override fun paintComponent(g: Graphics) {
                val g2 = g as Graphics2D
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = WindowsTheme.BgSurface
                g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), 18f, 18f))
                g2.color = WindowsTheme.BorderSubtle
                g2.draw(RoundRectangle2D.Float(0.5f, 0.5f, width - 1f, height - 1f, 18f, 18f))
            }
        }.apply {
            isOpaque = false
            border = EmptyBorder(12, 12, 12, 12)
        }

        val header = JPanel(BorderLayout(8, 0)).apply { isOpaque = false }
        val logoIcon = JLabel(ImageIcon(WindowsTheme.createAppLogoImage(28, WindowsTheme.CyanAccent, includeGlow = false)))
        val titleCol = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(statusLabel)
            add(bridgeChip)
        }
        val closeBtn = JButton("×").apply {
            isContentAreaFilled = false
            foreground = WindowsTheme.TextSecondary
            font = WindowsTheme.TitleFont
            toolTipText = "Collapse floating window"
            addActionListener { closeMiniWindow() }
        }
        header.add(logoIcon, BorderLayout.WEST)
        header.add(titleCol, BorderLayout.CENTER)
        header.add(closeBtn, BorderLayout.EAST)

        val centerCol = JPanel().apply {
            isOpaque = false
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(detailLabel)
            add(Box.createVerticalStrut(6))
            add(waveformPanel)
            add(Box.createVerticalStrut(8))
        }

        val chipRow = JPanel(FlowLayout(FlowLayout.LEFT, 6, 0)).apply { isOpaque = false }
        val fullGameBtn = miniChipButton("Full Game") { runQuickCommand("Create a complete 2D platformer game with player, enemy, coins, HUD, pause menu and mobile controls") }
        val seeScreenBtn = miniChipButton("See Screen") { runQuickCommand("Look at my screen and inspect the active Godot window") }
        val runGodotBtn = miniChipButton("Run Godot") { runQuickCommand("Run game in Godot") }
        val stopBtn = miniChipButton("Stop") { agentEngine.stopAutonomousLoop() }
        val openAppBtn = miniChipButton("Full App") {
            closeMiniWindow()
            onOpenMainApp()
        }
        chipRow.add(fullGameBtn)
        chipRow.add(seeScreenBtn)
        chipRow.add(runGodotBtn)
        chipRow.add(stopBtn)
        chipRow.add(openAppBtn)
        centerCol.add(chipRow)

        val inputRow = JPanel(BorderLayout(6, 0)).apply { isOpaque = false }
        val micBtn = JButton("Mic").apply {
            background = WindowsTheme.BgCard
            foreground = WindowsTheme.CyanAccent
            addActionListener { triggerVoiceInput() }
        }
        val sendBtn = JButton("Go").apply {
            background = WindowsTheme.CyanAccent
            foreground = Color(0x06, 0x10, 0x1C)
            font = WindowsTheme.HeadingFont
            addActionListener { submitTypedCommand() }
        }
        commandField.addActionListener { submitTypedCommand() }
        inputRow.add(micBtn, BorderLayout.WEST)
        inputRow.add(commandField, BorderLayout.CENTER)
        inputRow.add(sendBtn, BorderLayout.EAST)

        rootCard.add(header, BorderLayout.NORTH)
        rootCard.add(centerCol, BorderLayout.CENTER)
        rootCard.add(inputRow, BorderLayout.SOUTH)

        panelWindow = JWindow().apply {
            isAlwaysOnTop = true
            background = Color(0, 0, 0, 0)
            contentPane.background = Color(0, 0, 0, 0)
            layout = BorderLayout()
            add(rootCard, BorderLayout.CENTER)
            setSize(372, 240)
            isVisible = false
        }
    }

    private fun miniChipButton(text: String, onClick: () -> Unit): JButton {
        return JButton(text).apply {
            font = WindowsTheme.BodyFont.deriveFont(11f)
            background = WindowsTheme.BgCard
            foreground = WindowsTheme.TextPrimary
            margin = java.awt.Insets(3, 8, 3, 8)
            horizontalAlignment = SwingConstants.CENTER
            addActionListener { onClick() }
        }
    }

    private fun toggleMiniWindow() {
        isPanelOpen = !isPanelOpen
        if (isPanelOpen) {
            positionMiniWindowNearBubble()
            panelWindow?.isVisible = true
            commandField.requestFocus()
        } else {
            panelWindow?.isVisible = false
        }
    }

    private fun closeMiniWindow() {
        isPanelOpen = false
        panelWindow?.isVisible = false
    }

    private fun positionMiniWindowNearBubble() {
        val bubble = bubbleWindow ?: return
        val panel = panelWindow ?: return
        val bounds = bubble.graphicsConfiguration?.bounds ?: GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val openOnLeft = bubble.x > bounds.x + bounds.width / 2
        val px = if (openOnLeft) bubble.x - panel.width - 10 else bubble.x + bubble.width + 10
        val py = (bubble.y - 40).coerceIn(bounds.y + 12, bounds.y + bounds.height - panel.height - 12)
        panel.setLocation(px.coerceIn(bounds.x + 8, bounds.x + bounds.width - panel.width - 8), py)
    }

    private fun submitTypedCommand() {
        val txt = commandField.text.trim()
        if (txt.isBlank()) return
        commandField.text = ""
        runQuickCommand(txt)
    }

    private fun runQuickCommand(command: String) {
        scope.launch {
            agentEngine.processCommand(command)
        }
    }

    private fun triggerVoiceInput() {
        scope.launch {
            agentEngine.updateListeningState(true, "Listening via Windows microphone...")
            val res = agentEngine.voiceManager.recognizeOnce()
            res.fold(
                onSuccess = { spoken ->
                    agentEngine.updateListeningState(false)
                    agentEngine.processCommand(spoken)
                },
                onFailure = { err ->
                    agentEngine.updateListeningState(false, err.message ?: "Voice unavailable")
                    detailLabel.text = (err.message ?: "Voice unavailable").take(64)
                }
            )
        }
    }

    private fun observeFlows() {
        scope.launch {
            agentEngine.liveState.collectLatest { st ->
                statusLabel.text = st.stage.label
                detailLabel.text = st.detail.take(70)
                currentRingColor = when (st.stage) {
                    WindowsAgentStage.LISTENING, WindowsAgentStage.OBSERVING_SCREEN -> WindowsTheme.VioletAccent
                    WindowsAgentStage.COMPLETED -> WindowsTheme.EmeraldOk
                    WindowsAgentStage.NEEDS_ATTENTION -> WindowsTheme.AmberWarn
                    WindowsAgentStage.EXECUTING, WindowsAgentStage.PLANNING -> WindowsTheme.CyanAccent
                    else -> WindowsTheme.CyanAccent
                }
                bubbleCanvas.repaint()
            }
        }
        scope.launch {
            agentEngine.voiceManager.state.collectLatest { vst ->
                currentWaveLevel = vst.waveformLevel
                waveformPanel.repaint()
            }
        }
        scope.launch {
            agentEngine.liveBridgeServer.state.collectLatest { br ->
                val screenOk = settingsStore.state.value.screenConsentGranted
                bridgeChip.text = buildString {
                    append(if (br.godotConnected) "Bridge: LIVE (${br.liveNodes.size} nodes)" else "Bridge: 127.0.0.1:17420")
                    append("  •  ")
                    append(if (screenOk) "Eye: ON" else "Eye: OFF")
                }
                bridgeChip.foreground = if (br.godotConnected) WindowsTheme.EmeraldOk else WindowsTheme.TextSecondary
            }
        }
    }
}
