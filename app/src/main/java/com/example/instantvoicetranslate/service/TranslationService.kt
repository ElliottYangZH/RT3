package com.example.instantvoicetranslate.service

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.instantvoicetranslate.InstantVoiceTranslateApp
import com.example.instantvoicetranslate.MainActivity
import com.example.instantvoicetranslate.R
import com.example.instantvoicetranslate.asr.CaptionMode
import com.example.instantvoicetranslate.asr.PhraseSegmenter
import com.example.instantvoicetranslate.asr.SegmentEvent
import com.example.instantvoicetranslate.asr.SegmentFinal
import com.example.instantvoicetranslate.asr.SenseVoiceRecognizer
import com.example.instantvoicetranslate.asr.SherpaOnnxRecognizer
import com.example.instantvoicetranslate.asr.SherpaVadBackend
import com.example.instantvoicetranslate.asr.SpeechRecognizer
import com.example.instantvoicetranslate.audio.AudioCaptureManager
import com.example.instantvoicetranslate.audio.AudioDiagnostics
import com.example.instantvoicetranslate.audio.CaptureGap
import com.example.instantvoicetranslate.audio.InputMode
import com.example.instantvoicetranslate.audio.RouteState
import com.example.instantvoicetranslate.data.ModelDownloader
import com.example.instantvoicetranslate.data.SettingsRepository
import com.example.instantvoicetranslate.data.transcript.TranscriptEvent
import com.example.instantvoicetranslate.data.transcript.TranscriptStore
import com.example.instantvoicetranslate.data.transcript.TranscriptWriter
import com.example.instantvoicetranslate.data.TranslationStatus
import com.example.instantvoicetranslate.data.TranslationUiState
import com.example.instantvoicetranslate.translation.MlKitModelManager
import com.example.instantvoicetranslate.translation.MlKitTranslator
import com.example.instantvoicetranslate.translation.ModelNotInstalledException
import com.example.instantvoicetranslate.translation.TranslationLanguages
import com.example.instantvoicetranslate.translation.UnsupportedLanguageException
import com.example.instantvoicetranslate.translation.TextTranslator
import com.example.instantvoicetranslate.tts.TtsEngine
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@AndroidEntryPoint
class TranslationService : Service() {

    companion object {
        private const val TAG = "TranslationService"
        const val ACTION_START = "com.example.instantvoicetranslate.START"
        const val ACTION_STOP = "com.example.instantvoicetranslate.STOP"
        const val ACTION_PAUSE = "com.example.instantvoicetranslate.PAUSE"
        const val ACTION_RESUME = "com.example.instantvoicetranslate.RESUME"
        const val ACTION_SET_INPUT_MODE = "com.example.instantvoicetranslate.SET_INPUT_MODE"
        const val ACTION_RETRY_ROUTE = "com.example.instantvoicetranslate.RETRY_ROUTE"
        const val EXTRA_AUDIO_SOURCE = "audio_source"
        const val EXTRA_INPUT_MODE = "input_mode"
        const val EXTRA_PROJECTION_RESULT_CODE = "projection_result_code"
        const val EXTRA_PROJECTION_DATA = "projection_data"
        const val ACTION_SET_SEGMENT_SOURCE = "com.example.instantvoicetranslate.SET_SEGMENT_SOURCE"
        const val ACTION_SET_RETENTION = "com.example.instantvoicetranslate.SET_RETENTION"
        const val EXTRA_RETENTION_ENABLED = "retention_enabled"
        const val EXTRA_SEGMENT_ID = "segment_id"
        const val EXTRA_SEGMENT_LANGUAGE = "segment_language"
        private const val NOTIFICATION_ID = 1
        private const val MAX_CONCURRENT_TRANSLATIONS = 3
        private const val WAKE_LOCK_TIMEOUT_MS = 60L * 60L * 1000L

        /** Maximum phrase duration before the VAD forces an endpoint. */
        private const val MAX_SPEECH_SECONDS = 12f

        /** Bounded interval allowed for in-flight translations on Stop. */
        private const val TRANSLATION_DRAIN_MS = 2_000L
    }

