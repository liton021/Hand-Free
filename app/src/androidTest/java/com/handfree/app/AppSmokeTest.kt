package com.handfree.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun personalSettingsAreReachableWithoutStartingAMicrophone() {
        compose.onNodeWithText("নিজের কাজ ও শেখানো ধাপ").performScrollTo().performClick()
        compose.onNodeWithText("ফোনে রাখা তথ্য").assertIsDisplayed()
        screenshot("personal-notes")
        compose.onNodeWithTag("personal-1").performClick()
        compose.onNodeWithText("দেখে শেখো").performScrollTo().assertIsDisplayed()
        screenshot("personal-teaching")
        compose.onNodeWithTag("personal-2").performScrollTo().performClick()
        compose.onNodeWithTag("media-caption").performScrollTo().assertIsDisplayed()
        screenshot("personal-media")
        compose.onNodeWithTag("personal-3").performScrollTo().performClick()
        compose.onNodeWithText("Gmail-সহ সংযোগ").performScrollTo().assertIsDisplayed()
        screenshot("personal-workspace")
        compose.onNodeWithContentDescription("ফিরে যান").performClick()
        compose.onNodeWithText("কথা শুরু করুন").assertIsDisplayed()
    }

    @Test fun homeAndProviderSettingsAreUsable() {
        compose.onNodeWithText("ফোনে কী করতে চান?").assertIsDisplayed()
        compose.onNodeWithText("কথা শুরু করুন").assertIsDisplayed()
        screenshot("home")
        compose.onNodeWithContentDescription("সেটিংস").performClick()
        compose.onNodeWithTag("voice-engine-GeminiLive").assertIsSelected()
        compose.onNodeWithTag("live-key").assertIsDisplayed()
        compose.onNodeWithText("gemini-4-live").assertIsDisplayed()
        compose.onNodeWithTag("live-quiet").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("live-spoken").performClick().assertIsSelected()
        compose.onNodeWithTag("voice-engine-Classic").performClick()
        compose.onNodeWithTag("api-endpoint").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("model-id").performScrollTo().assertIsDisplayed()
        screenshot("settings")
        compose.onNodeWithTag("role-Vision").performClick()
        compose.onNodeWithText("স্ক্রিন বোঝার পদ্ধতি").assertIsDisplayed()
        screenshot("vision-settings")
        compose.onNodeWithTag("role-Speech").performClick()
        compose.onNodeWithText("API দিয়ে কণ্ঠ").assertIsDisplayed()
        compose.onNodeWithTag("model-id").performScrollTo().assertIsDisplayed()
        screenshot("speech-settings")
        compose.onNodeWithTag("provider-OpenAiCompatible").performScrollTo().performClick()
        compose.onNodeWithText("gpt-4o-mini-tts").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("voice-name").performScrollTo()
        compose.onNodeWithText("alloy").assertIsDisplayed()
        compose.onNodeWithTag("voice-engine-GeminiLive").performClick()
        compose.onNodeWithTag("live-spoken").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("live-quiet").performClick().assertIsSelected()
        compose.onNodeWithTag("live-model").performScrollTo().assertIsDisplayed()
        screenshot("live-settings")
        compose.onNodeWithTag("live-voice").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Kore").assertIsDisplayed()
        compose.onNodeWithTag("live-context").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("save-settings").performScrollTo().performClick()
        compose.onNodeWithText("Gemini Live-এর জন্য Google API key দিন।").performScrollTo().assertIsDisplayed()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = instrumentation.targetContext.getExternalFilesDir("screenshots")!!
        directory.mkdirs()
        // Compose waits for a rendered frame before PixelCopy; UiAutomation can
        // otherwise return the previous screen immediately after navigation.
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val image = File(directory, "$name.png")
        image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        // Gradle uninstalls the tested app on completion, deleting app-scoped files.
        // Preserve the pictures in shared storage on this disposable CI emulator.
        listOf("mkdir -p /sdcard/Download/hand-free-screenshots", "cp ${image.absolutePath} /sdcard/Download/hand-free-screenshots/$name.png").forEach { command ->
            instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
            }
        }
    }
}
