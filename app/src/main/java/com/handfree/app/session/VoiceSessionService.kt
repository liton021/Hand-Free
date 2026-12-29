package com.handfree.app.session

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.handfree.app.MainActivity
import com.handfree.app.R
import com.handfree.app.accessibility.AccessibilityDevice
import com.handfree.app.accessibility.AccessibilityState
import com.handfree.app.accessibility.HandFreeAccessibilityService
import com.handfree.app.agent.*
import com.handfree.app.data.ModelRole
import com.handfree.app.data.SettingsStore
import com.handfree.app.data.SpeechMode
import com.handfree.app.data.VoiceEngine
import com.handfree.app.voice.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.selects.select

class VoiceSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Job? = null
    private var stateWatcher: Job? = null
    private var input: VoiceInput? = null
    private var output: SpeechOutput? = null
    private var approvalVoice: SpeechOutput? = null
    private var speakReplies = false
    private var language = "bn-BD"
    private var stopping = false

    /**
     * Permissions are always spoken, even when replies are quiet, but only for
     * the duration of a confirmation: the engine is created on the first prompt
     * and released afterwards so a quiet session keeps no TTS resources.
     */
    private suspend fun <T> withApprovalVoice(block: suspend (SpeechOutput) -> T): T {
        // The recognizer is a session-wide resource shared by commands and
        // approvals; never create it here.
        check(input != null) { "Speech recognition is not ready." }
        val shared = output
        // A cloud voice may be configured while replies are quiet; approval
        // lines go through it only when it exists, otherwise the phone's TTS.
        if (shared != null) return block(shared)
        val voice = approvalVoice ?: VoiceOutput(this, language).also { approvalVoice = it }
        return block(voice)
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> { stopSession(); return START_NOT_STICKY }
            LISTEN -> { if (session != null) SessionStore.requestListen() else stopSelf(); return START_NOT_STICKY }
            PAUSE -> { if (session != null) SessionStore.requestPause() else stopSelf(); return START_NOT_STICKY }
        }
        if (session != null || stopping) return START_NOT_STICKY
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            SessionStore.failure("সেশন চালুর আগে মাইক্রোফোনের অনুমতি দিন।")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, 1, notification(SessionState()),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (_: RuntimeException) {
            SessionStore.failure("Hand Free অ্যাপ সামনে রেখে সেশন চালু করুন।")
            stopSelf()
            return START_NOT_STICKY
        }
        SessionStore.begin(SessionPhase.Connecting)
        stateWatcher = scope.launch {
            SessionStore.state.collect { state ->
                if (state.active) runCatching { getSystemService(NotificationManager::class.java).notify(1, notification(state)) }
            }
        }
        session = scope.launch {
            try { runSession() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val message = when (error) {
                    is SpeechInputException, is ProviderException, is IllegalStateException, is IllegalArgumentException -> error.message.orEmpty()
                    else -> "সেশন চালানো যায়নি। সংযোগ ও ফোনের অনুমতি দেখে আবার শুরু করুন।"
                }.ifBlank { "সেশন থেমেছে। আবার শুরু করুন।" }
                SessionStore.failure(message)
                SessionStore.event("assistant", message)
            } finally {
                SessionStore.finish()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runSession() {
        val settings = SettingsStore(this).load()
        check(settings.disclosureAccepted) { "সেশন ব্যবহারের আগে তথ্য পাঠানোর সম্মতি দিন।" }
        check((settings.live && settings.voiceOnly) || HandFreeAccessibilityService.connected.value) {
            if (AccessibilityState.isEnabledInSettings(this)) "Accessibility চালু দেখাচ্ছে, কিন্তু Hand Free-র service কাজ করছে না। Settings → Accessibility-তে Hand Free বন্ধ করে আবার চালু করুন।"
            else "ফোনের Accessibility settings থেকে Hand Free চালু করুন।"
        }
        val configurationError = settings.configurationError()
        // Keep the session honest if Android stops the accessibility service
        // mid-task (package update, OEM kill): tell the user once instead of
        // failing every later action with a generic error.
        scope.launch {
            HandFreeAccessibilityService.connected.drop(1).filter { !it }.collect {
                if (SessionStore.state.value.active) {
                    SessionStore.event("notice", "Accessibility সংযোগ বন্ধ হয়েছে। Settings → Accessibility-তে Hand Free আবার চালু করুন।")
                }
            }
        }
        if (settings.voiceEngine == VoiceEngine.GeminiLive) {
            check(configurationError == null) { configurationError.orEmpty() }
            GeminiLiveSession(applicationContext, settings, AccessibilityDevice(), onStop = ::stopSession).run()
            return
        }
        speakReplies = settings.speakReplies
        language = settings.language
        input = VoiceInput(this, settings.language, settings.preferOnDevice)
        output = if (configurationError == null && speakReplies && settings.speechMode == SpeechMode.Cloud) {
            CloudVoiceOutput(this, settings) { SessionStore.event("notice", it) }
        }
            else VoiceOutput(this, settings.language)
        val device = AccessibilityDevice()
        val engine = if (configurationError == null) {
            val model = ModelFactory.create(settings.resolved(ModelRole.Agent))
            val inspector = RoutedScreenInspector(settings, device)
            AgentEngine(model, device, ::confirm, onStep = { description ->
                SessionStore.phase(SessionPhase.Acting)
                SessionStore.event("action", description)
            }, inspector = ScreenInspector { question, screen ->
                SessionStore.event("action", "স্ক্রিন দেখছি: $question")
                inspector.inspect(question, screen)
            }, onAssistantDelta = SessionStore::responseDelta, onModelRequest = { SessionStore.phase(SessionPhase.Thinking) },
                onNotify = { summary ->
                    SessionStore.phase(SessionPhase.Acting)
                    SessionStore.event("notice", summary)
                })
        } else {
            SessionStore.event("notice", "হোম, স্ক্রল ও অ্যাপ খোলা যাবে। অন্য কাজের জন্য মডেল সেটিংস দেখুন।")
            null
        }
        // The microphone service stays visible across apps until the user ends it.
        // Silence pauses recognition; the bubble can restart it without opening the activity.
        var paused = false
        while (currentCoroutineContext().isActive) {
            if (paused) {
                SessionStore.phase(SessionPhase.Paused)
                if (SessionStore.controls.receive() == SessionControl.Pause) continue
                paused = false
            }
            when (runTurn(engine, device, configurationError)) {
                TurnResult.Stop -> return
                TurnResult.Pause -> paused = true
                TurnResult.Continue, TurnResult.Listen -> Unit
            }
        }
    }

    private enum class TurnResult { Continue, Pause, Stop, Listen }

    private suspend fun runTurn(engine: AgentEngine?, device: AccessibilityDevice, configurationError: String?): TurnResult = coroutineScope {
        val turn = async {
            SessionStore.phase(SessionPhase.Listening)
            var prepared: Pair<String, InstantCommand>? = null
            val command = listen { partial ->
                val transcript = partial.trim()
                val instant = runCatching { InstantCommands.match(transcript, device::resolveApp) }.getOrNull()
                if (instant != null) prepared = transcript to instant
                instant != null && InstantCommands.canStartEarly(transcript)
            } ?: return@async TurnResult.Pause
            if (VoiceCommands.isStop(command)) return@async TurnResult.Stop
            if (VoiceCommands.isPause(command)) return@async TurnResult.Pause
            SessionStore.event("user", command)
            val instant = prepared?.takeIf { (partial, _) -> partial == command }?.second
                ?: runCatching { InstantCommands.match(command, device::resolveApp) }.getOrNull()
            if (instant != null) {
                SessionStore.phase(SessionPhase.Acting)
                SessionStore.event("action", instant.action.description)
                val result = runInstant(device, instant)
                SessionStore.event("assistant", result)
                say(result)
                return@async TurnResult.Continue
            }
            val answer = if (engine == null) {
                configurationError ?: "এই নির্দেশের জন্য Settings-এ AI সংযোগ দিন।"
            } else try { engine.run(command) }
            catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                "এই কাজে তিন মিনিটের সময়সীমা হয়েছে। পরের নির্দেশ দিন।"
            }
            SessionStore.event("assistant", answer)
            say(answer)
            TurnResult.Continue
        }
        try {
            select {
                turn.onAwait { it }
                SessionStore.controls.onReceive { control ->
                    SessionStore.clearResponse()
                    if (control == SessionControl.Pause) TurnResult.Pause else TurnResult.Listen
                }
            }
        } finally { withContext(NonCancellable) { turn.cancelAndJoin() } }
    }

    /** Deterministic actions avoid a model/network round trip for common commands. */
    private suspend fun runInstant(device: AccessibilityDevice, command: InstantCommand): String {
        val action = command.action
        when (action.kind) {
            "home", "back", "recents", "notifications" -> {
                val result = device.navigate(action)
                if (!result.success) return "এই দ্রুত কাজটি এখন চালানো যায়নি।"
                return when (action.kind) {
                    "home" -> "হোম স্ক্রিনে গিয়েছি।"
                    "back" -> "পেছনে ফিরেছি।"
                    "recents" -> "সাম্প্রতিক অ্যাপ দেখিয়েছি।"
                    else -> "নোটিফিকেশন নেমে এসেছে।"
                }
            }
            "launch_app" -> {
                SessionStore.event("notice", action.description)
                val result = device.navigate(action)
                if (!result.success) return "অ্যাপটি এখন খোলা যায়নি।"
                val screen = device.observeAfterAction(ScreenSnapshot("launching", emptyList()), action.settleMillis())
                return if (screen.packageName == action.packageName) "অ্যাপ খুলেছে।" else "অ্যাপ খোলার নির্দেশ পাঠিয়েছি।"
            }
        }
        val original = device.observe()
        var screen = original
        repeat(command.repeat) {
            currentCoroutineContext().ensureActive()
            if (screen.packageName != original.packageName) return "স্ক্রল করার সময় অ্যাপ বদলে গেছে।"
            val policy = ActionPolicy.assess(action, screen)
            if (policy.risk == ActionRisk.UserOnly) return "এই দ্রুত কাজটি নিরাপত্তার কারণে চালানো যায়নি।"
            val approval = if (policy.risk == ActionRisk.Confirm) {
                ActionApproval.request(action, screen, device::elapsedRealtime) { confirm(policy.summary) }
                    ?: return "অনুমতি পাওয়া যায়নি। কাজটি বাতিল হয়েছে।"
            } else null
            currentCoroutineContext().ensureActive()
            val result = device.execute(action, screen, approval)
            if (!result.success) return "এই স্ক্রিনে নির্দেশটি চালানো যায়নি। আবার চেষ্টা করুন।"
            screen = device.observeAfterAction(screen, action.settleMillis())
        }
        return if (action.kind == "scroll") {
            if (screen.packageName == original.packageName && screen.token != original.token) "স্ক্রল করেছি।"
            else "স্ক্রলের নির্দেশ দিয়েছি।"
        } else "Android নির্দেশটি গ্রহণ করেছে।"
    }

    private suspend fun listen(attempts: Int = 3, onSpeechEnd: (String) -> Boolean = { false }): String? {
        repeat(attempts) {
            try {
                val text = withTimeoutOrNull(25_000) { input!!.listen(SessionStore::partial, onSpeechEnd) }.orEmpty().trim()
                if (text.isNotBlank()) return text
            } catch (error: SpeechInputException) { if (!error.retryable) throw error }
            delay(800)
        }
        return null
    }

    private suspend fun say(text: String) {
        if (!speakReplies) {
            SessionStore.response(text)
            return
        }
        SessionStore.speaking(text)
        // A TTS failure must not end the session; the text is already on screen.
        runCatching { output?.speak(text) }
        delay(450)
    }

    private suspend fun confirm(description: String): Boolean = coroutineScope {
        val approval = SessionStore.requestApproval(description)
        try {
            val spoken = async {
                // Say the prompt and wait for it to finish before listening, otherwise
                // the microphone hears the TTS and the user's yes/no is lost.
                withApprovalVoice { voice ->
                    runCatching { voice.speak(VoiceApproval.prompt(description)) }
                    delay(450)
                    repeat(3) {
                        val text = listen(2) ?: return@withApprovalVoice false
                        if (VoiceCommands.isStop(text)) {
                            stopSession()
                            throw CancellationException("Voice session stopped by the user")
                        }
                        VoiceApproval.parse(text)?.let { return@withApprovalVoice it }
                        runCatching { voice.speak(VoiceApproval.retryPrompt()) }
                        delay(450)
                    }
                    false
                }
            }
            // The bubble's yes/no button resolves immediately; a spoken answer
            // can take a while. Keep the approval open until one of them answers.
            try { withTimeoutOrNull(ActionApproval.TIMEOUT_MILLIS) { select { approval.response.onAwait { it }; spoken.onAwait { it } } } ?: false }
            finally { withContext(NonCancellable) { spoken.cancelAndJoin() } }
        } finally { SessionStore.clearApproval(approval) }
    }

    private fun stopSession() {
        stopping = true
        session?.cancel()
        SessionStore.finish()
        stopSelf()
    }

    private fun notification(state: SessionState): android.app.Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun control(action: String, code: Int) = PendingIntent.getService(this, code,
            Intent(this, VoiceSessionService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Hand Free · ${state.phase.label}")
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentText("ভাসমান আইকনে বিস্তারিত দেখুন বা এখান থেকে সেশন থামান।")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_notification, "আবার শুনুন", control(LISTEN, 2))
            .addAction(R.drawable.ic_notification, "বিরতি", control(PAUSE, 3))
            .addAction(R.drawable.ic_notification, "থামান", control(STOP, 1)).build()
    }

    override fun onDestroy() {
        input?.close()
        output?.close()
        approvalVoice?.close()
        input = null
        output = null
        approvalVoice = null
        stopping = false
        // The service instance is finished: cancel last so the callbacks above
        // can still post their cleanup, and nothing later reuses this scope.
        stateWatcher?.cancel()
        stateWatcher = null
        scope.cancel()
        SessionStore.finish()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "hand_free_voice"
        private const val STOP = "com.handfree.app.STOP_SESSION"
        private const val LISTEN = "com.handfree.app.LISTEN"
        private const val PAUSE = "com.handfree.app.PAUSE"
    }
}
