package com.example.instantvoicetranslate.asr

import android.util.Log
import com.example.instantvoicetranslate.data.ModelDownloader
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlinePunctuation
import com.k2fsa.sherpa.onnx.OnlinePunctuationConfig
import com.k2fsa.sherpa.onnx.OnlinePunctuationModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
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
 * Streaming Zipformer recognizer driven by segment boundaries.
 *
 * Endpointing is disabled on purpose: phrase boundaries are owned by
 * [PhraseSegmenter], so this engine only decodes the audio of the segment it
 * is given and never finalizes on its own.
 */
@Singleton
class SherpaOnnxRecognizer @Inject constructor() : SpeechRecognizer {

    companion object {
        private const val TAG = "SherpaOnnxRecognizer"
        private const val SAMPLE_RATE = 16000
    }

    private val _drafts = MutableSharedFlow<SegmentDraft>(
        replay = 0,
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val drafts: SharedFlow<SegmentDraft> = _drafts.asSharedFlow()

    private val _isReady = MutableStateFlow(false)
    override val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _currentLanguage = MutableStateFlow("")
    override val currentLanguage: StateFlow<String> = _currentLanguage.asStateFlow()

    private var recognizer: OnlineRecognizer? = null
    private var punctuation: OnlinePunctuation? = null
    private var stream: OnlineStream? = null
    private var openSegmentId = -1L
    private var openEpoch = 0
    private var lastDraftText = ""

    override suspend fun initialize(modelDir: String, language: String): Unit = withContext(Dispatchers.IO) {
        try {
            val langConfig = ModelDownloader.getLanguageConfig(language)
                ?: throw IllegalArgumentException("No ASR model config for language: $language")

            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "$modelDir/${langConfig.encoderFile}",
                        decoder = "$modelDir/${langConfig.decoderFile}",
                        joiner = "$modelDir/${langConfig.joinerFile}",
                    ),
                    tokens = "$modelDir/tokens.txt",
                    modelType = langConfig.modelType,
                    numThreads = 4,
                    debug = false,
                    provider = "cpu",
                ),
                // Boundaries are owned by PhraseSegmenter; never self-endpoint.
                enableEndpoint = false,
                decodingMethod = "greedy_search",
            )

            releaseStream()
            recognizer?.release()
            recognizer = OnlineRecognizer(config = config)
            _currentLanguage.value = language
            _isReady.value = true
            Log.i(TAG, "Streaming recognizer initialized for '$language'")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize recognizer for '$language'", e)
            _isReady.value = false
            throw e
        }
    }

    override fun initializePunctuation(modelDir: String) {
        punctuation?.release()
        val onnxFile = java.io.File("$modelDir/model.int8.onnx")
        val bpeFile = java.io.File("$modelDir/bpe.vocab")
        if (!onnxFile.exists() || !bpeFile.exists()) {
            Log.w(TAG, "Punctuation files missing, continuing without punctuation")
            punctuation = null
            return
        }
        try {
            val config = OnlinePunctuationConfig(
                model = OnlinePunctuationModelConfig(
                    cnnBilstm = onnxFile.absolutePath,
                    bpeVocab = bpeFile.absolutePath,
                    numThreads = 2,
                )
            )
            punctuation = OnlinePunctuation(config = config)
            Log.i(TAG, "Punctuation initialized")
        } catch (e: Exception) {
            Log.e(TAG, "Punctuation init failed", e)
            punctuation = null
        }
    }

    override fun onSegmentStarted(segmentId: Long, epoch: Int) {
        releaseStream()
        val rec = recognizer ?: return
        stream = rec.createStream()
        openSegmentId = segmentId
        openEpoch = epoch
        lastDraftText = ""
    }

    override fun onSegmentAudio(segmentId: Long, samples: FloatArray) {
        if (segmentId != openSegmentId) return
        val rec = recognizer ?: return
        val current = stream ?: return
        current.acceptWaveform(samples, SAMPLE_RATE)
        while (rec.isReady(current)) {
            rec.decode(current)
        }
        val text = rec.getResult(current).text.trim()
        if (text.isNotBlank() && text != lastDraftText) {
            lastDraftText = text
            // Obsolete drafts are dropped rather than queued under load.
            _drafts.tryEmit(SegmentDraft(segmentId, openEpoch, text))
        }
    }

    override suspend fun onSegmentEnded(segmentId: Long, epoch: Int): SegmentFinal? {
        if (segmentId != openSegmentId) return null
        val rec = recognizer ?: return null
        val current = stream
        try {
            if (current == null) return null
            current.inputFinished()
            while (rec.isReady(current)) {
                rec.decode(current)
            }
            val text = applyPunctuation(rec.getResult(current).text.trim())
            return if (text.isNotBlank()) {
                SegmentFinal(segmentId, epoch, text, detectedLanguage = null)
            } else {
                null
            }
        } finally {
            releaseStream()
            openSegmentId = -1L
            lastDraftText = ""
        }
    }

    override fun abortOpenSegment() {
        releaseStream()
        openSegmentId = -1L
        lastDraftText = ""
    }

    override fun release() {
        releaseStream()
        recognizer?.release()
        recognizer = null
        punctuation?.release()
        punctuation = null
        _isReady.value = false
        _currentLanguage.value = ""
    }

    private fun applyPunctuation(text: String): String = punctuation?.addPunctuation(text) ?: text

    private fun releaseStream() {
        val current = stream
        stream = null
        if (current != null) {
            try {
                current.release()
            } catch (e: Exception) {
                Log.w(TAG, "Stream release failed", e)
            }
        }
    }
}