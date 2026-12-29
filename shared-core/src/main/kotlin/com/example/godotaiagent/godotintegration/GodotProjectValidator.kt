package com.example.godotaiagent.godotintegration

enum class ValidationSeverity { ERROR, WARNING, INFO }

data class ValidationIssue(
    val severity: ValidationSeverity,
    val filePath: String,
    val message: String,
    val suggestion: String = ""
)

data class ProjectValidationReport(
    val projectName: String,
    val godotVersion: String,
    val sceneCount: Int,
    val scriptCount: Int,
    val assetCount: Int,
    val issues: List<ValidationIssue>,
    val runtimeTestNotice: String
) {
    val errorCount: Int get() = issues.count { it.severity == ValidationSeverity.ERROR }
    val warningCount: Int get() = issues.count { it.severity == ValidationSeverity.WARNING }
    val statusLabel: String
        get() = when {
            errorCount > 0 -> "Static Check: $errorCount error(s), $warningCount warning(s)"
            warningCount > 0 -> "Static Check: Passed with $warningCount warning(s)"
            else -> "Static Check: Passed (Untested in Godot Runtime)"
        }
}

object GodotProjectValidator {

    suspend fun validate(backend: ProjectFileBackend): ProjectValidationReport {
        val files = backend.listAllFiles().filter { !it.isDirectory }
        val filePaths = files.map { it.relativePath }.toSet()
        val issues = mutableListOf<ValidationIssue>()

        val projectGodotText = backend.readText("project.godot")
        if (projectGodotText == null) {
            issues.add(
                ValidationIssue(
                    severity = ValidationSeverity.ERROR,
                    filePath = "project.godot",
                    message = "Missing project.godot root manifest.",
                    suggestion = "Open a valid Godot project root folder containing project.godot."
                )
            )
            return ProjectValidationReport(
                projectName = "Invalid Project",
                godotVersion = "Unknown",
                sceneCount = 0,
                scriptCount = 0,
                assetCount = 0,
                issues = issues,
                runtimeTestNotice = "Validation failed before scene inspection. Runtime testing requires Godot Engine."
            )
        }

        val meta = GodotProjectParser.parse(projectGodotText)

        if (meta.mainScene.isBlank()) {
            issues.add(
                ValidationIssue(
                    severity = ValidationSeverity.WARNING,
                    filePath = "project.godot",
                    message = "No run/main_scene configured.",
                    suggestion = "Assign a main .tscn scene so the game launches cleanly."
                )
            )
        } else {
            val mainRel = sanitizeRelativePath(meta.mainScene)
            if (mainRel == null || !filePaths.contains(mainRel)) {
                issues.add(
                    ValidationIssue(
                        severity = ValidationSeverity.ERROR,
                        filePath = "project.godot",
                        message = "Configured main_scene '${meta.mainScene}' does not exist.",
                        suggestion = "Update run/main_scene or restore the missing scene file."
                    )
                )
            }
        }

        if (meta.stretchMode == "disabled") {
            issues.add(
                ValidationIssue(
                    severity = ValidationSeverity.WARNING,
                    filePath = "project.godot",
                    message = "Display stretch mode is 'disabled'; UI may not scale cleanly across screen densities.",
                    suggestion = "Set display/window/stretch/mode=\"canvas_items\" for responsive scaling."
                )
            )
        }
        if (!meta.emulateTouchFromMouse) {
            issues.add(
                ValidationIssue(
                    severity = ValidationSeverity.INFO,
                    filePath = "project.godot",
                    message = "pointing/emulate_touch_from_mouse is disabled (optional for desktop, recommended for touch)."
                )
            )
        }

        val tscnFiles = files.filter { it.relativePath.endsWith(".tscn", ignoreCase = true) }
        val gdFiles = files.filter { it.relativePath.endsWith(".gd", ignoreCase = true) }
        val assetFiles = files.filter {
            val p = it.relativePath.lowercase()
            p.endsWith(".png") || p.endsWith(".webp") || p.endsWith(".svg") ||
                p.endsWith(".wav") || p.endsWith(".ogg") || p.endsWith(".mp3")
        }

        val scriptAttachedScenes = mutableMapOf<String, List<TscnNode>>()

        for (sceneEntry in tscnFiles) {
            val text = backend.readText(sceneEntry.relativePath) ?: continue
            val parsed = TscnEngine.parse(text)

            if (parsed.nodes.isEmpty()) {
                issues.add(
                    ValidationIssue(
                        severity = ValidationSeverity.ERROR,
                        filePath = sceneEntry.relativePath,
                        message = "Scene contains no root node.",
                        suggestion = "Add a root [node] block to make the scene loadable."
                    )
                )
            }

            for (ext in parsed.extResources) {
                val rel = sanitizeRelativePath(ext.path)
                if (rel == null || !filePaths.contains(rel)) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.ERROR,
                            filePath = sceneEntry.relativePath,
                            message = "Missing ${ext.type} resource: ${ext.path}",
                            suggestion = "Create or re-import '${ext.path}' or remove the stale ext_resource."
                        )
                    )
                }
                if (ext.type == "Script") {
                    scriptAttachedScenes[ext.path] = parsed.nodes
                }
            }

            val seen = mutableSetOf<Pair<String, String>>()
            for (node in parsed.nodes) {
                val key = (node.parent ?: "<root>") to node.name
                if (!seen.add(key)) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.ERROR,
                            filePath = sceneEntry.relativePath,
                            message = "Duplicate node name '${node.name}' under parent '${node.parent ?: "root"}'."
                        )
                    )
                }
                if (node.type == "CollisionShape2D" && !node.properties.containsKey("shape")) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.WARNING,
                            filePath = sceneEntry.relativePath,
                            message = "CollisionShape2D '${node.name}' has no shape assigned.",
                            suggestion = "Assign a RectangleShape2D or CapsuleShape2D SubResource."
                        )
                    )
                }
            }
        }

        for (gdEntry in gdFiles) {
            val code = backend.readText(gdEntry.relativePath) ?: continue
            val gdIssues = validateGdScript(
                filePath = gdEntry.relativePath,
                code = code,
                isGodot4 = meta.isGodot4,
                sceneNodes = scriptAttachedScenes[gdEntry.resPath]
            )
            issues.addAll(gdIssues)
        }

        return ProjectValidationReport(
            projectName = meta.projectName,
            godotVersion = meta.detectedGodotVersion,
            sceneCount = tscnFiles.size,
            scriptCount = gdFiles.size,
            assetCount = assetFiles.size,
            issues = issues,
            runtimeTestNotice = "Static validation completed locally. Live physics & rendering tests require running inside Godot Engine."
        )
    }

    fun validateGdScript(
        filePath: String,
        code: String,
        isGodot4: Boolean = true,
        sceneNodes: List<TscnNode>? = null
    ): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        val trimmedLines = code.lines()

        val hasExtends = trimmedLines.any { it.trim().startsWith("extends ") }
        if (!hasExtends) {
            issues.add(
                ValidationIssue(
                    severity = ValidationSeverity.WARNING,
                    filePath = filePath,
                    message = "Missing 'extends' declaration at top of GDScript."
                )
            )
        }

        var parenBalance = 0
        var bracketBalance = 0
        var braceBalance = 0
        trimmedLines.forEachIndexed { idx, raw ->
            val line = raw.substringBefore("#")
            if (isGodot4) {
                if (Regex("""^\s*export\s+var\b""").containsMatchIn(line)) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.ERROR,
                            filePath = filePath,
                            message = "Line ${idx + 1}: Godot 3 'export var' used in Godot 4 project; use '@export var'."
                        )
                    )
                }
                if (Regex("""^\s*onready\s+var\b""").containsMatchIn(line)) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.ERROR,
                            filePath = filePath,
                            message = "Line ${idx + 1}: Godot 3 'onready var' used in Godot 4 project; use '@onready var'."
                        )
                    )
                }
                if (line.contains("KinematicBody2D")) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.ERROR,
                            filePath = filePath,
                            message = "Line ${idx + 1}: 'KinematicBody2D' was renamed to 'CharacterBody2D' in Godot 4."
                        )
                    )
                }
                if (Regex("""move_and_slide\s*\([^)]+\)""").containsMatchIn(line)) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.ERROR,
                            filePath = filePath,
                            message = "Line ${idx + 1}: Godot 4 CharacterBody2D.move_and_slide() takes 0 arguments (set 'velocity' property instead)."
                        )
                    )
                }
            }

            var inQuotes = false
            var quoteChar = '"'
            for (ch in line) {
                if (inQuotes) {
                    if (ch == quoteChar) inQuotes = false
                } else {
                    when (ch) {
                        '"', '\'' -> {
                            inQuotes = true
                            quoteChar = ch
                        }
                        '(' -> parenBalance++
                        ')' -> parenBalance--
                        '[' -> bracketBalance++
                        ']' -> bracketBalance--
                        '{' -> braceBalance++
                        '}' -> braceBalance--
                    }
                }
            }
        }

        if (parenBalance != 0 || bracketBalance != 0 || braceBalance != 0) {
            issues.add(
                ValidationIssue(
                    severity = ValidationSeverity.ERROR,
                    filePath = filePath,
                    message = "Unbalanced delimiters detected (parens=$parenBalance, brackets=$bracketBalance, braces=$braceBalance)."
                )
            )
        }

        if (sceneNodes != null) {
            val nodeNames = sceneNodes.map { it.name }.toSet()
            Regex("""\$([A-Za-z_][A-Za-z0-9_]*)""").findAll(code).forEach { match ->
                val refName = match.groupValues[1]
                if (!nodeNames.contains(refName)) {
                    issues.add(
                        ValidationIssue(
                            severity = ValidationSeverity.WARNING,
                            filePath = filePath,
                            message = "Node reference '$$refName' not found in attached scene nodes."
                        )
                    )
                }
            }
        }

        return issues
    }
}
