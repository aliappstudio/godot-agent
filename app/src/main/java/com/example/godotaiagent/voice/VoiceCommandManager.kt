package com.example.godotaiagent.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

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
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var onFinalResultCallback: ((String) -> Unit)? = null

    private val _state = MutableStateFlow(
        VoiceSessionState(
            recognitionAvailable = SpeechRecognizer.isRecognitionAvailable(context)
        )
    )
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            val ready = status == TextToSpeech.SUCCESS
            _state.value = _state.value.copy(ttsReady = ready)
        }
    }

    fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startListening(languageTag: String, onResult: ((String) -> Unit)? = null) {
        mainHandler.post {
            if (!hasRecordAudioPermission()) {
                _state.value = _state.value.copy(
                    isListening = false,
                    statusText = "Microphone permission required",
                    errorText = "Grant Microphone permission once in Voice Settings or when prompted."
                )
                return@post
            }
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                _state.value = _state.value.copy(
                    recognitionAvailable = false,
                    isListening = false,
                    statusText = "Speech recognition unavailable",
                    errorText = "No Android Speech Recognition service is available on this device. Use text input instead."
                )
                return@post
            }

            onFinalResultCallback = onResult
            runCatching { speechRecognizer?.destroy() }
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            speechRecognizer = recognizer

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.value = _state.value.copy(
                        isListening = true,
                        rmsLevel = 0.15f,
                        partialText = "",
                        errorText = null,
                        statusText = "Listening..."
                    )
                }

                override fun onBeginningOfSpeech() {
                    _state.value = _state.value.copy(statusText = "Listening...")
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
                        statusText = "Processing speech..."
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

    fun speak(text: String, languageTag: String, speed: Float) {
        val engine = tts ?: return
        if (!_state.value.ttsReady || text.isBlank()) return
        val locale = Locale.forLanguageTag(languageTag)
        engine.language = locale
        engine.setSpeechRate(speed.coerceIn(0.6f, 1.8f))
        val clean = text.take(400)
        _state.value = _state.value.copy(isSpeaking = true)
        engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "godot_ai_tts")
        mainHandler.postDelayed({
            _state.value = _state.value.copy(isSpeaking = false)
        }, 2500L)
    }

    fun stopSpeaking() {
        tts?.stop()
        _state.value = _state.value.copy(isSpeaking = false)
    }

    fun destroy() {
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
