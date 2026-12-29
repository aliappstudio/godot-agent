package com.example.godotaiagent.localmodels

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.godotaiagent.core.DeviceCapabilityInspector
import com.example.godotaiagent.core.database.LocalModelDao
import com.example.godotaiagent.core.database.LocalModelEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Modular interface for on-device LLM inference runtimes (e.g. llama.cpp JNI or MediaPipe GenAI).
 */
interface LocalInferenceRuntime {
    val runtimeName: String
    val isNativeEngineBundled: Boolean
    val supportedFormats: Set<String>
    suspend fun load(model: LocalModelEntity): Result<Unit>
    suspend fun unload(model: LocalModelEntity)
}

class HonestRuntimeProbe : LocalInferenceRuntime {
    override val runtimeName: String = "Native C++ GGUF/llama.cpp Runtime"
    override val isNativeEngineBundled: Boolean = false
    override val supportedFormats: Set<String> = emptySet()

    override suspend fun load(model: LocalModelEntity): Result<Unit> {
        return Result.failure(
            IllegalStateException(
                "Cannot mark '${model.displayName}' as Loaded: this APK does not bundle a native C++ llama.cpp/GGUF inference library (.so). " +
                    "Dynamic native binary downloads are disabled for Play security compliance. " +
                    "Use Cloud Mode, Hybrid Mode, or the built-in Offline Godot Planner."
            )
        )
    }

    override suspend fun unload(model: LocalModelEntity) = Unit
}

class LocalModelRepository(
    private val context: Context,
    private val dao: LocalModelDao,
    private val capabilityInspector: DeviceCapabilityInspector,
    private val runtime: LocalInferenceRuntime = HonestRuntimeProbe()
) {
    val modelsFlow: Flow<List<LocalModelEntity>> = dao.observeAll()

    fun isNativeInferenceAvailable(): Boolean = runtime.isNativeEngineBundled

    suspend fun importModelUri(uri: Uri): Result<LocalModelEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            var displayFileName = "model.gguf"
            var fileSize = 0L
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameCol >= 0) displayFileName = cursor.getString(nameCol) ?: displayFileName
                    if (sizeCol >= 0) fileSize = cursor.getLong(sizeCol)
                }
            }

            val ext = displayFileName.substringAfterLast('.', "").uppercase()
            val format = when (ext) {
                "GGUF" -> "GGUF"
                "TFLITE" -> "TFLITE"
                "TASK", "BIN" -> "TASK"
                else -> "UNKNOWN"
            }

            val ggufInfo = if (format == "GGUF") {
                resolver.openInputStream(uri)?.use { stream ->
                    GgufHeaderParser.inspect(stream, displayFileName)
                }
            } else null

            val device = capabilityInspector.inspect()
            val fileMb = (fileSize / (1024L * 1024L)).coerceAtLeast(1L)
            val estimatedRamMb = ((fileMb * 1.25).toLong() + 512L)

            val (compatStatus, note) = when {
                format == "GGUF" && ggufInfo?.isValidGguf != true -> {
                    "UNSUPPORTED" to "Invalid GGUF binary header. File may be corrupted or not a GGUF model."
                }
                format == "UNKNOWN" -> {
                    "UNSUPPORTED" to "Unsupported format '.$ext'. Expected .gguf, .tflite, or .task."
                }
                estimatedRamMb > (device.totalRamMb * 0.80).toLong() -> {
                    "MEMORY_WARNING" to "Needs ~${estimatedRamMb}MB RAM, exceeding safe limit on ${device.totalRamMb}MB device. Native GGUF runtime also not bundled."
                }
                !runtime.isNativeEngineBundled -> {
                    "RUNTIME_UNAVAILABLE" to "Header verified (${fileMb}MB, est. ${estimatedRamMb}MB RAM). Native GGUF/llama.cpp runtime is not bundled in this APK."
                }
                else -> {
                    "COMPATIBLE" to "Ready to load (${fileMb}MB)."
                }
            }

            val entity = LocalModelEntity(
                id = "mdl_${UUID.randomUUID().toString().take(8)}",
                displayName = ggufInfo?.modelName ?: displayFileName.substringBeforeLast('.'),
                uriString = uri.toString(),
                fileName = displayFileName,
                fileSizeBytes = fileSize,
                format = format,
                architecture = ggufInfo?.architecture ?: format,
                quantization = ggufInfo?.quantizationHint ?: "N/A",
                estimatedRamMb = estimatedRamMb,
                compatibilityStatus = compatStatus,
                statusNote = note,
                isLoaded = false,
                importedAt = System.currentTimeMillis()
            )
            dao.upsert(entity)
            entity
        }
    }

    suspend fun attemptLoadModel(model: LocalModelEntity): Result<String> {
        val result = runtime.load(model)
        return result.fold(
            onSuccess = {
                dao.upsert(model.copy(isLoaded = true))
                Result.success("Loaded ${model.displayName}")
            },
            onFailure = { err ->
                dao.upsert(model.copy(isLoaded = false))
                Result.failure(err)
            }
        )
    }

    suspend fun unloadModel(model: LocalModelEntity) {
        runtime.unload(model)
        dao.upsert(model.copy(isLoaded = false))
    }

    suspend fun deleteModel(model: LocalModelEntity) {
        dao.deleteById(model.id)
    }
}
