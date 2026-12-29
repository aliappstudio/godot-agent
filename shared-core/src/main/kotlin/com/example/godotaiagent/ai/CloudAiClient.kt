package com.example.godotaiagent.ai

import com.example.godotaiagent.core.SecretUtils
import com.example.godotaiagent.settings.AiProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ConnectionTestResult(
    val success: Boolean,
    val message: String,
    val latencyMs: Long,
    val httpCode: Int? = null
)

data class CloudCompletionResult(
    val success: Boolean,
    val text: String,
    val providerLabel: String,
    val errorMessage: String? = null
)

class CloudAiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun testConnection(
        provider: AiProviderType,
        apiKey: String,
        model: String,
        baseUrl: String
    ): ConnectionTestResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() && provider != AiProviderType.CUSTOM_OPENAI) {
            return@withContext ConnectionTestResult(
                success = false,
                message = "API key is empty. Enter a valid key first.",
                latencyMs = 0L
            )
        }
        val cleanUrl = baseUrl.trimEnd('/')
        val start = System.currentTimeMillis()
        try {
            val request = when (provider) {
                AiProviderType.GEMINI -> {
                    Request.Builder()
                        .url("$cleanUrl/v1beta/models?pageSize=1")
                        .header("x-goog-api-key", apiKey.trim())
                        .get()
                        .build()
                }
                AiProviderType.OPENAI,
                AiProviderType.OPENROUTER,
                AiProviderType.CUSTOM_OPENAI -> {
                    val reqBuilder = Request.Builder()
                        .url("$cleanUrl/models")
                        .get()
                    if (apiKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
                    }
                    if (provider == AiProviderType.OPENROUTER) {
                        reqBuilder.header("X-Title", "Godot AI Agent")
                    }
                    reqBuilder.build()
                }
                AiProviderType.ANTHROPIC -> {
                    val body = JSONObject().apply {
                        put("model", model.ifBlank { provider.defaultModel })
                        put("max_tokens", 8)
                        put("messages", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("content", "ping")
                        }))
                    }
                    Request.Builder()
                        .url("$cleanUrl/v1/messages")
                        .header("x-api-key", apiKey.trim())
                        .header("anthropic-version", "2023-06-01")
                        .post(body.toString().toRequestBody(jsonMedia))
                        .build()
                }
            }

            client.newCall(request).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val respBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    ConnectionTestResult(
                        success = true,
                        message = "Connected (${resp.code}) in ${elapsed}ms",
                        latencyMs = elapsed,
                        httpCode = resp.code
                    )
                } else {
                    val detail = extractErrorMessage(respBody).ifBlank { resp.message }
                    val cleanDetail = SecretUtils.scrubSecrets(detail, listOf(apiKey))
                    ConnectionTestResult(
                        success = false,
                        message = "HTTP ${resp.code}: $cleanDetail",
                        latencyMs = elapsed,
                        httpCode = resp.code
                    )
                }
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - start
            val cleanErr = SecretUtils.scrubSecrets(
                e.localizedMessage ?: "Network request failed",
                listOf(apiKey)
            )
            ConnectionTestResult(
                success = false,
                message = "Connection failed: $cleanErr",
                latencyMs = elapsed
            )
        }
    }

    suspend fun complete(
        provider: AiProviderType,
        apiKey: String,
        model: String,
        baseUrl: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Float,
        maxTokens: Int,
        imageBase64Jpeg: String? = null
    ): CloudCompletionResult = withContext(Dispatchers.IO) {
        val providerLabel = "${provider.displayName} ($model)"
        if (apiKey.isBlank() && provider != AiProviderType.CUSTOM_OPENAI) {
            return@withContext CloudCompletionResult(
                success = false,
                text = "",
                providerLabel = providerLabel,
                errorMessage = "No API key configured for ${provider.displayName}."
            )
        }

        val cleanUrl = baseUrl.trimEnd('/')
        val resolvedModel = model.ifBlank { provider.defaultModel }

        try {
            val request = when (provider) {
                AiProviderType.GEMINI -> {
                    val userParts = JSONArray().apply {
                        put(JSONObject().put("text", userPrompt))
                        if (!imageBase64Jpeg.isNullOrBlank()) {
                            put(JSONObject().put("inline_data", JSONObject().apply {
                                put("mime_type", "image/jpeg")
                                put("data", imageBase64Jpeg)
                            }))
                        }
                    }
                    val payload = JSONObject().apply {
                        put("system_instruction", JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                        })
                        put("contents", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("parts", userParts)
                        }))
                        put("generationConfig", JSONObject().apply {
                            put("temperature", temperature.toDouble())
                            put("maxOutputTokens", maxTokens)
                        })
                    }
                    Request.Builder()
                        .url("$cleanUrl/v1beta/models/$resolvedModel:generateContent")
                        .header("x-goog-api-key", apiKey.trim())
                        .post(payload.toString().toRequestBody(jsonMedia))
                        .build()
                }
                AiProviderType.OPENAI,
                AiProviderType.OPENROUTER,
                AiProviderType.CUSTOM_OPENAI -> {
                    val userContent: Any = if (!imageBase64Jpeg.isNullOrBlank()) {
                        JSONArray().apply {
                            put(JSONObject().put("type", "text").put("text", userPrompt))
                            put(JSONObject().put("type", "image_url").put(
                                "image_url",
                                JSONObject().put("url", "data:image/jpeg;base64,$imageBase64Jpeg")
                            ))
                        }
                    } else {
                        userPrompt
                    }
                    val messages = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt))
                        .put(JSONObject().put("role", "user").put("content", userContent))
                    val payload = JSONObject().apply {
                        put("model", resolvedModel)
                        put("messages", messages)
                        put("temperature", temperature.toDouble())
                        put("max_tokens", maxTokens)
                    }
                    val builder = Request.Builder()
                        .url("$cleanUrl/chat/completions")
                        .post(payload.toString().toRequestBody(jsonMedia))
                    if (apiKey.isNotBlank()) {
                        builder.header("Authorization", "Bearer ${apiKey.trim()}")
                    }
                    if (provider == AiProviderType.OPENROUTER) {
                        builder.header("X-Title", "Godot AI Agent")
                    }
                    builder.build()
                }
                AiProviderType.ANTHROPIC -> {
                    val userContent: Any = if (!imageBase64Jpeg.isNullOrBlank()) {
                        JSONArray().apply {
                            put(JSONObject().put("type", "image").put("source", JSONObject().apply {
                                put("type", "base64")
                                put("media_type", "image/jpeg")
                                put("data", imageBase64Jpeg)
                            }))
                            put(JSONObject().put("type", "text").put("text", userPrompt))
                        }
                    } else {
                        userPrompt
                    }
                    val payload = JSONObject().apply {
                        put("model", resolvedModel)
                        put("max_tokens", maxTokens)
                        put("temperature", temperature.toDouble())
                        put("system", systemPrompt)
                        put("messages", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("content", userContent)
                        }))
                    }
                    Request.Builder()
                        .url("$cleanUrl/v1/messages")
                        .header("x-api-key", apiKey.trim())
                        .header("anthropic-version", "2023-06-01")
                        .post(payload.toString().toRequestBody(jsonMedia))
                        .build()
                }
            }

            client.newCall(request).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractErrorMessage(rawBody).ifBlank { resp.message }
                    val clean = SecretUtils.scrubSecrets(detail, listOf(apiKey))
                    return@withContext CloudCompletionResult(
                        success = false,
                        text = "",
                        providerLabel = providerLabel,
                        errorMessage = "HTTP ${resp.code}: $clean"
                    )
                }

                val parsedText = extractCompletionText(provider, rawBody)
                if (parsedText.isBlank()) {
                    CloudCompletionResult(
                        success = false,
                        text = "",
                        providerLabel = providerLabel,
                        errorMessage = "Provider returned an empty response."
                    )
                } else {
                    CloudCompletionResult(
                        success = true,
                        text = parsedText,
                        providerLabel = providerLabel
                    )
                }
            }
        } catch (e: Exception) {
            val cleanErr = SecretUtils.scrubSecrets(
                e.localizedMessage ?: "Request failed",
                listOf(apiKey)
            )
            CloudCompletionResult(
                success = false,
                text = "",
                providerLabel = providerLabel,
                errorMessage = cleanErr
            )
        }
    }

    suspend fun streamComplete(
        provider: AiProviderType,
        apiKey: String,
        model: String,
        baseUrl: String,
        systemPrompt: String,
        userPrompt: String,
        temperature: Float,
        maxTokens: Int,
        onDelta: (String) -> Unit
    ): CloudCompletionResult = withContext(Dispatchers.IO) {
        val providerLabel = "${provider.displayName} ($model)"
        if (apiKey.isBlank() && provider != AiProviderType.CUSTOM_OPENAI) {
            return@withContext CloudCompletionResult(
                success = false,
                text = "",
                providerLabel = providerLabel,
                errorMessage = "No API key configured for ${provider.displayName}."
            )
        }
        val cleanUrl = baseUrl.trimEnd('/')
        val resolvedModel = model.ifBlank { provider.defaultModel }

        try {
            val request = when (provider) {
                AiProviderType.GEMINI -> {
                    val payload = JSONObject().apply {
                        put("system_instruction", JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                        })
                        put("contents", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                        }))
                        put("generationConfig", JSONObject().apply {
                            put("temperature", temperature.toDouble())
                            put("maxOutputTokens", maxTokens)
                        })
                    }
                    Request.Builder()
                        .url("$cleanUrl/v1beta/models/$resolvedModel:streamGenerateContent?alt=sse")
                        .header("x-goog-api-key", apiKey.trim())
                        .post(payload.toString().toRequestBody(jsonMedia))
                        .build()
                }
                AiProviderType.OPENAI,
                AiProviderType.OPENROUTER,
                AiProviderType.CUSTOM_OPENAI -> {
                    val messages = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt))
                        .put(JSONObject().put("role", "user").put("content", userPrompt))
                    val payload = JSONObject().apply {
                        put("model", resolvedModel)
                        put("messages", messages)
                        put("temperature", temperature.toDouble())
                        put("max_tokens", maxTokens)
                        put("stream", true)
                    }
                    val builder = Request.Builder()
                        .url("$cleanUrl/chat/completions")
                        .post(payload.toString().toRequestBody(jsonMedia))
                    if (apiKey.isNotBlank()) {
                        builder.header("Authorization", "Bearer ${apiKey.trim()}")
                    }
                    if (provider == AiProviderType.OPENROUTER) {
                        builder.header("X-Title", "Godot AI Agent")
                    }
                    builder.build()
                }
                AiProviderType.ANTHROPIC -> {
                    val payload = JSONObject().apply {
                        put("model", resolvedModel)
                        put("max_tokens", maxTokens)
                        put("temperature", temperature.toDouble())
                        put("system", systemPrompt)
                        put("stream", true)
                        put("messages", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("content", userPrompt)
                        }))
                    }
                    Request.Builder()
                        .url("$cleanUrl/v1/messages")
                        .header("x-api-key", apiKey.trim())
                        .header("anthropic-version", "2023-06-01")
                        .post(payload.toString().toRequestBody(jsonMedia))
                        .build()
                }
            }

            val fullText = StringBuilder()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val rawErr = resp.body?.string().orEmpty()
                    val detail = extractErrorMessage(rawErr).ifBlank { resp.message }
                    return@withContext CloudCompletionResult(
                        success = false,
                        text = "",
                        providerLabel = providerLabel,
                        errorMessage = "HTTP ${resp.code}: ${SecretUtils.scrubSecrets(detail, listOf(apiKey))}"
                    )
                }
                val source = resp.body?.source() ?: return@withContext CloudCompletionResult(
                    success = false,
                    text = "",
                    providerLabel = providerLabel,
                    errorMessage = "Empty stream body."
                )
                while (!source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val delta = extractStreamDelta(provider, data)
                    if (delta.isNotEmpty()) {
                        fullText.append(delta)
                        onDelta(delta)
                    }
                }
            }
            val finalStr = fullText.toString().trim()
            if (finalStr.isBlank()) {
                CloudCompletionResult(false, "", providerLabel, "Stream completed with empty response.")
            } else {
                CloudCompletionResult(true, finalStr, providerLabel)
            }
        } catch (e: Exception) {
            CloudCompletionResult(
                success = false,
                text = "",
                providerLabel = providerLabel,
                errorMessage = SecretUtils.scrubSecrets(e.localizedMessage ?: "Streaming failed", listOf(apiKey))
            )
        }
    }

    private fun extractStreamDelta(provider: AiProviderType, jsonChunk: String): String {
        return runCatching {
            val json = JSONObject(jsonChunk)
            when (provider) {
                AiProviderType.GEMINI -> {
                    val candidates = json.optJSONArray("candidates") ?: return ""
                    if (candidates.length() == 0) return ""
                    val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return ""
                    buildString {
                        for (i in 0 until parts.length()) {
                            append(parts.getJSONObject(i).optString("text"))
                        }
                    }
                }
                AiProviderType.OPENAI,
                AiProviderType.OPENROUTER,
                AiProviderType.CUSTOM_OPENAI -> {
                    val choices = json.optJSONArray("choices") ?: return ""
                    if (choices.length() == 0) return ""
                    choices.getJSONObject(0).optJSONObject("delta")?.optString("content").orEmpty()
                }
                AiProviderType.ANTHROPIC -> {
                    if (json.optString("type") == "content_block_delta") {
                        json.optJSONObject("delta")?.optString("text").orEmpty()
                    } else ""
                }
            }
        }.getOrDefault("")
    }

    private fun extractCompletionText(provider: AiProviderType, body: String): String {
        return runCatching {
            val json = JSONObject(body)
            when (provider) {
                AiProviderType.GEMINI -> {
                    val candidates = json.optJSONArray("candidates") ?: return ""
                    if (candidates.length() == 0) return ""
                    val parts = candidates.getJSONObject(0)
                        .optJSONObject("content")
                        ?.optJSONArray("parts") ?: return ""
                    buildString {
                        for (i in 0 until parts.length()) {
                            append(parts.getJSONObject(i).optString("text"))
                        }
                    }.trim()
                }
                AiProviderType.OPENAI,
                AiProviderType.OPENROUTER,
                AiProviderType.CUSTOM_OPENAI -> {
                    val choices = json.optJSONArray("choices") ?: return ""
                    if (choices.length() == 0) return ""
                    choices.getJSONObject(0)
                        .optJSONObject("message")
                        ?.optString("content")
                        .orEmpty()
                        .trim()
                }
                AiProviderType.ANTHROPIC -> {
                    val contentArr = json.optJSONArray("content") ?: return ""
                    buildString {
                        for (i in 0 until contentArr.length()) {
                            val block = contentArr.getJSONObject(i)
                            if (block.optString("type") == "text") {
                                append(block.optString("text"))
                            }
                        }
                    }.trim()
                }
            }
        }.getOrDefault("")
    }

    private fun extractErrorMessage(body: String): String {
        return runCatching {
            val json = JSONObject(body)
            val errObj = json.optJSONObject("error")
            errObj?.optString("message").orEmpty().ifBlank {
                json.optString("message").orEmpty()
            }
        }.getOrDefault(body.take(180))
    }
}
