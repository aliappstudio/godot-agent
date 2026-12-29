package com.example.godotaiagent.screenagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

data class ScreenUiElement(
    val text: String,
    val contentDescription: String,
    val viewId: String,
    val className: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val editable: Boolean
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val label: String get() = text.ifBlank { contentDescription }.ifBlank { viewId.substringAfterLast('/') }
}

data class ScreenSnapshot(
    val activePackage: String,
    val elements: List<ScreenUiElement>,
    val screenshotBase64Jpeg: String? = null,
    val timestamp: Long = System.currentTimeMillis()
) {
    fun toCompactPromptText(maxItems: Int = 35): String {
        val sb = StringBuilder()
        sb.append("Foreground package: ").append(activePackage.ifBlank { "unknown" }).append("\n")
        if (elements.isEmpty()) {
            sb.append("No native Android Accessibility nodes exposed (e.g., Vulkan/GLES canvas such as Godot Editor viewport; use screenshot vision + coordinates).\n")
        } else {
            sb.append("Visible UI elements:\n")
            elements.take(maxItems).forEachIndexed { idx, el ->
                val flags = buildList {
                    if (el.clickable) add("clickable")
                    if (el.editable) add("editable")
                }.joinToString(",")
                sb.append("[$idx] \"${el.label}\" (${el.className.substringAfterLast('.')}) center=(${el.centerX.toInt()},${el.centerY.toInt()}) bounds=[${el.left},${el.top},${el.right},${el.bottom}] ${if (flags.isNotEmpty()) "[$flags]" else ""}\n")
            }
        }
        return sb.toString()
    }
}

class GodotScreenAgentService : AccessibilityService() {

    companion object {
        private val _instance = MutableStateFlow<GodotScreenAgentService?>(null)
        val instance: StateFlow<GodotScreenAgentService?> = _instance.asStateFlow()

        private val _activePackage = MutableStateFlow("")
        val activePackage: StateFlow<String> = _activePackage.asStateFlow()

        fun isServiceEnabledInSettings(context: Context): Boolean {
            if (_instance.value != null) return true
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val colonSplitter = TextUtils.SimpleStringSplitter(':')
            colonSplitter.setString(enabled)
            val targetName = "${context.packageName}/${GodotScreenAgentService::class.java.name}"
            val shortName = "${context.packageName}/.godotaiagent.screenagent.GodotScreenAgentService"
            while (colonSplitter.hasNext()) {
                val component = colonSplitter.next()
                if (component.equals(targetName, ignoreCase = true) ||
                    component.equals(shortName, ignoreCase = true)
                ) {
                    return true
                }
            }
            return false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _instance.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank() && pkg != packageName) {
            _activePackage.value = pkg
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (_instance.value === this) {
            _instance.value = null
        }
        super.onDestroy()
    }

    fun inspectScreenTree(): ScreenSnapshot {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString() ?: _activePackage.value
        val items = mutableListOf<ScreenUiElement>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 18 || items.size >= 80) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName.orEmpty()
            val cls = node.className?.toString().orEmpty()
            if (rect.width() > 0 && rect.height() > 0 &&
                (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable)
            ) {
                items.add(
                    ScreenUiElement(
                        text = text.take(80),
                        contentDescription = desc.take(80),
                        viewId = viewId,
                        className = cls,
                        left = rect.left,
                        top = rect.top,
                        right = rect.right,
                        bottom = rect.bottom,
                        clickable = node.isClickable,
                        editable = node.isEditable
                    )
                )
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                walk(child, depth + 1)
                @Suppress("DEPRECATION")
                child?.recycle()
            }
        }

        if (root != null) {
            walk(root, 0)
        }
        return ScreenSnapshot(
            activePackage = pkg,
            elements = items
        )
    }

    suspend fun captureScreenSnapshotWithImage(): ScreenSnapshot = withContext(Dispatchers.Main) {
        val tree = inspectScreenTree()
        val imgB64 = captureScreenBase64()
            ?: MediaProjectionHolder.captureLatestBase64()
        tree.copy(screenshotBase64Jpeg = imgB64)
    }

    suspend fun captureScreenBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBitmap = Bitmap.wrapHardwareBuffer(
                            screenshot.hardwareBuffer,
                            screenshot.colorSpace
                        )
                        screenshot.hardwareBuffer.close()
                        if (hwBitmap == null) {
                            if (cont.isActive) cont.resume(null)
                            return
                        }
                        val swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                        hwBitmap.recycle()
                        val b64 = compressBitmapToBase64Jpeg(swBitmap)
                        swBitmap.recycle()
                        if (cont.isActive) cont.resume(b64)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            )
        }
    }

    suspend fun tapAt(x: Float, y: Float): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!ok && cont.isActive) cont.resume(false)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 360L): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 1200L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!ok && cont.isActive) cont.resume(false)
        }

    suspend fun tapElementMatching(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val found = findNodeByQuery(root, query.lowercase())
        if (found != null) {
            val clicked = if (found.isClickable) {
                found.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } else {
                false
            }
            if (clicked) {
                @Suppress("DEPRECATION")
                found.recycle()
                return true
            }
            val rect = Rect()
            found.getBoundsInScreen(rect)
            @Suppress("DEPRECATION")
            found.recycle()
            if (rect.width() > 0 && rect.height() > 0) {
                return tapAt(rect.centerX().toFloat(), rect.centerY().toFloat())
            }
        }
        return false
    }

    fun setTextOnFocusedOrMatching(query: String?, text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = if (!query.isNullOrBlank()) {
            findNodeByQuery(root, query.lowercase())
        } else {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } ?: return false

        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        @Suppress("DEPRECATION")
        target.recycle()
        return ok
    }

    private fun findNodeByQuery(node: AccessibilityNodeInfo?, q: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        if (text.contains(q) || desc.contains(q) || id.contains(q)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findNodeByQuery(child, q)
            if (match != null) {
                if (match !== child) {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
                return match
            }
            @Suppress("DEPRECATION")
            child.recycle()
        }
        return null
    }
}

fun compressBitmapToBase64Jpeg(bitmap: Bitmap, maxDim: Int = 720): String {
    val scale = minOf(
        maxDim.toFloat() / bitmap.width.coerceAtLeast(1),
        maxDim.toFloat() / bitmap.height.coerceAtLeast(1),
        1f
    )
    val scaled = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    } else {
        bitmap
    }
    val baos = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
    if (scaled !== bitmap) scaled.recycle()
    return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
}
