package com.example.godotaiagent.godotintegration

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

data class LiveGodotNodeInfo(
    val name: String,
    val type: String,
    val path: String,
    val hasScript: Boolean
)

data class LiveGodotEditorState(
    val serverRunning: Boolean = false,
    val godotConnected: Boolean = false,
    val lastHeartbeatAt: Long = 0L,
    val currentScenePath: String = "",
    val liveNodes: List<LiveGodotNodeInfo> = emptyList(),
    val lastAckMessage: String = ""
)

data class BridgeCommand(
    val id: String = "cmd_${UUID.randomUUID().toString().take(8)}",
    val action: String, // ADD_NODE, ATTACH_SCRIPT, SAVE_SCENE, RESCAN_FS, RUN_MAIN_SCENE, INSPECT_SCENE_TREE
    val params: Map<String, String> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("action", action)
        val pObj = JSONObject()
        params.forEach { (k, v) -> pObj.put(k, v) }
        put("params", pObj)
    }
}

/**
 * Shared localhost HTTP bridge (default 127.0.0.1:17420) enabling real-time communication with the
 * companion Godot EditorPlugin running inside Godot 4 on either Android or Windows desktop.
 */
class GodotLiveBridgeServer(
    private val port: Int = PORT
) {

    companion object {
        const val PORT = 17420
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val commandQueue = ConcurrentLinkedQueue<BridgeCommand>()

    @Volatile
    var boundPort: Int = port
        private set

    private val _state = MutableStateFlow(LiveGodotEditorState())
    val state: StateFlow<LiveGodotEditorState> = _state.asStateFlow()

    fun start() {
        if (acceptJob?.isActive == true) return
        acceptJob = scope.launch {
            try {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 16)
                }
                serverSocket = ss
                boundPort = ss.localPort
                _state.value = _state.value.copy(serverRunning = true)
                while (isActive && !ss.isClosed) {
                    val client = ss.accept()
                    launch { handleClient(client) }
                }
            } catch (_: Exception) {
                _state.value = _state.value.copy(serverRunning = false)
            }
        }
    }

    fun enqueueCommand(action: String, params: Map<String, String> = emptyMap()): String {
        val cmd = BridgeCommand(action = action, params = params)
        commandQueue.add(cmd)
        return cmd.id
    }

    fun isGodotLiveConnected(): Boolean {
        val now = System.currentTimeMillis()
        return _state.value.godotConnected && (now - _state.value.lastHeartbeatAt) < 5000L
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        acceptJob?.cancel()
        acceptJob = null
        _state.value = _state.value.copy(serverRunning = false, godotConnected = false)
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 3000
            val input = BufferedInputStream(s.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev4 = 0
            while (true) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                prev4 = ((prev4 shl 8) or (b and 0xFF))
                if (prev4 == 0x0D0A0D0A) break
                if (headerBytes.size() > 16384) break
            }
            val headerStr = headerBytes.toString("UTF-8")
            val lines = headerStr.split("\r\n")
            val requestLine = lines.firstOrNull().orEmpty()
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty().substringBefore("?")

            val contentLength = lines
                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0

            val body = if (contentLength in 1..262144) {
                val buf = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val r = input.read(buf, readTotal, contentLength - readTotal)
                    if (r <= 0) break
                    readTotal += r
                }
                String(buf, 0, readTotal, Charsets.UTF_8)
            } else ""

            val responseJson = when {
                method == "GET" && path == "/poll" -> {
                    val arr = JSONArray()
                    while (true) {
                        val next = commandQueue.poll() ?: break
                        arr.put(next.toJson())
                    }
                    _state.value = _state.value.copy(
                        godotConnected = true,
                        lastHeartbeatAt = System.currentTimeMillis()
                    )
                    JSONObject().apply {
                        put("commands", arr)
                    }.toString()
                }
                method == "POST" && path == "/scene_state" -> {
                    updateSceneStateFromJson(body)
                    """{"ok":true}"""
                }
                method == "POST" && path == "/ack" -> {
                    val ackMsg = runCatching {
                        val obj = JSONObject(body)
                        "${obj.optString("action")}: ${obj.optString("message")}"
                    }.getOrDefault("Executed")
                    _state.value = _state.value.copy(
                        godotConnected = true,
                        lastHeartbeatAt = System.currentTimeMillis(),
                        lastAckMessage = ackMsg
                    )
                    """{"ok":true}"""
                }
                else -> """{"ok":true,"service":"GodotAiAgentBridge"}"""
            }

            val respBytes = responseJson.toByteArray(Charsets.UTF_8)
            val httpResp = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ").append(respBytes.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }
            val out = s.getOutputStream()
            out.write(httpResp.toByteArray(Charsets.UTF_8))
            out.write(respBytes)
            out.flush()
        }
    }

    private fun updateSceneStateFromJson(body: String) {
        runCatching {
            val json = JSONObject(body)
            val scenePath = json.optString("current_scene", "")
            val nodesArr = json.optJSONArray("nodes") ?: JSONArray()
            val list = mutableListOf<LiveGodotNodeInfo>()
            for (i in 0 until nodesArr.length()) {
                val n = nodesArr.optJSONObject(i) ?: continue
                list.add(
                    LiveGodotNodeInfo(
                        name = n.optString("name"),
                        type = n.optString("type"),
                        path = n.optString("path"),
                        hasScript = n.optBoolean("has_script", false)
                    )
                )
            }
            _state.value = _state.value.copy(
                godotConnected = true,
                lastHeartbeatAt = System.currentTimeMillis(),
                currentScenePath = scenePath,
                liveNodes = list
            )
        }
    }
}
