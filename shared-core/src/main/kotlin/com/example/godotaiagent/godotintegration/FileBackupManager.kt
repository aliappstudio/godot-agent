package com.example.godotaiagent.godotintegration

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class BackupEntry(
    val relativePath: String,
    val existedBefore: Boolean,
    val backupFileName: String?
)

open class FileBackupManager(private val backupRoot: File) {

    init {
        backupRoot.mkdirs()
    }

    suspend fun createSnapshot(
        backend: ProjectFileBackend,
        targetPaths: List<String>
    ): String = withContext(Dispatchers.IO) {
        backupRoot.mkdirs()
        val backupId = "bkp_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val dir = File(backupRoot, backupId).apply { mkdirs() }
        val manifest = JSONArray()

        targetPaths.distinct().forEachIndexed { idx, relPath ->
            val clean = sanitizeRelativePath(relPath) ?: return@forEachIndexed
            val previous = backend.readText(clean)
            val entryObj = JSONObject()
            entryObj.put("relativePath", clean)
            if (previous != null) {
                val bkpFileName = "file_$idx.bak"
                File(dir, bkpFileName).writeText(previous, Charsets.UTF_8)
                entryObj.put("existedBefore", true)
                entryObj.put("backupFileName", bkpFileName)
            } else {
                entryObj.put("existedBefore", false)
                entryObj.put("backupFileName", JSONObject.NULL)
            }
            manifest.put(entryObj)
        }

        File(dir, "manifest.json").writeText(manifest.toString(2), Charsets.UTF_8)
        backupId
    }

    suspend fun restoreSnapshot(
        backupId: String,
        backend: ProjectFileBackend
    ): Result<Int> = withContext(Dispatchers.IO) {
        val dir = File(backupRoot, backupId)
        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.exists()) {
            return@withContext Result.failure(IllegalStateException("Backup snapshot '$backupId' not found."))
        }
        val arr = JSONArray(manifestFile.readText(Charsets.UTF_8))
        var restoredCount = 0
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val relPath = obj.getString("relativePath")
            val existedBefore = obj.getBoolean("existedBefore")
            if (existedBefore) {
                val bkpName = obj.getString("backupFileName")
                val bkpContent = File(dir, bkpName).readText(Charsets.UTF_8)
                if (backend.writeText(relPath, bkpContent)) {
                    restoredCount++
                }
            } else {
                if (backend.deleteFile(relPath)) {
                    restoredCount++
                }
            }
        }
        Result.success(restoredCount)
    }

    suspend fun clearAllBackups() = withContext(Dispatchers.IO) {
        backupRoot.deleteRecursively()
        backupRoot.mkdirs()
    }
}
