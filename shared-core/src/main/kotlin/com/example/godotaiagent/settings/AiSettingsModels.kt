package com.example.godotaiagent.settings

enum class AiMode(val label: String, val subtitle: String) {
    CLOUD("Cloud Mode", "Uses configured cloud API provider"),
    LOCAL("Local Mode", "On-device planner & compatible local runtime"),
    HYBRID("Hybrid Mode", "Local deterministic planning + Cloud AI synthesis")
}

enum class AiProviderType(
    val displayName: String,
    val defaultModel: String,
    val defaultBaseUrl: String,
    val suggestedModels: List<String>
) {
    GEMINI(
        displayName = "Google Gemini",
        defaultModel = "gemini-2.5-flash",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        suggestedModels = listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash")
    ),
    OPENAI(
        displayName = "OpenAI",
        defaultModel = "gpt-4o-mini",
        defaultBaseUrl = "https://api.openai.com/v1",
        suggestedModels = listOf("gpt-4o-mini", "gpt-4o", "o3-mini")
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        defaultModel = "claude-3-5-sonnet-latest",
        defaultBaseUrl = "https://api.anthropic.com",
        suggestedModels = listOf("claude-3-5-sonnet-latest", "claude-3-5-haiku-latest")
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        defaultModel = "google/gemini-2.5-flash",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        suggestedModels = listOf(
            "google/gemini-2.5-flash",
            "anthropic/claude-3.5-sonnet",
            "openai/gpt-4o-mini"
        )
    ),
    CUSTOM_OPENAI(
        displayName = "Custom OpenAI-Compatible",
        defaultModel = "llama-3.2-3b-instruct",
        defaultBaseUrl = "http://localhost:11434/v1",
        suggestedModels = listOf("llama-3.2-3b-instruct", "qwen2.5-coder-7b")
    )
}

enum class FloatingEdgeSnap(val label: String) {
    AUTO("Auto (Nearest Edge)"),
    LEFT("Snap Left"),
    RIGHT("Snap Right")
}

data class ProviderConfig(
    val provider: AiProviderType,
    val maskedKey: String,
    val hasKey: Boolean,
    val model: String,
    val customBaseUrl: String,
    val connectionStatus: String,
    val lastTestedAt: Long
)
