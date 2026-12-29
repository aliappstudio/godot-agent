package com.example.godotaiagent.godotintegration

data class TscnExtResource(
    val type: String,
    val path: String,
    val id: String
)

data class TscnSubResource(
    val type: String,
    val id: String,
    val properties: Map<String, String>
)

data class TscnNode(
    val name: String,
    val type: String?,
    val parent: String?, // null means root node, "." means direct child of root
    val instanceExtId: String? = null,
    val properties: LinkedHashMap<String, String> = linkedMapOf()
)

data class ParsedTscnScene(
    val formatVersion: Int,
    val loadSteps: Int,
    val uid: String?,
    val extResources: List<TscnExtResource>,
    val subResources: List<TscnSubResource>,
    val nodes: List<TscnNode>
) {
    val rootNode: TscnNode? get() = nodes.firstOrNull { it.parent == null }
}

object TscnEngine {

    private val headerRegex = Regex("""^\[gd_scene\s+([^\]]+)\]""")
    private val extRegex = Regex("""^\[ext_resource\s+([^\]]+)\]""")
    private val subRegex = Regex("""^\[sub_resource\s+([^\]]+)\]""")
    private val nodeRegex = Regex("""^\[node\s+([^\]]+)\]""")
    private val attrRegex = Regex("""(\w+)=("([^"]*)"|ExtResource\("([^"]*)"\)|[^\s\]]+)""")

    fun parse(content: String): ParsedTscnScene {
        var formatVersion = 3
        var loadSteps = 1
        var uid: String? = null
        val extResources = mutableListOf<TscnExtResource>()
        val subResources = mutableListOf<TscnSubResource>()
        val nodes = mutableListOf<TscnNode>()

        var currentSubProps: LinkedHashMap<String, String>? = null
        var currentSubType = ""
        var currentSubId = ""
        var currentNode: TscnNode? = null

        fun flushActive() {
            if (currentSubProps != null) {
                subResources.add(TscnSubResource(currentSubType, currentSubId, currentSubProps!!))
                currentSubProps = null
            }
            if (currentNode != null) {
                nodes.add(currentNode!!)
                currentNode = null
            }
        }

        content.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith(";")) return@forEach

