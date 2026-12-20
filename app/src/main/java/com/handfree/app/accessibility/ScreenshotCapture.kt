package com.handfree.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.handfree.app.agent.ScreenImage
import com.handfree.app.agent.ScreenSnapshot
import com.handfree.app.session.SessionStore
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

@Suppress("DEPRECATION")
class ScreenshotCapture(
    private val service: AccessibilityService,
    private val observe: () -> ScreenSnapshot,
    private val setOverlayVisible: (Boolean) -> Unit,
) {
    suspend fun capture(expected: ScreenSnapshot): ScreenImage {
        if (Build.VERSION.SDK_INT < 30) throw IllegalStateException("Screenshot vision-এর জন্য Android 11 বা নতুন সংস্করণ লাগবে। UI-এর লেখা দিয়ে কাজ করা যাবে।")
        check(SessionStore.state.value.active) { "সেশন থেমেছে।" }
        check(!service.getSystemService(KeyguardManager::class.java).isKeyguardLocked) { "ফোন আনলক করুন।" }
        check(expected.packageName !in setOf(service.packageName, "unavailable", "locked")) { "এই স্ক্রিনের ছবি নেওয়া হবে না। অন্য অ্যাপ খুলুন।" }
        val before = observe()
        check(before.sameScreenAs(expected)) { "স্ক্রিন বদলেছে। আবার পর্যবেক্ষণ করুন।" }
        val masks = passwordRegions()
        setOverlayVisible(false)
        try {
            delay(100) // Allow the accessibility overlay to leave the composed display.
            val bitmap = screenshot()
            try {
                check(SessionStore.state.value.active && observe().sameScreenAs(expected)) { "ছবি নেওয়ার সময় স্ক্রিন বদলেছে। আবার দেখুন।" }
                return withContext(Dispatchers.Default) {
                    val paint = Paint().apply { color = Color.BLACK }
                    val canvas = Canvas(bitmap)
                    masks.forEach { canvas.drawRect(it, paint) }
                    val scale = (1440f / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
                    val resized = if (scale < 1f) Bitmap.createScaledBitmap(bitmap,
                        (bitmap.width * scale).roundToInt(), (bitmap.height * scale).roundToInt(), true) else bitmap
                    try {
                        val bytes = ByteArrayOutputStream().use { output -> resized.compress(Bitmap.CompressFormat.PNG, 100, output); output.toByteArray() }
                        ScreenImage(Base64.encodeToString(bytes, Base64.NO_WRAP), width = resized.width, height = resized.height)
                    } finally { if (resized !== bitmap) resized.recycle() }
                }
            } finally { bitmap.recycle() }
        } finally { setOverlayVisible(true) }
    }

    /** Scan separately from the truncated model UI tree so late password fields are masked too. */
    private fun passwordRegions(): List<Rect> {
        val regions = mutableListOf<Rect>()
        var visited = 0
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            check(++visited <= 6000 && depth <= 60) { "স্ক্রিনের গোপন ফিল্ড যাচাই করা যায়নি। এই স্ক্রিনে শুধু UI tree ব্যবহার করুন।" }
            if (node.isPassword) {
                regions += Rect().also(node::getBoundsInScreen).apply { inset(-8, -8) }
                return
            }
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                try { walk(child, depth + 1) } finally { child.recycle() }
            }
        }
        val windows = service.windows.filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
        check(windows.isNotEmpty()) { "স্ক্রিনের উইন্ডো যাচাই করা যায়নি। আবার দেখুন।" }
        windows.forEach { window ->
            val root = window.root ?: return@forEach
            try {
                check(root.packageName?.toString() != service.packageName) { "Hand Free-এর নিজস্ব স্ক্রিনের ছবি পাঠানো হবে না।" }
                walk(root, 0)
            } finally { root.recycle() }
        }
        return regions
    }

    @RequiresApi(30)
    private suspend fun screenshot(): Bitmap = suspendCancellableCoroutine { continuation ->
        service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                val buffer = screenshot.hardwareBuffer
                try {
                    val wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        ?: throw IllegalStateException("Screenshot পড়া যায়নি।")
                    val bitmap = try { wrapped.copy(Bitmap.Config.ARGB_8888, true) } finally { wrapped.recycle() }
                        ?: throw IllegalStateException("Screenshot পড়া যায়নি।")
                    continuation.resume(bitmap) { _, image, _ -> image.recycle() }
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Screenshot পড়া যায়নি। UI tree দিয়ে চেষ্টা করুন।"))
                } finally { buffer.close() }
            }
            override fun onFailure(errorCode: Int) {
                if (continuation.isActive) continuation.resumeWithException(IllegalStateException(
                    "এই স্ক্রিনের screenshot Android দেয়নি। সুরক্ষিত স্ক্রিন হতে পারে; UI tree দিয়ে কাজ করুন অথবা অন্য স্ক্রিনে যান।"))
            }
        })
    }
}
