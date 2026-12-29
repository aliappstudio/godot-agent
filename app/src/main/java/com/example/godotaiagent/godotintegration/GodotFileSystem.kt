package com.example.godotaiagent.godotintegration

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android SAF (Storage Access Framework) ProjectFileBackend.
 * Core models, InternalProjectBackend, and path sanitization live in :shared-core.
 */
class SafProjectBackend(
    private val context: Context,
    private val treeUri: Uri
) : ProjectFileBackend {

    private fun rootDoc(): DocumentFile? = DocumentFile.fromTreeUri(context, treeUri)

    private fun findDoc(relativePath: String): DocumentFile? {
        val clean = sanitizeRelativePath(relativePath) ?: return null
        var current = rootDoc() ?: return null
        val parts = clean.split('/').filter { it.isNotBlank() }
        for (part in parts) {
            current = current.findFile(part) ?: return null
        }
        return current
    }

    private fun getOrCreateFile(relativePath: String): DocumentFile? {
        val clean = sanitizeRelativePath(relativePath) ?: return null
        var current = rootDoc() ?: return null
        val parts = clean.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        for (i in 0 until parts.size - 1) {
            val dirName = parts[i]
            val existingDir = current.findFile(dirName)
            current = if (existingDir != null && existingDir.isDirectory) {
                existingDir
            } else {
                current.createDirectory(dirName) ?: return null
            }
        }
        val fileName = parts.last()
        val existing = current.findFile(fileName)
        if (existing != null && existing.isFile) return existing
        val mime = when {
            fileName.endsWith(".gd") || fileName.endsWith(".tscn") ||
                fileName.endsWith(".tres") || fileName.endsWith(".godot") ||
                fileName.endsWith(".cfg") -> "text/plain"
            else -> "application/octet-stream"
        }
        return current.createFile(mime, fileName)
    }

    override suspend fun listAllFiles(): List<GodotFileEntry> = withContext(Dispatchers.IO) {
        val root = rootDoc() ?: return@withContext emptyList()
        val result = mutableListOf<GodotFileEntry>()
        fun walk(dir: DocumentFile, prefix: String) {
            val children = dir.listFiles().sortedBy { (it.name ?: "").lowercase() }
            for (child in children) {
                val name = child.name ?: continue
                if (name == ".godot" || name == ".git") continue
                val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                result.add(
                    GodotFileEntry(
                        relativePath = rel,
                        name = name,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isFile) child.length() else 0L
                    )
                )
                if (child.isDirectory) {
                    walk(child, rel)
                }
            }
        }
        walk(root, "")
        result
    }

    override suspend fun exists(relativePath: String): Boolean = withContext(Dispatchers.IO) {
        findDoc(relativePath)?.exists() == true
    }

    override suspend fun readText(relativePath: String): String? = withContext(Dispatchers.IO) {
        val doc = findDoc(relativePath) ?: return@withContext null
        if (!doc.isFile) return@withContext null
        runCatching {
            context.contentResolver.openInputStream(doc.uri)?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
        }.getOrNull()
    }

    override suspend fun writeText(relativePath: String, content: String): Boolean =
        withContext(Dispatchers.IO) {
            val doc = getOrCreateFile(relativePath) ?: return@withContext false
            runCatching {
                context.contentResolver.openOutputStream(doc.uri, "wt")?.bufferedWriter(Charsets.UTF_8)
                    ?.use { it.write(content) } ?: return@runCatching false
                true
            }.getOrDefault(false)
        }

    override suspend fun deleteFile(relativePath: String): Boolean = withContext(Dispatchers.IO) {
        findDoc(relativePath)?.delete() == true
    }
}
