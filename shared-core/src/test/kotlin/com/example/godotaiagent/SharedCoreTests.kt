package com.example.godotaiagent

import com.example.godotaiagent.godotintegration.GodotLiveBridgeServer
import com.example.godotaiagent.godotintegration.GodotProjectValidator
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.godotintegration.GodotTemplates
import com.example.godotaiagent.godotintegration.InternalProjectBackend
import com.example.godotaiagent.godotintegration.TscnEngine
import com.example.godotaiagent.taskengine.GodotSharedPlanner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

class SharedCoreTests {

    @Test
    fun tscnEngineAddsNodeAndCollisionShapeSafely() {
        val base = GodotTemplates.blankMainScene()
        val withPlayer = TscnEngine.addNodeToScene(
            sceneContent = base,
            nodeName = "Player",
            nodeType = "CharacterBody2D",
            parentPath = ".",
            scriptResPath = "res://scripts/player.gd"
        ).getOrThrow()

        val withCol = TscnEngine.addNodeToScene(
            sceneContent = withPlayer,
            nodeName = "PlayerShape",
            nodeType = "CollisionShape2D",
            parentPath = "Player",
            autoCreateCollisionRect = true
        ).getOrThrow()

        val parsed = TscnEngine.parse(withCol)
        assertTrue(parsed.nodes.any { it.name == "Player" && it.type == "CharacterBody2D" })
        assertTrue(parsed.nodes.any { it.name == "PlayerShape" && it.type == "CollisionShape2D" })
        assertTrue(withCol.contains("RectangleShape2D"))
    }

    @Test
    fun deterministicPlannerBuildsCompleteMultiComponentGame() = runBlocking {
        val tempDir = Files.createTempDirectory("shared_planner_test").toFile()
        try {
            val backend = InternalProjectBackend(tempDir)
            GodotTemplates.populateTemplateProject(backend, "SharedTest", GodotTemplateType.BLANK_4X)
            val plan = GodotSharedPlanner.buildCompleteDeterministicPlan(
                lower = "build a complete 2d platformer game",
                isGodot4 = true,
                backend = backend,
                targetScenePath = "scenes/main.tscn",
                lastCreatedNodeName = null
            )
            assertNotNull(plan)
            val p = plan!!
            assertTrue(p.filesToWrite.containsKey("scripts/player.gd"))
            assertTrue(p.filesToWrite.containsKey("scripts/enemy_patrol.gd"))
            assertTrue(p.filesToWrite.containsKey("scripts/coin.gd"))
            assertTrue(p.filesToWrite.containsKey("scripts/game_hud.gd"))
            assertTrue(p.filesToWrite.containsKey("scenes/pause_menu.tscn"))
            assertTrue(p.filesToWrite.containsKey("scripts/mobile_controls.gd"))
            assertTrue(backend.exists("addons/godot_ai_agent_bridge/bridge_plugin.gd"))
            assertTrue(p.liveBridgeActions.any { it.first == "ADD_NODE" })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun validatorPassesCleanTemplateAndFlagsGodot3Errors() = runBlocking {
        val tempDir = Files.createTempDirectory("shared_validator_test").toFile()
        try {
            val backend = InternalProjectBackend(tempDir)
            GodotTemplates.populateTemplateProject(backend, "ValidProject", GodotTemplateType.PLATFORMER_2D)
            val cleanReport = GodotProjectValidator.validate(backend)
            assertEquals(0, cleanReport.errorCount)

            val badScript = """
                extends KinematicBody2D
                export var speed = 100
                func _physics_process(delta):
                    move_and_slide(Vector2.ZERO)
            """.trimIndent()
            val issues = GodotProjectValidator.validateGdScript("scripts/bad.gd", badScript, isGodot4 = true)
            assertFalse(issues.isEmpty())
            assertTrue(issues.size >= 3)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun liveBridgeServerQueuesAndTracksSceneState() {
        val bridge = GodotLiveBridgeServer(port = 0)
        bridge.start()
        try {
            var waitMs = 0
            while (!bridge.state.value.serverRunning && waitMs < 2000) {
                Thread.sleep(25)
                waitMs += 25
            }
            assertTrue(bridge.state.value.serverRunning)
            val port = bridge.boundPort

            bridge.enqueueCommand("ADD_NODE", mapOf("type" to "Sprite2D", "name" to "Hero", "parent" to "."))

            val pollConn = (URL("http://127.0.0.1:$port/poll").openConnection() as HttpURLConnection)
            val pollJson = pollConn.inputStream.bufferedReader().readText()
            assertTrue(pollJson.contains("ADD_NODE"))
            assertTrue(pollJson.contains("Hero"))

            val postConn = (URL("http://127.0.0.1:$port/scene_state").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            postConn.outputStream.use {
                it.write("""{"current_scene":"res://scenes/main.tscn","nodes":[{"name":"Main","type":"Node2D","path":".","has_script":false}]}""".toByteArray())
            }
            assertEquals(200, postConn.responseCode)
            assertEquals("res://scenes/main.tscn", bridge.state.value.currentScenePath)
            assertEquals(1, bridge.state.value.liveNodes.size)
        } finally {
            bridge.stop()
        }
    }

    @Test
    fun projectIndexerAndVoiceFollowUpHelpersWorkDeterministically() = runBlocking {
        val tempDir = Files.createTempDirectory("shared_indexer_test").toFile()
        try {
            val backend = InternalProjectBackend(tempDir)
            GodotTemplates.populateTemplateProject(backend, "VoiceGame", GodotTemplateType.PLATFORMER_2D)
            val meta = com.example.godotaiagent.godotintegration.GodotProjectParser.parse(
                backend.readText("project.godot")!!
            )
            val idx = com.example.godotaiagent.godotintegration.GodotProjectIndexer.buildIndex(
                meta = meta,
                entries = backend.listAllFiles()
            )
            assertEquals("VoiceGame", idx.projectName)
            assertTrue(idx.scenes.any { it.relativePath == "scenes/main.tscn" })
            assertTrue(idx.scripts.any { it.relativePath == "scripts/player.gd" })
            assertTrue(idx.addons.isNotEmpty())

            val fasterPlan = GodotSharedPlanner.buildCompleteDeterministicPlan(
                lower = "make it faster",
                isGodot4 = true,
                backend = backend,
                targetScenePath = "scenes/main.tscn",
                lastCreatedNodeName = "Player"
            )
            assertNotNull(fasterPlan)
            assertTrue(fasterPlan!!.filesToWrite.containsKey("scripts/player.gd"))
            assertFalse(fasterPlan.filesToWrite["scripts/player.gd"]!!.contains("var speed: float = 280.0"))

            assertTrue(GodotSharedPlanner.isUndoIntent("Undo the last change"))
            assertTrue(GodotSharedPlanner.isExplainChangesIntent("Explain what you changed"))
            val spoken = GodotSharedPlanner.buildSpokenCompletionAnnouncement(
                planSummary = "Created player character",
                modifiedFiles = listOf("scripts/player.gd", "scenes/main.tscn"),
                verificationPassed = true
            )
            assertTrue(spoken.contains("Runtime testing is still pending"))
            assertTrue(spoken.contains("review the changes now"))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
