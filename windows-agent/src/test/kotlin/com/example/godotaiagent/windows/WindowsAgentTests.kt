package com.example.godotaiagent.windows

import com.example.godotaiagent.ai.CloudAiClient
import com.example.godotaiagent.godotintegration.GodotLiveBridgeServer
import com.example.godotaiagent.settings.AiProviderType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class WindowsAgentTests {

    @Test
    fun settingsStoreEncryptsApiKeysAtRest() {
        val cfgDir = Files.createTempDirectory("win_settings_test").toFile()
        try {
            val store = WindowsSettingsStore(cfgDir)
            val secret = "AIzaSy-Secret-Unit-Test-Key-987654"
            store.saveProviderConfig(
                provider = AiProviderType.GEMINI,
                newPlainApiKey = secret,
                model = "gemini-2.5-flash",
                baseUrl = AiProviderType.GEMINI.defaultBaseUrl
            )
            val rawJson = File(cfgDir, "settings.json").readText(Charsets.UTF_8)
            assertFalse("Plaintext API key must never appear on disk", rawJson.contains(secret))

            val reloaded = WindowsSettingsStore(cfgDir)
            assertEquals(secret, reloaded.getDecryptedApiKey(AiProviderType.GEMINI))
            assertTrue(reloaded.state.value.providerConfigs[AiProviderType.GEMINI]?.hasKey == true)
        } finally {
            cfgDir.deleteRecursively()
        }
    }

    @Test
    fun windowsIconGeneratorCreatesValidMultiSizeIco() {
        val tmpDir = Files.createTempDirectory("win_ico_test").toFile()
        try {
            val icoFile = File(tmpDir, "godotaiagent.ico")
            WindowsTheme.writeWindowsIco(icoFile)
            assertTrue(icoFile.exists())
            val bytes = icoFile.readBytes()
            assertTrue(bytes.size > 512)
            val header = ByteBuffer.wrap(bytes, 0, 6).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0.toShort(), header.short) // reserved
            assertEquals(1.toShort(), header.short) // ICO type
            assertEquals(4.toShort(), header.short) // 16, 32, 48, 256
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun agentEngineBuildsCompleteGameRestoresBackupAndGatesScreenConsent() = runBlocking {
        val cfgDir = Files.createTempDirectory("win_agent_cfg").toFile()
        val projectsDir = Files.createTempDirectory("win_agent_proj").toFile()
        val bridge = GodotLiveBridgeServer(port = 0)
        try {
            val store = WindowsSettingsStore(cfgDir)
            val registry = WindowsProjectRegistry(cfgDir, projectsDir)
            val engine = WindowsAgentEngine(
                settingsStore = store,
                projectRegistry = registry,
                cloudAiClient = CloudAiClient(),
                liveBridgeServer = bridge,
                screenAgent = WindowsScreenAgent(),
                voiceManager = WindowsVoiceManager()
            )

            // 1. Screen vision is blocked unless user explicitly enables consent
            val blocked = engine.processCommand("Look at my screen and inspect Godot")
            assertEquals("FAILED", blocked.status)
            assertTrue(blocked.errorDetails.contains("consent", ignoreCase = true))

            // 2. Build a complete 2D platformer end-to-end on Windows project backend
            val built = engine.processCommand("Build a complete 2D platformer game with enemy, coins, HUD and pause menu")
            assertEquals("COMPLETED", built.status)
            assertEquals("STATIC_PASSED", built.verificationStatus)
            assertNotNull(built.backupId)

            val project = registry.projects.value.first()
            val backend = registry.getBackend(project)
            assertTrue(backend.exists("scripts/player.gd"))
            assertTrue(backend.exists("scripts/enemy_patrol.gd"))
            assertTrue(backend.exists("scripts/coin.gd"))
            assertTrue(backend.exists("scripts/game_hud.gd"))
            assertTrue(backend.exists("scenes/pause_menu.tscn"))

            // 3. Restore backup removes newly created files cleanly
            val restoreRes = engine.restoreTaskBackup(built)
            assertTrue(restoreRes.isSuccess)
            assertFalse(backend.exists("scripts/enemy_patrol.gd"))
            assertFalse(backend.exists("scenes/pause_menu.tscn"))

            // 4. Live Voice conversation turn + tuning + explain + undo
            val voiceTurn1 = engine.processVoiceConversationTurn(
                rawTranscript = "Create a player character in my Godot project",
                recentTurns = emptyList(),
                onPhaseUpdate = { _, _ -> },
                onSpeakCue = {}
            )
            assertEquals("COMPLETED", voiceTurn1.task.status)
            assertTrue(voiceTurn1.reviewSummary?.modifiedFiles?.contains("scripts/player.gd") == true)

            val voiceTurn2 = engine.processVoiceConversationTurn(
                rawTranscript = "Make it faster",
                recentTurns = emptyList(),
                onPhaseUpdate = { _, _ -> },
                onSpeakCue = {}
            )
            assertEquals("COMPLETED", voiceTurn2.task.status)
            assertFalse(backend.readText("scripts/player.gd").orEmpty().contains("var speed: float = 280.0"))

            val explainTurn = engine.processVoiceConversationTurn(
                rawTranscript = "Explain what you changed",
                recentTurns = emptyList(),
                onPhaseUpdate = { _, _ -> },
                onSpeakCue = {}
            )
            assertEquals("COMPLETED", explainTurn.task.status)
            assertTrue(explainTurn.spokenReply.contains("scripts/player.gd"))

            val undoTurn = engine.processVoiceConversationTurn(
                rawTranscript = "Undo the last change",
                recentTurns = emptyList(),
                onPhaseUpdate = { _, _ -> },
                onSpeakCue = {}
            )
            assertEquals("COMPLETED", undoTurn.task.status)
            assertTrue(backend.readText("scripts/player.gd").orEmpty().contains("280.0"))
        } finally {
            bridge.stop()
            cfgDir.deleteRecursively()
            projectsDir.deleteRecursively()
        }
    }
}
