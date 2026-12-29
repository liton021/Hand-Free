package com.handfree.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.handfree.app.data.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsStoreTest {
    @Test fun personalDataIsEncryptedAndRemovableAcrossStoreInstances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SettingsStore(context)
        val old = store.library()
        try {
            val path = LearnedPath("app.fixture", 5, "bn-BD", listOf(LearnedTap("Test Battery", "Button", "row", "Fixture power")))
            val saved = store.updateLibrary { it.remember("খরচ", "test expense").teach("পথ", path)
                .selectMedia("content://fixture/media", "fixture-file.png")
                .copy(workspace = mapOf("sheet-reference" to FileReference("sheet", "sample", "test"))) }
            assertEquals(saved, SettingsStore(context).library())
            val disk = context.getSharedPreferences("hand_free_settings", 0).getString("personal_v1", null)!!
            listOf("test expense", "Test Battery", "Fixture power", "sheet-reference", "fixture-file.png", "content://").forEach { assertFalse(disk.contains(it)) }
            store.updateLibrary { PersonalLibrary() }
            assertEquals(PersonalLibrary(), SettingsStore(context).library())
        } finally { store.updateLibrary { old } }
    }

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
