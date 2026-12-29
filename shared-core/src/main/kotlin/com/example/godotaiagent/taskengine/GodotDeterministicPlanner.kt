package com.example.godotaiagent.taskengine

import com.example.godotaiagent.godotintegration.GodotProjectMetadata
import com.example.godotaiagent.godotintegration.GodotTemplates
import com.example.godotaiagent.godotintegration.LiveGodotEditorState
import com.example.godotaiagent.godotintegration.ProjectFileBackend
import com.example.godotaiagent.godotintegration.TscnEngine
import org.json.JSONArray
import org.json.JSONObject

data class DeterministicPlan(
    val planSummary: String,
    val filesToWrite: Map<String, String>,
    val liveBridgeActions: List<Pair<String, Map<String, String>>>,
    val codePreview: String,
    val codePreviewPath: String,
    val lastCreatedNodeName: String? = null
)

data class CloudParsedPlan(
    val planSummary: String,
    val explanation: String,
    val filesToWrite: Map<String, String>,
    val liveBridgeActions: List<Pair<String, Map<String, String>>>
)

object GodotSharedPlanner {

    fun parseCloudJson(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return runCatching { JSONObject(cleaned) }.getOrNull()
    }

    fun buildCloudPrompts(
        meta: GodotProjectMetadata,
        targetScenePath: String,
        bridgeState: LiveGodotEditorState,
        lastCreatedNodeName: String?,
        filePaths: List<String>,
        sceneSnippet: String,
        command: String
    ): Pair<String, String> {
        val liveTreeSummary = if (bridgeState.godotConnected) {
            "Live Godot Editor connected (${bridgeState.currentScenePath}): " +
                bridgeState.liveNodes.joinToString(", ") { "${it.name}:${it.type}" }
        } else {
            "Godot Editor Bridge offline (edits will be written to project files)."
        }

        val systemPrompt = """
            You are Godot AI Agent, an autonomous Godot ${meta.detectedGodotVersion} developer.
            Always produce a COMPLETE, runnable implementation (never leave TODO stubs or half-finished scenes).
            Return ONLY valid JSON:
            {
              "plan_summary": "concise summary of complete implementation",
              "requires_confirmation": false,
              "explanation": "what was built",
              "files": [
                {"path": "relative/path.gd", "content": "complete valid file content"}
              ],
              "live_nodes": [
                {"type": "Node2D", "name": "MyNode", "parent": ".", "script": "res://scripts/my_node.gd"}
              ]
            }
            Rules:
            - Strictly use Godot ${meta.detectedGodotVersion} syntax.
            - Include ALL necessary scripts, scenes, CollisionShape2D shapes, and project.godot updates so it works end-to-end.
        """.trimIndent()

        val userPrompt = """
            Project: ${meta.projectName} (${meta.detectedGodotVersion})
            Main scene: $targetScenePath
            $liveTreeSummary
            Last modified node: ${lastCreatedNodeName ?: "None"}
            Files:
            ${filePaths.take(40).joinToString("\n") { "- $it" }}

            Current $targetScenePath:
            $sceneSnippet

            User request: $command
        """.trimIndent()

        return systemPrompt to userPrompt
    }

    fun parseCloudPlan(json: JSONObject): CloudParsedPlan {
        val planSummary = json.optString("plan_summary", "Complete AI project update")
        val explanation = json.optString("explanation", planSummary)
        val jsonFiles = json.optJSONArray("files") ?: JSONArray()
        val filesMap = linkedMapOf<String, String>()
        for (i in 0 until jsonFiles.length()) {
            val obj = jsonFiles.optJSONObject(i) ?: continue
            val p = obj.optString("path").removePrefix("res://").trimStart('/')
            val c = obj.optString("content")
            if (p.isNotBlank() && c.isNotBlank()) filesMap[p] = c
        }

        val bridgeActions = mutableListOf<Pair<String, Map<String, String>>>()
        val liveNodesArr = json.optJSONArray("live_nodes")
        if (liveNodesArr != null) {
            for (i in 0 until liveNodesArr.length()) {
                val n = liveNodesArr.optJSONObject(i) ?: continue
                bridgeActions.add(
                    "ADD_NODE" to mapOf(
                        "type" to n.optString("type", "Node2D"),
                        "name" to n.optString("name", "Node$i"),
                        "parent" to n.optString("parent", "."),
                        "script" to n.optString("script", "")
                    )
                )
            }
        }
        bridgeActions.add("RESCAN_FS" to emptyMap())
        return CloudParsedPlan(planSummary, explanation, filesMap, bridgeActions)
    }

