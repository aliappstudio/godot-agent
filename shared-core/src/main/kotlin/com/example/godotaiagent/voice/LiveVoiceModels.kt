package com.example.godotaiagent.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

enum class VoiceOrbState(val title: String) {
    IDLE("Ready"),
    LISTENING("Listening..."),
    THINKING("Thinking..."),
    EXECUTING_TASK("Executing Task..."),
    SPEAKING("Speaking..."),
    MUTED("Microphone Muted"),
    ERROR("Attention Needed")
}

enum class VoiceTaskPhase(val label: String) {
    IDLE("STANDBY"),
    LISTENING("LISTENING"),
    UNDERSTANDING("UNDERSTANDING REQUEST"),
    INSPECTING("INSPECTING PROJECT"),
    PLANNING("PLANNING CHANGES"),
    EDITING("EDITING FILES"),
    VERIFYING("VERIFYING CHANGES"),
    COMPLETED("TASK COMPLETED"),
    ERROR("NEEDS ATTENTION")
}

data class ReviewableChangesSummary(
    val taskId: String,
    val title: String,
    val modifiedFiles: List<String>,
    val codePreviewPath: String,
    val codePreview: String,
    val verificationStatus: String,
    val canUndo: Boolean
)

data class LiveVoiceConversationState(
    val sessionActive: Boolean = false,
    val orbState: VoiceOrbState = VoiceOrbState.IDLE,
    val taskPhase: VoiceTaskPhase = VoiceTaskPhase.IDLE,
    val taskDetail: String = "Tap the mic or start speaking naturally",
    val isMuted: Boolean = false,
    val userTranscript: String = "",
    val assistantUtterance: String = "",
    val audioLevel: Float = 0f,
    val vadSpeechDetected: Boolean = false,
    val streamingChannelLabel: String = "On-Device Speech + Streaming AI",
    val realtimeConnected: Boolean = false,
    val reviewChanges: ReviewableChangesSummary? = null,
    val turnHistory: List<Pair<String, String>> = emptyList()
)

/**
 * Shared OpenAI Realtime API WebSocket client for bidirectional PCM16 24kHz audio-to-audio streaming
 * with server VAD and instant interruption (`response.cancel`), used when OpenAI Realtime is active.
 */
class RealtimeVoiceSocket {
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    interface Listener {
        fun onConnected()
        fun onSpeechStarted()
        fun onSpeechStopped()
        fun onUserTranscript(text: String)
        fun onAssistantTextDelta(delta: String)
        fun onAssistantAudioPcm24k(pcmBytes: ByteArray)
        fun onResponseDone(fullText: String)
        fun onError(message: String)
        fun onClosed()
    }

    fun connect(
        apiKey: String,
        model: String = "gpt-4o-realtime-preview",
        systemInstructions: String,
        listener: Listener
    ) {
        disconnect()
        val req = Request.Builder()
            .url("wss://api.openai.com/v1/realtime?model=$model")
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .header("OpenAI-Beta", "realtime=v1")
            .build()

        val accumulatedText = StringBuilder()

        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                _connected.value = true
                val sessionUpdate = JSONObject().apply {
                    put("type", "session.update")
                    put("session", JSONObject().apply {
                        put("modalities", org.json.JSONArray().put("audio").put("text"))
                        put("instructions", systemInstructions)
                        put("voice", "alloy")
                        put("input_audio_format", "pcm16")
                        put("output_audio_format", "pcm16")
                        put("turn_detection", JSONObject().apply {
                            put("type", "server_vad")
                            put("threshold", 0.55)
                            put("prefix_padding_ms", 250)
                            put("silence_duration_ms", 550)
                        })
                    })
                }
                ws.send(sessionUpdate.toString())
                listener.onConnected()
            }

            override fun onMessage(ws: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    when (json.optString("type")) {
                        "input_audio_buffer.speech_started" -> listener.onSpeechStarted()
                        "input_audio_buffer.speech_stopped" -> listener.onSpeechStopped()
                        "conversation.item.input_audio_transcription.completed" -> {
                            val transcript = json.optString("transcript").trim()
                            if (transcript.isNotEmpty()) listener.onUserTranscript(transcript)
                        }
                        "response.audio_transcript.delta", "response.text.delta" -> {
                            val delta = json.optString("delta")
                            if (delta.isNotEmpty()) {
                                accumulatedText.append(delta)
                                listener.onAssistantTextDelta(delta)
                            }
                        }
                        "response.audio.delta" -> {
                            val b64 = json.optString("delta")
                            if (b64.isNotEmpty()) {
                                listener.onAssistantAudioPcm24k(Base64.getDecoder().decode(b64))
                            }
                        }
                        "response.done" -> {
                            val out = accumulatedText.toString().trim()
                            accumulatedText.setLength(0)
                            listener.onResponseDone(out)
                        }
                        "error" -> {
                            val msg = json.optJSONObject("error")?.optString("message") ?: "Realtime voice error"
                            listener.onError(msg)
                        }
                    }
                }
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) = Unit

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                _connected.value = false
                listener.onError(t.localizedMessage ?: "Realtime WebSocket disconnected")
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                _connected.value = false
                listener.onClosed()
            }
        })
    }

    fun sendPcm16Audio(pcmBytes: ByteArray) {
        val ws = webSocket ?: return
        val b64 = Base64.getEncoder().encodeToString(pcmBytes)
        val payload = JSONObject().apply {
            put("type", "input_audio_buffer.append")
            put("audio", b64)
        }
        ws.send(payload.toString())
    }

    fun cancelResponse() {
        val ws = webSocket ?: return
        ws.send(JSONObject().put("type", "response.cancel").toString())
    }

    fun disconnect() {
        _connected.value = false
        runCatching { webSocket?.close(1000, "Session ended") }
        webSocket = null
    }
}
