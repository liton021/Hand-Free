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
import com.handfree.app.data.SettingsStore
import com.handfree.app.session.SessionStore
import com.handfree.app.session.VoiceSessionService
import com.handfree.app.ui.HandFreeTheme
import com.handfree.app.ui.HomeScreen
import com.handfree.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private lateinit var store: SettingsStore
    private var settings by mutableStateOf(AppSettings())
    private var editing by mutableStateOf(false)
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
        store = SettingsStore(this)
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
                }) else HomeScreen(
                    settings, session, accessibility, microphone, uiError,
                    onSettings = { editing = true },
                    onAccessibility = { withConsent("accessibility") },
                    onMicrophone = { requestMicrophone(false) },
                    onStart = ::start,
                    onStop = { SessionStore.finish(); stopService(Intent(this, VoiceSessionService::class.java)) },
                    onApprove = SessionStore::resolveApproval,
                    onClear = SessionStore::clear,
                    onListen = SessionStore::requestListen,
                    onPause = SessionStore::requestPause,
                )
                if (consentAction != null) AlertDialog(
                    onDismissRequest = { consentAction = null },
                    title = { Text("ফোনে কাজ করার অনুমতি") },
                    text = { Text("Hand Free আপনার নির্দেশে Accessibility দিয়ে অন্য অ্যাপের দৃশ্যমান লেখা ও বাটন পড়বে এবং ট্যাপ, লেখা বসানো ও স্ক্রল করবে।\n\nআপনার নির্দেশ, UI-এর লেখা ও অ্যাপের নাম মূল মডেলের সেবায় যাবে। দেখতে চাইলে screenshot মূল বা আলাদা vision সেবায় যাবে। Password হিসেবে চিহ্নিত ফিল্ডের লেখা ও ছবির অংশ ঢেকে দেওয়া হয়; বাকি দৃশ্যমান তথ্য ছবিতে থাকতে পারে। উত্তর কণ্ঠে বলুন চালু থাকলে বলা উত্তর নির্বাচিত TTS সেবায় যাবে; নাহলে উত্তর ফোনেই দেখানো হবে।\n\nGemini Live মোড চালু থাকলে মাইক্রোফোনের অডিও ধারাবাহিকভাবে Google Live সেশনে যাবে এবং চালু থাকলে শুধু স্ক্রিন বদলালে স্ক্রিনশট (password অংশ ঢাকা) Live মডেলে যাবে; সেশন থামালে বা বিরতি দিলে পাঠানো বন্ধ হবে।\n\nসেশন চালু রেখে অন্য অ্যাপে কাজ করা যাবে। ভাসমান আইকন বা notification থেকে বিরতি ও থামানো যাবে।") },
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
            !settings.disclosureAccepted -> withConsent("start")
            accessibility != AccessibilityStatus.Connected -> openAccessibility()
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
