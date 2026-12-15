package com.example.instantvoicetranslate.asr

import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SenseVoice INT8 recognizer for Phrase only mode.
 *
 * It never emits drafts: each segment is decoded once, when the boundary owner
 * closes it, and the detected language is reported with the finalized original.
 */
@Singleton
class SenseVoiceRecognizer @Inject constructor() : SpeechRecognizer {

    companion object {
        private const val TAG = "SenseVoiceRecognizer"
        private const val SAMPLE_RATE = 16000
        private const val MODEL_FILE = "model.int8.onnx"
        private const val TOKENS_FILE = "tokens.txt"

        /**
         * SenseVoice may leave language, emotion and event markers in the text.
         * They are stripped before display and export; the language is read from
         * the dedicated result field instead.
         */
        private val TAG_REGEX = Regex("<\\|[^|]*\\|>")
    }

    private val _drafts = MutableSharedFlow<SegmentDraft>(replay = 0, extraBufferCapacity = 1)
    override val drafts: SharedFlow<SegmentDraft> = _drafts.asSharedFlow()

    private val _isReady = MutableStateFlow(false)
    override val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _currentLanguage = MutableStateFlow("")
    override val currentLanguage: StateFlow<String> = _currentLanguage.asStateFlow()

    private var recognizer: OfflineRecognizer? = null
    private val buffer = mutableListOf<FloatArray>()
    private var openSegmentId = -1L

    override suspend fun initialize(modelDir: String, language: String): Unit = withContext(Dispatchers.IO) {
        try {
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = "$modelDir/$MODEL_FILE",
                        language = language,
                        useInverseTextNormalization = true,
                    ),
                    tokens = "$modelDir/$TOKENS_FILE",
                    numThreads = 4,
                    debug = false,
                    provider = "cpu",
                ),
                decodingMethod = "greedy_search",
            )

            recognizer?.release()
            recognizer = OfflineRecognizer(config = config)
            _currentLanguage.value = language
            _isReady.value = true
            Log.i(TAG, "SenseVoice initialized with language='$language'")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize SenseVoice", e)
            _isReady.value = false
            throw e
        }
    }

    override fun onSegmentStarted(segmentId: Long, epoch: Int) {
        buffer.clear()
        openSegmentId = segmentId
    }

    override fun onSegmentAudio(segmentId: Long, samples: FloatArray) {
        if (segmentId != openSegmentId) return
        buffer.add(samples)
    }

    override suspend fun onSegmentEnded(segmentId: Long, epoch: Int): SegmentFinal? {
        if (segmentId != openSegmentId) return null
        val rec = recognizer ?: return null
        val stream = rec.createStream()
        try {
            for (chunk in buffer) {
                stream.acceptWaveform(chunk, SAMPLE_RATE)
            }
            rec.decode(stream)
            val result = rec.getResult(stream)
            val text = stripTags(result.text)
            val detected = result.lang.takeIf { it.isNotBlank() }
            return if (text.isNotBlank()) {
                SegmentFinal(segmentId, epoch, text, detected)
            } else {
                null
            }
        } finally {
            try {
                stream.release()
            } catch (e: Exception) {
                Log.w(TAG, "Stream release failed", e)
            }
            buffer.clear()
            openSegmentId = -1L
        }
    }

    override fun abortOpenSegment() {
        buffer.clear()
        openSegmentId = -1L
    }

    override fun release() {
        recognizer?.release()
        recognizer = null
        buffer.clear()
        openSegmentId = -1L
        _isReady.value = false
        _currentLanguage.value = ""
    }

    private fun stripTags(text: String): String = TAG_REGEX.replace(text, "").trim()
}