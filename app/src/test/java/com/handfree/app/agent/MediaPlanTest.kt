package com.handfree.app.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MediaPlanTest {
    @Test fun vectorEscapesTextAndPreservesLayerOrder() {
        val svg = MediaPlan("svg", width = 640, height = 360, layers = listOf(
            Layer("rect",0f,0f,1f,1f,"#ABCDEF"), Layer("circle",.1f,.1f,.4f,.3f,"#000000"),
            Layer("text",.1f,.1f,.5f,.1f,"#123456","বাংলা & <script>"))).svg()
        assertTrue(svg.contains("বাংলা &amp; &lt;script&gt;"))
        assertFalse(svg.contains("<script>"))
        assertTrue(svg.indexOf("<rect") < svg.indexOf("<circle"))
    }

    @Test fun invalidCropAndUnselectedPathsFailClosed() {
        assertTrue(runCatching { MediaPlan("video", start = 100, end = 10) }.isFailure)
        assertTrue(runCatching { MediaPlan("image", width = 4096, height = 4096) }.isFailure)
        assertTrue(runCatching { Layer("rect",.9f,0f,.3f,.5f,"#123456") }.isFailure)
        assertTrue(runCatching { Layer("text",0f,0f,.5f,.5f,"#123456\"", "hi") }.isFailure)
        assertTrue(runCatching { MediaPlan.parse(buildJsonObject { put("operation", "image"); put("path", "other") }) }.isFailure)
        val ok = MediaPlan.parse(buildJsonObject { put("operation", "video"); put("end_ms", 1500); put("mute", true); put("rotation", 90) })
        assertTrue(ok.mute); assertEquals(1500L, ok.end!!)
    }
}
