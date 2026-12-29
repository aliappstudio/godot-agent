package com.example.godotaiagent.godotintegration

data class GodotProjectMetadata(
    val projectName: String,
    val configVersion: Int,
    val detectedGodotVersion: String,
    val isGodot4: Boolean,
    val mainScene: String,
    val features: List<String>,
    val inputActions: List<String>,
    val autoloads: Map<String, String>,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val stretchMode: String,
    val emulateTouchFromMouse: Boolean
)

object GodotProjectParser {

    fun parse(content: String): GodotProjectMetadata {
        var currentSection = ""
        var configVersion = 5
        var projectName = "Untitled Godot Project"
        var mainScene = ""
        val features = mutableListOf<String>()
        val inputActions = mutableListOf<String>()
        val autoloads = linkedMapOf<String, String>()
        var viewportWidth = 1152
        var viewportHeight = 648
        var stretchMode = "disabled"
        var emulateTouch = false

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith(";")) return@forEach

            if (line.startsWith("[") && line.endsWith("]")) {
                currentSection = line.substring(1, line.length - 1).trim()
                return@forEach
            }

            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) return@forEach
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()

            when (currentSection) {
                "" -> {
                    if (key == "config_version") {
                        configVersion = value.toIntOrNull() ?: 5
                    }
                }
                "application" -> {
                    when (key) {
                        "config/name" -> projectName = unquote(value)
                        "run/main_scene" -> mainScene = unquote(value)
                        "config/features" -> {
                            Regex("\"([^\"]+)\"").findAll(value).forEach {
                                features.add(it.groupValues[1])
                            }
                        }
                    }
                }
                "input" -> inputActions.add(key)
                "autoload" -> autoloads[key] = unquote(value)
                "display" -> {
                    when (key) {
                        "window/size/viewport_width" -> viewportWidth = value.toIntOrNull() ?: viewportWidth
                        "window/size/viewport_height" -> viewportHeight = value.toIntOrNull() ?: viewportHeight
                        "window/stretch/mode" -> stretchMode = unquote(value)
                    }
                }
                "input_devices" -> {
                    if (key == "pointing/emulate_touch_from_mouse") {
                        emulateTouch = value.equals("true", ignoreCase = true)
                    }
                }
            }
        }

        val versionFeature = features.firstOrNull { Regex("""\d+\.\d+""").matches(it) }
        val isGodot4 = configVersion >= 5
        val detectedVersion = when {
            versionFeature != null -> "Godot $versionFeature"
            configVersion >= 5 -> "Godot 4.x"
            configVersion == 4 -> "Godot 3.x"
            else -> "Godot (config v$configVersion)"
        }

        return GodotProjectMetadata(
            projectName = projectName,
            configVersion = configVersion,
            detectedGodotVersion = detectedVersion,
            isGodot4 = isGodot4,
            mainScene = mainScene,
            features = features,
            inputActions = inputActions,
            autoloads = autoloads,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            stretchMode = stretchMode,
            emulateTouchFromMouse = emulateTouch
        )
    }

    fun updateProjectName(content: String, newName: String): String {
        val escaped = newName.replace("\"", "\\\"")
        val lineRegex = Regex("""(?m)^config/name=.*$""")
        return if (lineRegex.containsMatchIn(content)) {
            lineRegex.replace(content, """config/name="$escaped"""")
        } else {
            val appRegex = Regex("""(?m)^\[application\]\s*$""")
            if (appRegex.containsMatchIn(content)) {
                appRegex.replace(content, "[application]\n\nconfig/name=\"$escaped\"")
            } else {
                content + "\n[application]\n\nconfig/name=\"$escaped\"\n"
            }
        }
    }

    fun updateMainScene(content: String, resPath: String): String {
        val lineRegex = Regex("""(?m)^run/main_scene=.*$""")
        return if (lineRegex.containsMatchIn(content)) {
            lineRegex.replace(content, """run/main_scene="$resPath"""")
        } else {
            val appRegex = Regex("""(?m)^\[application\]\s*$""")
            if (appRegex.containsMatchIn(content)) {
                appRegex.replace(content, "[application]\n\nrun/main_scene=\"$resPath\"")
            } else {
                content + "\n[application]\n\nrun/main_scene=\"$resPath\"\n"
            }
        }
    }

    private fun unquote(value: String): String = value.trim().removeSurrounding("\"")
}
