package com.example.instantvoicetranslate.asr

import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Silero VAD through the bundled sherpa-onnx AAR.
 *
 * Candidate settings from the specification, expressed against the verified
 * AAR API: 16 kHz mono, threshold 0.5, minimum silence 0.35 s, minimum speech
 * 0.25 s, window 512, two VAD threads.
 */
@Singleton
class SherpaVadBackend @Inject constructor() : VadBackend {

    companion object {
        private const val TAG = "SherpaVadBackend"
        const val SAMPLE_RATE = 16000
        private const val THRESHOLD = 0.5f
        private const val MIN_SILENCE_SECONDS = 0.35f
        private const val MIN_SPEECH_SECONDS = 0.25f
        private const val WINDOW_SIZE = 512
        private const val NUM_THREADS = 2
    }

    private var vad: Vad? = null

    /** Open the VAD with the given model file and forced-endpoint limit. */
    fun open(modelPath: String, maxSpeechSeconds: Float) {
        release()
        val config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelPath,
                threshold = THRESHOLD,
                minSilenceDuration = MIN_SILENCE_SECONDS,
                minSpeechDuration = MIN_SPEECH_SECONDS,
                windowSize = WINDOW_SIZE,
                maxSpeechDuration = maxSpeechSeconds,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = NUM_THREADS,
            provider = "cpu",
            debug = false,
        )
        vad = Vad(config = config)
        Log.i(TAG, "VAD opened: model=$modelPath maxSpeechSeconds=$maxSpeechSeconds")
    }

    override fun accept(samples: FloatArray) {
        vad?.acceptWaveform(samples)
    }

    override fun isSpeechDetected(): Boolean = vad?.isSpeechDetected() ?: false

    override fun hasCompletedSegment(): Boolean = vad?.let { !it.empty() } ?: false

    override fun pollCompletedSegment(): VadSegment? {
        val current = vad ?: return null
        if (current.empty()) return null
        val segment = current.front()
        current.pop()
        return VadSegment(segment.start, segment.samples)
    }

    override fun flush() {
        vad?.flush()
    }

    override fun reset() {
        vad?.reset()
    }

    override fun release() {
        vad?.release()
        vad = null
    }
}