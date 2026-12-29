package com.example.godotaiagent.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

data class VoiceSessionState(
    val recognitionAvailable: Boolean = false,
    val isListening: Boolean = false,
    val rmsLevel: Float = 0f,
    val partialText: String = "",
    val finalText: String = "",
    val statusText: String = "Tap mic to speak",
    val errorText: String? = null,
    val isSpeaking: Boolean = false,
    val ttsReady: Boolean = false,
    val recentCommands: List<String> = emptyList()
)

class VoiceCommandManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var onFinalResultCallback: ((String) -> Unit)? = null
    private var onListeningErrorCallback: ((Int, String) -> Unit)? = null
    private var onSpeechStartedCallback: (() -> Unit)? = null
    private var onUtteranceDoneCallback: (() -> Unit)? = null

    private var audioRecordJob: Job? = null
    private var audioTrack: AudioTrack? = null

    private val _state = MutableStateFlow(
        VoiceSessionState(
            recognitionAvailable = SpeechRecognizer.isRecognitionAvailable(context)
        )
    )
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            val ready = status == TextToSpeech.SUCCESS
            if (ready) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _state.value = _state.value.copy(isSpeaking = true)
                    }

                    override fun onDone(utteranceId: String?) {
                        _state.value = _state.value.copy(isSpeaking = false)
                        onUtteranceDoneCallback?.invoke()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _state.value = _state.value.copy(isSpeaking = false)
                        onUtteranceDoneCallback?.invoke()
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _state.value = _state.value.copy(isSpeaking = false)
                        onUtteranceDoneCallback?.invoke()
                    }
                })
            }
            _state.value = _state.value.copy(ttsReady = ready)
        }
    }

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startListening(
        languageTag: String,
        onSpeechStarted: (() -> Unit)? = null,
        onError: ((Int, String) -> Unit)? = null,
        onResult: ((String) -> Unit)? = null
    ) {
        mainHandler.post {
            if (!hasRecordAudioPermission()) {
                val msg = "Grant Microphone permission to start live voice."
                _state.value = _state.value.copy(
                    isListening = false,
                    statusText = "Microphone permission required",
                    errorText = msg
                )
                onError?.invoke(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, msg)
                return@post
            }
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                val msg = "No Android Speech Recognition service available."
                _state.value = _state.value.copy(
                    recognitionAvailable = false,
                    isListening = false,
                    statusText = "Speech recognition unavailable",
                    errorText = msg
                )
                onError?.invoke(SpeechRecognizer.ERROR_CLIENT, msg)
                return@post
            }

            onFinalResultCallback = onResult
            onListeningErrorCallback = onError
            onSpeechStartedCallback = onSpeechStarted

            runCatching { speechRecognizer?.destroy() }
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            speechRecognizer = recognizer

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.value = _state.value.copy(
                        isListening = true,
                        rmsLevel = 0.14f,
                        partialText = "",
                        errorText = null,
                        statusText = "Listening..."
                    )
                }

                override fun onBeginningOfSpeech() {
                    _state.value = _state.value.copy(statusText = "Listening...")
                    onSpeechStartedCallback?.invoke()
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
                    _state.value = _state.value.copy(rmsLevel = normalized)
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    _state.value = _state.value.copy(
                        isListening = false,
                        rmsLevel = 0f,
                        statusText = "Understanding speech..."
                    )
                }

                override fun onError(error: Int) {
                    val msg = mapRecognizerError(error)
                    _state.value = _state.value.copy(
                        isListening = false,
                        rmsLevel = 0f,
                        statusText = msg,
                        errorText = msg
                    )
                    onListeningErrorCallback?.invoke(error, msg)
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                    if (best.isNotEmpty()) {
                        val updatedHistory = (listOf(best) + _state.value.recentCommands)
                            .distinct()
                            .take(10)
                        _state.value = _state.value.copy(
                            isListening = false,
                            rmsLevel = 0f,
                            partialText = best,
                            finalText = best,
                            statusText = "Recognized",
                            errorText = null,
                            recentCommands = updatedHistory
                        )
                        onFinalResultCallback?.invoke(best)
                    } else {
                        _state.value = _state.value.copy(
                            isListening = false,
                            rmsLevel = 0f,
                            statusText = "No speech detected"
                        )
                        onListeningErrorCallback?.invoke(SpeechRecognizer.ERROR_NO_MATCH, "No speech detected")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        _state.value = _state.value.copy(partialText = partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            _state.value = _state.value.copy(
                recognitionAvailable = true,
                isListening = true,
                errorText = null,
                statusText = "Listening..."
            )
            recognizer.startListening(intent)
        }
    }

    /**
     * Captures raw PCM16 24kHz mono microphone audio for bidirectional audio-to-audio streaming
     * (e.g. OpenAI Realtime API) and computes real-time RMS audio amplitude for VAD / UI orb.
     */
    @SuppressLint("MissingPermission")
    fun startPcmAudioStream(
        sampleRateHz: Int = 24000,
        onPcmFrame: (bytes: ByteArray, rmsNormalized: Float, speechDetected: Boolean) -> Unit
    ) {
        if (!hasRecordAudioPermission()) return
        stopPcmAudioStream()
        audioRecordJob = ioScope.launch {
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2400)
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRateHz,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull() ?: return@launch

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                return@launch
            }

            val frameBuf = ByteArray(1920) // 40ms @ 24kHz PCM16
            try {
                recorder.startRecording()
                while (isActive) {
                    val read = recorder.read(frameBuf, 0, frameBuf.size)
                    if (read > 1) {
                        var sum = 0.0
                        var i = 0
                        while (i + 1 < read) {
                            val s = ((frameBuf[i + 1].toInt() shl 8) or (frameBuf[i].toInt() and 0xFF)).toShort()
                            sum += s * s.toDouble()
                            i += 2
                        }
                        val rms = (sqrt(sum / (read / 2.0)) / 9000.0).toFloat().coerceIn(0f, 1f)
                        val vad = rms > 0.14f
                        _state.value = _state.value.copy(rmsLevel = rms)
                        onPcmFrame(frameBuf.copyOf(read), rms, vad)
                    }
                }
            } finally {
                runCatching {
                    recorder.stop()
                    recorder.release()
                }
            }
        }
    }

    fun stopPcmAudioStream() {
        audioRecordJob?.cancel()
        audioRecordJob = null
    }

    fun playPcm24kAudioChunk(pcmBytes: ByteArray) {
        if (pcmBytes.isEmpty()) return
        val track = ensureAudioTrack() ?: return
        _state.value = _state.value.copy(isSpeaking = true)
        track.write(pcmBytes, 0, pcmBytes.size)
    }

    fun stopPcmPlayback() {
        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
        }
        _state.value = _state.value.copy(isSpeaking = false)
    }

    private fun ensureAudioTrack(): AudioTrack? {
        audioTrack?.let { if (it.state == AudioTrack.STATE_INITIALIZED) { it.play(); return it } }
        val minBuf = AudioTrack.getMinBufferSize(
            24000,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)
        return runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(24000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build().also {
                    audioTrack = it
                    it.play()
                }
        }.getOrNull()
    }

    fun stopListening() {
        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            _state.value = _state.value.copy(
                isListening = false,
                rmsLevel = 0f,
                statusText = "Stopped listening"
            )
        }
    }

    fun cancelListening() {
        mainHandler.post {
            onFinalResultCallback = null
            onListeningErrorCallback = null
            onSpeechStartedCallback = null
            runCatching { speechRecognizer?.cancel() }
            _state.value = _state.value.copy(
                isListening = false,
                rmsLevel = 0f,
                partialText = "",
                statusText = "Cancelled"
            )
        }
    }

    fun clearFinalText() {
        _state.value = _state.value.copy(finalText = "", partialText = "")
    }

    fun speak(
        text: String,
        languageTag: String,
        speed: Float,
        queueMode: Int = TextToSpeech.QUEUE_FLUSH,
        onDone: (() -> Unit)? = null
    ) {
        val engine = tts
        if (engine == null || !_state.value.ttsReady || text.isBlank()) {
            onDone?.invoke()
            return
        }
        onUtteranceDoneCallback = onDone
        engine.language = Locale.forLanguageTag(languageTag)
        engine.setSpeechRate(speed.coerceIn(0.6f, 1.8f))
        val clean = text.take(500)
        val uttId = "godot_tts_${UUID.randomUUID().toString().take(8)}"
        _state.value = _state.value.copy(isSpeaking = true)
        engine.speak(clean, queueMode, null, uttId)
    }

    fun stopSpeaking() {
        onUtteranceDoneCallback = null
        tts?.stop()
        stopPcmPlayback()
        _state.value = _state.value.copy(isSpeaking = false)
    }

    fun destroy() {
        stopPcmAudioStream()
        runCatching { audioTrack?.release() }
        audioTrack = null
        mainHandler.post {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        tts?.shutdown()
        tts = null
    }

    private fun mapRecognizerError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
        SpeechRecognizer.ERROR_CLIENT -> "Speech client cancelled"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Network unavailable for speech recognition"
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — try speaking clearly"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy"
        SpeechRecognizer.ERROR_SERVER -> "Speech server error"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected (timeout)"
        else -> "Speech recognition error ($code)"
    }
}
