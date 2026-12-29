package com.handfree.app.voice

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.Closeable

/** Used only by the mic reader. No second recorder, transcript, network or disk history. */
class WakeDetector(assets: AssetManager) : Closeable {
    private val spotter = KeywordSpotter(assets, KeywordSpotterConfig(
        modelConfig = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(
                encoder = "wake/encoder.onnx", decoder = "wake/decoder.onnx", joiner = "wake/joiner.onnx",
            ),
            tokens = "wake/tokens.txt", numThreads = 1, modelType = "zipformer2",
        ),
        keywordsFile = "wake/keywords.txt", numTrailingBlanks = 1,
    ))
    private val stream = spotter.createStream()

    fun heardCall(pcm: ByteArray, length: Int): Boolean {
        val samples = FloatArray(length / 2) { i ->
            val value = (pcm[2 * i].toInt() and 255) or (pcm[2 * i + 1].toInt() shl 8)
            value / 32768f
        }
        stream.acceptWaveform(samples, 16_000)
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
            if (spotter.getResult(stream).keyword.isNotBlank()) {
                reset()
                return true
            }
        }
        return false
    }

    fun reset() = spotter.reset(stream)
    override fun close() {
        stream.release()
        spotter.release()
    }
}
