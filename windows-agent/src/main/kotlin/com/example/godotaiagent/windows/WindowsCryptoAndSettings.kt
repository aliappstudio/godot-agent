package com.example.godotaiagent.windows

import com.example.godotaiagent.core.SecretUtils
import com.example.godotaiagent.godotintegration.FileBackupManager
import com.example.godotaiagent.godotintegration.GodotProjectParser
import com.example.godotaiagent.godotintegration.GodotProjectValidator
import com.example.godotaiagent.godotintegration.GodotTemplateType
import com.example.godotaiagent.godotintegration.GodotTemplates
import com.example.godotaiagent.godotintegration.InternalProjectBackend
import com.example.godotaiagent.godotintegration.ProjectValidationReport
import com.example.godotaiagent.settings.AiMode
import com.example.godotaiagent.settings.AiProviderType
import com.example.godotaiagent.settings.FloatingEdgeSnap
import com.example.godotaiagent.settings.ProviderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class WindowsAppSettings(
    val aiMode: AiMode = AiMode.HYBRID,
    val selectedProvider: AiProviderType = AiProviderType.GEMINI,
    val providerConfigs: Map<AiProviderType, ProviderConfig> = AiProviderType.entries.associateWith { p ->
        ProviderConfig(
            provider = p,
            maskedKey = "",
            hasKey = false,
            model = p.defaultModel,
            customBaseUrl = p.defaultBaseUrl,
            connectionStatus = "Not tested",
            lastTestedAt = 0L
        )
    },
    val floatingEnabled: Boolean = true,
    val floatingEdgeSnap: FloatingEdgeSnap = FloatingEdgeSnap.AUTO,
    val voiceEnabled: Boolean = true,
    val ttsEnabled: Boolean = false,
    val screenConsentGranted: Boolean = false,
    val cloudContextConsentGranted: Boolean = false,
    val confirmBeforeExecute: Boolean = false,
    val temperature: Float = 0.25f,
    val maxTokens: Int = 4096,
    val activeProjectId: String? = null,
    val godotExecutablePath: String = "",
    val localGgufPath: String = "",
    val localGgufSummary: String = "No GGUF file imported"
)

data class WindowsProjectEntry(
    val id: String,
    val name: String,
    val rootPath: String,
    val godotVersion: String,
    val mainScene: String,
    val lastValidationSummary: String,
    val errorCount: Int = 0,
    val warningCount: Int = 0
)

/**
 * Encrypts API keys at rest:
 * - On Windows: uses Windows DPAPI (`System.Security.Cryptography.ProtectedData`, CurrentUser scope).
 * - On non-Windows JVM (CI/dev tests): uses AES-256-GCM backed by an app-private key file.
 */
class WindowsSecretProtector(private val configDir: File) {

    private val isWindows = System.getProperty("os.name").orEmpty().lowercase().contains("win")
    private val keyFile = File(configDir, ".aes_key.bin")

    fun encrypt(plainText: String): String {
        if (plainText.isBlank()) return ""
        if (isWindows) {
            val dpapi = runCatching { protectDpapi(plainText) }.getOrNull()
            if (!dpapi.isNullOrBlank()) return "DPAPI:$dpapi"
        }
        return "AESGCM:${encryptAesGcm(plainText)}"
    }

    fun decrypt(cipherText: String): String {
        if (cipherText.isBlank()) return ""
        return when {
            cipherText.startsWith("DPAPI:") -> {
                val raw = cipherText.removePrefix("DPAPI:")
                runCatching { unprotectDpapi(raw) }.getOrNull().orEmpty()
            }
            cipherText.startsWith("AESGCM:") -> {
                val raw = cipherText.removePrefix("AESGCM:")
                runCatching { decryptAesGcm(raw) }.getOrNull().orEmpty()
            }
            else -> ""
        }
    }

