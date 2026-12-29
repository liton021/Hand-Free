package com.handfree.app.agent

import org.junit.Assert.*
import org.junit.Test

class SpeechOnsetTest {
    private fun pulse(size: Int = 640, amplitude: Int = 6000): ByteArray = ByteArray(size * 2).also { pcm ->
        repeat(size) { i ->
            val sample = if ((i / 40) % 2 == 0) amplitude else -amplitude
            pcm[i * 2] = sample.toByte()
            pcm[i * 2 + 1] = (sample shr 8).toByte()
        }
    }

    @Test fun onsetIsOnlyASustainedSignalAndMustRearmAfterQuiet() {
        val hint = SpeechOnset()
        val pcm = pulse()
        assertFalse(hint.detect(pcm, pcm.size))
        assertTrue(hint.detect(pcm, pcm.size))
        assertEquals(80L, hint.windowMillis)
        repeat(100) { assertFalse(hint.detect(pcm, pcm.size)) }
        repeat(5) { assertFalse(hint.detect(ByteArray(1280), 1280)) }
        assertFalse(hint.detect(pcm, pcm.size))
        assertTrue(hint.detect(pcm, pcm.size))
        hint.reset()
        assertFalse(hint.detect(pcm, pcm.size))
    }

    @Test fun silenceDcLowAmplitudeClicksAndFastCrossingsAreNotSpeech() {
        val hint = SpeechOnset()
        val dc = ByteArray(1280) { if (it % 2 == 0) 0 else 100 }
        val hiss = ByteArray(1280) { if (it % 4 < 2) 127 else -127 }
        repeat(100) {
            assertFalse(hint.detect(ByteArray(1280), 1280))
            assertFalse(hint.detect(dc, dc.size))
            assertFalse(hint.detect(hiss, hiss.size))
            assertFalse(hint.detect(pulse(amplitude = 100), 1280))
        }
        hint.reset()
        assertFalse(hint.detect(pulse(),1280))
        assertFalse(hint.detect(ByteArray(1280), 1280))
        assertFalse(hint.detect(pulse(),1280))
        assertFalse(hint.detect(ByteArray(1),1))
        assertFalse(hint.detect(ByteArray(1),2))
    }

    @Test fun soundDoesNotAuthorizeAnyAction() {
        val control = LiveControl()
        val hint = SpeechOnset()
        val pcm = pulse()
        hint.detect(pcm,pcm.size)
        if (hint.detect(pcm,pcm.size)) control.invalidate()
        assertNull(control.start("sound-is-not-consent",true))
        control.userSpoke()
        val task = control.start("before-sound",true)!!
        control.invalidate()
        assertFalse(control.valid(task))
        assertNull(control.start("after-sound",true))
    }
}