    @Inject lateinit var audioCaptureManager: AudioCaptureManager
    @Inject lateinit var streamingRecognizer: SherpaOnnxRecognizer
    @Inject lateinit var senseVoiceRecognizer: SenseVoiceRecognizer
    @Inject lateinit var vadBackend: SherpaVadBackend
    @Inject lateinit var translator: TextTranslator
    @Inject lateinit var mlKitTranslator: MlKitTranslator
    @Inject lateinit var mlKitModelManager: MlKitModelManager
    @Inject lateinit var ttsEngine: TtsEngine
    @Inject lateinit var uiState: TranslationUiState
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var modelDownloader: ModelDownloader
    @Inject lateinit var transcriptStore: TranscriptStore

    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** Serializes JNI access to the VAD and the active recognizer. */
    private val jniDispatcher = Dispatchers.Default.limitedParallelism(1)

    private var pipelineJob: Job? = null
    private var shutdownJob: Job? = null

    /** Invalidates work started by a previous session. */
    private val sessionGeneration = AtomicLong(0)

    @Volatile
    private var isPaused = false

    @Volatile
    private var stopping = false

    private var currentAudioSource = AudioCaptureManager.Source.MICROPHONE
    private var currentInputMode = InputMode.PHONE_MICROPHONE
    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var transcriptWriter: TranscriptWriter? = null
    private var retentionSessionId: String = ""
    private var wakeLock: PowerManager.WakeLock? = null

    private var segmenter: PhraseSegmenter? = null
    private var activeEngine: SpeechRecognizer? = null
    private var activeTranslator: TextTranslator? = null
    private var sessionSourceLanguage: String = ""
    private var sessionTargetLanguage: String = ""
    private var autoSpeak: Boolean = true
    private var cantoneseFallback: Boolean = false
    private var translationSemaphore = Semaphore(MAX_CONCURRENT_TRANSLATIONS)

    /** Segments already translated for the current attempt. */
    private val attemptedSegments = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()

    private val segmentCounter = AtomicLong(0)
    private val translationBuffer = ConcurrentHashMap<Long, String>()
    private val nextTtsSeqNum = AtomicLong(0)
    private val ttsFlushLock = Any()
    private val inFlightTranslations = ConcurrentHashMap<Long, Job>()