    private fun protectDpapi(plain: String): String? {
        val b64In = Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))
        val script = """
            Add-Type -AssemblyName System.Security
            ${'$'}bytes = [Convert]::FromBase64String('$b64In')
            ${'$'}enc = [System.Security.Cryptography.ProtectedData]::Protect(${'$'}bytes, ${'$'}null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser)
            [Convert]::ToBase64String(${'$'}enc)
        """.trimIndent()
        return runPowerShell(script)?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun unprotectDpapi(b64Cipher: String): String? {
        val script = """
            Add-Type -AssemblyName System.Security
            ${'$'}bytes = [Convert]::FromBase64String('$b64Cipher')
            ${'$'}dec = [System.Security.Cryptography.ProtectedData]::Unprotect(${'$'}bytes, ${'$'}null, [System.Security.Cryptography.DataProtectionScope]::CurrentUser)
            [System.Text.Encoding]::UTF8.GetString(${'$'}dec)
        """.trimIndent()
        return runPowerShell(script)?.trimEnd('\r', '\n')
    }

    private fun runPowerShell(script: String): String? {
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        val proc = ProcessBuilder(
            "powershell.exe",
            "-NoProfile",
            "-NonInteractive",
            "-ExecutionPolicy", "Bypass",
            "-EncodedCommand", encoded
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        if (!proc.waitFor(8, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            return null
        }
        return if (proc.exitValue() == 0) out.lineSequence().lastOrNull { it.isNotBlank() }?.trimEnd('\\r', '\\n') else null
    }

    private fun loadOrCreateAesKey(): SecretKeySpec {
        configDir.mkdirs()
        val keyBytes = if (keyFile.exists() && keyFile.length() == 32L) {
            keyFile.readBytes()
        } else {
            ByteArray(32).also {
                SecureRandom().nextBytes(it)
                keyFile.writeBytes(it)
                keyFile.setReadable(true, true)
                keyFile.setWritable(true, true)
            }
        }
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun encryptAesGcm(plain: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateAesKey(), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + encrypted)
    }

    private fun decryptAesGcm(b64: String): String {
        val combined = Base64.getDecoder().decode(b64)
        if (combined.size <= 12) return ""
        val iv = combined.copyOfRange(0, 12)
        val payload = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, loadOrCreateAesKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(payload), Charsets.UTF_8)
    }
}

