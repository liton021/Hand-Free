package com.handfree.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.handfree.app.accessibility.AccessibilityState
import com.handfree.app.accessibility.AccessibilityStatus
import com.handfree.app.accessibility.HandFreeAccessibilityService
import com.handfree.app.data.AppSettings
import com.handfree.app.agent.routes
import com.handfree.app.data.SettingsStore
import com.handfree.app.accessibility.Demonstration
import com.handfree.app.ui.PersonalScreen
import com.handfree.app.session.SessionStore
import com.handfree.app.session.VoiceSessionService
import com.handfree.app.ui.HandFreeTheme
import com.handfree.app.ui.HomeScreen
import com.handfree.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private lateinit var store: SettingsStore
    private var settings by mutableStateOf(AppSettings())
    private var editing by mutableStateOf(false)
    private var personal by mutableStateOf(false)
    private var microphone by mutableStateOf(false)
    private var uiError by mutableStateOf<String?>(null)
    private var consentAction by mutableStateOf<String?>(null)
    private var startAfterPermission = false
    private var accessibility by mutableStateOf(AccessibilityStatus.Disabled)
    private var resuming by mutableStateOf(0)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        microphone = hasMicrophone()
        if (microphone && startAfterPermission) launchSession()
        else if (!microphone) uiError = "ফোনের App settings থেকে Hand Free-কে মাইক্রোফোনের অনুমতি দিন।"
        startAfterPermission = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        store = SettingsStore(this)
        personal = savedInstanceState?.getBoolean("personal") == true
        settings = store.load()
        microphone = hasMicrophone()
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(Color.rgb(244, 247, 251), Color.rgb(244, 247, 251)))
        setContent {
            val session by SessionStore.state.collectAsStateWithLifecycle()
            val connected by HandFreeAccessibilityService.connected.collectAsStateWithLifecycle()
            // Android's enabled list and the live connection can disagree after an
            // update or an OEM kill; re-read both whenever this screen is resumed.
            LaunchedEffect(connected, resuming) {
                accessibility = AccessibilityState.status(this@MainActivity, connected)
            }
            HandFreeTheme {
                if (editing) SettingsScreen(settings, onBack = { editing = false }, onSave = { next ->
                    runCatching { store.save(next); settings = store.load(); editing = false; uiError = null; null }
                        .getOrElse { "সেটিংস সেভ করা যায়নি। আবার চেষ্টা করুন।" }
                }) else if (personal) PersonalScreen(
                    store,
                    canTeach = accessibility == AccessibilityStatus.Connected,
                    onBack = { personal = false },
                ) else HomeScreen(
                    settings, session, accessibility, microphone, uiError,
                    onSettings = { editing = true },
                    onAccessibility = { withConsent("accessibility") },
                    onMicrophone = { requestMicrophone(false) },
                    onStart = ::start,
                    onStop = { Demonstration.stop(); SessionStore.finish(); stopService(Intent(this, VoiceSessionService::class.java)) },
                    onApprove = SessionStore::resolveApproval,
                    onClear = SessionStore::clear,
                    onListen = SessionStore::requestListen,
                    onPause = SessionStore::requestPause,
                    onPersonal = { personal = true },
                )
                if (consentAction != null) AlertDialog(
                    onDismissRequest = { consentAction = null },
                    title = { Text("ফোনে কাজ করার অনুমতি") },
                    text = { Text(buildString {
                        if (settings.voiceOnly) append("স্ক্রিন পড়া ও নিয়ন্ত্রণ বন্ধ।\n\n") else append("সক্রিয় সেশনে আপনার নির্দেশে Accessibility দিয়ে অন্য অ্যাপের দৃশ্যমান লেখা ও বাটন পড়া, ট্যাপ ও স্ক্রল করা যাবে। অনুমতি দিলে ডকুমেন্টের কার্সরে লেখা যোগ হবে।\n\n")
                        if (settings.liveSpeakReplies) append("Gemini-এর উত্তর মিডিয়া ভলিউমে শোনা যাবে।\n\n")
                        if (settings.liveWakeWord) {
                            append("অপেক্ষার সময় মাইক শুধু ফোনে ‘Hey Jarvis’ শনাক্ত করবে। ভুল ডাকেও Live চালু হতে পারে। ")
                            append(if (settings.keepLiveAfterWake) "ডাকের পর বিরতি বা স্টপ পর্যন্ত Live-এ তথ্য পাঠানো চলবে।\n\n"
                                else "কথা ও কাজ শেষ হলে ৩০ সেকেন্ড পর আবার ডাক শুনবে।\n\n")
                        }
                        append("মাইকের অডিও যাবে নির্বাচিত সেবায়। অনুমোদিত বিকল্পে সংযোগ বদলাতে পারে। ")
                        append(settings.routes().joinToString { it.host })
                        if (settings.allowLibrary || settings.allowMedia) append("। সরাসরি Google Live-এ অনুমোদিত স্মৃতি বা ফাইলের তথ্য ব্যবহার হতে পারে।")
                        if (!settings.voiceOnly) append(if (settings.liveScreenFrames && Build.VERSION.SDK_INT >= 30) "। স্ক্রিনের লেখা ও ছবি যেতে পারে (সেকেন্ডে সর্বোচ্চ একটি)।" else "। শুধু লেখা ও বাটনের তথ্য যেতে পারে।")
                        append("\n\nপাসওয়ার্ড হিসেবে শনাক্ত অংশ ঢেকে দেওয়া হয়। অন্য ব্যক্তিগত তথ্য দৃশ্যমান থাকতে পারে। গোপন স্ক্রিনে যাওয়ার আগে ভাসমান আইকন বা নোটিফিকেশন থেকে বিরতি দিন বা সেশন থামান।")
                    }) },
                    confirmButton = { TextButton(onClick = {
                        val action = consentAction
                        runCatching {
                            val next = settings.copy(disclosureAccepted = true)
                            store.save(next)
                            settings = next
                        }
                            .onSuccess { consentAction = null; if (action == "accessibility") openAccessibility() else start() }
                            .onFailure { uiError = "সম্মতি সেভ করা যায়নি। আবার চেষ্টা করুন।"; consentAction = null }
                    }) { Text("সম্মতি দিয়ে এগিয়ে যান") } },
                    dismissButton = { TextButton(onClick = { consentAction = null }) { Text("এখন নয়") } },
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("personal", personal)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        resuming++
        if (::store.isInitialized) settings = store.load()
        microphone = hasMicrophone()
    }

    private fun hasMicrophone() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun withConsent(action: String) {
        if (!settings.disclosureAccepted) consentAction = action
        else if (action == "accessibility") openAccessibility() else start()
    }

    private fun openAccessibility() {
        runCatching { startActivity(AccessibilityState.settingsIntent(this)) }
            .onFailure { uiError = "ফোনের Settings → Accessibility → Hand Free থেকে চালু করুন।" }
    }

    private fun start() {
        uiError = null
        when {
            !settings.configured -> editing = true
            !settings.disclosureAccepted -> withConsent("start")
            !settings.voiceOnly && accessibility != AccessibilityStatus.Connected -> openAccessibility()
            else -> requestMicrophone(true)
        }
    }

    private fun requestMicrophone(startAfter: Boolean) {
        startAfterPermission = startAfter
        val needed = buildList {
            if (!hasMicrophone()) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) permissions.launch(needed.toTypedArray())
        else { startAfterPermission = false; if (startAfter) launchSession() }
    }

    private fun launchSession() {
        runCatching { ContextCompat.startForegroundService(this, Intent(this, VoiceSessionService::class.java)) }
            .onFailure { uiError = "সেশন চালু করা যায়নি। অ্যাপ সামনে রেখে আবার চেষ্টা করুন।" }
    }
}
