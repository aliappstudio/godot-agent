package com.example.godotaiagent.windows

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.sqrt

data class VoiceStatusState(
    val listening: Boolean = false,
    val waveformLevel: Float = 0f,
    val statusText: String = "Voice idle"
)

class WindowsVoiceManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private val _state = MutableStateFlow(VoiceStatusState())
    val state: StateFlow<VoiceStatusState> = _state.asStateFlow()

    private var meterJob: Job? = null

    fun hasMicrophoneHardware(): Boolean {
        return runCatching {
            val fmt = AudioFormat(16000f, 16, 1, true, false)
            AudioSystem.isLineSupported(DataLine.Info(TargetDataLine::class.java, fmt))
        }.getOrDefault(false)
    }

    fun startMicMeter() {
        if (meterJob?.isActive == true) return
        meterJob = scope.launch {
            runCatching {
                val fmt = AudioFormat(16000f, 16, 1, true, false)
                val info = DataLine.Info(TargetDataLine::class.java, fmt)
                val line = AudioSystem.getLine(info) as TargetDataLine
                line.open(fmt, 2048)
                line.start()
                val buf = ByteArray(1024)
                try {
                    while (isActive) {
                        val read = line.read(buf, 0, buf.size)
                        if (read > 1) {
                            var sum = 0.0
                            var i = 0
                            while (i + 1 < read) {
                                val sample = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort()
                                sum += sample * sample.toDouble()
                                i += 2
                            }
                            val rms = sqrt(sum / (read / 2.0)) / 12000.0
                            _state.value = _state.value.copy(waveformLevel = rms.toFloat().coerceIn(0f, 1f))
                        }
                    }
                } finally {
                    runCatching {
                        line.stop()
                        line.close()
                    }
                }
            }
        }
    }

    fun stopMicMeter() {
        meterJob?.cancel()
        meterJob = null
        _state.value = _state.value.copy(waveformLevel = 0f)
    }

    /**
     * Recognizes a spoken command using Windows SAPI (`System.Speech.Recognition.SpeechRecognitionEngine`)
     * while streaming real RMS mic audio levels to the UI waveform.
     */
    suspend fun recognizeOnce(timeoutSeconds: Int = 8): Result<String> = withContext(Dispatchers.IO) {
        if (!isWindows) {
            return@withContext Result.failure(
                UnsupportedOperationException("Windows SAPI Speech Recognition is only available on Windows x64 hosts. Use typed commands on Linux.")
            )
        }
        _state.value = VoiceStatusState(listening = true, waveformLevel = 0.1f, statusText = "Listening via Windows SAPI...")
        startMicMeter()
        try {
            val script = """
                Add-Type -AssemblyName System.Speech
                ${'$'}rec = New-Object System.Speech.Recognition.SpeechRecognitionEngine
                ${'$'}rec.LoadGrammar((New-Object System.Speech.Recognition.DictationGrammar))
                ${'$'}rec.SetInputToDefaultAudioDevice()
                ${'$'}res = ${'$'}rec.Recognize([TimeSpan]::FromSeconds($timeoutSeconds))
                ${'$'}rec.Dispose()
                if (${'$'}res -ne ${'$'}null) { Write-Output ${'$'}res.Text }
            """.trimIndent()
            val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
            val proc = ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy", "Bypass",
                "-EncodedCommand", encoded
            ).redirectErrorStream(true).start()

            val output = proc.inputStream.bufferedReader().readText().trim()
            val finished = proc.waitFor((timeoutSeconds + 4).toLong(), TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@withContext Result.failure(IllegalStateException("Speech recognition timed out."))
            }
            if (proc.exitValue() != 0 || output.isBlank()) {
                return@withContext Result.failure(IllegalStateException(output.ifBlank { "No speech recognized. Speak clearly or type command." }))
            }
            Result.success(output)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            stopMicMeter()
            _state.value = VoiceStatusState(listening = false, waveformLevel = 0f, statusText = "Voice idle")
        }
    }

    fun speakAsync(text: String) {
        if (!isWindows || text.isBlank()) return
        scope.launch {
            val clean = text.take(260).replace("'", " ")
            val script = """
                Add-Type -AssemblyName System.Speech
                ${'$'}s = New-Object System.Speech.Synthesis.SpeechSynthesizer
                ${'$'}s.Speak('$clean')
                ${'$'}s.Dispose()
            """.trimIndent()
            val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
            runCatching {
                ProcessBuilder(
                    "powershell.exe",
                    "-NoProfile",
                    "-NonInteractive",
                    "-ExecutionPolicy", "Bypass",
                    "-EncodedCommand", encoded
                ).start()
            }
        }
    }
}