class WindowsSettingsStore(
    val configDir: File = defaultConfigDir()
) {
    companion object {
        fun defaultConfigDir(): File {
            val appData = System.getenv("APPDATA")
            return if (!appData.isNullOrBlank()) {
                File(appData, "GodotAIAgent")
            } else {
                File(System.getProperty("user.home"), ".godot-ai-agent")
            }
        }
    }

    private val settingsFile = File(configDir, "settings.json")
    private val protector = WindowsSecretProtector(configDir)
    private val encryptedKeys = mutableMapOf<AiProviderType, String>()

    private val _state = MutableStateFlow(loadInitial())
    val state: StateFlow<WindowsAppSettings> = _state.asStateFlow()

    private fun loadInitial(): WindowsAppSettings {
        configDir.mkdirs()
        if (!settingsFile.exists()) return WindowsAppSettings()
        return runCatching {
            val json = JSONObject(settingsFile.readText(Charsets.UTF_8))
            val providersJson = json.optJSONObject("providers") ?: JSONObject()
            val configs = AiProviderType.entries.associateWith { p ->
                val pObj = providersJson.optJSONObject(p.name)
                val enc = pObj?.optString("encryptedKey", "").orEmpty()
                if (enc.isNotBlank()) encryptedKeys[p] = enc
                val plain = if (enc.isNotBlank()) protector.decrypt(enc) else ""
                ProviderConfig(
                    provider = p,
                    maskedKey = SecretUtils.maskSecret(plain),
                    hasKey = plain.isNotBlank(),
                    model = pObj?.optString("model", p.defaultModel)?.ifBlank { p.defaultModel } ?: p.defaultModel,
                    customBaseUrl = pObj?.optString("baseUrl", p.defaultBaseUrl)?.ifBlank { p.defaultBaseUrl } ?: p.defaultBaseUrl,
                    connectionStatus = pObj?.optString("connectionStatus", "Not tested") ?: "Not tested",
                    lastTestedAt = pObj?.optLong("lastTestedAt", 0L) ?: 0L
                )
            }
            WindowsAppSettings(
                aiMode = runCatching { AiMode.valueOf(json.optString("aiMode", AiMode.HYBRID.name)) }.getOrDefault(AiMode.HYBRID),
                selectedProvider = runCatching { AiProviderType.valueOf(json.optString("selectedProvider", AiProviderType.GEMINI.name)) }.getOrDefault(AiProviderType.GEMINI),
                providerConfigs = configs,
                floatingEnabled = json.optBoolean("floatingEnabled", true),
                floatingEdgeSnap = runCatching { FloatingEdgeSnap.valueOf(json.optString("floatingEdgeSnap", FloatingEdgeSnap.AUTO.name)) }.getOrDefault(FloatingEdgeSnap.AUTO),
                voiceEnabled = json.optBoolean("voiceEnabled", true),
                ttsEnabled = json.optBoolean("ttsEnabled", false),
                screenConsentGranted = json.optBoolean("screenConsentGranted", false),
                cloudContextConsentGranted = json.optBoolean("cloudContextConsentGranted", false),
                confirmBeforeExecute = json.optBoolean("confirmBeforeExecute", false),
                temperature = json.optDouble("temperature", 0.25).toFloat(),
                maxTokens = json.optInt("maxTokens", 4096),
                activeProjectId = json.optString("activeProjectId", "").ifBlank { null },
                godotExecutablePath = json.optString("godotExecutablePath", ""),
                localGgufPath = json.optString("localGgufPath", ""),
                localGgufSummary = json.optString("localGgufSummary", "No GGUF file imported")
            )
        }.getOrDefault(WindowsAppSettings())
    }

    @Synchronized
    fun update(transform: (WindowsAppSettings) -> WindowsAppSettings) {
        val next = transform(_state.value)
        _state.value = next
        save(next)
    }

    @Synchronized
    fun saveProviderConfig(
        provider: AiProviderType,
        newPlainApiKey: String?,
        model: String,
        baseUrl: String
    ) {
        if (newPlainApiKey != null) {
            if (newPlainApiKey.isBlank()) {
                encryptedKeys.remove(provider)
            } else {
                encryptedKeys[provider] = protector.encrypt(newPlainApiKey.trim())
            }
        }
        val currentPlain = getDecryptedApiKey(provider)
        update { current ->
            val updatedMap = current.providerConfigs.toMutableMap()
            updatedMap[provider] = ProviderConfig(
                provider = provider,
                maskedKey = SecretUtils.maskSecret(currentPlain),
                hasKey = currentPlain.isNotBlank(),
                model = model.ifBlank { provider.defaultModel },
                customBaseUrl = baseUrl.ifBlank { provider.defaultBaseUrl },
                connectionStatus = updatedMap[provider]?.connectionStatus ?: "Not tested",
                lastTestedAt = updatedMap[provider]?.lastTestedAt ?: 0L
            )
            current.copy(providerConfigs = updatedMap)
        }
    }

    @Synchronized
    fun updateConnectionStatus(provider: AiProviderType, status: String) {
        update { current ->
            val updatedMap = current.providerConfigs.toMutableMap()
            val old = updatedMap[provider] ?: return@update current
            updatedMap[provider] = old.copy(
                connectionStatus = status,
                lastTestedAt = System.currentTimeMillis()
            )
            current.copy(providerConfigs = updatedMap)
        }
    }

    fun getDecryptedApiKey(provider: AiProviderType): String {
        val enc = encryptedKeys[provider].orEmpty()
        return if (enc.isBlank()) "" else protector.decrypt(enc)
    }

    private fun save(s: WindowsAppSettings) {
        configDir.mkdirs()
        val providersObj = JSONObject()
        AiProviderType.entries.forEach { p ->
            val cfg = s.providerConfigs[p]
            val pObj = JSONObject().apply {
                put("encryptedKey", encryptedKeys[p].orEmpty())
                put("model", cfg?.model ?: p.defaultModel)
                put("baseUrl", cfg?.customBaseUrl ?: p.defaultBaseUrl)
                put("connectionStatus", cfg?.connectionStatus ?: "Not tested")
                put("lastTestedAt", cfg?.lastTestedAt ?: 0L)
            }
            providersObj.put(p.name, pObj)
        }
        val root = JSONObject().apply {
            put("aiMode", s.aiMode.name)
            put("selectedProvider", s.selectedProvider.name)
            put("providers", providersObj)
            put("floatingEnabled", s.floatingEnabled)
            put("floatingEdgeSnap", s.floatingEdgeSnap.name)
            put("voiceEnabled", s.voiceEnabled)
            put("ttsEnabled", s.ttsEnabled)
            put("screenConsentGranted", s.screenConsentGranted)
            put("cloudContextConsentGranted", s.cloudContextConsentGranted)
            put("confirmBeforeExecute", s.confirmBeforeExecute)
            put("temperature", s.temperature.toDouble())
            put("maxTokens", s.maxTokens)
            put("activeProjectId", s.activeProjectId.orEmpty())
            put("godotExecutablePath", s.godotExecutablePath)
            put("localGgufPath", s.localGgufPath)
            put("localGgufSummary", s.localGgufSummary)
        }
        settingsFile.writeText(root.toString(2), Charsets.UTF_8)
    }
}