    @Volatile
    private var lastTranslatedSegment: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // Restarted by the system without an intent: never resurrect capture
            // without startForeground().
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_START -> {
                currentAudioSource = parseSource(intent)
                currentInputMode = parseInputMode(intent)
                startPipeline(intent)
            }
            ACTION_STOP -> stopPipeline()
            ACTION_PAUSE -> pausePipeline()
            ACTION_RESUME -> resumePipeline()
            ACTION_SET_INPUT_MODE -> {
                val mode = parseInputMode(intent)
                currentInputMode = mode
                uiState.setInputMode(mode)
                if (audioCaptureManager.isCapturing.value) {
                    audioCaptureManager.switchInputMode(mode)
                }
            }
            ACTION_RETRY_ROUTE -> {
                if (audioCaptureManager.isCapturing.value) {
                    audioCaptureManager.retryRoute()
                }
            }
            ACTION_SET_RETENTION -> {
                setRetention(intent.getBooleanExtra(EXTRA_RETENTION_ENABLED, false))
            }
            ACTION_SET_SEGMENT_SOURCE -> {
                val segmentId = intent.getLongExtra(EXTRA_SEGMENT_ID, -1L)
                val language = intent.getStringExtra(EXTRA_SEGMENT_LANGUAGE)
                val retryTranslator = activeTranslator
                if (segmentId >= 0 && language != null && retryTranslator != null) {
                    uiState.setSegmentSourceOverride(segmentId, language)
                    attemptedSegments.remove(segmentId)
                    val segment = uiState.segments.value.firstOrNull { it.segmentId == segmentId }
                    val text = segment?.finalOriginal
                    if (text != null) {
                        translateSegment(
                            segmentId,
                            text,
                            segment.detectedLanguage,
                            retryTranslator,
                            sessionGeneration.get()
                        )
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun parseSource(intent: Intent): AudioCaptureManager.Source = try {
        AudioCaptureManager.Source.valueOf(
            intent.getStringExtra(EXTRA_AUDIO_SOURCE) ?: "MICROPHONE"
        )
    } catch (_: Exception) {
        AudioCaptureManager.Source.MICROPHONE
    }

    private fun parseInputMode(intent: Intent): InputMode = try {
        InputMode.valueOf(intent.getStringExtra(EXTRA_INPUT_MODE) ?: "PHONE_MICROPHONE")
    } catch (_: Exception) {
        InputMode.PHONE_MICROPHONE
    }

    private fun startPipeline(intent: Intent) {
        stopping = false
        startForegroundNotification()
        acquireWakeLock()

        if (currentAudioSource == AudioCaptureManager.Source.SYSTEM_AUDIO) {
            val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Int.MIN_VALUE)
            @Suppress("DEPRECATION")
            val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
            } else {
                intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
            }
            if (resultCode != Activity.RESULT_OK || data == null) {
                uiState.setError("System audio: permission not granted")
                stopPipeline()
                return
            }
            val projectionManager =
                getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val created = try {
                projectionManager.getMediaProjection(resultCode, data)
            } catch (e: Exception) {
                Log.e(TAG, "getMediaProjection() threw an exception", e)
                null
            }
            if (created == null) {
                uiState.setError("System audio: failed to start capture")
                stopPipeline()
                return
            }
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.i(TAG, "MediaProjection stopped by system")
                    uiState.setInterruption("System audio capture was revoked")
                    stopPipeline()
                }
            }
            created.registerCallback(callback, Handler(mainLooper))
            projection = created
            projectionCallback = callback
            audioCaptureManager.setMediaProjection(created)
        }

        segmentCounter.set(0)
        translationBuffer.clear()
        nextTtsSeqNum.set(0)
        lastTranslatedSegment = null
        isPaused = false
        attemptedSegments.clear()
        inFlightTranslations.clear()
        translationSemaphore = Semaphore(MAX_CONCURRENT_TRANSLATIONS)
        uiState.setInputMode(currentInputMode)
        uiState.setPaused(false)
        uiState.setError(null)

