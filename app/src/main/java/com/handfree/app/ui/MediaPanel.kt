package com.handfree.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.handfree.app.agent.Layer
import com.handfree.app.agent.MediaPlan
import com.handfree.app.data.PersonalLibrary
import com.handfree.app.media.LocalEditor
import com.handfree.app.session.SessionStore
import kotlinx.coroutines.*

@Composable
internal fun MediaPanel(library: PersonalLibrary, update: ((PersonalLibrary) -> PersonalLibrary) -> Boolean) {
    val context = LocalContext.current
    val editor = remember { LocalEditor(context.applicationContext) }
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val input = library.mediaUri
    var info by remember(input) { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var export by remember { mutableStateOf<Job?>(null) }
    var vector by remember(input) { mutableStateOf(input.isBlank()) }
    var start by remember(input) { mutableStateOf("0") }
    var end by remember(input) { mutableStateOf("") }
    var rotation by remember(input) { mutableIntStateOf(0) }
    var mute by remember(input) { mutableStateOf(false) }
    var frame by remember(input) { mutableStateOf(0 to 0) }
    var caption by remember(input) { mutableStateOf("") }
    var color by remember { mutableStateOf("#3265DB") }
    var confirm by remember { mutableStateOf<MediaPlan?>(null) }
    fun release(old: String) {
        if (old.isNotBlank()) runCatching { resolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !SessionStore.state.value.active) scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content" && resolver.getType(uri)?.substringBefore('/') in setOf("video", "image"))
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }.orEmpty().ifBlank { "বাছাই করা ফাইল" }
                }
                val selected = PersonalLibrary().selectMedia(uri.toString(), name)
                ensureActive()
                check(!SessionStore.state.value.active)
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (update { it.copy(mediaName = name, mediaUri = selected.mediaUri) }) {
                    if (input != selected.mediaUri) release(input)
                    vector = false
                    status = ""
                } else if (input != selected.mediaUri) release(selected.mediaUri)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "ফাইলটি পড়া যায়নি। ফোনের স্টোরেজ থেকে বাছুন।" }
        }
    }
    LaunchedEffect(input) {
        if (input.isNotBlank()) info = try { editor.info(input) } catch (e: CancellationException) { throw e }
        catch (_: Exception) { "ফাইলটি খুলতে পারিনি। আবার বাছুন।" }
    }
    Text("ফোনে সম্পাদনা", style = MaterialTheme.typography.titleLarge)
    Text("মূল ফাইল অক্ষত থাকবে। নতুন কপি তৈরির সময় এই পেজ খোলা রাখুন।", color = Slate)
    if (export != null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        OutlinedButton({ export?.cancel() }) { Text("কাজ থামান") }
        return
    }
    OutlinedButton({ pick.launch(arrayOf("video/*", "image/*")) }, Modifier.fillMaxWidth()) { Text("ভিডিও বা ছবি বাছাই করুন") }
    if (input.isNotBlank()) {
        Text("${library.mediaName}\n$info", color = Slate)
        TextButton({ if (update { it.copy(mediaName = "", mediaUri = "") }) release(input) }) { Text("ফাইলের অনুমতি ছাড়ুন") }
        SettingSwitch("নতুন SVG আঁকুন", "বাছাই করা ফাইল ব্যবহার হবে না।", vector) { vector = it }
    }
    val video = !vector && info.startsWith("video")
    val op = if (vector) "svg" else if (video) "video" else "image"
    if (!vector) {
        if (video) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(start, { start = it.filter(Char::isDigit).take(9) }, Modifier.weight(1f), label = { Text("শুরু (ms)") }, singleLine = true)
                OutlinedTextField(end, { end = it.filter(Char::isDigit).take(9) }, Modifier.weight(1f), label = { Text("শেষ (ms)") }, singleLine = true)
            }
            SettingSwitch("শব্দ বাদ দিন", "শেষ খালি রাখলে ভিডিওর শেষ পর্যন্ত রাখবে।", mute) { mute = it }
        }
        TextButton({ rotation = (rotation + 90) % 360 }) { Text("ডানে ঘোরান · $rotation°") }
    }
    Text(if (vector) "ক্যানভাস" else "কেন্দ্র থেকে ক্রপ", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0 to 0, 1080 to 1080, 1920 to 1080, 1080 to 1920).forEachIndexed { i, size ->
            FilterChip(frame == size, { frame = size }, { Text(listOf(if (vector) "HD" else "মূল", "1:1", "16:9", "9:16")[i]) })
        }
    }
    if (!video) {
        OutlinedTextField(caption, { caption = it.take(180) }, Modifier.fillMaxWidth().testTag("media-caption"), label = { Text(if (vector) "শিরোনাম" else "ছবির ওপর লেখা (ঐচ্ছিক)") }, singleLine = true)
        OutlinedTextField(color, { color = it.take(7) }, Modifier.fillMaxWidth(), label = { Text("রং · #RRGGBB") }, singleLine = true)
    }
    Button({
        status = ""
        confirm = runCatching {
            val size = if (vector && frame.first == 0) 1280 to 720 else frame
            val layers = buildList {
                if (vector) add(Layer("rect", 0f, 0f, 1f, 1f, "#F4F7FB"))
                if (!video && caption.isNotBlank()) add(Layer("text", .08f, .73f, .84f, .16f, color, caption))
            }
            MediaPlan(op, if (video) start.ifEmpty { "0" }.toLong() else 0L, if (video && end.isNotBlank()) end.toLong() else null,
                video && mute, if (vector) 0 else rotation, size.first, size.second, layers)
        }.getOrElse { status = "সময় বা রঙের মান পরীক্ষা করুন।"; null }
    }, Modifier.fillMaxWidth(), enabled = if (vector) caption.isNotBlank() else video || info.startsWith("image")) { Text("নতুন কপি তৈরি করুন") }
    if (status.isNotBlank()) Text(status, color = Ink)
    confirm?.let { plan -> AlertDialog(onDismissRequest = { confirm = null }, title = { Text("সম্পাদনা যাচাই করুন") },
        text = { Text(plan.description(library.mediaName)) },
        confirmButton = { TextButton({
            confirm = null
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try { status = "সেভ হয়েছে: ${editor.export(plan, input) { !SessionStore.state.value.active }}" }
                catch (e: CancellationException) { status = "কাজ থামানো হয়েছে।"; throw e }
                catch (_: Exception) { status = "সেভ যাচাই করা যায়নি। ফাইল, সময়, কোডেক ও খালি জায়গা দেখুন।" }
                finally { export = null }
            }
            export = job
            job.start()
        }) { Text("সেভ করুন") } }, dismissButton = { TextButton({ confirm = null }) { Text("বাতিল") } }) }
}