    suspend fun buildCompleteDeterministicPlan(
        lower: String,
        isGodot4: Boolean,
        backend: ProjectFileBackend,
        targetScenePath: String,
        lastCreatedNodeName: String?
    ): DeterministicPlan? {
        var workingScene = backend.readText(targetScenePath) ?: GodotTemplates.blankMainScene()
        val files = linkedMapOf<String, String>()
        val bridgeCmds = mutableListOf<Pair<String, Map<String, String>>>()
        val builtSummary = mutableListOf<String>()
        var previewCode = ""
        var previewPath = targetScenePath
        var updatedLastNode = lastCreatedNodeName

        val isFullGameRequest = lower.contains("complete") || lower.contains("full") ||
            (lower.contains("build") && lower.contains("game")) ||
            lower.contains("platformer")

        val wantsPlayer = isFullGameRequest || (lower.contains("player") && (lower.contains("add") || lower.contains("create") || lower.contains("build")))
        val wantsEnemy = isFullGameRequest || lower.contains("enemy")
        val wantsCoins = isFullGameRequest || lower.contains("coin") || lower.contains("collectible")
        val wantsHud = isFullGameRequest || lower.contains("hud") || lower.contains("health") || lower.contains("score")
        val wantsPause = isFullGameRequest || lower.contains("pause")
        val wantsSave = lower.contains("save") || lower.contains("load")
        val wantsJoystick = isFullGameRequest || lower.contains("joystick") || lower.contains("mobile")
        val wantsJump = isFullGameRequest || lower.contains("jump") || lower.contains("mobile")
        val wantsAttack = isFullGameRequest || lower.contains("attack") || lower.contains("mobile")
        val wantsCamera = lower.contains("camera2d")
        val wantsCollision = lower.contains("collisionshape2d")
        val wantsCanvas = lower.contains("canvaslayer")
        val wantsPositionShift = (lower.contains("right side") || lower.contains("left side")) &&
            (lower.contains("put it") || lower.contains("move it") || lower.contains("jump"))

        val wantsPlayerTuning = !wantsPlayer && (
            lower.contains("faster") || lower.contains("slower") || lower.contains("speed") ||
                lower.contains("jump height") || lower.contains("higher") || lower.contains("lower jump") ||
                lower.contains("gravity")
            )

        if (wantsPlayerTuning) {
            val existingPlayer = backend.readText("scripts/player.gd")
            if (existingPlayer != null) {
                var updatedScript = existingPlayer
                val changes = mutableListOf<String>()

                val speedMatch = Regex("""(?:speed|faster)\s*(?:to|=)?\s*(\d+(?:\.\d+)?)""").find(lower)
                val jumpMatch = Regex("""(?:jump(?:\s+height|\s+velocity)?)\s*(?:to|=)?\s*(\d+(?:\.\d+)?)""").find(lower)

                val currentSpeed = Regex("""var\s+speed\s*:\s*float\s*=\s*([0-9.]+)""")
                    .find(updatedScript)?.groupValues?.get(1)?.toDoubleOrNull() ?: 280.0
                val currentJump = Regex("""var\s+jump_velocity\s*:\s*float\s*=\s*(-?[0-9.]+)""")
                    .find(updatedScript)?.groupValues?.get(1)?.toDoubleOrNull() ?: -460.0

                when {
                    speedMatch != null -> {
                        val v = speedMatch.groupValues[1].toDoubleOrNull() ?: 380.0
                        updatedScript = replaceFloatExport(updatedScript, "speed", v)
                        changes.add("speed = $v")
                    }
                    lower.contains("faster") || (lower.contains("increase") && lower.contains("speed")) -> {
                        val next = (currentSpeed + 90.0).coerceAtMost(900.0)
                        updatedScript = replaceFloatExport(updatedScript, "speed", next)
                        changes.add("increased speed to $next")
                    }
                    lower.contains("slower") || (lower.contains("decrease") && lower.contains("speed")) -> {
                        val next = (currentSpeed - 70.0).coerceAtLeast(80.0)
                        updatedScript = replaceFloatExport(updatedScript, "speed", next)
                        changes.add("decreased speed to $next")
                    }
                }

                when {
                    jumpMatch != null -> {
                        val raw = jumpMatch.groupValues[1].toDoubleOrNull() ?: 560.0
                        val v = if (raw > 0) -raw else raw
                        updatedScript = replaceFloatExport(updatedScript, "jump_velocity", v)
                        changes.add("jump_velocity = $v")
                    }
                    lower.contains("higher") || lower.contains("jump height") || (lower.contains("increase") && lower.contains("jump")) -> {
                        val next = (currentJump - 80.0).coerceAtLeast(-950.0)
                        updatedScript = replaceFloatExport(updatedScript, "jump_velocity", next)
                        changes.add("increased jump height (jump_velocity = $next)")
                    }
                    lower.contains("lower jump") || (lower.contains("decrease") && lower.contains("jump")) -> {
                        val next = (currentJump + 70.0).coerceAtMost(-180.0)
                        updatedScript = replaceFloatExport(updatedScript, "jump_velocity", next)
                        changes.add("lowered jump height (jump_velocity = $next)")
                    }
                }

                if (changes.isNotEmpty() && updatedScript != existingPlayer) {
                    files["scripts/player.gd"] = updatedScript
                    return DeterministicPlan(
                        planSummary = "Updated scripts/player.gd: ${changes.joinToString(", ")}.",
                        filesToWrite = files,
                        liveBridgeActions = listOf("RESCAN_FS" to emptyMap()),
                        codePreview = updatedScript,
                        codePreviewPath = "scripts/player.gd",
                        lastCreatedNodeName = lastCreatedNodeName ?: "Player"
                    )
                }
            }
        }

        if (!wantsPlayer && !wantsEnemy && !wantsCoins && !wantsHud && !wantsPause &&
            !wantsSave && !wantsJoystick && !wantsJump && !wantsAttack &&
            !wantsCamera && !wantsCollision && !wantsCanvas && !wantsPositionShift
        ) {
            return null
        }

        if (!backend.exists("addons/godot_ai_agent_bridge/bridge_plugin.gd")) {
            files["addons/godot_ai_agent_bridge/plugin.cfg"] = GodotTemplates.companionBridgePluginCfg()
            files["addons/godot_ai_agent_bridge/bridge_plugin.gd"] = GodotTemplates.companionBridgePluginScript()
        }

        if (wantsPositionShift) {
            val isRight = lower.contains("right")
            workingScene = if (workingScene.contains("JumpButton")) {
                if (isRight) {
                    workingScene.replace("anchor_left = 0.0\nanchor_right = 0.0", "anchor_left = 1.0\nanchor_right = 1.0")
                } else {
                    workingScene.replace("anchor_left = 1.0\nanchor_right = 1.0", "anchor_left = 0.0\nanchor_right = 0.0")
                }
            } else {
                TscnEngine.addNodeToScene(
                    sceneContent = workingScene,
                    nodeName = "JumpButton",
                    nodeType = "Button",
                    parentPath = ".",
                    extraProperties = mapOf(
                        "custom_minimum_size" to "Vector2(96, 84)",
                        "text" to "\"Jump\"",
                        "anchor_left" to if (isRight) "1.0" else "0.0",
                        "anchor_right" to if (isRight) "1.0" else "0.0",
                        "anchor_top" to "1.0",
                        "anchor_bottom" to "1.0"
                    )
                ).getOrDefault(workingScene)
            }
            builtSummary.add("Positioned JumpButton on ${if (isRight) "right" else "left"}")
        }

        if (wantsPlayer) {
            val pScript = GodotTemplates.playerPlatformerScript(isGodot4)
            files["scripts/player.gd"] = pScript
            previewCode = pScript
            previewPath = "scripts/player.gd"
            val pType = if (isGodot4) "CharacterBody2D" else "KinematicBody2D"

            if (!workingScene.contains("name=\"Ground\"")) {
                TscnEngine.addNodeToScene(
                    workingScene, "Ground", "StaticBody2D", ".",
                    extraProperties = mapOf("position" to "Vector2(640, 660)")
                ).onSuccess { workingScene = it }
                TscnEngine.addNodeToScene(
                    workingScene, "GroundShape", "CollisionShape2D", "Ground",
                    autoCreateCollisionRect = true
                ).onSuccess { workingScene = it }
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "StaticBody2D", "name" to "Ground", "parent" to "."))
            }