        pipelineJob?.cancel()
        pipelineJob = serviceScope.launch {
            val generation = sessionGeneration.incrementAndGet()
            try {
                val settings = settingsRepository.settings.first()
                val captionMode = settings.captionMode
                val srcLang = settings.sourceLanguage
                val tgtLang = settings.targetLanguage
                sessionSourceLanguage = srcLang
                sessionTargetLanguage = tgtLang
                autoSpeak = settings.autoSpeak
                cantoneseFallback = settings.cantoneseFallback

                val sessionStartedAt = OffsetDateTime.now()
                val sessionId = uiState.startSession(sessionStartedAt, tgtLang, captionMode)
                if (uiState.retentionEnabled.value) {
                    openRetention(sessionId, sessionStartedAt, tgtLang, captionMode.name)
                }

                // Boundary owner: Silero VAD, required in both caption modes.
                if (!modelDownloader.isVadModelReady()) {
                    modelDownloader.ensureVadModelAvailable()
                }
                if (!modelDownloader.isVadModelReady()) {
                    uiState.setError("Voice activity model not available")
                    stopPipeline()
                    return@launch
                }

                val engine: SpeechRecognizer = if (captionMode == CaptionMode.PHRASE_ONLY) {
                    if (!modelDownloader.isSenseVoiceReady()) {
                        modelDownloader.ensureSenseVoiceAvailable()
                    }
                    if (!modelDownloader.isSenseVoiceReady()) {
                        uiState.setError("SenseVoice model not available")
                        stopPipeline()
                        return@launch
                    }
                    senseVoiceRecognizer.initialize(
                        modelDownloader.getSenseVoiceDir().absolutePath,
                        "auto"
                    )
                    senseVoiceRecognizer
                } else {
                    if (!modelDownloader.isModelReady(srcLang)) {
                        modelDownloader.ensureModelAvailable(srcLang)
                    }
                    if (!modelDownloader.isModelReady(srcLang)) {
                        uiState.setError("Model for $srcLang not downloaded")
                        stopPipeline()
                        return@launch
                    }
                    if (!streamingRecognizer.isReady.value ||
                        streamingRecognizer.currentLanguage.value != srcLang
                    ) {
                        if (streamingRecognizer.isReady.value) {
                            streamingRecognizer.release()
                        }
                        streamingRecognizer.initialize(
                            modelDownloader.getModelDir(srcLang).absolutePath,
                            srcLang
                        )
                        if (srcLang == "en" && modelDownloader.isPunctModelReady()) {
                            streamingRecognizer.initializePunctuation(
                                modelDownloader.getPunctModelDir().absolutePath
                            )
                        }
                    }
                    streamingRecognizer
                }
                activeEngine = engine

                val selectedTranslator: TextTranslator = if (settings.offlineMode) {
                    // Readiness is refreshed at session start, never on the caption path.
                    try {
                        mlKitModelManager.refresh()
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not refresh translation model readiness", e)
                    }
                    mlKitTranslator
                } else {
                    translator
                }
                activeTranslator = selectedTranslator

                val ttsLocale = Locale.forLanguageTag(tgtLang)
                ttsEngine.initialize(ttsLocale)
                ttsEngine.setSpeechRate(settings.ttsSpeed)
                ttsEngine.setPitch(settings.ttsPitch)
                ttsEngine.setVolume(settings.ttsVolume)
                ttsEngine.setDuckingEnabled(settings.duckAudio)

                vadBackend.open(modelDownloader.getVadModelFile().absolutePath, MAX_SPEECH_SECONDS)
                val seg = PhraseSegmenter(vadBackend)
                segmenter = seg
                var lastEpoch = audioCaptureManager.captureEpoch.value
                seg.start(lastEpoch)

                uiState.setRunning(true)
                uiState.setError(null)

                launch {
                    engine.drafts.collect { draft ->
                        if (generation == sessionGeneration.get()) {
                            uiState.updateDraft(draft.segmentId, draft.text)
                        }
                    }
                }
                launch {
                    audioCaptureManager.gaps.collect { gap ->
                        if (generation != sessionGeneration.get()) return@collect
                        seg.noteGap(gap)
                        uiState.addGap(gap)
                        appendRetentionEvent(
                            TranscriptEvent.CaptureGap(
                                sessionId = retentionSessionId,
                                reason = gap.reason,
                                startOffsetMs = gap.startOffsetMs,
                                durationMs = gap.durationMs,
                                epoch = gap.epoch,
                            )
                        )
                    }
                }
                launch {
                    audioCaptureManager.routeState.collect { state ->
                        if (generation == sessionGeneration.get()) uiState.setRouteState(state)
                    }
                }
                launch {
                    audioCaptureManager.interruption.collect { message ->
                        if (generation == sessionGeneration.get()) uiState.setInterruption(message)
                    }
                }
                launch {
                    audioCaptureManager.captureEpoch.collect { epoch ->
                        if (generation != sessionGeneration.get()) return@collect
                        if (epoch == lastEpoch) return@collect
                        lastEpoch = epoch
                        // Never merge speech across an input change.
                        engine.abortOpenSegment()
                        val events = withContext(jniDispatcher) { seg.reset(epoch) }
                        for (event in events) {
                            if (event is SegmentEvent.Ended) {
                                uiState.closeSegmentBounds(
                                    event.segmentId,
                                    event.startOffsetMs,
                                    event.endOffsetMs
                                )
                                uiState.failSegment(event.segmentId, "input route changed")
                            }
                        }
                    }
                }

                val rawAudioFlow = audioCaptureManager.startCapture(currentAudioSource, currentInputMode)
                val audioFlow = if (settings.muteMicDuringTts) {
                    rawAudioFlow.filter { !ttsEngine.isSpeaking.value }
                } else {
                    rawAudioFlow
                }

                audioCaptureManager.diagnostics = if (settings.audioDiagnostics) {
                    AudioDiagnostics(this@TranslationService, settings.diagOutputDir)
                } else {
                    null
                }

                val sessionStartMs = SystemClock.elapsedRealtime()
                var pausedSinceMs = 0L

                audioFlow.collect { chunk ->
                    if (generation != sessionGeneration.get() || stopping) return@collect
                    if (isPaused) {
                        if (pausedSinceMs == 0L) {
                            pausedSinceMs = SystemClock.elapsedRealtime()
                        }
                        return@collect
                    }
                    if (pausedSinceMs != 0L) {
                        val now = SystemClock.elapsedRealtime()
                        val gap = CaptureGap(
                            reason = "paused",
                            startOffsetMs = pausedSinceMs - sessionStartMs,
                            durationMs = now - pausedSinceMs,
                            epoch = audioCaptureManager.captureEpoch.value
                        )
                        seg.noteGap(gap)
                        uiState.addGap(gap)
                        appendRetentionEvent(
                            TranscriptEvent.CaptureGap(
                                sessionId = retentionSessionId,
                                reason = gap.reason,
                                startOffsetMs = gap.startOffsetMs,
                                durationMs = gap.durationMs,
                                epoch = gap.epoch,
                            )
                        )
                        pausedSinceMs = 0L
                    }

                    withContext(jniDispatcher) {
                        val events = seg.accept(chunk)
                        for (event in events) {
                            when (event) {
                                is SegmentEvent.Started -> {
                                    uiState.openSegment(
                                        event.segmentId,
                                        event.epoch,
                                        event.startOffsetMs,
                                        sessionSourceLanguage,
                                        sessionTargetLanguage
                                    )
                                    engine.onSegmentStarted(event.segmentId, event.epoch)
                                }

                                is SegmentEvent.Audio ->
                                    engine.onSegmentAudio(event.segmentId, event.samples)

                                is SegmentEvent.Ended -> {
                                    uiState.closeSegmentBounds(
                                        event.segmentId,
                                        event.startOffsetMs,
                                        event.endOffsetMs
                                    )
                                    val final = engine.onSegmentEnded(event.segmentId, event.epoch)
                                    if (final != null) {
                                        uiState.commitFinal(
                                            final.segmentId,
                                            final.text,
                                            final.detectedLanguage,
                                            sessionTargetLanguage
                                        )
                                        recordSegmentFinal(final)
                                        startTranslation(final, selectedTranslator, generation)
                                    } else {
                                        uiState.failSegment(event.segmentId, "no speech recognized")
                                    }
                                }
                            }
                        }
                    }
                }

                if (!stopping && generation == sessionGeneration.get()) {
                    uiState.setInterruption("Audio capture stopped unexpectedly")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Pipeline error", e)
                uiState.setError("Pipeline error: ${e.message}")
                stopPipeline()
            }
        }
    }

