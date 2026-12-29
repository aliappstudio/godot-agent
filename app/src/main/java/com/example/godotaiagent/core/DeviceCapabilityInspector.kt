package com.example.godotaiagent.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.SpeechRecognizer

data class DeviceCapabilities(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val cpuCores: Int,
    val primaryAbi: String,
    val androidVersion: String,
    val apiLevel: Int,
    val speechRecognitionAvailable: Boolean,
    val installedGodotPackage: String?,
    val installedGodotLabel: String?
)

class DeviceCapabilityInspector(private val context: Context) {

    private val knownGodotPackages = listOf(
        "org.godotengine.editor.v4" to "Godot 4 Editor",
        "org.godotengine.godot4" to "Godot 4",
        "org.godotengine.editor.v3" to "Godot 3 Editor",
        "org.godotengine.godot" to "Godot Engine"
    )

    fun inspect(): DeviceCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(0L)
        val availMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)
        val cores = Runtime.getRuntime().availableProcessors()
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        val speechAvailable = SpeechRecognizer.isRecognitionAvailable(context)

        val pm = context.packageManager
        var foundPkg: String? = null
        var foundLabel: String? = null
        for ((pkg, label) in knownGodotPackages) {
            if (isPackageInstalled(pm, pkg)) {
                foundPkg = pkg
                foundLabel = label
                break
            }
        }

        return DeviceCapabilities(
            totalRamMb = totalMb,
            availableRamMb = availMb,
            cpuCores = cores,
            primaryAbi = abi,
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            apiLevel = Build.VERSION.SDK_INT,
            speechRecognitionAvailable = speechAvailable,
            installedGodotPackage = foundPkg,
            installedGodotLabel = foundLabel
        )
    }

    fun launchGodotEditor(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }

    private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
