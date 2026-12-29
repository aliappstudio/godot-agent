package com.example.godotaiagent.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.godotaiagent.core.KeystoreCryptoManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "godot_ai_agent_settings"
)

data class AppSettingsState(
    val aiMode: AiMode = AiMode.HYBRID,
    val selectedProvider: AiProviderType = AiProviderType.GEMINI,
    val temperature: Float = 0.25f,
    val maxTokens: Int = 2048,
    val cloudContextConsentGranted: Boolean = false,
    val activeProjectId: String? = null,
    val voiceLanguageTag: String = "en-US",
    val ttsEnabled: Boolean = true,
    val ttsSpeed: Float = 1.0f,
    val confirmBeforeExecute: Boolean = false,
    val floatingEnabled: Boolean = false,
    val floatingIconSizeDp: Int = 40,
    val floatingEdgeSnap: FloatingEdgeSnap = FloatingEdgeSnap.AUTO,
    val floatingAutoListen: Boolean = false,
    val providerConfigs: Map<AiProviderType, ProviderConfig> = emptyMap()
)

class SettingsRepository(
    private val context: Context,
    private val crypto: KeystoreCryptoManager
) {
    private object Keys {
        val AI_MODE = stringPreferencesKey("ai_mode")
        val SELECTED_PROVIDER = stringPreferencesKey("selected_provider")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val CLOUD_CONSENT = booleanPreferencesKey("cloud_context_consent")
        val ACTIVE_PROJECT_ID = stringPreferencesKey("active_project_id")
        val VOICE_LANG = stringPreferencesKey("voice_language_tag")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val TTS_SPEED = floatPreferencesKey("tts_speed")
        val CONFIRM_BEFORE_EXECUTE = booleanPreferencesKey("confirm_before_execute")
        val FLOATING_ENABLED = booleanPreferencesKey("floating_enabled")
        val FLOATING_SIZE_DP = intPreferencesKey("floating_icon_size_dp")
        val FLOATING_EDGE_SNAP = stringPreferencesKey("floating_edge_snap")
        val FLOATING_AUTO_LISTEN = booleanPreferencesKey("floating_auto_listen")

        fun apiKey(provider: AiProviderType) = stringPreferencesKey("enc_key_${provider.name}")
        fun model(provider: AiProviderType) = stringPreferencesKey("model_${provider.name}")
        fun baseUrl(provider: AiProviderType) = stringPreferencesKey("url_${provider.name}")
        fun status(provider: AiProviderType) = stringPreferencesKey("status_${provider.name}")
        fun testedAt(provider: AiProviderType) = stringPreferencesKey("tested_${provider.name}")
    }

    val settingsFlow: Flow<AppSettingsState> = context.settingsDataStore.data.map { prefs ->
        val mode = prefs[Keys.AI_MODE]?.let { runCatching { AiMode.valueOf(it) }.getOrNull() }
            ?: AiMode.HYBRID
        val provider = prefs[Keys.SELECTED_PROVIDER]
            ?.let { runCatching { AiProviderType.valueOf(it) }.getOrNull() }
            ?: AiProviderType.GEMINI
        val snap = prefs[Keys.FLOATING_EDGE_SNAP]
            ?.let { runCatching { FloatingEdgeSnap.valueOf(it) }.getOrNull() }
            ?: FloatingEdgeSnap.AUTO

        val configs = AiProviderType.entries.associateWith { p ->
            val decrypted = prefs[Keys.apiKey(p)]?.let { crypto.decrypt(it) }.orEmpty()
            ProviderConfig(
                provider = p,
                maskedKey = KeystoreCryptoManager.maskSecret(decrypted),
                hasKey = decrypted.isNotBlank(),
                model = prefs[Keys.model(p)]?.takeIf { it.isNotBlank() } ?: p.defaultModel,
                customBaseUrl = prefs[Keys.baseUrl(p)]?.takeIf { it.isNotBlank() }
                    ?: p.defaultBaseUrl,
                connectionStatus = prefs[Keys.status(p)] ?: "Not tested",
                lastTestedAt = prefs[Keys.testedAt(p)]?.toLongOrNull() ?: 0L
            )
        }

        AppSettingsState(
            aiMode = mode,
            selectedProvider = provider,
            temperature = prefs[Keys.TEMPERATURE] ?: 0.25f,
            maxTokens = prefs[Keys.MAX_TOKENS] ?: 2048,
            cloudContextConsentGranted = prefs[Keys.CLOUD_CONSENT] ?: false,
            activeProjectId = prefs[Keys.ACTIVE_PROJECT_ID],
            voiceLanguageTag = prefs[Keys.VOICE_LANG] ?: "en-US",
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: true,
            ttsSpeed = prefs[Keys.TTS_SPEED] ?: 1.0f,
            confirmBeforeExecute = prefs[Keys.CONFIRM_BEFORE_EXECUTE] ?: false,
            floatingEnabled = prefs[Keys.FLOATING_ENABLED] ?: false,
            floatingIconSizeDp = prefs[Keys.FLOATING_SIZE_DP] ?: 40,
            floatingEdgeSnap = snap,
            floatingAutoListen = prefs[Keys.FLOATING_AUTO_LISTEN] ?: false,
            providerConfigs = configs
        )
    }

    suspend fun getDecryptedApiKey(provider: AiProviderType): String {
        val prefs = context.settingsDataStore.data.first()
        val enc = prefs[Keys.apiKey(provider)].orEmpty()
        return crypto.decrypt(enc)
    }

    suspend fun getAllKnownSecrets(): List<String> {
        val prefs = context.settingsDataStore.data.first()
        return AiProviderType.entries.mapNotNull { p ->
            prefs[Keys.apiKey(p)]?.let { crypto.decrypt(it) }?.takeIf { it.isNotBlank() }
        }
    }

    suspend fun setAiMode(mode: AiMode) {
        context.settingsDataStore.edit { it[Keys.AI_MODE] = mode.name }
    }

    suspend fun setSelectedProvider(provider: AiProviderType) {
        context.settingsDataStore.edit { it[Keys.SELECTED_PROVIDER] = provider.name }
    }

    suspend fun saveProviderCredentials(
        provider: AiProviderType,
        rawApiKey: String?,
        model: String,
        baseUrl: String
    ) {
        context.settingsDataStore.edit { prefs ->
            if (rawApiKey != null) {
                if (rawApiKey.isBlank()) {
                    prefs.remove(Keys.apiKey(provider))
                    prefs[Keys.status(provider)] = "Not tested"
                } else {
                    prefs[Keys.apiKey(provider)] = crypto.encrypt(rawApiKey.trim())
                    prefs[Keys.status(provider)] = "Key saved (Untested)"
                }
            }
            prefs[Keys.model(provider)] = model.trim().ifBlank { provider.defaultModel }
            prefs[Keys.baseUrl(provider)] = baseUrl.trim().ifBlank { provider.defaultBaseUrl }
        }
    }

    suspend fun updateConnectionTestResult(
        provider: AiProviderType,
        statusMessage: String,
        testedAt: Long
    ) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.status(provider)] = statusMessage
            prefs[Keys.testedAt(provider)] = testedAt.toString()
        }
    }

    suspend fun setGenerationParams(temperature: Float, maxTokens: Int) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.TEMPERATURE] = temperature.coerceIn(0f, 1.5f)
            prefs[Keys.MAX_TOKENS] = maxTokens.coerceIn(256, 8192)
        }
    }

    suspend fun setCloudConsent(granted: Boolean) {
        context.settingsDataStore.edit { it[Keys.CLOUD_CONSENT] = granted }
    }

    suspend fun setActiveProjectId(projectId: String?) {
        context.settingsDataStore.edit { prefs ->
            if (projectId == null) prefs.remove(Keys.ACTIVE_PROJECT_ID)
            else prefs[Keys.ACTIVE_PROJECT_ID] = projectId
        }
    }

    suspend fun setVoiceSettings(
        languageTag: String,
        ttsEnabled: Boolean,
        ttsSpeed: Float,
        confirmBeforeExecute: Boolean
    ) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.VOICE_LANG] = languageTag
            prefs[Keys.TTS_ENABLED] = ttsEnabled
            prefs[Keys.TTS_SPEED] = ttsSpeed.coerceIn(0.6f, 1.8f)
            prefs[Keys.CONFIRM_BEFORE_EXECUTE] = confirmBeforeExecute
        }
    }

    suspend fun setFloatingSettings(
        enabled: Boolean,
        iconSizeDp: Int,
        edgeSnap: FloatingEdgeSnap,
        autoListen: Boolean
    ) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.FLOATING_ENABLED] = enabled
            prefs[Keys.FLOATING_SIZE_DP] = iconSizeDp.coerceIn(36, 48)
            prefs[Keys.FLOATING_EDGE_SNAP] = edgeSnap.name
            prefs[Keys.FLOATING_AUTO_LISTEN] = autoListen
        }
    }

    suspend fun clearAllApiKeys() {
        context.settingsDataStore.edit { prefs ->
            AiProviderType.entries.forEach { p ->
                prefs.remove(Keys.apiKey(p))
                prefs[Keys.status(p)] = "Not tested"
                prefs.remove(Keys.testedAt(p))
            }
        }
    }
}