    private fun startTranslation(
        final: SegmentFinal,
        engineTranslator: TextTranslator,
        generation: Long
    ) {
        translateSegment(
            final.segmentId,
            final.text,
            final.detectedLanguage,
            engineTranslator,
            generation
        )
    }

    /**
     * Translate one finalized segment at most once per requested attempt.
     *
     * Out-of-order results are applied by segment id; the display stays ordered
     * by speech time because segments are never reordered. The target language
     * was snapshotted when the segment was finalized.
     */
    private fun translateSegment(
        segmentId: Long,
        text: String,
        detectedLanguage: String?,
        engineTranslator: TextTranslator,
        generation: Long
    ) {
        val segment = uiState.segments.value.firstOrNull { it.segmentId == segmentId } ?: return
        if (!attemptedSegments.add(segmentId)) return

        val actualSource = detectedLanguage ?: segment.manualSourceLanguage ?: sessionSourceLanguage
        val target = segment.targetLanguage

        // Optional best-effort Cantonese pivot. The actual source is retained.
        val pivot = if (cantoneseFallback) TranslationLanguages.cantonesePivot(actualSource) else null
        val translationSource = segment.manualSourceLanguage ?: pivot ?: actualSource
        TranslationLanguages.fallbackNote(actualSource, translationSource)?.let { note ->
            uiState.setSegmentFallbackNote(segmentId, note)
        }

        if (TranslationLanguages.isSameLanguage(translationSource, target)) {
            uiState.setTranslation(
                segmentId,
                TranslationStatus.SAME_AS_TARGET,
                TranslationLanguages.SAME_AS_TARGET_LABEL
            )
            appendRetentionEvent(
                TranscriptEvent.TranslationResult(
                    sessionId = retentionSessionId,
                    segmentId = segmentId,
                    status = TranslationStatus.SAME_AS_TARGET.name,
                    text = null,
                    failure = null,
                )
            )
            return
        }

        uiState.setTranslation(segmentId, TranslationStatus.IN_PROGRESS, null)
        val seqNum = segmentCounter.getAndIncrement()
        val contextSegment = lastTranslatedSegment

        val job = serviceScope.launch {
            translationSemaphore.acquire()
            try {
                if (generation != sessionGeneration.get()) return@launch
                val result = engineTranslator.translate(text, translationSource, target, contextSegment)
                if (generation != sessionGeneration.get()) return@launch
                result.onSuccess { translated ->
                    lastTranslatedSegment = translated
                    uiState.setTranslation(segmentId, TranslationStatus.DONE, translated)
                    appendRetentionEvent(
                        TranscriptEvent.TranslationResult(
                            sessionId = retentionSessionId,
                            segmentId = segmentId,
                            status = TranslationStatus.DONE.name,
                            text = translated,
                            failure = null,
                        )
                    )
                    if (autoSpeak) {
                        translationBuffer[seqNum] = translated
                        flushTtsBuffer()
                    }
                }.onFailure { error ->
                    Log.e(TAG, "Translation failed for segment $segmentId", error)
                    val status = when (error) {
                        is UnsupportedLanguageException -> TranslationStatus.UNSUPPORTED_SOURCE
                        is ModelNotInstalledException -> TranslationStatus.MODEL_NOT_INSTALLED
                        else -> TranslationStatus.FAILED
                    }
                    uiState.setTranslation(segmentId, status, null)
                    uiState.failSegment(segmentId, error.message ?: "translation failed")
                    appendRetentionEvent(
                        TranscriptEvent.TranslationResult(
                            sessionId = retentionSessionId,
                            segmentId = segmentId,
                            status = status.name,
                            text = null,
                            failure = error.message,
                        )
                    )
                }
            } finally {
                translationSemaphore.release()
                inFlightTranslations.remove(segmentId)
            }
        }
        inFlightTranslations[segmentId] = job
    }

