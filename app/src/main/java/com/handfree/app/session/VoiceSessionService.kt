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
import com.handfree.app.accessibility.HandFreeAccessibilityService
import com.handfree.app.agent.AgentEngine
import com.handfree.app.agent.AgentModel
import com.handfree.app.agent.HttpAgentModel
import com.handfree.app.agent.VoiceCommands
import com.handfree.app.data.SettingsStore
import com.handfree.app.voice.SpeechInputException
import com.handfree.app.voice.VoiceInput
import com.handfree.app.voice.VoiceOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class VoiceSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Job? = null
    private var input: VoiceInput? = null
    private var output: VoiceOutput? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (session != null) return START_NOT_STICKY
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            SessionStore.failure("সেশন চালুর আগে মাইক্রোফোনের অনুমতি দিন।")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, 1, notification(),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (_: RuntimeException) {
            SessionStore.failure("Hand Free অ্যাপ সামনে রেখে সেশন চালু করুন।")
            stopSelf()
            return START_NOT_STICKY
        }
        SessionStore.begin()
        session = scope.launch {
            try {
                withTimeout(15 * 60_000L) { runSession() }
            } catch (_: TimeoutCancellationException) {
                SessionStore.event("assistant", "১৫ মিনিট হয়েছে। নতুন সেশন চালু করতে আবার শুরু করুন।")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = when (error) {
                    is SpeechInputException, is com.handfree.app.agent.ProviderException, is IllegalStateException -> error.message.orEmpty()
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
        check(settings.configured && settings.disclosureAccepted) { "Settings থেকে AI সংযোগ ও সেশন ব্যবহারের সম্মতি দিন।" }
        check(HandFreeAccessibilityService.connected.value) { "ফোনের Accessibility settings থেকে Hand Free চালু করুন।" }
        input = VoiceInput(this, settings.language, settings.preferOnDevice)
        output = VoiceOutput(this, settings.language)
        val provider = HttpAgentModel(settings.endpoint, settings.model, settings.apiKey)
        val model = AgentModel { messages -> SessionStore.phase(SessionPhase.Thinking); provider.next(messages) }
        val engine = AgentEngine(model, AccessibilityDevice(), ::confirm, onStep = { description ->
            SessionStore.phase(SessionPhase.Acting)
            SessionStore.event("action", description)
        })
        say("প্রস্তুত আছি। কী করতে হবে বলুন।")
        while (currentCoroutineContext().isActive) {
            SessionStore.phase(SessionPhase.Listening)
            val command = listen() ?: break
            if (VoiceCommands.isStop(command)) break
            SessionStore.event("user", command)
            val answer = try { engine.run(command) }
            catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                "এই কাজে তিন মিনিটের সময়সীমা হয়েছে। পরের নির্দেশ দিন।"
            }
            SessionStore.event("assistant", answer)
            say(answer)
        }
    }

    private suspend fun listen(attempts: Int = 6): String? {
        repeat(attempts) {
            try {
                val text = withTimeoutOrNull(25_000) { input!!.listen(SessionStore::partial) }.orEmpty().trim()
                if (text.isNotBlank()) return text
            } catch (error: SpeechInputException) {
                if (!error.retryable) throw error
            }
            delay(800)
        }
        SessionStore.event("assistant", "কিছুক্ষণ কোনো নির্দেশ পাইনি। সেশন থামিয়েছি।")
        return null
    }

    private suspend fun say(text: String) {
        SessionStore.phase(SessionPhase.Speaking)
        output?.speak(text)
        delay(450) // Do not recognize the tail of the app's own speech as a command.
    }

    private suspend fun confirm(description: String): Boolean = coroutineScope {
        val approval = SessionStore.requestApproval(description)
        try {
            // Keep the confirmation visible while speaking it.
            output?.speak("এই কাজটি করব: $description। নিশ্চিত করতে হ্যাঁ, বাতিল করতে না বলুন।")
            delay(450)
            val spoken = async {
                repeat(3) {
                    val text = listen(2) ?: return@async false
                    if (VoiceCommands.isStop(text)) {
                        stopSelf()
                        throw CancellationException("Voice session stopped by the user")
                    }
                    VoiceCommands.approval(text)?.let { return@async it }
                    output?.speak("হ্যাঁ অথবা না বলুন।")
                    delay(450)
                }
                false
            }
            try {
                withTimeoutOrNull(60_000) {
                    select<Boolean> {
                        approval.onAwait { it }
                        spoken.onAwait { it }
                    }
                } ?: false
            } finally { spoken.cancel() }
        } finally { SessionStore.clearApproval() }
    }

    private fun notification(): android.app.Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, VoiceSessionService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Hand Free চালু আছে")
            .setContentText("ভয়েস নির্দেশ ও স্ক্রিন ব্যবহার করে কাজ করছে। থামাতে চাপুন।")
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_notification, "থামান", stop)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        input?.close()
        output?.close()
        SessionStore.finish()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "hand_free_voice"
        private const val STOP = "com.handfree.app.STOP_SESSION"
    }
}
