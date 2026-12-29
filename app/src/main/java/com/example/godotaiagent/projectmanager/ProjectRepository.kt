package com.example.godotaiagent.projectmanager

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.godotaiagent.core.database.ProjectDao
import com.example.godotaiagent.core.database.ProjectEntity
import com.example.godotaiagent.godotintegration.GodotBackupManager
import com.example.godotaiagent.godotintegration.GodotFileEntry
import com.example.godotaiagent.godotintegration.GodotProjectParser
import com.example.godotaiagent.godotintegration.GodotProjectValidator
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.godotintegration.GodotTemplates
import com.example.godotaiagent.godotintegration.InternalProjectBackend
import com.example.godotaiagent.godotintegration.ProjectFileBackend
import com.example.godotaiagent.godotintegration.ProjectValidationReport
import com.example.godotaiagent.godotintegration.SafProjectBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class ProjectRepository(
    private val context: Context,
    private val projectDao: ProjectDao,
    val backupManager: GodotBackupManager
) {
    val projectsFlow: Flow<List<ProjectEntity>> = projectDao.observeAll()

    private val internalRoot: File
        get() = File(context.filesDir, "godot_projects").apply { mkdirs() }

    fun getBackend(project: ProjectEntity): ProjectFileBackend {
        return if (project.storageType == "SAF") {
            SafProjectBackend(context, Uri.parse(project.rootUri))
        } else {
            InternalProjectBackend(File(project.rootUri))
        }
    }

    suspend fun getProjectById(id: String): ProjectEntity? = projectDao.getById(id)

    suspend fun ensureStarterProjectIfEmpty(): ProjectEntity? {
        val existing = projectDao.observeAll().first()
        if (existing.isNotEmpty()) return existing.first()
        return createInternalProject("Neon Platformer", GodotTemplateType.PLATFORMER_2D).getOrNull()
    }

    suspend fun createInternalProject(
        name: String,
        template: GodotTemplateType
    ): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifBlank { "My Godot Game" }
        val id = "proj_${UUID.randomUUID().toString().take(8)}"
        val projectDir = File(internalRoot, id)
        val backend = InternalProjectBackend(projectDir)

        val includePlatformerInputs = template != GodotTemplateType.BLANK_4X
        backend.writeText(
            "project.godot",
            GodotTemplates.generateProjectGodot(
                projectName = cleanName,
                mainSceneRes = "res://scenes/main.tscn",
                includePlatformerInputs = includePlatformerInputs
            )
        )

        when (template) {
            GodotTemplateType.BLANK_4X -> {
                backend.writeText("scenes/main.tscn", GodotTemplates.blankMainScene())
            }
            GodotTemplateType.PLATFORMER_2D,
            GodotTemplateType.MOBILE_ACTION -> {
                backend.writeText("scripts/player.gd", GodotTemplates.playerPlatformerScript(true))
                backend.writeText("scripts/virtual_joystick.gd", GodotTemplates.virtualJoystickScript())
                backend.writeText("scripts/mobile_controls.gd", GodotTemplates.mobileControlsHudScript())
                backend.writeText("scenes/main.tscn", GodotTemplates.mainPlatformerScene())
            }
            GodotTemplateType.TOP_DOWN_2D -> {
                backend.writeText("scripts/player.gd", topDownPlayerScript())
                backend.writeText("scripts/virtual_joystick.gd", GodotTemplates.virtualJoystickScript())
                backend.writeText("scenes/main.tscn", GodotTemplates.blankMainScene())
            }
        }

        // Bundle companion real-time Godot Editor Bridge plugin automatically
        backend.writeText("addons/godot_ai_agent_bridge/plugin.cfg", GodotTemplates.companionBridgePluginCfg())
        backend.writeText("addons/godot_ai_agent_bridge/bridge_plugin.gd", GodotTemplates.companionBridgePluginScript())

        // Create empty standard Godot directories for clean structure
        File(projectDir, "assets/textures").mkdirs()
        File(projectDir, "assets/audio").mkdirs()

        val report = GodotProjectValidator.validate(backend)
        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            id = id,
            name = cleanName,
            rootUri = projectDir.absolutePath,
            storageType = "INTERNAL",
            godotVersion = report.godotVersion,
            mainScene = "res://scenes/main.tscn",
            templateType = template.name,
            lastOpenedAt = now,
            createdAt = now,
            lastValidationSummary = report.statusLabel,
            errorCount = report.errorCount,
            warningCount = report.warningCount
        )
        projectDao.upsert(entity)
        Result.success(entity)
    }

    suspend fun importSafProject(treeUri: Uri): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching {
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw IllegalArgumentException("Unable to access selected folder via Storage Access Framework.")

            val backend = SafProjectBackend(context, treeUri)
            val projectGodot = backend.readText("project.godot")
                ?: throw IllegalStateException(
                    "Selected folder '${rootDoc.name ?: "Folder"}' does not contain a project.godot file."
                )

            val meta = GodotProjectParser.parse(projectGodot)
            val report = GodotProjectValidator.validate(backend)
            val now = System.currentTimeMillis()
            val id = "saf_${treeUri.toString().hashCode().toUInt()}"
            val entity = ProjectEntity(
                id = id,
                name = meta.projectName.ifBlank { rootDoc.name ?: "Imported Godot Project" },
                rootUri = treeUri.toString(),
                storageType = "SAF",
                godotVersion = meta.detectedGodotVersion,
                mainScene = meta.mainScene.ifBlank { "Not set" },
                templateType = "IMPORTED",
                lastOpenedAt = now,
                createdAt = now,
                lastValidationSummary = report.statusLabel,
                errorCount = report.errorCount,
                warningCount = report.warningCount
            )
            projectDao.upsert(entity)
            entity
        }
    }

    suspend fun touchOpened(project: ProjectEntity) {
        projectDao.upsert(project.copy(lastOpenedAt = System.currentTimeMillis()))
    }

    suspend fun renameProject(project: ProjectEntity, newName: String): Result<ProjectEntity> {
        val clean = newName.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Project name cannot be empty."))
        val backend = getBackend(project)
        val raw = backend.readText("project.godot")
            ?: return Result.failure(IllegalStateException("Cannot read project.godot"))
        val updatedText = GodotProjectParser.updateProjectName(raw, clean)
        if (!backend.writeText("project.godot", updatedText)) {
            return Result.failure(IllegalStateException("Failed to write updated project.godot"))
        }
        val updated = project.copy(name = clean, lastOpenedAt = System.currentTimeMillis())
        projectDao.upsert(updated)
        return Result.success(updated)
    }

    suspend fun validateProject(project: ProjectEntity): ProjectValidationReport {
        val backend = getBackend(project)
        val report = GodotProjectValidator.validate(backend)
        projectDao.upsert(
            project.copy(
                godotVersion = report.godotVersion,
                lastValidationSummary = report.statusLabel,
                errorCount = report.errorCount,
                warningCount = report.warningCount
            )
        )
        return report
    }

    suspend fun listFiles(project: ProjectEntity): List<GodotFileEntry> {
        return getBackend(project).listAllFiles()
    }

    suspend fun readFile(project: ProjectEntity, relativePath: String): String? {
        return getBackend(project).readText(relativePath)
    }

    suspend fun installBridgePlugin(project: ProjectEntity): Result<String> {
        val backend = getBackend(project)
        val ok1 = backend.writeText(
            "addons/godot_ai_agent_bridge/plugin.cfg",
            GodotTemplates.companionBridgePluginCfg()
        )
        val ok2 = backend.writeText(
            "addons/godot_ai_agent_bridge/bridge_plugin.gd",
            GodotTemplates.companionBridgePluginScript()
        )
        return if (ok1 && ok2) {
            Result.success("Installed companion EditorPlugin to res://addons/godot_ai_agent_bridge/. Enable it in Godot Editor -> Project Settings -> Plugins.")
        } else {
            Result.failure(IllegalStateException("Failed to write companion plugin files."))
        }
    }

    suspend fun createManualBackup(project: ProjectEntity): Result<String> {
        val backend = getBackend(project)
        val paths = backend.listAllFiles()
            .filter { !it.isDirectory && (it.name.endsWith(".tscn") || it.name.endsWith(".gd") || it.name == "project.godot") }
            .map { it.relativePath }
        val bkpId = backupManager.createSnapshot(backend, paths)
        return Result.success(bkpId)
    }

    suspend fun deleteProjectEntry(project: ProjectEntity) {
        projectDao.deleteById(project.id)
    }

    private fun topDownPlayerScript(): String = """
        extends CharacterBody2D

        @export var speed: float = 240.0
        var virtual_move: Vector2 = Vector2.ZERO

        func set_virtual_move(vec: Vector2) -> void:
        	virtual_move = vec

        func _physics_process(_delta: float) -> void:
        	var input_vec := Input.get_vector("move_left", "move_right", "ui_up", "ui_down")
        	if virtual_move.length() > 0.1:
        		input_vec = virtual_move
        	velocity = input_vec * speed
        	move_and_slide()
    """.trimIndent() + "\n"
}
