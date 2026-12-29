package com.example.godotaiagent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.godotaiagent.core.KeystoreCryptoManager
import com.example.godotaiagent.godotintegration.GodotBackupManager
import com.example.godotaiagent.godotintegration.GodotProjectParser
import com.example.godotaiagent.godotintegration.GodotProjectValidator
import com.example.godotaiagent.godotintegration.GodotTemplates
import com.example.godotaiagent.godotintegration.InternalProjectBackend
import com.example.godotaiagent.godotintegration.TscnEngine
import com.example.godotaiagent.localmodels.GgufHeaderParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GodotAiAgentTests {

    @Test
    fun appNameMatchesSpecification() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Godot AI Agent", ctx.getString(R.string.app_name))
    }

    @Test
    fun projectParserDetectsGodot4AndUpdatesName() {
        val godotText = GodotTemplates.generateProjectGodot("Space Jumper")
        val meta = GodotProjectParser.parse(godotText)
        assertTrue(meta.isGodot4)
        assertEquals("Space Jumper", meta.projectName)
        assertEquals("Godot 4.3", meta.detectedGodotVersion)
        assertEquals("res://scenes/main.tscn", meta.mainScene)

        val renamed = GodotProjectParser.updateProjectName(godotText, "Neon Runner")
        assertEquals("Neon Runner", GodotProjectParser.parse(renamed).projectName)
    }

    @Test
    fun tscnEngineInsertsNodeAndPreventsDuplicates() {
        val blank = GodotTemplates.blankMainScene()
        val added = TscnEngine.addNodeToScene(
            sceneContent = blank,
            nodeName = "Player",
            nodeType = "CharacterBody2D",
            parentPath = ".",
            scriptResPath = "res://scripts/player.gd"
        ).getOrThrow()

        val parsed = TscnEngine.parse(added)
        assertEquals(2, parsed.loadSteps)
        assertTrue(parsed.nodes.any { it.name == "Player" && it.type == "CharacterBody2D" })
        assertTrue(parsed.extResources.any { it.path == "res://scripts/player.gd" })

        val duplicateResult = TscnEngine.addNodeToScene(
            sceneContent = added,
            nodeName = "Player",
            nodeType = "CharacterBody2D",
            parentPath = "."
        )
        assertTrue(duplicateResult.isFailure)
    }

    @Test
    fun validatorDetectsGodot3SyntaxInGodot4ProjectAndPassesValidPlatformer() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(ctx.cacheDir, "test_proj_${System.currentTimeMillis()}").apply { mkdirs() }
        val backend = InternalProjectBackend(tempDir)

        backend.writeText("project.godot", GodotTemplates.generateProjectGodot("Test Game"))
        backend.writeText("scripts/player.gd", GodotTemplates.playerPlatformerScript(true))
        backend.writeText("scripts/virtual_joystick.gd", GodotTemplates.virtualJoystickScript())
        backend.writeText("scripts/mobile_controls.gd", GodotTemplates.mobileControlsHudScript())
        backend.writeText("scenes/main.tscn", GodotTemplates.mainPlatformerScene())

        val validReport = GodotProjectValidator.validate(backend)
        assertEquals(0, validReport.errorCount)

        // Inject Godot 3 syntax into Godot 4 script and missing script in scene
        backend.writeText(
            "scripts/player.gd",
            "extends KinematicBody2D\nexport var speed = 100\nfunc _physics_process(d):\n\tmove_and_slide(Vector2.ZERO)\n"
        )
        val badReport = GodotProjectValidator.validate(backend)
        assertTrue(badReport.errorCount >= 3)
        tempDir.deleteRecursively()
    }

    @Test
    fun backupManagerRestoresModifiedAndDeletesNewFiles() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(ctx.cacheDir, "bkp_proj_${System.currentTimeMillis()}").apply { mkdirs() }
        val backend = InternalProjectBackend(tempDir)
        backend.writeText("scripts/player.gd", "# original")

        val mgr = GodotBackupManager(ctx)
        val bkpId = mgr.createSnapshot(backend, listOf("scripts/player.gd", "scripts/new_file.gd"))

        backend.writeText("scripts/player.gd", "# modified")
        backend.writeText("scripts/new_file.gd", "# added")

        mgr.restoreSnapshot(bkpId, backend).getOrThrow()
        assertEquals("# original", backend.readText("scripts/player.gd"))
        assertFalse(backend.exists("scripts/new_file.gd"))
        tempDir.deleteRecursively()
    }

    @Test
    fun ggufParserReadsValidHeaderAndRejectsInvalidBytes() {
        val baos = ByteArrayOutputStream()
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(0x46554747) // GGUF
        buf.putInt(3)          // version 3
        buf.putLong(42L)       // tensor count
        buf.putLong(0L)        // kv count
        baos.write(buf.array())

        val valid = GgufHeaderParser.inspect(ByteArrayInputStream(baos.toByteArray()), "llama-3.2-3b-Q4_K_M.gguf")
        assertTrue(valid.isValidGguf)
        assertEquals(3, valid.formatVersion)
        assertEquals(42L, valid.tensorCount)
        assertEquals("Q4_K_M", valid.quantizationHint)

        val invalid = GgufHeaderParser.inspect(ByteArrayInputStream("NOT_GGUF".toByteArray()), "bad.gguf")
        assertFalse(invalid.isValidGguf)
    }

    @Test
    fun secretMaskingAndScrubbingNeverLeakKeys() {
        val key = "AIzaSyTestSecretKey123456"
        val masked = KeystoreCryptoManager.maskSecret(key)
        assertFalse(masked.contains("TestSecret"))
        val scrubbed = KeystoreCryptoManager.scrubSecrets("Error with key $key failed", listOf(key))
        assertFalse(scrubbed.contains(key))
        assertTrue(scrubbed.contains("[REDACTED]"))
    }

    @Test
    fun liveBridgeServerQueuesCommandsAndTracksSceneState() = runTest {
        val bridge = com.example.godotaiagent.godotintegration.GodotLiveBridgeServer(port = 0)
        try {
            bridge.start()
            var waited = 0
            while (!bridge.state.value.serverRunning && waited < 40) {
                Thread.sleep(25)
                waited++
            }
            assertTrue("Bridge server failed to start", bridge.state.value.serverRunning)

            bridge.enqueueCommand("ADD_NODE", mapOf("type" to "CharacterBody2D", "name" to "Hero", "parent" to "."))

            // Perform real HTTP GET /poll against bound localhost port
            val pollConn = (java.net.URL("http://127.0.0.1:${bridge.boundPort}/poll")
                .openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 2000
            }
            val pollResp = pollConn.inputStream.bufferedReader().readText()
            assertEquals(200, pollConn.responseCode)
            assertTrue("Expected ADD_NODE in $pollResp", pollResp.contains("ADD_NODE"))
            assertTrue("Expected Hero in $pollResp", pollResp.contains("Hero"))

            // Perform real HTTP POST /scene_state
            val scenePayload = """{"current_scene":"res://scenes/main.tscn","nodes":[{"name":"Main","type":"Node2D","path":".","has_script":false},{"name":"Hero","type":"CharacterBody2D","path":"Hero","has_script":true}]}"""
            val postConn = (java.net.URL("http://127.0.0.1:${bridge.boundPort}/scene_state")
                .openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write(scenePayload.toByteArray()) }
            }
            assertEquals(200, postConn.responseCode)
            assertTrue(bridge.state.value.godotConnected)
            assertEquals("res://scenes/main.tscn", bridge.state.value.currentScenePath)
            assertEquals(2, bridge.state.value.liveNodes.size)
        } finally {
            bridge.stop()
        }
    }

    @Test
    fun autonomousBuilderCompletesAllRequestedComponentsWithoutActiveProject() = runTest {
        val app = ApplicationProvider.getApplicationContext<GodotAiAgentApp>()
        val container = app.container
        val result = container.agentEngine.processCommand(
            rawCommand = "Build a complete 2D platformer with player, enemy, coins, HUD, pause menu, and mobile joystick",
            initialProject = null,
            settings = com.example.godotaiagent.settings.AppSettingsState(
                aiMode = com.example.godotaiagent.settings.AiMode.HYBRID,
                confirmBeforeExecute = false
            )
        )
        assertEquals("COMPLETED", result.status)
        assertEquals("STATIC_PASSED", result.verificationStatus)
        assertTrue(result.modifiedFiles.contains("scripts/player.gd"))
        assertTrue(result.modifiedFiles.contains("scripts/enemy_patrol.gd"))
        assertTrue(result.modifiedFiles.contains("scripts/coin.gd"))
        assertTrue(result.modifiedFiles.contains("scripts/game_hud.gd"))
        assertTrue(result.modifiedFiles.contains("scenes/pause_menu.tscn"))
        assertTrue(result.modifiedFiles.contains("scripts/virtual_joystick.gd"))
        assertTrue(result.modifiedFiles.contains("scripts/mobile_controls.gd"))
        assertTrue(result.modifiedFiles.contains("scenes/main.tscn"))
    }

    @Test
    fun liveVoiceConversationExecutesTasksFollowUpsAndUndo() = runTest {
        val app = ApplicationProvider.getApplicationContext<GodotAiAgentApp>()
        val container = app.container
        val phases = mutableListOf<com.example.godotaiagent.voice.VoiceTaskPhase>()
        val spokenCues = mutableListOf<String>()
        val settings = com.example.godotaiagent.settings.AppSettingsState(
            aiMode = com.example.godotaiagent.settings.AiMode.HYBRID,
            confirmBeforeExecute = false
        )

        val turn1 = container.agentEngine.processVoiceConversationTurn(
            rawTranscript = "Create a player character in my Godot project",
            initialProject = null,
            settings = settings,
            recentTurns = emptyList(),
            onPhaseUpdate = { p, _ -> phases.add(p) },
            onSpeakCue = { spokenCues.add(it) }
        )
        assertEquals("COMPLETED", turn1.task.status)
        assertTrue(phases.contains(com.example.godotaiagent.voice.VoiceTaskPhase.INSPECTING))
        assertTrue(phases.contains(com.example.godotaiagent.voice.VoiceTaskPhase.EDITING))
        assertTrue(phases.contains(com.example.godotaiagent.voice.VoiceTaskPhase.VERIFYING))
        assertTrue(phases.contains(com.example.godotaiagent.voice.VoiceTaskPhase.COMPLETED))
        assertTrue(spokenCues.any { it.contains("inspecting your project", ignoreCase = true) })
        assertTrue(turn1.spokenReply.contains("review the changes now", ignoreCase = true))
        assertTrue(turn1.reviewSummary?.modifiedFiles?.contains("scripts/player.gd") == true)

        val project = container.projectRepository.getProjectById(turn1.task.projectId!!)
        val turn2 = container.agentEngine.processVoiceConversationTurn(
            rawTranscript = "Make it faster",
            initialProject = project,
            settings = settings,
            recentTurns = listOf("USER" to "Create a player character", "AGENT" to turn1.spokenReply),
            onPhaseUpdate = { _, _ -> },
            onSpeakCue = {}
        )
        assertEquals("COMPLETED", turn2.task.status)
        val updatedScript = container.projectRepository.readFile(project!!, "scripts/player.gd").orEmpty()
        assertFalse(updatedScript.contains("var speed: float = 280.0"))

        val undoTurn = container.agentEngine.processVoiceConversationTurn(
            rawTranscript = "Undo the last change",
            initialProject = project,
            settings = settings,
            recentTurns = emptyList(),
            onPhaseUpdate = { _, _ -> },
            onSpeakCue = {}
        )
        assertEquals("COMPLETED", undoTurn.task.status)
        val revertedScript = container.projectRepository.readFile(project, "scripts/player.gd").orEmpty()
        assertTrue(revertedScript.contains("280.0"))
    }
}
