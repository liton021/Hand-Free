package com.handfree.app.agent

import kotlin.math.sqrt

/** Interrupt hint only. Acoustic energy cannot authorize a tool, answer a prompt or identify words. */
internal class SpeechOnset {
    private var floor = 120.0
    private var samples = 0
    private var quiet = 0
    private var latched = false
    var windowMillis = 0L
        private set

    fun reset() {
        floor = 120.0
        samples = 0
        quiet = 0
        latched = false
        windowMillis = 0L
    }

    fun detect(pcm: ByteArray, length: Int): Boolean {
        if (length < 2 || length > pcm.size) return false
        val count = length / 2
        var sum = 0.0
        var energy = 0.0
        var crossings = 0
        var last = 0
        for (i in 0 until count) {
            val value = (pcm[i * 2].toInt() and 255) or (pcm[i * 2 + 1].toInt() shl 8)
            if ((value < 0) != (last < 0)) crossings++
            last = value
            sum += value
            energy += value.toDouble() * value
        }
        val mean = sum / count
        val level = sqrt((energy / count - mean * mean).coerceAtLeast(0.0))
        if (level < maxOf(650.0, floor * 3.5) || crossings * 250 < count || crossings * 3 > count) {
            floor = (floor * .95 + level * .05).coerceIn(60.0, 1500.0)
            samples = 0
            quiet = (quiet + count).coerceAtMost(16_000)
            if (quiet >= 3200) latched = false
            return false
        }
        quiet = 0
        samples = (samples + count).coerceAtMost(16_000)
        if (latched || samples < 1280) return false
        latched = true
        windowMillis = samples / 16L
        return true
    }
}
