package com.example.godotaiagent.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val rootUri: String,
    val storageType: String, // "INTERNAL" or "SAF"
    val godotVersion: String,
    val mainScene: String,
    val templateType: String,
    val lastOpenedAt: Long,
    val createdAt: Long,
    val lastValidationSummary: String = "Not validated yet",
    val errorCount: Int = 0,
    val warningCount: Int = 0
)

@Entity(tableName = "task_history")
data class TaskHistoryEntity(
    @PrimaryKey val id: String,
    val projectId: String?,
    val projectName: String,
    val userCommand: String,
    val providerUsed: String,
    val aiMode: String,
    val status: String, // PLANNED, IN_PROGRESS, WAITING_APPROVAL, COMPLETED, PARTIALLY_COMPLETED, FAILED
    val verificationStatus: String, // NOT_RUN, STATIC_PASSED, STATIC_WARNINGS, STATIC_FAILED
    val planSummary: String,
    val requiredFiles: String,
    val modifiedFiles: String,
    val codePreview: String,
    val resultSummary: String,
    val errorDetails: String = "",
    val backupId: String? = null,
    val isRestored: Boolean = false,
    val createdAt: Long,
    val completedAt: Long? = null
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val projectId: String?,
    val role: String, // USER, AGENT, SYSTEM
    val content: String,
    val taskId: String? = null,
    val providerLabel: String? = null,
    val codeSnippet: String? = null,
    val codeFilePath: String? = null,
    val verificationBadge: String? = null,
    val requiresApproval: Boolean = false,
    val approvalResolved: Boolean = false,
    val timestamp: Long
)

@Entity(tableName = "local_models")
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val uriString: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val format: String, // GGUF, TFLITE, TASK, UNKNOWN
    val architecture: String,
    val quantization: String,
    val estimatedRamMb: Long,
    val compatibilityStatus: String, // RUNTIME_UNAVAILABLE, MEMORY_WARNING, UNSUPPORTED
    val statusNote: String,
    val isLoaded: Boolean = false,
    val importedAt: Long
)
