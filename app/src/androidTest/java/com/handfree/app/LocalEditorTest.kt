package com.handfree.app

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.handfree.app.agent.Layer
import com.handfree.app.agent.MediaPlan
import com.handfree.app.media.LocalEditor
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalEditorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    private val editor = LocalEditor(context)
    private val cleanup = mutableListOf<Uri>()

    private fun source(ext: String, mime: String, write: (OutputStream) -> Unit): Uri {
        val uri = checkNotNull(resolver.insert(downloads, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "fixture-${UUID.randomUUID()}.$ext")
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        cleanup.add(uri)
        checkNotNull(resolver.openOutputStream(uri)).use(write)
        check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
        return uri
    }

    private fun published(path: String): Uri {
        assertTrue(path.startsWith("Download/HandFree/"))
        val id = checkNotNull(resolver.query(downloads, arrayOf("_id"), "_display_name=? AND is_pending=0", arrayOf(path.substringAfterLast('/')), null)).use {
            assertEquals(1, it.count); assertTrue(it.moveToFirst()); it.getLong(0)
        }
        return ContentUris.withAppendedId(downloads,id).also { cleanup.add(it) }
    }

    @After fun deleteFixtures() { cleanup.forEach { resolver.delete(it, null, null) } }

    @Test fun pngCompositionAndSvgAreNewReadableFiles() = runBlocking {
        val original = source("png", "image/png") { out ->
            val picture = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
            picture.eraseColor(Color.RED)
            check(picture.compress(Bitmap.CompressFormat.PNG, 100, out))
            picture.recycle()
        }
        val plan = MediaPlan("image", rotation = 90, width = 80, height = 80, layers = listOf(Layer("rect",0f,0f,.5f,.5f,"#00FF00")))
        assertTrue(runCatching { editor.export(plan, original.toString()) { false } }.isFailure)
        val output = published(editor.export(plan, original.toString()))
        assertNotEquals(original, output)
        assertEquals("image width=120 height=80", editor.info(original.toString()))
        val saved = checkNotNull(resolver.openInputStream(output)).use { checkNotNull(BitmapFactory.decodeStream(it)) }
        assertEquals(80, saved.width); assertEquals(80, saved.height)
        assertEquals(Color.GREEN, saved.getPixel(15,15)); assertEquals(Color.RED, saved.getPixel(65,65))
        saved.recycle()
        val vector = plan.copy(op = "svg", rotation = 0, layers = plan.layers + Layer("text",0f,.5f,1f,.5f,"#124578","বাংলা & <text>"))
        val svg = published(editor.export(vector, ""))
        val text = checkNotNull(resolver.openInputStream(svg)).bufferedReader().use { it.readText() }
        assertEquals(vector.svg(), text)
        assertTrue(text.contains("&lt;text&gt;"))
    }

    @Test fun media3CutsAndMutesTestPatternAndLeavesInputIntact() = runBlocking {
        withTimeout(90_000) {
            val source = source("mp4", "video/mp4") { output -> instrumentation.context.assets.open("edit-test.mp4").use { it.copyTo(output) } }
            val before = editor.info(source.toString())
            assertTrue(before, before.contains("audio=true"))
            val plan = MediaPlan("video", start = 500, end = 2000, mute = true, rotation = 90, width = 240, height = 240)
            val out = published(editor.export(plan, source.toString()))
            val after = editor.info(out.toString())
            assertTrue(after, after.contains("audio=false"))
            assertTrue(after, after.substringAfter("duration_ms=").substringBefore(' ').toLong() in 1350L..1650L)
            assertEquals(before, editor.info(source.toString()))
            assertNotEquals(source, out)
        }
    }
}
