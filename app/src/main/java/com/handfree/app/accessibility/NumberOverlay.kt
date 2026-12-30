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
import com.handfree.app.agent.TargetGrid

/** A visual hint only. Taps are resolved against a fresh tree through the normal action policy. */
class NumberOverlay(private val service: AccessibilityService) {
    private val manager = service.getSystemService(WindowManager::class.java)
    private var layer: View? = null
    private var controls: NumberedControls? = null
    private var gridMap: TargetGrid? = null
    private var gridDrawn = false
    private var shownUptime = 0L

    // Android can deliver an event from the previous window after the layer is attached.
    // AccessibilityEvent.eventTime is uptime, whereas the 15-second lifetime uses elapsed time.
    fun affectedBy(eventTime: Long) = layer != null && (eventTime <= 0 || eventTime >= shownUptime)

    fun grid(map: TargetGrid): Boolean {
        clear()
        val view = object : View(service) {
            private val origin = IntArray(2)
            private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                textSize = 14f * resources.displayMetrics.density
                strokeWidth = 2f
            }
            override fun onDraw(canvas: Canvas) {
                if (layer !== this) return
                getLocationOnScreen(origin)
                canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
                for (index in 1..9) {
                    val cell = map.cell(index)!!
                    ink.style = Paint.Style.STROKE
                    ink.color = Color.rgb(33, 110, 206)
                    canvas.drawRect(cell.left.toFloat(), cell.top.toFloat(), cell.right.toFloat(), cell.bottom.toFloat(), ink)
                    ink.style = Paint.Style.FILL
                    val x = (cell.left + cell.right) / 2f
                    val y = (cell.top + cell.bottom) / 2f
                    ink.color = Color.argb(180, 17, 40, 96)
                    canvas.drawCircle(x, y, minOf(ink.textSize, (cell.right - cell.left) * .42f), ink)
                    ink.color = Color.WHITE
                    canvas.drawText(index.toString(), x, y - (ink.ascent() + ink.descent()) / 2, ink)
                }
                gridDrawn = true
            }
        }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        val params = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT)
        shownUptime = SystemClock.uptimeMillis()
        layer = view
        if (runCatching { manager.addView(view, params) }.isFailure) { clear(); return false }
        gridMap = map
        view.postInvalidateOnAnimation()
        view.postDelayed({ if (layer === view) clear() }, NumberedControls.LIFETIME)
        return true
    }

    fun matches(map: TargetGrid) = gridMap === map && gridDrawn
    fun gridVisible(visible: Boolean) {
        if (gridMap != null) layer?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }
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
        shownUptime = SystemClock.uptimeMillis()
        controls = map
        layer = view
        if (runCatching { manager.addView(view, params) }.isFailure) { clear(); return null }
        view.postInvalidateOnAnimation()
        view.postDelayed({ if (layer === view) clear() }, NumberedControls.LIFETIME)
        return map.describe()
    }

    fun take(number: Int, screen: ScreenSnapshot): ScreenNode? {
        val node = if (number in visibleNumbers) controls?.resolve(number, screen, SystemClock.elapsedRealtime()) else null
        clear()
        return node
    }

    fun hideIfChanged(current: ScreenSnapshot) {
        if (gridMap?.current(current, SystemClock.elapsedRealtime()) == false) clear()
        if (controls?.screen?.sameCompleteScreenAs(current) == false) clear()
    }

    fun clear() {
        gridMap = null
        gridDrawn = false
        visibleNumbers.clear()
        controls = null
        layer?.let { runCatching { manager.removeView(it) } }
        layer = null
    }
}
