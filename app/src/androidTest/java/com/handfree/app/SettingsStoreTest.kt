package com.handfree.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.handfree.app.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsStoreTest {
    @Test fun persistsThreeProfilesWithoutPlaintextKeys() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("hand_free_settings", 0)
        val store = SettingsStore(context)
        val original = store.load()
        val settings = AppSettings(
            agent = ModelConnection(apiKey = "fake-agent-secret", supportsVision = false),
            vision = ModelConnection.defaults(ModelRole.Vision, ApiProvider.OpenAiCompatible).copy(apiKey = "fake-vision-secret", useAgentKey = false),
            speech = ModelConnection.defaults(ModelRole.Speech).copy(apiKey = "fake-speech-secret", useAgentKey = false),
            liveKey = "fake-live-secret", liveSpeakReplies = true, liveVoice = "Kore",
            visionMode = VisionMode.Separate,
            voice = "Puck",
        )
        try {
            store.save(settings)
            assertEquals(settings, store.load())
            val onDisk = preferences.all.values.joinToString()
            listOf("fake-agent-secret", "fake-vision-secret", "fake-speech-secret", "fake-live-secret").forEach { assertFalse(onDisk.contains(it)) }
        } finally { store.save(original) }
    }
}
