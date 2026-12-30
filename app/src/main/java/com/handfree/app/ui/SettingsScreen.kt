package com.handfree.app.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.handfree.app.agent.routes
import com.handfree.app.data.AppSettings
import com.handfree.app.voice.testLiveVoice
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit, onSave: (AppSettings) -> String?) {
    var draft by remember { mutableStateOf(settings) }
    var reveal by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var error by remember(draft) { mutableStateOf<String?>(null) }
    val context = LocalContext.current.applicationContext
    BackHandler(onBack = onBack)
    Scaffold(containerColor = Cloud, topBar = {
        TopAppBar(title = { Text("Gemini Live") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "ফিরে যান") }
        })
    }, bottomBar = {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp, vertical = 10.dp)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
            Button(onClick = {
                val next = draft.normalized()
                error = next.configurationError() ?: onSave(next.copy(disclosureAccepted = settings.disclosureAccepted && next.sameSharingAs(settings)))
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("save-settings")) { Text("Live সেটিংস সেভ করুন") }
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("কীভাবে উত্তর শুনবেন?", fontSize = 22.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(draft.liveSpeakReplies, { draft = draft.copy(liveSpeakReplies = true) },
                    label = { Text("কণ্ঠে উত্তর") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.VolumeUp, null) },
                    modifier = Modifier.testTag("live-spoken"))
                FilterChip(!draft.liveSpeakReplies, { draft = draft.copy(liveSpeakReplies = false) },
                    label = { Text("শুধু কাজ") }, modifier = Modifier.testTag("live-quiet"))
            }
            Text(if (draft.liveSpeakReplies) "Gemini সরাসরি কথা বলবে। শব্দ কম হলে ফোনের মিডিয়া ভলিউম বাড়ান।"
                else "কণ্ঠে উত্তর বন্ধ। স্ক্রিনে উত্তর দেখবেন। একবার শুনতে নির্দেশের সঙ্গে বলুন ‘বলে দাও’।", color = Slate, lineHeight = 22.sp)
            OutlinedTextField(draft.liveKey, { draft = draft.copy(liveKey = it) },
                label = { Text("Google API key") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("live-key"),
                visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = { IconButton(onClick = { reveal = !reveal }) {
                    Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (reveal) "Key লুকান" else "Key দেখুন")
                } }, supportingText = { Text("ফোনে Android Keystore দিয়ে এনক্রিপ্ট করা থাকে।") })
            OutlinedTextField(draft.liveModel, { draft = draft.copy(liveModel = it) }, label = { Text("Live model ID") },
                singleLine = true, modifier = Modifier.fillMaxWidth().testTag("live-model"), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
            key(draft) {
                val scope = rememberCoroutineScope()
                var testing by remember { mutableStateOf(false) }
                var result by remember { mutableStateOf("") }
                val route = draft.normalized().routes().first()
                OutlinedButton(onClick = {
                    testing = true
                    result = ""
                    scope.launch {
                        result = testLiveVoice(context, route, draft.liveVoice.trim())
                        testing = false
                    }
                }, enabled = draft.configured && !testing, modifier = Modifier.fillMaxWidth().testTag("test-live-voice")) {
                    Text(if (testing) "উত্তরের অপেক্ষায়…" else "Gemini-এর কণ্ঠ পরীক্ষা করুন")
                }
                Text(result.ifEmpty { "শুধু একটি নমুনা বাক্য পাঠাবে ${route.host.ifEmpty { "Live সেবায়" }}। মাইক ও স্ক্রিন বন্ধ থাকবে। নমুনাটি শোনা যাবে।" },
                    color = Slate, fontSize = 13.sp, lineHeight = 21.sp)
            }
            HorizontalDivider()
            SettingSwitch("Hey Jarvis বলে ডাকুন", if (draft.liveWakeWord) "শুরুতে ফোনেই ডাক শুনবে। ডাকলে Live চালু হবে।"
                else "সেশন চালু করলে একই সংযোগে পরপর নির্দেশ দিতে পারবেন।", draft.liveWakeWord, "live-wake") {
                draft = draft.copy(liveWakeWord = it, keepLiveAfterWake = false)
            }
            if (draft.liveWakeWord) SettingSwitch("ডাকের পর Live চালু রাখুন",
                if (draft.keepLiveAfterWake) "বিরতি বা স্টপ পর্যন্ত মাইকের শব্দ ও অনুমোদিত স্ক্রিনের তথ্য পাঠানো চলবে। ডেটা ও খরচ বাড়তে পারে।"
                else "কথা ও কাজ শেষ হলে ৩০ সেকেন্ড পর Live বন্ধ করে আবার ডাক শুনবে।", draft.keepLiveAfterWake, "live-keep-after-wake") {
                draft = draft.copy(keepLiveAfterWake = it)
            }
            SettingSwitch("শুধু কথোপকথন ও সরাসরি কাজ", "স্ক্রিন পড়া ও ফোন নিয়ন্ত্রণ বন্ধ থাকবে। Accessibility লাগবে না।", draft.voiceOnly, "voice-only") { draft = draft.copy(voiceOnly = it) }
            if (!draft.voiceOnly) {
                if (Build.VERSION.SDK_INT >= 30) SettingSwitch("স্ক্রিনের ছবি পাঠান", "সেকেন্ডে সর্বোচ্চ একটি ছবি। বন্ধ রাখলেও দৃশ্যমান লেখা ও বাটনের তথ্য যেতে পারে।", draft.liveScreenFrames, "live-frames") { draft = draft.copy(liveScreenFrames = it) }
                else Text("এ ফোনে দৃশ্যমান লেখা ও বাটন দিয়ে কাজ হবে। স্ক্রিনের ছবির জন্য Android 11 বা নতুন সংস্করণ দরকার।", color = Slate)
            }
            LiveProviders(draft) { draft = it }
            TextButton({ more = !more }, modifier = Modifier.testTag("live-options")) { Text(if (more) "অতিরিক্ত অপশন লুকান" else "কণ্ঠ, ভাষা ও ডেটার অনুমতি") }
            if (more) {
                OutlinedTextField(draft.liveVoice, { name -> draft = draft.copy(liveVoice = name, liveRoutes = draft.liveRoutes.map { it.copy(tested = false) }) },
                    label = { Text("Gemini Live voice") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("live-voice"),
                    supportingText = { Text("যেমন Kore, Puck, Charon") })
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(draft.language == "bn-BD", { draft = draft.copy(language = "bn-BD") }, label = { Text("বাংলা") })
                    FilterChip(draft.language == "en-US", { draft = draft.copy(language = "en-US") }, label = { Text("English") })
                }
                SettingSwitch("নিজের স্মৃতি ও শেখানো কাজ", "অনুমোদিত তথ্য শুধু Google-এর সরাসরি Live সংযোগে ব্যবহার হবে।", draft.allowLibrary) { draft = draft.copy(allowLibrary = it) }
                SettingSwitch("কথা বলে ফাইল সম্পাদনা", "নিজের কাজ থেকে ফাইল বাছুন। Google Live ফাইলের ধরন ও মাপ পাবে। নতুন কপির আগে অনুমতি চাইবে।", draft.allowMedia) { draft = draft.copy(allowMedia = it) }
                if (!draft.voiceOnly) SettingSwitch("সরাসরি লিংক খোলা", "ওয়েব ঠিকানা সরাসরি খোলার অনুমতি দিন।", draft.browserDirectOpen) { draft = draft.copy(browserDirectOpen = it) }
            }
        }
    }
}

@Composable
internal fun SettingSwitch(title: String, detail: String, checked: Boolean, tag: String = "", onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, color = Slate, fontSize = 13.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Switch(checked, onChange, modifier = if (tag.isBlank()) Modifier else Modifier.testTag(tag))
    }
}
