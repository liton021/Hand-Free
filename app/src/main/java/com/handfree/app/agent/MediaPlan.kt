package com.handfree.app.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class Layer(val kind: String, val x: Float, val y: Float, val w: Float, val h: Float, val color: String, val text: String = "") {
    init {
        require(kind in setOf("rect", "circle", "text") && color.matches(Regex("#[A-Fa-f0-9]{6}")))
        require(x in 0f..1f && y in 0f..1f && w in .001f..1f && h in .001f..1f && x+w <= 1.00001f && y+h <= 1.00001f)
        require(if (kind == "text") text.isNotBlank() && text.length <= 180 && text.none { it.isISOControl() || it in '\u202a'..'\u202e' } else text.isEmpty())
    }
}

data class MediaPlan(val op: String, val start: Long = 0, val end: Long? = null, val mute: Boolean = false,
                     val rotation: Int = 0, val width: Int = 0, val height: Int = 0, val layers: List<Layer> = emptyList()) {
    init {
        require(op in setOf("image", "video", "svg"))
        require(start >= 0 && start <= 86_400_000 && (end == null || end in (start + 100)..86_400_000L))
        require(op == "video" || (start == 0L && end == null && !mute))
        require(rotation in setOf(0,90,180,270) && (op != "svg" || rotation == 0))
        require((op != "svg" && width == 0 && height == 0) ||
            (width in 16..4096 && height in 16..4096 && width * height <= 8_388_608 && width.toFloat()/height in .1f..10f))
        require(layers.size <= 20 && (op != "video" || layers.isEmpty()) && (op != "svg" || layers.isNotEmpty()))
    }

    fun description(name: String): String = buildString {
        appendLine("নতুন ${when (op) { "svg" -> "SVG"; "video" -> "MP4"; else -> "PNG" }} কপি তৈরি করব")
        if (op != "svg") appendLine("ফাইল: $name · ডানে $rotation°")
        if (op == "video") appendLine("সময়: $start ms → ${end?.let { "$it ms" } ?: "শেষ"} · ${if (mute) "শব্দ বাদ" else "শব্দ রাখুন"}")
        if (width > 0) appendLine("${width}×$height · ${if (op == "video") "কেন্দ্র থেকে অনুপাত" else "ক্যানভাস"}")
        layers.forEach { appendLine("${it.kind} ${it.color} (${it.x}, ${it.y}) ${it.w} × ${it.h} ${it.text}") }
    }

    fun svg(): String = buildString {
        require(op == "svg")
        append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$width\" height=\"$height\" viewBox=\"0 0 $width $height\">")
        layers.forEach { l ->
            val x = l.x * width; val y = l.y * height; val w = l.w * width; val h = l.h * height
            val fill = "fill=\"${l.color}\""
            when (l.kind) {
                "rect" -> append("<rect $fill x=\"$x\" y=\"$y\" width=\"$w\" height=\"$h\"/>")
                "circle" -> append("<circle $fill cx=\"${x+w/2}\" cy=\"${y+h/2}\" r=\"${minOf(w,h)/2}\"/>")
                "text" -> {
                    val text = l.text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    append("<text $fill x=\"$x\" y=\"${y+h*.8f}\" font-size=\"${h*.8f}\" textLength=\"$w\" lengthAdjust=\"spacingAndGlyphs\">$text</text>")
                }
            }
        }
        append("</svg>")
    }

    companion object {
        fun parse(args: JsonObject): MediaPlan {
            require(args.keys.all { it in setOf("operation","start_ms","end_ms","mute","rotation","width","height","layers") })
            fun number(key: String, default: Long): Long = if (key in args) args.getValue(key).jsonPrimitive.content.toLong() else default
            fun size(key: String) = number(key, 0).also { require(it in 0..4096) }.toInt()
            val raw = args.field("layers").ifEmpty { "[]" }
            require(raw.length <= 12000)
            return MediaPlan(args.field("operation"), number("start_ms", 0), if ("end_ms" in args) number("end_ms", 0) else null,
                if ("mute" in args) args.getValue("mute").jsonPrimitive.boolean else false, size("rotation"), size("width"), size("height"), Json.decodeFromString<List<Layer>>(raw))
        }
    }
}
