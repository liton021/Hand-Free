package com.handfree.app.agent

import kotlin.math.roundToInt

data class Slider(val min: Float, val max: Float, val current: Float, val integral: Boolean) {
    val percentage: Int get() = (100 * (current - min) / (max - min)).roundToInt().coerceIn(0, 100)
    fun target(percent: Float): Float {
        require(percent.isFinite() && percent in 0f..100f)
        val result = min + (max - min) * (percent / 100f)
        return if (integral) result.roundToInt().toFloat() else result
    }
}

fun Bounds.encloses(action: DeviceAction, screen: ScreenSnapshot): Boolean {
    if (action.validationError() != null || action.kind != "drag") return false
    return contains(action.startX!! * screen.width, action.startY!! * screen.height) &&
        contains(action.endX!! * screen.width, action.endY!! * screen.height)
}

data class TargetGrid(val screen: ScreenSnapshot, val region: Bounds, val at: Long, val depth: Int = 0) {
    fun current(other: ScreenSnapshot, now: Long) = now - at in 0L until NumberedControls.LIFETIME && screen.sameCompleteScreenAs(other)
    fun cell(n: Int): Bounds? {
        if (n !in 1..9) return null
        val col = (n - 1) % 3
        val row = (n - 1) / 3
        fun x(i: Int) = region.left + i * (region.right - region.left) / 3
        fun y(i: Int) = region.top + i * (region.bottom - region.top) / 3
        return Bounds(x(col), y(row), x(col + 1), y(row + 1))
    }
    fun zoom(n: Int, now: Long): TargetGrid? {
        if (!current(screen, now)) return null
        val next = cell(n) ?: return null
        if (depth >= 3 || next.right - next.left < 60 || next.bottom - next.top < 60) return null
        return TargetGrid(screen, next, now, depth + 1)
    }
    fun tap(n: Int): DeviceAction? {
        val target = cell(n) ?: return null
        return DeviceAction("tap_point", "গ্রিডের $n নম্বর ঘরের মাঝখানে চাপব", sensitive = true,
            x = (target.left + target.right) / (2f * screen.width), y = (target.top + target.bottom) / (2f * screen.height))
    }
}
