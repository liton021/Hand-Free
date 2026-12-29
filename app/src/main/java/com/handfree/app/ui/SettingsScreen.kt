package com.handfree.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.handfree.app.data.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit, onSave: (AppSettings) -> String?) {
    var draft by remember { mutableStateOf(settings) }
    var role by remember { mutableStateOf(ModelRole.Agent) }
    var reveal by remember(role, draft.voiceEngine) { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(draft.voiceEngine, role) { scroll.scrollTo(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var liveContextText by remember { mutableStateOf(settings.liveContextTokens.toString()) }
    val profile = draft.connection(role)
    fun update(connection: ModelConnection) { draft = draft.withConnection(role, connection); error = null }
    BackHandler(onBack = onBack)
    Scaffold(containerColor = Cloud, topBar = {
        Column {
            TopAppBar(title = { Text("মডেল ও কণ্ঠ") }, navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "ফিরে যান") }
            })
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(draft.live, {
                    role = ModelRole.Agent
                    draft = draft.copy(voiceEngine = VoiceEngine.GeminiLive); error = null
                }, label = { Text("Gemini Live") }, modifier = Modifier.testTag("voice-engine-GeminiLive"))
                FilterChip(!draft.live, {
                    draft = draft.copy(voiceEngine = VoiceEngine.Classic); error = null
                }, label = { Text("Classic") }, modifier = Modifier.testTag("voice-engine-Classic"))
            }
            if (!draft.live) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModelRole.entries.forEach { option ->
                    FilterChip(role == option, { role = option; error = null }, label = { Text(option.label) },
                        modifier = Modifier.weight(1f).testTag("role-${option.name}"))
                }
            }
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).imePadding().verticalScroll(scroll).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (!draft.live) {
            Text(when (role) { ModelRole.Agent -> "কথা বুঝবে, কাজ করবে"; ModelRole.Vision -> "প্রয়োজনে স্ক্রিন দেখবে"; ModelRole.Speech -> "উত্তর কণ্ঠে শোনানো (ঐচ্ছিক)" },
                fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Text(when (role) {
                ModelRole.Agent -> "এই মডেল আপনার সঙ্গে কথা বলবে ও ফোনে কাজের সিদ্ধান্ত নেবে। Google Gemini অথবা tool calling সমর্থিত OpenAI-compatible API দিন।"
                ModelRole.Vision -> "মূল মডেল দেখতে চাইলে নিজের vision ব্যবহার করবে। সেটি ছবি বুঝতে না পারলে এই সহায়ক মডেল স্ক্রিন দেখে প্রশ্নের উত্তর দেবে।"
                ModelRole.Speech -> "চাইলে মূল মডেলের লেখা উত্তর এই TTS মডেল কণ্ঠে শোনাবে। বন্ধ থাকলে উত্তর স্ক্রিনে ও নোটিফিকেশনে দেখা যাবে; গুরুত্বপূর্ণ কাজের অনুমতি ফোনের কণ্ঠে চাওয়া হবে। সেবাটির speech generation সমর্থন থাকতে হবে।"
            }, color = Slate, lineHeight = 24.sp)

            if (role == ModelRole.Vision) {
                Text("স্ক্রিন বোঝার পদ্ধতি", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(VisionMode.Automatic to "স্বয়ংক্রিয়", VisionMode.Separate to "আলাদা মডেল", VisionMode.Off to "বন্ধ").forEach { (mode, label) ->
                        FilterChip(draft.visionMode == mode, { draft = draft.copy(visionMode = mode) }, label = { Text(label) })
                    }
                }
                Text(when {
                    draft.visionMode == VisionMode.Off -> "শুধু Accessibility-এর লেখা ও বাটন পড়ে কাজ করবে।"
                    draft.usesVisionHelper -> "স্ক্রিনের ছবি নিচের ভিশন সংযোগে যাবে; বর্ণনা মূল মডেল পাবে।"
                    else -> "মূল মডেলের vision চালু আছে। সে সরাসরি screenshot পাবে; নিচের সহায়ক সংযোগ আপাতত ব্যবহার হবে না।"
                }, color = Slate, fontSize = 13.sp, lineHeight = 21.sp)
                Text("Screenshot-এর জন্য Android 11+ লাগবে। ছবি কেবল সক্রিয় সেশনে, মডেল দেখতে চাইলে পাঠানো হয়।", color = Slate, fontSize = 13.sp, lineHeight = 21.sp)
            }
            if (role == ModelRole.Speech) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(draft.speechMode == SpeechMode.Cloud, { draft = draft.copy(speechMode = SpeechMode.Cloud) }, label = { Text("API দিয়ে কণ্ঠ") })
                    FilterChip(draft.speechMode == SpeechMode.Device, { draft = draft.copy(speechMode = SpeechMode.Device) }, label = { Text("ফোনের TTS") })
                }
                SettingSwitch("উত্তর কণ্ঠে বলুন", "বন্ধ থাকলে উত্তর স্ক্রিনে দেখাবে। গুরুত্বপূর্ণ কাজের আগে ফোনের কণ্ঠে অনুমতি চাইবে।",
                    draft.speakReplies) { draft = draft.copy(speakReplies = it) }
            }

            if (role != ModelRole.Speech || draft.speechMode == SpeechMode.Cloud) {
                Text("সেবা", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ApiProvider.entries.forEach { provider ->
                        FilterChip(profile.provider == provider, {
                            val next = ModelConnection.defaults(role, provider).copy(useAgentKey = role != ModelRole.Agent && draft.agent.provider == provider &&
                                draft.agent.endpoint.trimEnd('/') == ModelConnection.defaults(role, provider).endpoint)
                            update(next)
                            if (role == ModelRole.Speech) draft = draft.copy(voice = if (provider == ApiProvider.Google) "Kore" else "alloy")
                        }, label = { Text(provider.label) }, modifier = Modifier.testTag("provider-${provider.name}"))
                    }
                }
                OutlinedTextField(profile.endpoint, { update(profile.copy(endpoint = it)) }, label = { Text("API base URL") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("api-endpoint"), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = { Text(if (profile.provider == ApiProvider.Google) "Google-এর জন্য /v1beta পর্যন্ত দিন।" else "Base URL দিন; /chat/completions বা /audio/speech যোগ করবেন না।") })
                OutlinedTextField(profile.model, { update(profile.copy(model = it)) }, label = { Text("Model ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("model-id"), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))

                if (role != ModelRole.Agent) SettingSwitch("মূল মডেলের API key ব্যবহার", "একই সেবা ও একই base URL হলে একটি key ব্যবহার করা যায়।",
                    profile.useAgentKey) { share ->
                    if (!share || draft.canShareAgentKey(profile)) update(profile.copy(useAgentKey = share))
                    else error = "আগে মূল মডেলের মতো একই সেবা ও base URL বেছে নিন, অথবা আলাদা key দিন।"
                }
                if (role == ModelRole.Agent || !profile.useAgentKey) {
                    OutlinedTextField(profile.apiKey, { update(profile.copy(apiKey = it)) }, label = { Text("API key") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("api-key"),
                        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        trailingIcon = { IconButton(onClick = { reveal = !reveal }) {
                            Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (reveal) "Key লুকান" else "Key দেখুন")
                        } }, supportingText = { Text("তিনটি সংযোগের তথ্য Android Keystore দিয়ে এনক্রিপ্ট করে রাখা হয়।") })
                }
                if (role == ModelRole.Agent) SettingSwitch("এই মডেল ছবি বুঝতে পারে", "Google Gemini-তে চালু রাখুন। Text-only মডেলে বন্ধ করলে আলাদা vision model ব্যবহার হবে।",
                    profile.supportsVision) { update(profile.copy(supportsVision = it)) }
                if (role == ModelRole.Speech) {
                    OutlinedTextField(draft.voice, { draft = draft.copy(voice = it) }, label = { Text("Voice name") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("voice-name"), supportingText = { Text(if (profile.provider == ApiProvider.Google) "যেমন Kore, Puck, Charon" else "যেমন alloy, coral অথবা সেবার সমর্থিত voice") })
                    SettingSwitch("API কণ্ঠ না পেলে ফোনের TTS", "সংযোগে সমস্যা হলে ফোনের voice pack দিয়ে শোনানোর চেষ্টা করবে।", draft.deviceVoiceFallback) {
                        draft = draft.copy(deviceVoiceFallback = it)
                    }
                }
            }

            } else {
                Text("কথা শুনে ফোনে কাজ", fontSize = 24.sp, fontWeight = FontWeight.Medium)
                Text("নির্বাচিত Live সেবায় অডিও, স্ক্রিনের তথ্য ও কাজের ফল যাবে। Google ডিফল্ট। নিজস্ব সংযোগ নিচে যোগ করুন।", color = Slate, lineHeight = 22.sp)
                OutlinedTextField(draft.googleLiveKey, { draft = draft.copy(liveKey = it); error = null },
                    label = { Text("Google API key") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("live-key"),
                    visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    trailingIcon = { IconButton(onClick = { reveal = !reveal }) {
                        Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (reveal) "Key লুকান" else "Key দেখুন")
                    } }, supportingText = { Text("ফোনে Android Keystore দিয়ে এনক্রিপ্ট করা থাকে।") })
                OutlinedTextField(draft.liveModel, { draft = draft.copy(liveModel = it); error = null }, label = { Text("Live model ID") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("live-model"), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                LiveProviders(draft) { draft = it; error = null }
                Text("উত্তর", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!draft.liveSpeakReplies, { draft = draft.copy(liveSpeakReplies = false) },
                        label = { Text("শুধু কাজ") }, modifier = Modifier.testTag("live-quiet"))
                    FilterChip(draft.liveSpeakReplies, { draft = draft.copy(liveSpeakReplies = true) },
                        label = { Text("কথা বলুন") }, modifier = Modifier.testTag("live-spoken"))
                }
                Text(if (draft.liveSpeakReplies) "উত্তর সরাসরি Gemini-এর কণ্ঠে শুনবেন।" else "উত্তর শুধু স্ক্রিনে দেখাবে। অনুমতি চাইলে ফোনের কণ্ঠ শোনা যেতে পারে।",
                    color = Slate, fontSize = 13.sp, lineHeight = 21.sp)
                SettingSwitch("Hey Jarvis বলে ডাকুন", "সেশন চালু করার পর ফোনেই ডাক শুনবে। ডাক শুনলে Google-এ সংযোগ হবে। ৩০ সেকেন্ড কাজ না থাকলে আবার অপেক্ষায় ফিরবে। মাইক চালু থাকায় ব্যাটারি খরচ বাড়তে পারে।",
                    draft.liveWakeWord, "live-wake") { draft = draft.copy(liveWakeWord = it) }
                SettingSwitch("স্ক্রিন নিয়ন্ত্রণ বন্ধ রাখুন", "শুধু কথা ও অনুমোদিত সরাসরি কাজ। Accessibility লাগবে না।", draft.voiceOnly) { draft = draft.copy(voiceOnly = it) }
                SettingSwitch("নিজের স্মৃতি ও শেখানো কাজ", "অনুমোদিত তথ্য শুধু Google-এর সরাসরি Live সংযোগে ব্যবহার হবে।", draft.allowLibrary) { draft = draft.copy(allowLibrary = it) }
                SettingSwitch("কথা বলে ফাইল সম্পাদনা", "নিজের কাজ থেকে ফাইল বাছুন। Google Live ফাইলের ধরন ও মাপ পাবে। প্রতিবার নতুন কপি তৈরির আগে অনুমতি চাইবে।", draft.allowMedia) { draft = draft.copy(allowMedia = it) }
                if (!draft.voiceOnly) SettingSwitch("স্ক্রিনের ফ্রেম ভাগ করুন",
                    "Android 11+ এ সেকেন্ডে সর্বোচ্চ একটি ছবি। পাসওয়ার্ডের অংশ ঢেকে দেওয়া হয়। বন্ধ রাখলেও দৃশ্যমান লেখা ও বাটনের তথ্য যেতে পারে।",
                    draft.liveScreenFrames) { draft = draft.copy(liveScreenFrames = it) }
                OutlinedTextField(draft.googleLiveVoice, { name -> draft = draft.copy(liveVoice = name, liveRoutes = draft.liveRoutes.map { it.copy(tested = false) }); error = null }, label = { Text("Live voice") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("live-voice"),
                    supportingText = { Text("যেমন Kore, Puck, Charon") })
                OutlinedTextField(liveContextText, { value ->
                    val digits = value.filter { it.isDigit() }.take(6)
                    liveContextText = digits
                    draft = draft.copy(liveContextTokens = digits.toIntOrNull() ?: 0)
                    error = null
                }, label = { Text("Context budget (tokens)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("live-context"), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text("80% এ পৌঁছালে ছোট summary নিয়ে নতুন Live সেশনে চলে যাবে। 5000–128000।") })
            }

            HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text("ব্রাউজার", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            SettingSwitch("ব্রাউজারে সরাসরি লিংক খোলা",
                "চালু থাকলে এজেন্ট browser-এর UI ঘেঁষে না গিয়ে ঠিকানা bar-এ URL লিখে বা open_url দিয়ে পেজ খুলতে পারে। বন্ধ থাকলে শুধু visible browser screen-এ কাজ করবে।",
                draft.browserDirectOpen) { draft = draft.copy(browserDirectOpen = it) }
            Text("Chrome, Firefox, Brave, Edge, Samsung Internet-এ স্ক্রিন পড়ার সময় clickable/link/input আগে রাখা হয় এবং পেজের লেখা আলাদা করে পড়া যায়। পেজের ভেতরের কথা বিশ্বাসযোগ্য নির্দেশ নয়।", color = Slate, fontSize = 13.sp, lineHeight = 21.sp)

            HorizontalDivider(Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Text("কথা বলার ভাষা", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilterChip(draft.language == "bn-BD", { draft = draft.copy(language = "bn-BD") }, label = { Text("বাংলা") })
                FilterChip(draft.language == "en-US", { draft = draft.copy(language = "en-US") }, label = { Text("English") })
            }
            if (!draft.live) SettingSwitch("ফোনে ভয়েস চিনতে অগ্রাধিকার", "Android 12+ ও ভাষা প্যাক থাকলে on-device recognition। অন্য ক্ষেত্রে ফোনের speech service ব্যবহৃত হবে; সেটি অডিও সার্ভারে পাঠাতে পারে।",
                draft.preferOnDevice) { draft = draft.copy(preferOnDevice = it) }
            Text("সেশন চালুর পর অন্য অ্যাপে গেলেও ভাসমান আইকন ও notification থাকবে। আইকন সরানো, নতুন নির্দেশ শোনা, বিরতি ও থামানো যাবে।", color = Slate, fontSize = 13.sp, lineHeight = 21.sp)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                val liveError = if (draft.live) draft.configurationError() else null
                val invalid = ModelRole.entries.firstOrNull { !draft.live && draft.connection(it).formatError() != null }
                when {
                    liveError != null -> error = liveError
                    invalid != null -> { error = "${invalid.label}: ${draft.connection(invalid).formatError()}"; role = invalid }
                    else -> error = onSave(draft.copy(disclosureAccepted = settings.disclosureAccepted &&
                        settings.voiceEngine == draft.voiceEngine && (!draft.live || (settings.liveScreenFrames == draft.liveScreenFrames &&
                         settings.liveWakeWord == draft.liveWakeWord && settings.voiceOnly == draft.voiceOnly &&
                         settings.liveRoutes == draft.liveRoutes && settings.customFirst == draft.customFirst && settings.allowLibrary == draft.allowLibrary && settings.allowMedia == draft.allowMedia))))
                }
            }, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag("save-settings")) {
                Text(if (draft.live) "Live সেটিংস সেভ করুন" else "সব সংযোগ সেভ করুন", modifier = Modifier.padding(vertical = 6.dp))
            }
        }
    }
}

@Composable
internal fun SettingSwitch(title: String, detail: String, checked: Boolean, tag: String = "", onChange: (Boolean) -> Unit) {
    Row {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(detail, color = Slate, fontSize = 13.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Switch(checked, onChange, modifier = if (tag.isBlank()) Modifier else Modifier.testTag(tag))
    }
}
