package com.example.godotaiagent.godotintegration

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class GodotFileEntry(
    val relativePath: String, // e.g. "scenes/player.tscn"
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
) {
    val resPath: String get() = "res://$relativePath"
}

interface ProjectFileBackend {
    suspend fun listAllFiles(): List<GodotFileEntry>
    suspend fun exists(relativePath: String): Boolean
    suspend fun readText(relativePath: String): String?
    suspend fun writeText(relativePath: String, content: String): Boolean
    suspend fun deleteFile(relativePath: String): Boolean
}

class InternalProjectBackend(private val rootDir: File) : ProjectFileBackend {

    init {
        if (!rootDir.exists()) rootDir.mkdirs()
    }

    override suspend fun listAllFiles(): List<GodotFileEntry> = withContext(Dispatchers.IO) {
        if (!rootDir.exists()) return@withContext emptyList()
        val result = mutableListOf<GodotFileEntry>()
        fun walk(dir: File, prefix: String) {
            val children = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return
            for (child in children) {
                if (child.name == ".godot" || child.name == ".git") continue
                val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                result.add(
                    GodotFileEntry(
                        relativePath = rel,
                        name = child.name,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isFile) child.length() else 0L
                    )
                )
                if (child.isDirectory) {
                    walk(child, rel)
                }
            }
        }
        walk(rootDir, "")
        result
    }

    override suspend fun exists(relativePath: String): Boolean = withContext(Dispatchers.IO) {
        val clean = sanitizeRelativePath(relativePath) ?: return@withContext false
        File(rootDir, clean).exists()
    }

    override suspend fun readText(relativePath: String): String? = withContext(Dispatchers.IO) {
        val clean = sanitizeRelativePath(relativePath) ?: return@withContext null
        val target = File(rootDir, clean)
        if (!target.exists() || !target.isFile) return@withContext null
        runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
    }

    override suspend fun writeText(relativePath: String, content: String): Boolean =
        withContext(Dispatchers.IO) {
            val clean = sanitizeRelativePath(relativePath) ?: return@withContext false
            val target = File(rootDir, clean)
            target.parentFile?.mkdirs()
            runCatching {
                target.writeText(content, Charsets.UTF_8)
                true
            }.getOrDefault(false)
        }

    override suspend fun deleteFile(relativePath: String): Boolean = withContext(Dispatchers.IO) {
        val clean = sanitizeRelativePath(relativePath) ?: return@withContext false
        val target = File(rootDir, clean)
        if (!target.exists()) return@withContext false
        target.delete()
    }
}

fun sanitizeRelativePath(raw: String): String? {
    val trimmed = raw.trim()
        .removePrefix("res://")
        .trimStart('/')
    if (trimmed.isEmpty()) return null
    val segments = trimmed.split('/')
    if (segments.any { it.isBlank() || it == "." || it == ".." }) return null
    return segments.joinToString("/")
}
