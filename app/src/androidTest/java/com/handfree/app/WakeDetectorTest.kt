package com.handfree.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.handfree.app.voice.WakeDetector
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WakeDetectorTest {
    @Test fun nativeSpotterRejectsSilenceAndHearsSyntheticWakePhrase() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        WakeDetector(instrumentation.targetContext.assets).use { detector ->
            val pcm = ByteArray(1280)
            repeat(50) { assertFalse(detector.heardCall(pcm, pcm.size)) }
            fun heard(filename: String): Boolean {
                detector.reset()
                var detected = false
                instrumentation.context.assets.open(filename).use { samples ->
                    while (true) {
                        val read = samples.read(pcm)
                        if (read <= 0) break
                        if (detector.heardCall(pcm, read)) detected = true
                    }
                }
                return detected
            }
            val speakers = 0..5
            val positives = speakers.count { heard("wake-$it.pcm") }
            val falseWakes = speakers.count { heard("negative-$it.pcm") } + speakers.count { heard("ordinary-$it.pcm") }
            android.util.Log.i("HandFree", "Synthetic wake positives: $positives / 6, false wakes: $falseWakes / 12")
            assertEquals("Unrelated speech woke the detector", 0, falseWakes)
            assertTrue("Only $positives of six synthetic Hey Jarvis speakers detected", positives >= 4)
        }
    }
}
