package com.handfree.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.handfree.app.agent.NumberedControls
import com.handfree.app.agent.ScreenNode
import com.handfree.app.agent.ScreenSnapshot

/** A visual hint only. Taps are resolved against a fresh tree through the normal action policy. */
class NumberOverlay(private val service: AccessibilityService) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private var layer: View? = null
    private var controls: NumberedControls? = null
    private val visibleNumbers = mutableSetOf<Int>()

    fun show(screen: ScreenSnapshot): String? {
        clear()
        val map = NumberedControls.create(screen, SystemClock.elapsedRealtime()) ?: return null
        val view = object : View(service) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 58, 140) }
            private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                color = Color.WHITE
                textSize = resources.displayMetrics.density * 13
                isFakeBoldText = true
            }
            private val position = IntArray(2)
            override fun onDraw(canvas: Canvas) {
                if (layer !== this) return
                visibleNumbers.clear()
                getLocationOnScreen(position)
                val radius = resources.displayMetrics.density * 12
                if (width < radius * 2 || height < radius * 2) return
                val placed = mutableListOf<Pair<Float, Float>>()
                map.buttons.forEachIndexed { index, node ->
                    val b = node.bounds
                    val left = (b.left - position[0]).coerceAtLeast(0)
                    val right = (b.right - position[0]).coerceAtMost(width)
                    val top = (b.top - position[1]).coerceAtLeast(0)
                    val bottom = (b.bottom - position[1]).coerceAtMost(height)
                    if (right <= left || bottom <= top) return@forEachIndexed
                    // Never shift a badge down into an unrelated row to fit a crowded control.
                    val y = minOf(top + radius, (top + bottom) / 2f).coerceIn(radius, height - radius)
                    if (y < top || y >= bottom) return@forEachIndexed
                    val x = listOf(left + radius, right - radius, (left + right) / 2f).firstOrNull { candidate ->
                        candidate in radius..(width - radius) && candidate >= left && candidate < right &&
                            placed.none { kotlin.math.abs(candidate - it.first) < 2 * radius && kotlin.math.abs(y - it.second) < 2 * radius }
                    } ?: return@forEachIndexed
                    placed += x to y
                    visibleNumbers += index + 1
                    canvas.drawCircle(x, y, radius + 2, ink)
                    canvas.drawCircle(x, y, radius, fill)
                    canvas.drawText((index + 1).toString(), x, y - (ink.ascent() + ink.descent()) / 2, ink)
                }
            }
        }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        if (runCatching { manager.addView(view, params) }.isFailure) return null
        controls = map
        layer = view
        view.postDelayed({ if (layer === view) clear() }, NumberedControls.LIFETIME)
        return map.describe()
    }

    fun take(number: Int, screen: ScreenSnapshot): ScreenNode? {
        val node = if (number in visibleNumbers) controls?.resolve(number, screen, SystemClock.elapsedRealtime()) else null
        clear()
        return node
    }

    fun hideIfChanged(current: ScreenSnapshot) {
        if (controls?.screen?.sameCompleteScreenAs(current) == false) clear()
    }

    fun clear() {
        visibleNumbers.clear()
        controls = null
        layer?.let { runCatching { manager.removeView(it) } }
        layer = null
    }
}
