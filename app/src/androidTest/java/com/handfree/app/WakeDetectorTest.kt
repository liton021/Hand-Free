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
            val detections = listOf(120, 145, 170).count { rate ->
                detector.reset()
                var detected = false
                instrumentation.context.assets.open("wake-$rate.pcm").use { samples ->
                    while (true) {
                        val read = samples.read(pcm)
                        if (read <= 0) break
                        if (detector.heardCall(pcm, read)) detected = true
                    }
                }
                detected
            }
            android.util.Log.i("HandFree", "Synthetic wake positives: $detections / 3")
            assertTrue("None of the three synthetic Hey Jarvis utterances detected", detections > 0)
        }
    }
}