    // ---------------------------------------------------------------- retention

    private fun openRetention(
        sessionId: String,
        startedAt: java.time.OffsetDateTime,
        targetLanguage: String,
        captionMode: String
    ) {
        closeRetention(deleteFile = false)
        retentionSessionId = sessionId
        val writer = transcriptStore.newWriter(sessionId)
        if (!writer.open()) {
            uiState.setRetentionFailed(writer.lastError ?: "could not open transcript file")
            return
        }
        transcriptWriter = writer
        appendRetentionEvent(
            TranscriptEvent.SessionStart(
                sessionId = sessionId,
                startedAtEpochMs = startedAt.toInstant().toEpochMilli(),
                utcOffsetSeconds = startedAt.offset.totalSeconds,
                targetLanguage = targetLanguage,
                captionMode = captionMode,
            )
        )
    }

    private fun setRetention(enabled: Boolean) {
        uiState.setRetentionEnabled(enabled)
        if (enabled) {
            val session = uiState.session.value
            if (session != null && transcriptWriter == null) {
                openRetention(
                    session.sessionId,
                    session.startedAt,
                    session.targetLanguage,
                    session.captionMode.name
                )
            }
        } else {
            // Opting out must not leave a history entry behind.
            closeRetention(deleteFile = true)
        }
    }