            when {
                headerRegex.matches(line) -> {
                    val attrs = parseAttrs(headerRegex.find(line)!!.groupValues[1])
                    formatVersion = attrs["format"]?.toIntOrNull() ?: 3
                    loadSteps = attrs["load_steps"]?.toIntOrNull() ?: 1
                    uid = attrs["uid"]
                }
                extRegex.matches(line) -> {
                    flushActive()
                    val attrs = parseAttrs(extRegex.find(line)!!.groupValues[1])
                    extResources.add(
                        TscnExtResource(
                            type = attrs["type"].orEmpty(),
                            path = attrs["path"].orEmpty(),
                            id = attrs["id"].orEmpty()
                        )
                    )
                }
                subRegex.matches(line) -> {
                    flushActive()
                    val attrs = parseAttrs(subRegex.find(line)!!.groupValues[1])
                    currentSubType = attrs["type"].orEmpty()
                    currentSubId = attrs["id"].orEmpty()
                    currentSubProps = linkedMapOf()
                }
                nodeRegex.matches(line) -> {
                    flushActive()
                    val attrs = parseAttrs(nodeRegex.find(line)!!.groupValues[1])
                    currentNode = TscnNode(
                        name = attrs["name"].orEmpty(),
                        type = attrs["type"],
                        parent = attrs["parent"],
                        instanceExtId = attrs["instance"]
                    )
                }
                line.startsWith("[") -> flushActive()
                else -> {
                    val eqIdx = line.indexOf('=')
                    if (eqIdx > 0) {
                        val k = line.substring(0, eqIdx).trim()
                        val v = line.substring(eqIdx + 1).trim()
                        currentSubProps?.set(k, v)
                        currentNode?.properties?.set(k, v)
                    }
                }
            }
        }
        flushActive()

        return ParsedTscnScene(
            formatVersion = formatVersion,
            loadSteps = loadSteps,
            uid = uid,
            extResources = extResources,
            subResources = subResources,
            nodes = nodes
        )
    }

    fun addNodeToScene(
        sceneContent: String,
        nodeName: String,
        nodeType: String,
        parentPath: String = ".",
        scriptResPath: String? = null,
        extraProperties: Map<String, String> = emptyMap(),
        autoCreateCollisionRect: Boolean = false
    ): Result<String> {
        val parsed = parse(sceneContent)
        if (parsed.nodes.isEmpty()) {
            return Result.failure(IllegalStateException("Scene has no root node"))
        }
        val duplicate = parsed.nodes.any {
            it.name.equals(nodeName, ignoreCase = false) && (it.parent ?: "") == parentPath
        }
        if (duplicate) {
            return Result.failure(
                IllegalStateException("Node '$nodeName' already exists under parent '$parentPath'")
            )
        }
        if (parentPath != "." && parentPath.isNotBlank()) {
            val parentName = parentPath.substringAfterLast('/')
            val parentExists = parsed.nodes.any { it.name == parentName }
            if (!parentExists) {
                return Result.failure(
                    IllegalStateException("Parent node '$parentPath' was not found in scene")
                )
            }
        }

        val extList = parsed.extResources.toMutableList()
        val subList = parsed.subResources.toMutableList()
        val nodeList = parsed.nodes.toMutableList()

        val nodeProps = LinkedHashMap<String, String>(extraProperties)

        if (!scriptResPath.isNullOrBlank()) {
            val existingExt = extList.firstOrNull { it.path == scriptResPath }
            val extId = existingExt?.id ?: generateExtId(extList, nodeName)
            if (existingExt == null) {
                extList.add(TscnExtResource(type = "Script", path = scriptResPath, id = extId))
            }
            nodeProps["script"] = "ExtResource(\"$extId\")"
        }

        if (autoCreateCollisionRect && nodeType == "CollisionShape2D" && !nodeProps.containsKey("shape")) {
            val subId = generateSubId(subList, "RectangleShape2D")
            subList.add(
                TscnSubResource(
                    type = "RectangleShape2D",
                    id = subId,
                    properties = mapOf("size" to "Vector2(40, 64)")
                )
            )
            nodeProps["shape"] = "SubResource(\"$subId\")"
        }

        nodeList.add(
            TscnNode(
                name = nodeName,
                type = nodeType,
                parent = parentPath,
                properties = nodeProps
            )
        )

        return Result.success(
            serialize(
                formatVersion = parsed.formatVersion,
                uid = parsed.uid,
                extResources = extList,
                subResources = subList,
                nodes = nodeList
            )
        )
    }

    fun serialize(
        formatVersion: Int = 3,
        uid: String? = null,
        extResources: List<TscnExtResource>,
        subResources: List<TscnSubResource>,
        nodes: List<TscnNode>
    ): String {
        val steps = 1 + extResources.size + subResources.size
        val sb = StringBuilder()
        sb.append("[gd_scene load_steps=").append(steps).append(" format=").append(formatVersion)
        if (!uid.isNullOrBlank()) {
            sb.append(" uid=\"").append(uid).append("\"")
        }
        sb.append("]\n\n")

        for (ext in extResources) {
            sb.append("[ext_resource type=\"").append(ext.type)
                .append("\" path=\"").append(ext.path)
                .append("\" id=\"").append(ext.id).append("\"]\n")
        }
        if (extResources.isNotEmpty()) sb.append("\n")

        for (sub in subResources) {
            sb.append("[sub_resource type=\"").append(sub.type)
                .append("\" id=\"").append(sub.id).append("\"]\n")
            for ((k, v) in sub.properties) {
                sb.append(k).append(" = ").append(v).append("\n")
            }
            sb.append("\n")
        }

        for (node in nodes) {
            sb.append("[node name=\"").append(node.name).append("\"")
            if (!node.type.isNullOrBlank()) {
                sb.append(" type=\"").append(node.type).append("\"")
            }
            if (!node.parent.isNullOrBlank()) {
                sb.append(" parent=\"").append(node.parent).append("\"")
            }
            if (!node.instanceExtId.isNullOrBlank()) {
                sb.append(" instance=ExtResource(\"").append(node.instanceExtId).append("\")")
            }
            sb.append("]\n")
            for ((k, v) in node.properties) {
                sb.append(k).append(" = ").append(v).append("\n")
            }
            sb.append("\n")
        }
        return sb.toString().trimEnd() + "\n"
    }

    private fun parseAttrs(raw: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        attrRegex.findAll(raw).forEach { match ->
            val key = match.groupValues[1]
            val value = when {
                match.groupValues[3].isNotEmpty() -> match.groupValues[3]
                match.groupValues[4].isNotEmpty() -> match.groupValues[4]
                else -> match.groupValues[2].removeSurrounding("\"")
            }
            map[key] = value
        }
        return map
    }

    private fun generateExtId(existing: List<TscnExtResource>, hint: String): String {
        val base = hint.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "res" }
        var counter = existing.size + 1
        var candidate = "${counter}_$base"
        while (existing.any { it.id == candidate }) {
            counter++
            candidate = "${counter}_$base"
        }
        return candidate
    }

    private fun generateSubId(existing: List<TscnSubResource>, type: String): String {
        var counter = existing.size + 1
        var candidate = "${type}_$counter"
        while (existing.any { it.id == candidate }) {
            counter++
            candidate = "${type}_$counter"
        }
        return candidate
    }
}
