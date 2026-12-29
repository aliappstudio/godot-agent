package com.example.godotaiagent.godotintegration

import android.content.Context
import java.io.File

class GodotBackupManager(context: Context) : FileBackupManager(
    File(context.filesDir, "project_backups").apply { mkdirs() }
)
