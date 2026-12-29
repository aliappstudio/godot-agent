package com.example.godotaiagent.windows

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

data class DesktopScreenSnapshot(
    val activeWindowTitle: String,
    val uiElementNames: List<String>,
    val screenWidth: Int,
    val screenHeight: Int,
    val screenshotBase64Jpeg: String?
) {
    fun toCompactPromptText(): String = buildString {
        append("Active Window: ").append(activeWindowTitle.ifBlank { "Unknown" }).append('\n')
        append("Screen Resolution: ").append(screenWidth).append('x').append(screenHeight).append('\n')
        append("UI Elements: ").append(uiElementNames.take(30).joinToString(", ").ifBlank { "None exposed" })
    }
}

class WindowsScreenAgent {

    private val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")

    suspend fun captureScreenWithConsent(consentGranted: Boolean): Result<DesktopScreenSnapshot> =
        withContext(Dispatchers.IO) {
            if (!consentGranted) {
                return@withContext Result.failure(
                    SecurityException("Screen understanding requires explicit user consent. Enable 'Allow Desktop Screen Understanding' first.")
                )
            }
            if (GraphicsEnvironment.isHeadless()) {
                return@withContext Result.failure(
                    IllegalStateException("Headless display environment detected; desktop capture unavailable.")
                )
            }
            runCatching {
                val screenSize = Toolkit.getDefaultToolkit().screenSize
                val robot = Robot()
                val raw = robot.createScreenCapture(Rectangle(screenSize))
                val b64 = encodeScaledJpeg(raw, maxWidth = 1280)
                val (winTitle, elements) = if (isWindows) inspectWindowsForegroundUi() else ("Desktop" to emptyList())
                DesktopScreenSnapshot(
                    activeWindowTitle = winTitle,
                    uiElementNames = elements,
                    screenWidth = screenSize.width,
                    screenHeight = screenSize.height,
                    screenshotBase64Jpeg = b64
                )
            }
        }

    fun encodeScaledJpeg(source: BufferedImage, maxWidth: Int = 1280): String {
        val targetImg = if (source.width > maxWidth) {
            val scale = maxWidth.toDouble() / source.width.toDouble()
            val targetH = (source.height * scale).toInt().coerceAtLeast(1)
            val scaled = BufferedImage(maxWidth, targetH, BufferedImage.TYPE_INT_RGB)
            val g = scaled.createGraphics()
            g.drawImage(source.getScaledInstance(maxWidth, targetH, Image.SCALE_SMOOTH), 0, 0, null)
            g.dispose()
            scaled
        } else {
            val rgb = BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_RGB)
            val g = rgb.createGraphics()
            g.drawImage(source, 0, 0, null)
            g.dispose()
            rgb
        }
        val baos = ByteArrayOutputStream()
        ImageIO.write(targetImg, "jpg", baos)
        return Base64.getEncoder().encodeToString(baos.toByteArray())
    }

    suspend fun clickAt(consentGranted: Boolean, x: Int, y: Int): Boolean = withContext(Dispatchers.IO) {
        if (!consentGranted || GraphicsEnvironment.isHeadless()) return@withContext false
        runCatching {
            val robot = Robot()
            robot.mouseMove(x, y)
            robot.delay(40)
            robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            robot.delay(40)
            robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
            true
        }.getOrDefault(false)
    }

    suspend fun typeText(consentGranted: Boolean, text: String): Boolean = withContext(Dispatchers.IO) {
        if (!consentGranted || GraphicsEnvironment.isHeadless() || text.isBlank()) return@withContext false
        runCatching {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            clipboard.setContents(StringSelection(text), null)
            val robot = Robot()
            robot.keyPress(KeyEvent.VK_CONTROL)
            robot.keyPress(KeyEvent.VK_V)
            robot.delay(30)
            robot.keyRelease(KeyEvent.VK_V)
            robot.keyRelease(KeyEvent.VK_CONTROL)
            true
        }.getOrDefault(false)
    }

    suspend fun pressHotkey(consentGranted: Boolean, actionName: String): Boolean = withContext(Dispatchers.IO) {
        if (!consentGranted || GraphicsEnvironment.isHeadless()) return@withContext false
        runCatching {
            val robot = Robot()
            when (actionName.lowercase()) {
                "f5", "play" -> {
                    robot.keyPress(KeyEvent.VK_F5)
                    robot.keyRelease(KeyEvent.VK_F5)
                }
                "save", "ctrl+s" -> {
                    robot.keyPress(KeyEvent.VK_CONTROL)
                    robot.keyPress(KeyEvent.VK_S)
                    robot.keyRelease(KeyEvent.VK_S)
                    robot.keyRelease(KeyEvent.VK_CONTROL)
                }
                "enter" -> {
                    robot.keyPress(KeyEvent.VK_ENTER)
                    robot.keyRelease(KeyEvent.VK_ENTER)
                }
                "esc", "escape" -> {
                    robot.keyPress(KeyEvent.VK_ESCAPE)
                    robot.keyRelease(KeyEvent.VK_ESCAPE)
                }
                else -> return@withContext false
            }
            true
        }.getOrDefault(false)
    }

    private fun inspectWindowsForegroundUi(): Pair<String, List<String>> {
        return runCatching {
            val script = """
                Add-Type -AssemblyName UIAutomationClient
                Add-Type -AssemblyName UIAutomationTypes
                ${'$'}root = [System.Windows.Automation.AutomationElement]::FocusedElement
                if (${'$'}root -eq ${'$'}null) { return }
                ${'$'}walker = [System.Windows.Automation.TreeWalker]::ControlViewWalker
                ${'$'}win = ${'$'}root
                while (${'$'}win -ne ${'$'}null -and ${'$'}win.Current.ControlType.ProgrammaticName -ne 'ControlType.Window') {
                    ${'$'}win = ${'$'}walker.GetParent(${'$'}win)
                }
                if (${'$'}win -eq ${'$'}null) { ${'$'}win = ${'$'}root }
                Write-Output ("TITLE:" + ${'$'}win.Current.Name)
                ${'$'}cond = [System.Windows.Automation.Condition]::TrueCondition
                ${'$'}children = ${'$'}win.FindAll([System.Windows.Automation.TreeScope]::Descendants, ${'$'}cond)
                ${'$'}max = [Math]::Min(${'$'}children.Count, 40)
                for (${'$'}i = 0; ${'$'}i -lt ${'$'}max; ${'$'}i++) {
                    ${'$'}n = ${'$'}children.Item(${'$'}i).Current.Name
                    if (-not [string]::IsNullOrWhiteSpace(${'$'}n)) { Write-Output ("EL:" + ${'$'}n) }
                }
            """.trimIndent()
            val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
            val proc = ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy", "Bypass",
                "-EncodedCommand", encoded
            ).redirectErrorStream(true).start()
            val lines = proc.inputStream.bufferedReader().readLines()
            proc.waitFor(4, TimeUnit.SECONDS)
            val title = lines.firstOrNull { it.startsWith("TITLE:") }?.removePrefix("TITLE:").orEmpty()
            val elements = lines.filter { it.startsWith("EL:") }.map { it.removePrefix("EL:") }.distinct()
            title to elements
        }.getOrDefault("Windows Desktop" to emptyList())
    }
}
