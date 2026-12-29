package com.handfree.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.handfree.app.agent.*
import com.handfree.app.data.AppSettings
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@Composable
fun LiveProviders(draft: AppSettings, change: (AppSettings) -> Unit) {
    var expanded by remember { mutableStateOf(draft.liveRoutes.isNotEmpty()) }
    val routes = draft.liveRoutes
    TextButton({ expanded = !expanded }, modifier = Modifier.testTag("provider-list")) {
        Text(if (expanded) "বিকল্প সংযোগ লুকান" else "নিজস্ব Live সংযোগ ও অগ্রাধিকার")
    }
    if (!expanded) return
    Text("Gemini BidiGenerateContent সমর্থিত সেবা দিন। উপরেরটি আগে চেষ্টা হবে। প্রতিটি সেবা তার নিজের key পাবে। সংযোগ বদলালে নতুন করে নির্দেশ দিন।", color = Slate)
    if (routes.isNotEmpty()) SettingSwitch("নিজের তালিকা আগে", "বন্ধ থাকলে Google প্রথমে। চালু থাকলে Google key খালি রেখে শুধু নিজের সেবা ব্যবহার করতে পারেন।", draft.customFirst) {
        change(draft.copy(customFirst = it))
    }
    routes.forEachIndexed { i, item ->
        fun update(next: LiveRoute) = change(draft.copy(liveRoutes = routes.toMutableList().apply { this[i] = next }))
        fun edit(next: LiveRoute) = update(next.copy(authorized = false, tested = false))
        HorizontalDivider()
        Text("${i + 1}. ${item.host.ifBlank { "নতুন সংযোগ" }}", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(item.endpoint, { edit(item.copy(endpoint = it.trim(), key = "")) }, label = { Text("HTTPS base URL / পূর্ণ WSS URL") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("route-url-$i"))
        OutlinedTextField(item.model, { edit(item.copy(model = it.trim())) }, label = { Text("Live model ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(item.key, { edit(item.copy(key = it.trim())) }, label = { Text("এই সেবার API key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password), modifier = Modifier.fillMaxWidth().testTag("route-key-$i"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("x-goog-api-key", "Authorization").forEach { h -> FilterChip(item.header == h, { edit(item.copy(header = h)) }, { Text(if (h == "Authorization") "Bearer" else h) }) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(5, 12, 25).forEach { t -> FilterChip(item.timeoutSeconds == t, { update(item.copy(timeoutSeconds = t)) }, { Text("$t সেকেন্ড") }) }
        }
        SettingSwitch("স্ক্রিন পড়া ও নিয়ন্ত্রণ", "দৃশ্যমান লেখা, বাটন ও অ্যাপের নাম পেতে পারে।", item.screen) { edit(item.copy(screen = it, frames = it && item.frames, handoff = it && item.handoff)) }
        if (item.screen) {
            SettingSwitch("ছবি পাঠান", "মূল ফ্রেম সেটিংও চালু থাকতে হবে।", item.frames) { edit(item.copy(frames = it)) }
            SettingSwitch("আগের কাজের সারাংশ", "সাম্প্রতিক কথোপকথন ও কাজের সংক্ষিপ্ত তথ্যও এই সেবায় যাবে।", item.handoff) { edit(item.copy(handoff = it)) }
        }
        SettingSwitch("এই সেবাকে বিশ্বাস করি", "সংযোগ হলে মাইকের অডিও ও নির্বাচিত তথ্য ${item.host} পাবে।", item.authorized, "route-consent-$i") { update(item.copy(authorized = it, tested = false)) }
        if (item.tested) Text("Live সংযোগ পরীক্ষিত", color = Signal)
        key(draft, i) {
            val scope = rememberCoroutineScope()
            var status by remember { mutableStateOf("") }
            TextButton(onClick = {
                status = "পরীক্ষা চলছে…"
                scope.launch {
                    status = item.error() ?: checkLive(item, draft.googleLiveVoice).orEmpty()
                    ensureActive()
                    if (status.isEmpty()) update(item.copy(tested = true))
                }
            }, enabled = item.authorized && status != "পরীক্ষা চলছে…") { Text("নীরব নমুনা দিয়ে সংযোগ পরীক্ষা") }
            if (status.isNotEmpty()) Text(status, color = Slate)
        }
        Row {
            if (i > 0) TextButton({ change(draft.copy(liveRoutes = routes.toMutableList().apply { add(i - 1, removeAt(i)) })) }) { Text("উপরে নিন") }
            TextButton({ change(draft.copy(liveRoutes = routes.filterIndexed { index, _ -> index != i }, customFirst = routes.size > 1 && draft.customFirst)) }) { Text("তালিকা থেকে সরান") }
        }
    }
    if (routes.size < 6) OutlinedButton({ change(draft.copy(liveRoutes = routes + LiveRoute())) }, modifier = Modifier.testTag("new-route")) { Text("সংযোগ যোগ করুন") }
}

private suspend fun checkLive(route: LiveRoute, voice: String): String? = try {
    val passed = withTimeoutOrNull(route.timeoutSeconds * 1000L) {
        val socket = LiveTransport().openProfile(route)
        try {
            val probe = buildJsonObject { put("name", "connection_check"); put("description", "Return the connectivity test result.") }
            check(socket.send(LiveProtocol.setup(route.model, "Connectivity check. Call connection_check once when asked, then finish.", voice, 65000,
                extraTools = listOf(probe), screenTools = false)))
            val reply = socket.nextEvent() as? LiveTransportEvent.Message
            check(reply != null && LiveProtocol.parse(reply.text).setupComplete)
            check(socket.send(LiveProtocol.realtimeAudio(ByteArray(1280))))
            if (route.frames) {
                val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                val jpeg = ByteArrayOutputStream()
                try { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, jpeg) } finally { bitmap.recycle() }
                check(socket.send(LiveProtocol.realtimeVideo(jpeg.toByteArray())))
            }
            check(socket.send(buildJsonObject { putJsonObject("realtimeInput") { put("text", "Call connection_check now.") } }))
            var replied = false
            while (true) {
                val event = socket.nextEvent() as? LiveTransportEvent.Message ?: error("Disconnected")
                val message = LiveProtocol.parse(event.text)
                check(message.error == null && !message.interrupted)
                if (message.toolCalls.isNotEmpty()) {
                    val call = message.toolCalls.single()
                    check(!replied && call.id.isNotBlank() && call.name == "connection_check")
                    check(socket.send(LiveProtocol.toolResponse(listOf(LiveToolResult(call.id, call.name, "OK")))))
                    replied = true
                } else if (replied && message.turnComplete && message.interactionStatus != "IN_PROGRESS") break
            }
            true
        } finally { socket.close() }
    }
    if (passed == true) null else "সময় শেষ। URL ও নেটওয়ার্ক দেখুন।"
} catch (cancelled: CancellationException) { throw cancelled }
catch (_: Exception) { "Live সেটআপ ব্যর্থ। সেবা, key ও মডেল দেখুন।" }
