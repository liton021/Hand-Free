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
import com.handfree.app.agent.ProviderException
import com.handfree.app.data.SettingsStore
import com.handfree.app.voice.GeminiLiveSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class VoiceSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Job? = null
    private var stopping = false
    private var sessionId = -1L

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
            ServiceCompat.startForeground(this, 1, notification(SessionPhase.Connecting),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (_: RuntimeException) {
            SessionStore.failure("Hand Free অ্যাপ সামনে রেখে সেশন চালু করুন।")
            stopSelf()
            return START_NOT_STICKY
        }
        SessionStore.begin(SessionPhase.Connecting)
        sessionId = SessionStore.state.value.sessionId
        scope.launch {
            SessionStore.state.filter { it.active && it.sessionId == sessionId }.map { it.phase }.distinctUntilChanged().collect { phase ->
                runCatching { getSystemService(NotificationManager::class.java).notify(1, notification(phase)) }
            }
        }
        session = scope.launch {
            try { runSession() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val message = when (error) {
                    is ProviderException, is IllegalStateException -> error.message.orEmpty()
                    else -> "সেশন চালানো যায়নি। সংযোগ ও ফোনের অনুমতি দেখে আবার শুরু করুন।"
                }.ifBlank { "সেশন থেমেছে। আবার শুরু করুন।" }
                if (SessionStore.state.value.sessionId == sessionId) {
                    SessionStore.failure(message)
                    SessionStore.event("assistant", message)
                }
            } finally {
                finishIfCurrent()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun runSession() {
        val settings = SettingsStore(this).load()
        check(settings.disclosureAccepted) { "সেশন ব্যবহারের আগে তথ্য পাঠানোর সম্মতি দিন।" }
        settings.configurationError()?.let { throw ProviderException(it) }
        if (!settings.voiceOnly) {
            check(HandFreeAccessibilityService.connected.value) {
                if (AccessibilityState.isEnabledInSettings(this)) "Accessibility চালু দেখাচ্ছে, কিন্তু Hand Free-র service কাজ করছে না। Settings → Accessibility-তে Hand Free বন্ধ করে আবার চালু করুন।"
                else "ফোনের Accessibility settings থেকে Hand Free চালু করুন।"
            }
            scope.launch {
                HandFreeAccessibilityService.connected.drop(1).filter { !it }.collect {
                    if (SessionStore.state.value.active && SessionStore.state.value.sessionId == sessionId) {
                        SessionStore.event("notice", "Accessibility সংযোগ বন্ধ হয়েছে। Settings → Accessibility-তে Hand Free আবার চালু করুন।")
                    }
                }
            }
        }
        GeminiLiveSession(applicationContext, settings, AccessibilityDevice(), onStop = ::stopSession).run()
    }

    private fun finishIfCurrent() {
        if (SessionStore.state.value.sessionId == sessionId) SessionStore.finish()
    }

    private fun stopSession() {
        stopping = true
        session?.cancel()
        finishIfCurrent()
        stopSelf()
    }

    private fun notification(phase: SessionPhase): android.app.Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun control(action: String, code: Int) = PendingIntent.getService(this, code,
            Intent(this, VoiceSessionService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Hand Free · ${phase.label}")
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentText("অ্যাপে বিস্তারিত দেখুন বা এখান থেকে সেশন থামান।")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_notification, "আবার শুনুন", control(LISTEN, 2))
            .addAction(R.drawable.ic_notification, "বিরতি", control(PAUSE, 3))
            .addAction(R.drawable.ic_notification, "থামান", control(STOP, 1)).build()
    }

    override fun onDestroy() {
        scope.cancel()
        finishIfCurrent()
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