class WindowsProjectRegistry(
    private val configDir: File = WindowsSettingsStore.defaultConfigDir(),
    private val defaultProjectsDir: File = File(System.getProperty("user.home"), "Documents/GodotAIAgentProjects")
) {
    private val registryFile = File(configDir, "projects.json")
    val backupManager = FileBackupManager(File(configDir, "backups"))

    private val _projects = MutableStateFlow(loadProjects())
    val projects: StateFlow<List<WindowsProjectEntry>> = _projects.asStateFlow()

    private fun loadProjects(): List<WindowsProjectEntry> {
        configDir.mkdirs()
        if (!registryFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(registryFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val path = o.getString("rootPath")
                    if (File(path, "project.godot").exists()) {
                        add(
                            WindowsProjectEntry(
                                id = o.getString("id"),
                                name = o.getString("name"),
                                rootPath = path,
                                godotVersion = o.optString("godotVersion", "Godot 4.3"),
                                mainScene = o.optString("mainScene", "res://scenes/main.tscn"),
                                lastValidationSummary = o.optString("lastValidationSummary", "Ready"),
                                errorCount = o.optInt("errorCount", 0),
                                warningCount = o.optInt("warningCount", 0)
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveProjects(list: List<WindowsProjectEntry>) {
        configDir.mkdirs()
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("rootPath", p.rootPath)
                    put("godotVersion", p.godotVersion)
                    put("mainScene", p.mainScene)
                    put("lastValidationSummary", p.lastValidationSummary)
                    put("errorCount", p.errorCount)
                    put("warningCount", p.warningCount)
                }
            )
        }
        registryFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun getBackend(project: WindowsProjectEntry): InternalProjectBackend =
        InternalProjectBackend(File(project.rootPath))

    suspend fun createProject(
        name: String,
        template: GodotTemplateType,
        parentDir: File = defaultProjectsDir
    ): Result<WindowsProjectEntry> = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifBlank { "NeonPlatformer" }
        val safeDirName = cleanName.replace(Regex("[^A-Za-z0-9_ -]"), "_").replace(" ", "_")
        val projectDir = File(parentDir, safeDirName)
        if (!projectDir.exists() && !projectDir.mkdirs()) {
            return@withContext Result.failure(IllegalStateException("Could not create ${projectDir.absolutePath}"))
        }
        val backend = InternalProjectBackend(projectDir)
        GodotTemplates.populateTemplateProject(backend, cleanName, template)
        val report = GodotProjectValidator.validate(backend)
        val meta = GodotProjectParser.parse(backend.readText("project.godot").orEmpty())
        val entry = WindowsProjectEntry(
            id = "winprj_${UUID.randomUUID().toString().take(8)}",
            name = meta.projectName,
            rootPath = projectDir.absolutePath,
            godotVersion = meta.detectedGodotVersion,
            mainScene = meta.mainScene,
            lastValidationSummary = report.statusLabel,
            errorCount = report.errorCount,
            warningCount = report.warningCount
        )
        upsertProject(entry)
        Result.success(entry)
    }

    suspend fun openProjectFolder(folder: File): Result<WindowsProjectEntry> = withContext(Dispatchers.IO) {
        val manifest = File(folder, "project.godot")
        if (!manifest.exists()) {
            return@withContext Result.failure(IllegalArgumentException("No project.godot found in ${folder.absolutePath}"))
        }
        val backend = InternalProjectBackend(folder)
        val meta = GodotProjectParser.parse(manifest.readText(Charsets.UTF_8))
        val report = GodotProjectValidator.validate(backend)
        val existing = _projects.value.firstOrNull { File(it.rootPath).canonicalPath == folder.canonicalPath }
        val entry = WindowsProjectEntry(
            id = existing?.id ?: "winprj_${UUID.randomUUID().toString().take(8)}",
            name = meta.projectName,
            rootPath = folder.absolutePath,
            godotVersion = meta.detectedGodotVersion,
            mainScene = meta.mainScene,
            lastValidationSummary = report.statusLabel,
            errorCount = report.errorCount,
            warningCount = report.warningCount
        )
        upsertProject(entry)
        Result.success(entry)
    }

    suspend fun ensureStarterProjectIfEmpty(): WindowsProjectEntry {
        val existing = _projects.value.firstOrNull()
        if (existing != null) return existing
        val starterFolder = File(defaultProjectsDir, "NeonPlatformer")
        if (File(starterFolder, "project.godot").exists()) {
            openProjectFolder(starterFolder).onSuccess { return it }
        }
        return createProject("NeonPlatformer", GodotTemplateType.PLATFORMER_2D).getOrThrow()
    }

    suspend fun validateProject(project: WindowsProjectEntry): ProjectValidationReport {
        val report = GodotProjectValidator.validate(getBackend(project))
        upsertProject(
            project.copy(
                lastValidationSummary = report.statusLabel,
                errorCount = report.errorCount,
                warningCount = report.warningCount
            )
        )
        return report
    }

    @Synchronized
    private fun upsertProject(entry: WindowsProjectEntry) {
        val updated = (_projects.value.filterNot { it.id == entry.id } + entry)
            .sortedBy { it.name.lowercase() }
        _projects.value = updated
        saveProjects(updated)
    }

    fun detectGodotExecutables(): List<String> {
        val candidates = linkedSetOf<String>()
        val programFiles = System.getenv("ProgramFiles").orEmpty()
        val programFiles86 = System.getenv("ProgramFiles(x86)").orEmpty()
        val localAppData = System.getenv("LOCALAPPDATA").orEmpty()
        val userHome = System.getProperty("user.home").orEmpty()

        val searchDirs = listOfNotNull(
            programFiles.takeIf { it.isNotBlank() }?.let { File(it, "Godot") },
            programFiles86.takeIf { it.isNotBlank() }?.let { File(it, "Steam/steamapps/common/Godot Engine") },
            localAppData.takeIf { it.isNotBlank() }?.let { File(it, "Programs/Godot") },
            File(userHome, "scoop/shims"),
            File(userHome, "Downloads")
        )
        for (dir in searchDirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            dir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.lowercase().contains("godot") && f.name.lowercase().endsWith(".exe")) {
                    candidates.add(f.absolutePath)
                }
            }
        }
        val pathEnv = System.getenv("PATH").orEmpty()
        pathEnv.split(File.pathSeparatorChar).forEach { entry ->
            val f = File(entry, "godot.exe")
            if (f.exists() && f.isFile) candidates.add(f.absolutePath)
            val f4 = File(entry, "godot4.exe")
            if (f4.exists() && f4.isFile) candidates.add(f4.absolutePath)
        }
        return candidates.toList()
    }

    fun launchGodotEditor(executablePath: String, projectDir: File): Result<Process> {
        val exe = File(executablePath)
        if (!exe.exists() || !exe.isFile) {
            return Result.failure(IllegalArgumentException("Godot executable not found: $executablePath"))
        }
        return runCatching {
            ProcessBuilder(exe.absolutePath, "--path", projectDir.absolutePath, "--editor").start()
        }
    }
}
