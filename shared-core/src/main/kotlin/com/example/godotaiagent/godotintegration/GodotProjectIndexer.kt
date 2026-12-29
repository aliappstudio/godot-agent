package com.example.godotaiagent.godotintegration

data class GodotProjectIndex(
    val projectName: String,
    val godotVersion: String,
    val isGodot4: Boolean,
    val mainScenePath: String,
    val scripts: List<GodotFileEntry>,
    val scenes: List<GodotFileEntry>,
    val assets: List<GodotFileEntry>,
    val addons: List<GodotFileEntry>,
    val otherFiles: List<GodotFileEntry>,
    val totalFiles: Int
) {
    fun toSummaryPrompt(): String = buildString {
        appendLine("Project: $projectName ($godotVersion)")
        appendLine("Main scene: $mainScenePath")
        appendLine("Indexed files: $totalFiles (${scenes.size} scenes, ${scripts.size} scripts, ${assets.size} assets, ${addons.size} addons)")
        if (scenes.isNotEmpty()) appendLine("Scenes: ${scenes.take(12).joinToString { it.relativePath }}")
        if (scripts.isNotEmpty()) appendLine("Scripts: ${scripts.take(16).joinToString { it.relativePath }}")
        if (assets.isNotEmpty()) appendLine("Assets: ${assets.take(12).joinToString { it.relativePath }}")
    }
}

object GodotProjectIndexer {
    fun buildIndex(meta: GodotProjectMetadata, entries: List<GodotFileEntry>): GodotProjectIndex {
        val files = entries.filter { !it.isDirectory }
        val scripts = files.filter {
            val p = it.relativePath.lowercase()
            (p.endsWith(".gd") || p.endsWith(".cs")) && !p.startsWith("addons/")
        }
        val scenes = files.filter {
            val p = it.relativePath.lowercase()
            p.endsWith(".tscn") || p.endsWith(".scn")
        }
        val addons = files.filter { it.relativePath.startsWith("addons/") }
        val assets = files.filter {
            val p = it.relativePath.lowercase()
            p.endsWith(".png") || p.endsWith(".webp") || p.endsWith(".svg") ||
                p.endsWith(".jpg") || p.endsWith(".wav") || p.endsWith(".ogg") ||
                p.endsWith(".mp3") || p.endsWith(".ttf") || p.endsWith(".otf") ||
                p.endsWith(".glb") || p.endsWith(".gltf")
        }
        val categorized = (scripts + scenes + addons + assets).map { it.relativePath }.toSet()
        val other = files.filterNot { categorized.contains(it.relativePath) }

        return GodotProjectIndex(
            projectName = meta.projectName,
            godotVersion = meta.detectedGodotVersion,
            isGodot4 = meta.isGodot4,
            mainScenePath = meta.mainScene.ifBlank { "res://scenes/main.tscn" },
            scripts = scripts,
            scenes = scenes,
            assets = assets,
            addons = addons,
            otherFiles = other,
            totalFiles = files.size
        )
    }
}