    /**
     * Append one event. A failed write is reported and retention stops; capture
     * and in-memory captions keep running and one-time export stays available.
     */
    private fun appendRetentionEvent(event: TranscriptEvent) {
        val writer = transcriptWriter ?: return
        if (!writer.append(event)) {
            uiState.setRetentionFailed(writer.lastError ?: "transcript write failed")
            closeRetention(deleteFile = false)
        }
    }

    private fun closeRetention(deleteFile: Boolean) {
        val writer = transcriptWriter
        transcriptWriter = null
        writer?.close()
        if (deleteFile && retentionSessionId.isNotEmpty()) {
            transcriptStore.delete(retentionSessionId)
        }
    }

    private fun recordSegmentFinal(final: SegmentFinal) {
        val segment = uiState.segments.value.firstOrNull { it.segmentId == final.segmentId } ?: return
        appendRetentionEvent(
            TranscriptEvent.SegmentFinal(
                sessionId = retentionSessionId,
                segmentId = final.segmentId,
                epoch = final.epoch,
                startOffsetMs = segment.startOffsetMs,
                endOffsetMs = segment.endOffsetMs,
                text = final.text,
                detectedLanguage = final.detectedLanguage,
                configuredSourceLanguage = segment.configuredSourceLanguage,
                effectiveSourceLanguage = segment.effectiveSourceLanguage,
                targetLanguage = segment.targetLanguage,
                manualSourceLanguage = segment.manualSourceLanguage,
                fallbackNote = segment.fallbackNote,
            )
        )
    }

    private fun flushTtsBuffer() {
        synchronized(ttsFlushLock) {
            while (true) {
                val next = nextTtsSeqNum.get()
                val text = translationBuffer.remove(next) ?: break
                ttsEngine.speak(text)
                nextTtsSeqNum.incrementAndGet()
            }
        }
    }

    /**
     * Ordered shutdown: cease capture, finalize buffered speech, allow a bounded
     * translation interval, then release shared native objects.
     */
    private fun stopPipeline() {
        if (stopping) return
        stopping = true
        shutdownJob?.cancel()
        shutdownJob = serviceScope.launch {
            try {
                audioCaptureManager.stopCapture()
                pipelineJob?.cancel()
                pipelineJob = null

                val seg = segmenter
                val engine = activeEngine
                if (seg != null && engine != null) {
                    val events = withContext(jniDispatcher) { seg.flush() }
                    for (event in events) {
                        if (event is SegmentEvent.Ended) {
                            uiState.closeSegmentBounds(
                                event.segmentId,
                                event.startOffsetMs,
                                event.endOffsetMs
                            )
                            val final = engine.onSegmentEnded(event.segmentId, event.epoch)
                            if (final != null) {
                                uiState.commitFinal(
                                    final.segmentId,
                                    final.text,
                                    final.detectedLanguage,
                                    sessionTargetLanguage
                                )
                            } else {
                                uiState.failSegment(event.segmentId, "no speech recognized")
                            }
                        }
                    }
                }

                withTimeoutOrNull(TRANSLATION_DRAIN_MS) {
                    inFlightTranslations.values.toList().joinAll()
                }

                try {
                    mlKitTranslator.releasePooledTranslators()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to release pooled translators", e)
                }

                if (transcriptWriter != null) {
                    appendRetentionEvent(
                        TranscriptEvent.SessionEnd(
                            sessionId = retentionSessionId,
                            endedAtEpochMs = System.currentTimeMillis(),
                        )
                    )
                }
                closeRetention(deleteFile = false)
            } catch (e: Exception) {
                Log.w(TAG, "Shutdown error", e)
            } finally {
                cleanup()
            }
        }
    }