            TscnEngine.addNodeToScene(
                workingScene, "Player", pType, ".",
                scriptResPath = "res://scripts/player.gd",
                extraProperties = mapOf("position" to "Vector2(240, 420)")
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to pType, "name" to "Player", "parent" to ".", "script" to "res://scripts/player.gd"))
            }
            TscnEngine.addNodeToScene(
                workingScene, "PlayerCollision", "CollisionShape2D", "Player",
                autoCreateCollisionRect = true
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "CollisionShape2D", "name" to "PlayerCollision", "parent" to "Player"))
            }
            TscnEngine.addNodeToScene(
                workingScene, "Camera2D", "Camera2D", "Player",
                extraProperties = mapOf("position_smoothing_enabled" to "true")
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "Camera2D", "name" to "Camera2D", "parent" to "Player"))
            }
            updatedLastNode = "Player"
            builtSummary.add("Player ($pType + CollisionShape2D + Camera2D)")
        }

        if (wantsEnemy) {
            val eScript = GodotTemplates.enemyAiScript()
            files["scripts/enemy_patrol.gd"] = eScript
            if (previewCode.isEmpty()) {
                previewCode = eScript
                previewPath = "scripts/enemy_patrol.gd"
            }
            val eType = if (isGodot4) "CharacterBody2D" else "KinematicBody2D"
            TscnEngine.addNodeToScene(
                workingScene, "EnemyPatrol", eType, ".",
                scriptResPath = "res://scripts/enemy_patrol.gd",
                extraProperties = mapOf("position" to "Vector2(680, 480)")
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to eType, "name" to "EnemyPatrol", "parent" to ".", "script" to "res://scripts/enemy_patrol.gd"))
            }
            TscnEngine.addNodeToScene(
                workingScene, "EnemyCollision", "CollisionShape2D", "EnemyPatrol",
                autoCreateCollisionRect = true
            ).onSuccess { workingScene = it }
            builtSummary.add("EnemyPatrol AI")
        }

        if (wantsCoins) {
            val cScript = GodotTemplates.coinCollectibleScript()
            files["scripts/coin.gd"] = cScript
            TscnEngine.addNodeToScene(
                workingScene, "Coin1", "Area2D", ".",
                scriptResPath = "res://scripts/coin.gd",
                extraProperties = mapOf("position" to "Vector2(440, 460)")
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "Area2D", "name" to "Coin1", "parent" to ".", "script" to "res://scripts/coin.gd"))
            }
            TscnEngine.addNodeToScene(
                workingScene, "Coin1Shape", "CollisionShape2D", "Coin1",
                autoCreateCollisionRect = true
            ).onSuccess { workingScene = it }
            builtSummary.add("Collectible Coin Area2D")
        }

        if (wantsHud) {
            files["scripts/game_stats.gd"] = GodotTemplates.healthScoreScript()
            files["scripts/game_hud.gd"] = GodotTemplates.hudDisplayScript()
            TscnEngine.addNodeToScene(
                workingScene, "GameHUD", "CanvasLayer", ".",
                scriptResPath = "res://scripts/game_hud.gd"
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "CanvasLayer", "name" to "GameHUD", "parent" to ".", "script" to "res://scripts/game_hud.gd"))
            }
            TscnEngine.addNodeToScene(
                workingScene, "TopBar", "HBoxContainer", "GameHUD",
                extraProperties = mapOf("offset_left" to "24.0", "offset_top" to "20.0", "offset_right" to "420.0", "offset_bottom" to "60.0")
            ).onSuccess { workingScene = it }
            TscnEngine.addNodeToScene(
                workingScene, "HealthBar", "ProgressBar", "GameHUD/TopBar",
                extraProperties = mapOf("custom_minimum_size" to "Vector2(180, 24)", "value" to "100.0")
            ).onSuccess { workingScene = it }
            TscnEngine.addNodeToScene(
                workingScene, "ScoreLabel", "Label", "GameHUD/TopBar",
                extraProperties = mapOf("text" to "\"Score: 0\"")
            ).onSuccess { workingScene = it }
            builtSummary.add("Health & Score GameHUD")
        }

        if (wantsJoystick || wantsJump || wantsAttack) {
            files["scripts/virtual_joystick.gd"] = GodotTemplates.virtualJoystickScript()
            files["scripts/mobile_controls.gd"] = GodotTemplates.mobileControlsHudScript()
            if (previewCode.isEmpty()) {
                previewCode = GodotTemplates.mobileControlsHudScript()
                previewPath = "scripts/mobile_controls.gd"
            }
            TscnEngine.addNodeToScene(
                workingScene, "MobileControls", "CanvasLayer", ".",
                scriptResPath = "res://scripts/mobile_controls.gd",
                extraProperties = mapOf("player_path" to "NodePath(\"../Player\")")
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "CanvasLayer", "name" to "MobileControls", "parent" to ".", "script" to "res://scripts/mobile_controls.gd"))
            }
            TscnEngine.addNodeToScene(
                workingScene, "ControlsRoot", "Control", "MobileControls",
                extraProperties = mapOf(
                    "layout_mode" to "3",
                    "anchors_preset" to "15",
                    "anchor_right" to "1.0",
                    "anchor_bottom" to "1.0",
                    "mouse_filter" to "2"
                )
            ).onSuccess { workingScene = it }

            if (wantsJoystick) {
                TscnEngine.addNodeToScene(
                    workingScene, "VirtualJoystick", "Control", "MobileControls/ControlsRoot",
                    scriptResPath = "res://scripts/virtual_joystick.gd",
                    extraProperties = mapOf(
                        "anchor_top" to "1.0",
                        "anchor_bottom" to "1.0",
                        "offset_left" to "40.0",
                        "offset_top" to "-176.0",
                        "offset_right" to "168.0",
                        "offset_bottom" to "-48.0"
                    )
                ).onSuccess { workingScene = it }
            }
            if (wantsJump || wantsAttack) {
                TscnEngine.addNodeToScene(
                    workingScene, "RightActions", "HBoxContainer", "MobileControls/ControlsRoot",
                    extraProperties = mapOf(
                        "anchor_left" to "1.0",
                        "anchor_top" to "1.0",
                        "anchor_right" to "1.0",
                        "anchor_bottom" to "1.0",
                        "offset_left" to "-256.0",
                        "offset_top" to "-132.0",
                        "offset_right" to "-36.0",
                        "offset_bottom" to "-44.0"
                    )
                ).onSuccess { workingScene = it }
                if (wantsAttack) {
                    TscnEngine.addNodeToScene(
                        workingScene, "AttackButton", "Button", "MobileControls/ControlsRoot/RightActions",
                        extraProperties = mapOf("custom_minimum_size" to "Vector2(96, 84)", "text" to "\"Attack\"")
                    ).onSuccess { workingScene = it }
                }
                if (wantsJump) {
                    TscnEngine.addNodeToScene(
                        workingScene, "JumpButton", "Button", "MobileControls/ControlsRoot/RightActions",
                        extraProperties = mapOf("custom_minimum_size" to "Vector2(96, 84)", "text" to "\"Jump\"")
                    ).onSuccess { workingScene = it }
                }
            }
            builtSummary.add("Responsive Mobile Touch Controls")
        }

        if (wantsPause) {
            files["scripts/pause_menu.gd"] = GodotTemplates.pauseMenuScript()
            files["scenes/pause_menu.tscn"] = """
                [gd_scene load_steps=2 format=3]

                [ext_resource type="Script" path="res://scripts/pause_menu.gd" id="1_pause"]

                [node name="PauseMenu" type="CanvasLayer"]
                script = ExtResource("1_pause")

                [node name="OverlayPanel" type="PanelContainer" parent="."]
                anchors_preset = 8
                anchor_left = 0.5
                anchor_top = 0.5
                anchor_right = 0.5
                anchor_bottom = 0.5
                offset_left = -160.0
                offset_top = -110.0
                offset_right = 160.0
                offset_bottom = 110.0

                [node name="VBoxContainer" type="VBoxContainer" parent="OverlayPanel"]
                layout_mode = 2
                theme_override_constants/separation = 12

                [node name="TitleLabel" type="Label" parent="OverlayPanel/VBoxContainer"]
                layout_mode = 2
                text = "PAUSED"
                horizontal_alignment = 1

                [node name="ResumeButton" type="Button" parent="OverlayPanel/VBoxContainer"]
                custom_minimum_size = Vector2(0, 48)
                layout_mode = 2
                text = "Resume"

                [node name="RestartButton" type="Button" parent="OverlayPanel/VBoxContainer"]
                custom_minimum_size = Vector2(0, 48)
                layout_mode = 2
                text = "Restart"
            """.trimIndent() + "\n"
            builtSummary.add("Pause Menu (scenes/pause_menu.tscn)")
        }

        if (wantsSave) {
            files["scripts/save_manager.gd"] = GodotTemplates.saveLoadScript()
            builtSummary.add("ConfigFile Save/Load Manager")
        }

        if (wantsCamera && !wantsPlayer) {
            TscnEngine.addNodeToScene(
                workingScene, "Camera2D", "Camera2D", ".",
                extraProperties = mapOf("position_smoothing_enabled" to "true")
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "Camera2D", "name" to "Camera2D", "parent" to "."))
            }
            builtSummary.add("Camera2D")
        }

        if (wantsCollision && !wantsPlayer && !wantsEnemy && !wantsCoins) {
            val parent = updatedLastNode ?: "."
            TscnEngine.addNodeToScene(
                workingScene, "CollisionShape2D", "CollisionShape2D", parent,
                autoCreateCollisionRect = true
            ).onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "CollisionShape2D", "name" to "CollisionShape2D", "parent" to parent))
            }
            builtSummary.add("CollisionShape2D")
        }

        if (wantsCanvas && !wantsHud && !wantsJoystick) {
            TscnEngine.addNodeToScene(workingScene, "GameUI", "CanvasLayer", ".").onSuccess {
                workingScene = it
                bridgeCmds.add("ADD_NODE" to mapOf("type" to "CanvasLayer", "name" to "GameUI", "parent" to "."))
            }
            builtSummary.add("CanvasLayer")
        }

        files[targetScenePath] = workingScene
        if (previewCode.isEmpty()) {
            previewCode = workingScene
            previewPath = targetScenePath
        }
        bridgeCmds.add("SAVE_SCENE" to emptyMap())

        return DeterministicPlan(
            planSummary = "Built complete implementation: ${builtSummary.joinToString(", ")}.",
            filesToWrite = files,
            liveBridgeActions = bridgeCmds,
            codePreview = previewCode,
            codePreviewPath = previewPath,
            lastCreatedNodeName = updatedLastNode
        )
    }

    private fun replaceFloatExport(script: String, varName: String, newValue: Double): String {
        val regex = Regex("""(var\s+$varName\s*:\s*float\s*=\s*)(-?[0-9.]+)""")
        return if (regex.containsMatchIn(script)) {
            regex.replace(script) { "${it.groupValues[1]}$newValue" }
        } else {
            script
        }
    }

    fun buildSpokenCompletionAnnouncement(
        planSummary: String,
        modifiedFiles: List<String>,
        verificationPassed: Boolean
    ): String {
        val fileHighlight = modifiedFiles.take(3).joinToString(", ").ifBlank { "your project files" }
        val verifyPhrase = if (verificationPassed) {
            "and verified the files statically. Runtime testing is still pending."
        } else {
            "with static warnings to check before running in Godot."
        }
        return "$planSummary I updated $fileHighlight $verifyPhrase You can review the changes now."
    }

    fun isCreateProjectIntent(raw: String): Boolean {
        val lower = raw.lowercase()
        if (lower.contains("in my ") || lower.contains("in the ") || lower.contains("in this ")) return false
        if (lower.contains("player") || lower.contains("enemy") || lower.contains("coin") ||
            lower.contains("hud") || lower.contains("jump") || lower.contains("script") ||
            lower.contains("scene") || lower.contains("button")
        ) return false
        return (lower.contains("create") || lower.contains("new")) && lower.contains("project")
    }

    fun isUndoIntent(raw: String): Boolean {
        val lower = raw.lowercase()
        return lower.contains("undo") || lower.contains("revert") || lower.contains("rollback")
    }

    fun isExplainChangesIntent(raw: String): Boolean {
        val lower = raw.lowercase()
        return (lower.contains("explain") && (lower.contains("chang") || lower.contains("did") || lower.contains("last"))) ||
            lower.contains("what did you change")
    }

    fun isValidateOrErrorCheckIntent(raw: String): Boolean {
        val lower = raw.lowercase()
        return (lower.contains("check") && (lower.contains("error") || lower.contains("project") || lower.contains("missing"))) ||
            lower.contains("find missing") ||
            lower.contains("validate")
    }

    fun isRunGameIntent(raw: String): Boolean {
        val lower = raw.lowercase()
        val hasAction = Regex("""\b(run|play|test|launch)\b""").containsMatchIn(lower)
        val hasTarget = Regex("""\b(game|scene|godot|project)\b""").containsMatchIn(lower)
        val isCreateOrEdit = Regex("""\b(create|add|build|make|change|edit|write|update|fix)\b""").containsMatchIn(lower)
        return hasAction && hasTarget && !isCreateOrEdit
    }

    fun isPluginSuggestionIntent(raw: String): Boolean {
        val lower = raw.lowercase()
        return lower.contains("plugin") || lower.contains("assetlib") || lower.contains("addon")
    }

    fun isScreenVisionOrAutomationIntent(raw: String): Boolean {
        val lower = raw.lowercase()
        return lower.contains("screen") ||
            lower.contains("what do you see") ||
            lower.startsWith("tap ") ||
            lower.startsWith("click ") ||
            lower.startsWith("press ") ||
            lower.startsWith("swipe ") ||
            lower.contains("open godot")
    }
}
