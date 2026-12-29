package com.handfree.app.media

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Clock
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.*
import com.handfree.app.agent.MediaPlan
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

@androidx.annotation.OptIn(UnstableApi::class)
class LocalEditor(private val context: Context) {
    private val resolver = context.contentResolver
    private fun uri(value: String) = Uri.parse(value).also { require(it.scheme == "content") }

    private fun videoInfo(uri: Uri): Pair<Long, Boolean> {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, uri)
            require(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
            val duration = checkNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
            require(duration > 0)
            return duration to (reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
        } finally { reader.release() }
    }

    private fun dimensions(uri: Uri) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        checkNotNull(resolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, this) }
        require(outWidth > 0 && outHeight > 0)
    }

    suspend fun info(value: String): String = withContext(Dispatchers.IO) {
        val source = uri(value)
        when (resolver.getType(source)?.substringBefore('/')) {
            "video" -> videoInfo(source).let { "video duration_ms=${it.first} audio=${it.second}" }
            "image" -> dimensions(source).let { "image width=${it.outWidth} height=${it.outHeight}" }
            else -> error("Unsupported file")
        }
    }

    suspend fun export(plan: MediaPlan, value: String, valid: () -> Boolean = { true }): String {
        val ext = when (plan.op) { "video" -> "mp4"; "svg" -> "svg"; else -> "png" }
        val name = "HandFree-${UUID.randomUUID()}.$ext"
        val temp = File(context.cacheDir, name)
        try {
            val source = if (plan.op == "svg") null else uri(value)
            val video = withContext(Dispatchers.IO) {
                when (plan.op) {
                    "video" -> videoInfo(checkNotNull(source))
                    "image" -> { image(plan, checkNotNull(source), temp); null }
                    else -> { temp.writeText(plan.svg()); null }
                }
            }
            if (video != null) {
                val end = plan.end ?: video.first
                require(end <= video.first && end - plan.start >= 100)
                withContext(Dispatchers.Main.immediate) {
                    try { transform(checkNotNull(source), plan, temp, software = false) }
                    catch (e: ExportException) {
                        if (e.errorCode !in setOf(ExportException.ERROR_CODE_DECODING_FAILED, ExportException.ERROR_CODE_DECODER_INIT_FAILED)) throw e
                        ensureActive()
                        check(valid() && (!temp.exists() || temp.delete()))
                        transform(checkNotNull(source), plan, temp, software = true)
                    }
                }
                withContext(Dispatchers.IO) {
                    val (duration, audio) = videoInfo(Uri.fromFile(temp))
                    check(kotlin.math.abs(duration - (end - plan.start)) <= 500 && audio == (!plan.mute && video.second))
                }
            }
            currentCoroutineContext().ensureActive()
            check(valid())
            return withContext(Dispatchers.IO) {
                check(temp.length() > 0)
                if (Build.VERSION.SDK_INT < 29) {
                    val folder = checkNotNull(context.getExternalFilesDir("HandFree"))
                    val output = File(folder, name)
                    check(output.createNewFile())
                    try { temp.inputStream().use { input -> output.outputStream().use { input.copyTo(it) } }; check(temp.length() == output.length()) }
                    catch (e: Exception) { output.delete(); throw e }
                    "Android/data/${context.packageName}/files/HandFree/$name"
                } else {
                    val mime = when (ext) { "mp4" -> "video/mp4"; "svg" -> "image/svg+xml"; else -> "image/png" }
                    val output = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/HandFree")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }))
                    try {
                        checkNotNull(resolver.openOutputStream(output)).use { out -> temp.inputStream().use { input ->
                            val buffer = ByteArray(65536)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                out.write(buffer, 0, count)
                            }
                        } }
                        check(resolver.openFileDescriptor(output, "r")?.use { it.statSize } == temp.length())
                        withContext(Dispatchers.Main.immediate) { check(valid()) }
                        currentCoroutineContext().ensureActive()
                        check(resolver.update(output, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
                        "Download/HandFree/$name"
                    } catch (e: Exception) { resolver.delete(output, null, null); throw e }
                }
            }
        } finally { temp.delete() }
    }

    private fun image(plan: MediaPlan, source: Uri, temp: File) {
        val bounds = dimensions(source)
        val options = BitmapFactory.Options().apply { inSampleSize = 1 }
        while ((bounds.outWidth.toLong() / options.inSampleSize) * (bounds.outHeight / options.inSampleSize) > 8_388_608L) options.inSampleSize *= 2
        val original = checkNotNull(resolver.openInputStream(source)).use { checkNotNull(BitmapFactory.decodeStream(it, null, options)) }
        try {
            val rotated = plan.rotation % 180 != 0
            val sw = if (rotated) original.height else original.width
            val sh = if (rotated) original.width else original.height
            val width = plan.width.takeIf { it > 0 } ?: sw
            val height = plan.height.takeIf { it > 0 } ?: sh
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(picture)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val scale = maxOf(width.toFloat()/sw, height.toFloat()/sh)
                canvas.save()
                canvas.translate(width/2f, height/2f)
                canvas.rotate(plan.rotation.toFloat())
                canvas.scale(scale, scale)
                canvas.drawBitmap(original, -original.width/2f, -original.height/2f, paint)
                canvas.restore()
                for (layer in plan.layers) {
                    val x = layer.x * width; val y = layer.y * height; val w = layer.w * width; val h = layer.h * height
                    paint.color = Color.parseColor(layer.color)
                    when (layer.kind) {
                        "rect" -> canvas.drawRect(x,y,x+w,y+h,paint)
                        "circle" -> canvas.drawCircle(x+w/2,y+h/2,minOf(w,h)/2,paint)
                        "text" -> {
                            paint.textSize = h*.8f
                            paint.textSize *= minOf(1f,w/paint.measureText(layer.text).coerceAtLeast(1f))
                            canvas.drawText(layer.text,x,y-paint.ascent(),paint)
                        }
                    }
                }
                temp.outputStream().use { check(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                val checkSize = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(temp.path, checkSize)
                check(checkSize.outWidth == width && checkSize.outHeight == height)
            } finally { picture.recycle() }
        } finally { original.recycle() }
    }

    private suspend fun transform(source: Uri, plan: MediaPlan, file: File, software: Boolean) {
        val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(plan.start)
        plan.end?.let { clip.setEndPositionMs(it) }
        val input = MediaItem.Builder().setUri(source).setClippingConfiguration(clip.build()).build()
        val effects = buildList<androidx.media3.common.Effect> {
            if (plan.rotation != 0) add(ScaleAndRotateTransformation.Builder().setRotationDegrees(360f - plan.rotation).build())
            if (plan.width > 0) add(Presentation.createForAspectRatio(plan.width.toFloat()/plan.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        }
        val item = EditedMediaItem.Builder(input).setRemoveAudio(plan.mute).setEffects(Effects(emptyList(), effects)).build()
        val done = CompletableDeferred<Unit>()
        val decoders = DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true)
            .setMediaCodecSelector { mime, secure, tunneling ->
                val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
                when {
                    !mime.startsWith("video/") -> codecs
                    software -> codecs.filter { it.softwareOnly }
                    else -> codecs.sortedBy { it.name.startsWith("c2.goldfish.") }
                }
            }.build()
        val transformer = Transformer.Builder(context)
            .setAssetLoaderFactory(DefaultAssetLoaderFactory(context, decoders, Clock.DEFAULT))
            .addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.complete(Unit) }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) { done.completeExceptionally(exportException) }
        }).build()
        try { transformer.start(item, file.absolutePath); done.await() }
        finally { if (!done.isCompleted) transformer.cancel() }
    }
}