    private fun cleanup() {
        activeEngine?.abortOpenSegment()
        activeEngine = null
        activeTranslator = null
        vadBackend.release()
        segmenter = null
        projectionCallback?.let { callback ->
            try {
                projection?.unregisterCallback(callback)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unregister MediaProjection callback", e)
            }
        }
        projectionCallback = null
        projection = null
        audioCaptureManager.releaseMediaProjection()
        audioCaptureManager.diagnostics = null
        ttsEngine.stop()
        translationBuffer.clear()
        inFlightTranslations.clear()
        releaseWakeLock()
        isPaused = false
        uiState.setPaused(false)
        uiState.setRunning(false)
        uiState.setRouteState(RouteState.IDLE)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun pausePipeline() {
        if (stopping) return
        isPaused = true
        uiState.setPaused(true)
        ttsEngine.stop()
        updateNotification(paused = true)
    }

    private fun resumePipeline() {
        if (stopping) return
        isPaused = false
        uiState.setPaused(false)
        updateNotification(paused = false)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val powerManager = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = powerManager
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "InstantVoiceTranslate:capture")
            .apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock
        wakeLock = null
        if (lock != null && lock.isHeld) {
            try {
                lock.release()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to release wake lock", e)
            }
        }
    }

    private fun startForegroundNotification() {
        val notification = buildNotification(paused = false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val serviceType = when (currentAudioSource) {
                AudioCaptureManager.Source.MICROPHONE ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                AudioCaptureManager.Source.SYSTEM_AUDIO ->
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(NOTIFICATION_ID, notification, serviceType)
        } else {
            if (currentAudioSource == AudioCaptureManager.Source.SYSTEM_AUDIO) {
                startForeground(
                    NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun updateNotification(paused: Boolean) {
        val notification = buildNotification(paused)
        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(paused: Boolean): android.app.Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TranslationService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        val pauseResumeIntent = PendingIntent.getService(
            this, 2,
            Intent(this, TranslationService::class.java).apply {
                action = if (paused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val sourceLabel = when (currentAudioSource) {
            AudioCaptureManager.Source.MICROPHONE -> getString(R.string.notification_source_microphone)
            AudioCaptureManager.Source.SYSTEM_AUDIO -> getString(R.string.notification_source_system_audio)
        }
        val title = if (paused) getString(R.string.notification_title_paused) else getString(R.string.notification_title_active)
        val text = if (paused) getString(R.string.notification_text_paused) else getString(R.string.notification_text_active, sourceLabel)

        return NotificationCompat.Builder(this, InstantVoiceTranslateApp.CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_mic_notification)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setUsesChronometer(!paused)
            .addAction(
                0,
                if (paused) getString(R.string.notification_action_resume) else getString(R.string.notification_action_pause),
                pauseResumeIntent
            )
            .addAction(R.drawable.ic_stop_notification, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    override fun onDestroy() {
        stopping = true
        pipelineJob?.cancel()
        pipelineJob = null
        shutdownJob?.cancel()
        shutdownJob = null
        cleanup()
        serviceScope.cancel()
        super.onDestroy()
    }
}