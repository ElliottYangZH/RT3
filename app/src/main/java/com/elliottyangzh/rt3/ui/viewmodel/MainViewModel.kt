package com.elliottyangzh.rt3.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.elliottyangzh.rt3.R
import com.elliottyangzh.rt3.asr.CaptionMode
import com.elliottyangzh.rt3.asr.SpeechRecognizer
import com.elliottyangzh.rt3.audio.AudioCaptureManager
import com.elliottyangzh.rt3.audio.CaptureGap
import com.elliottyangzh.rt3.audio.InputMode
import com.elliottyangzh.rt3.audio.RouteState
import com.elliottyangzh.rt3.data.AppSettings
import com.elliottyangzh.rt3.data.ModelDownloader
import com.elliottyangzh.rt3.data.ModelStatus
import com.elliottyangzh.rt3.data.SettingsRepository
import com.elliottyangzh.rt3.data.TranslationUiState
import com.elliottyangzh.rt3.service.TranslationService
import com.elliottyangzh.rt3.data.TranscriptSegment
import com.elliottyangzh.rt3.data.TranscriptSession
import com.elliottyangzh.rt3.export.ExportArtifact
import com.elliottyangzh.rt3.export.ExportFiles
import com.elliottyangzh.rt3.data.transcript.SavedSession
import com.elliottyangzh.rt3.data.transcript.TranscriptStore
import com.elliottyangzh.rt3.export.SavedSessionExport
import com.elliottyangzh.rt3.export.TranscriptExporter
import com.elliottyangzh.rt3.export.TranscriptSnapshot
import com.elliottyangzh.rt3.translation.MlKitModelManager
import com.elliottyangzh.rt3.tts.TtsEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/**
 * Main ViewModel that also performs eager pre-initialization of ASR and TTS
 * so that pressing "Record" starts capturing audio immediately without
 * waiting for model loading or TTS engine init.
 */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val application: Application,
    private val translationUiState: TranslationUiState,
    private val settingsRepository: SettingsRepository,
    private val modelDownloader: ModelDownloader,
    private val speechRecognizer: SpeechRecognizer,
    private val ttsEngine: TtsEngine,
    private val mlKitModelManager: MlKitModelManager,
    private val exportFiles: ExportFiles,
    private val transcriptStore: TranscriptStore,
) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "MainViewModel"
        /** Safety timeout: auto-clear isStarting if pipeline never reaches running state. */
        private const val STARTING_TIMEOUT_MS = 30_000L
    }

    val isStarting: StateFlow<Boolean> = translationUiState.isStarting
    val isRunning: StateFlow<Boolean> = translationUiState.isRunning
    val isPaused: StateFlow<Boolean> = translationUiState.isPaused
    val partialText: StateFlow<String> = translationUiState.partialText
    val originalText: StateFlow<String> = translationUiState.originalText
    val translatedText: StateFlow<String> = translationUiState.translatedText
    val error: StateFlow<String?> = translationUiState.error
    val routeState: StateFlow<RouteState> = translationUiState.routeState
    val inputMode: StateFlow<InputMode> = translationUiState.inputMode
    val interruption: StateFlow<String?> = translationUiState.interruption
    val gaps: StateFlow<List<CaptureGap>> = translationUiState.gaps
    val segments: StateFlow<List<TranscriptSegment>> = translationUiState.segments
    val modelStatus: StateFlow<ModelStatus> = modelDownloader.status
    val retentionEnabled: StateFlow<Boolean> = translationUiState.retentionEnabled
    val retentionFailed: StateFlow<String?> = translationUiState.retentionFailed
    val session: StateFlow<TranscriptSession?> = translationUiState.session

    private val _exportArtifact = kotlinx.coroutines.flow.MutableStateFlow<ExportArtifact?>(null)
    val exportArtifact: StateFlow<ExportArtifact?> = _exportArtifact.asStateFlow()

    private val _exportError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val exportError: StateFlow<String?> = _exportError.asStateFlow()

    private val _savedSessions = kotlinx.coroutines.flow.MutableStateFlow<List<SavedSession>>(emptyList())
    val savedSessions: StateFlow<List<SavedSession>> = _savedSessions.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    init {
        exportFiles.cleanup()
        refreshSavedSessions()
        preloadPipelineComponents()
    }

    private fun preloadPipelineComponents() {
        viewModelScope.launch {
            val currentSettings = settingsRepository.settings.first()
            val srcLang = currentSettings.sourceLanguage

            if (modelDownloader.isModelReady(srcLang)) {
                modelDownloader.updateStatus(ModelStatus.Initializing("Loading speech model..."))
            }

            val loadPunct = srcLang == "en"
            val punctJob = if (loadPunct) {
                async {
                    try {
                        modelDownloader.ensurePunctModelAvailable()
                    } catch (e: Exception) {
                        Log.w(TAG, "Punctuation model download failed", e)
                    }
                }
            } else null

            modelDownloader.ensureModelAvailable(srcLang)
            if (!modelDownloader.isModelReady(srcLang)) {
                Log.w(TAG, "ASR model for '$srcLang' not ready after ensureModelAvailable")
                punctJob?.cancel()
                return@launch
            }

            modelDownloader.updateStatus(ModelStatus.Initializing("Loading speech model..."))

            if (!speechRecognizer.isReady.value || speechRecognizer.currentLanguage.value != srcLang) {
                try {
                    if (speechRecognizer.isReady.value) {
                        speechRecognizer.release()
                    }
                    Log.i(TAG, "Pre-loading ASR model for '$srcLang'...")
                    speechRecognizer.initialize(
                        modelDownloader.getModelDir(srcLang).absolutePath,
                        srcLang
                    )
                    Log.i(TAG, "ASR model pre-loaded successfully")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to pre-load ASR model", e)
                    modelDownloader.updateStatus(ModelStatus.Error("ASR init failed: ${e.message}"))
                    punctJob?.cancel()
                    return@launch
                }
            }

            if (loadPunct) {
                modelDownloader.updateStatus(ModelStatus.Initializing("Loading punctuation model..."))
                try {
                    punctJob?.await()
                    if (modelDownloader.isPunctModelReady()) {
                        speechRecognizer.initializePunctuation(
                            modelDownloader.getPunctModelDir().absolutePath
                        )
                        Log.i(TAG, "Punctuation model pre-loaded")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Punctuation model not available, continuing without it", e)
                }
            }

            modelDownloader.updateStatus(ModelStatus.Initializing("Starting TTS engine..."))
            val ttsLocale = Locale.forLanguageTag(currentSettings.targetLanguage)
            if (!ttsEngine.isInitialized.value) {
                Log.i(TAG, "Pre-initializing TTS for locale: $ttsLocale")
                ttsEngine.initialize(ttsLocale)
            }

            if (currentSettings.offlineMode) {
                // Refresh installed translation models; downloads stay in settings.
                runCatching { mlKitModelManager.refresh() }
            }

            modelDownloader.updateStatus(ModelStatus.Ready)
            Log.i(TAG, "Pipeline fully initialized for '$srcLang'")
        }
    }

    fun downloadModel() {
        viewModelScope.launch {
            val lang = settings.value.sourceLanguage
            modelDownloader.ensureModelAvailable(lang)
        }
    }

    private fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            application,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun startTranslation() {
        if (!hasRecordPermission()) {
            translationUiState.setError(application.getString(R.string.error_mic_permission))
            return
        }
        translationUiState.setStarting(true)
        launchStartingTimeout()
        val intent = Intent(application, TranslationService::class.java).apply {
            action = TranslationService.ACTION_START
            putExtra(
                TranslationService.EXTRA_AUDIO_SOURCE,
                settings.value.audioSource.name
            )
            putExtra(
                TranslationService.EXTRA_INPUT_MODE,
                settings.value.inputMode.name
            )
        }
        try {
            application.startForegroundService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start the capture service", e)
            translationUiState.setError(application.getString(R.string.error_start_failed, e.message))
        }
    }

    /**
     * Start translation with system audio capture.
     * The MediaProjection consent result (resultCode + data) is forwarded
     * to the foreground service, which creates the MediaProjection after
     * calling startForeground(). This is required on Android 14+ (API 34).
     */
    fun startTranslationWithProjection(resultCode: Int, data: Intent) {
        translationUiState.setStarting(true)
        launchStartingTimeout()
        val intent = Intent(application, TranslationService::class.java).apply {
            action = TranslationService.ACTION_START
            putExtra(TranslationService.EXTRA_AUDIO_SOURCE, AudioCaptureManager.Source.SYSTEM_AUDIO.name)
            putExtra(
                TranslationService.EXTRA_INPUT_MODE,
                settings.value.inputMode.name
            )
            putExtra(TranslationService.EXTRA_PROJECTION_RESULT_CODE, resultCode)
            putExtra(TranslationService.EXTRA_PROJECTION_DATA, data)
        }
        try {
            application.startForegroundService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start the capture service", e)
            translationUiState.setError(application.getString(R.string.error_start_failed, e.message))
        }
    }

    private fun launchStartingTimeout() {
        viewModelScope.launch {
            delay(STARTING_TIMEOUT_MS)
            if (translationUiState.isStarting.value) {
                Log.w(TAG, "Starting timeout reached, clearing isStarting")
                translationUiState.setStarting(false)
            }
        }
    }

    fun stopTranslation() {
        val intent = Intent(application, TranslationService::class.java).apply {
            action = TranslationService.ACTION_STOP
        }
        try {
            application.startService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deliver Stop to the capture service", e)
        }
    }

    fun updateAudioSource(source: AudioCaptureManager.Source) {
        viewModelScope.launch {
            settingsRepository.updateAudioSource(source)
        }
    }

    /**
     * User-initiated microphone input selection. Persisted, and applied to a
     * running session through an explicit service command - never silently.
     */
    fun updateInputMode(mode: InputMode) {
        viewModelScope.launch {
            settingsRepository.updateInputMode(mode)
        }
        translationUiState.setInputMode(mode)
        if (translationUiState.isRunning.value) {
            val intent = Intent(application, TranslationService::class.java).apply {
                action = TranslationService.ACTION_SET_INPUT_MODE
                putExtra(TranslationService.EXTRA_INPUT_MODE, mode.name)
            }
            try {
                application.startService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to deliver input mode change", e)
            }
        }
    }

    /**
     * Caption mode is applied at session start; changing it while a session is
     * running does not swap engines mid-session.
     */
    fun updateCaptionMode(mode: CaptionMode) {
        viewModelScope.launch {
            settingsRepository.updateCaptionMode(mode)
        }
    }

    fun retryRoute() {
        if (!translationUiState.isRunning.value) return
        val intent = Intent(application, TranslationService::class.java).apply {
            action = TranslationService.ACTION_RETRY_ROUTE
        }
        try {
            application.startService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deliver route retry", e)
        }
    }

    /** Session-scoped retention toggle, applied to a running session explicitly. */
    fun setRetentionEnabled(enabled: Boolean) {
        translationUiState.setRetentionEnabled(enabled)
        if (translationUiState.isRunning.value) {
            val intent = Intent(application, TranslationService::class.java).apply {
                action = TranslationService.ACTION_SET_RETENTION
                putExtra(TranslationService.EXTRA_RETENTION_ENABLED, enabled)
            }
            try {
                application.startService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to deliver retention change", e)
            }
        }
    }

    /**
     * Freeze the current session and write an export file. Later translations
     * cannot change a file that is already being written.
     */
    fun exportSnapshot(markdown: Boolean) {
        val current = translationUiState.session.value
        if (current == null) {
            _exportError.value = application.getString(R.string.error_export_no_session)
            return
        }
        val snapshot = TranscriptSnapshot(
            sessionId = current.sessionId,
            startedAt = current.startedAt,
            captionMode = current.captionMode.name,
            segments = translationUiState.segments.value.filter { it.finalOriginal != null },
            gaps = translationUiState.gaps.value.toList(),
        )
        val content = if (markdown) {
            TranscriptExporter.markdown(snapshot)
        } else {
            TranscriptExporter.plainText(snapshot)
        }
        val extension = if (markdown) "md" else "txt"
        try {
            val file = exportFiles.write(
                TranscriptExporter.fileName(current.startedAt, extension),
                content
            )
            _exportArtifact.value = ExportArtifact(
                file = file,
                mimeType = if (markdown) "text/markdown" else "text/plain",
                suggestedName = file.name,
            )
            _exportError.value = null
        } catch (e: Exception) {
            _exportError.value = application.getString(R.string.error_export_failed, e.message)
        }
    }

    /** Copy the frozen export into a destination chosen by the user. */
    fun writeExportTo(uri: Uri) {
        val artifact = _exportArtifact.value ?: return
        try {
            application.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(artifact.file.readBytes())
            } ?: throw IllegalStateException("could not open destination")
            _exportError.value = null
        } catch (e: Exception) {
            _exportError.value = application.getString(R.string.error_save_failed, e.message)
        }
    }

    fun shareIntent(): Intent? {
        val artifact = _exportArtifact.value ?: return null
        val uri = FileProvider.getUriForFile(application, exportFiles.authority, artifact.file)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = artifact.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            application.getString(R.string.share_chooser_title)
        )
    }

    fun clearExport() {
        _exportArtifact.value = null
    }

    /** Manual source selection for a segment whose language is unsupported. */
    fun setSegmentSourceOverride(segmentId: Long, language: String) {
        val intent = Intent(application, TranslationService::class.java).apply {
            action = TranslationService.ACTION_SET_SEGMENT_SOURCE
            putExtra(TranslationService.EXTRA_SEGMENT_ID, segmentId)
            putExtra(TranslationService.EXTRA_SEGMENT_LANGUAGE, language)
        }
        try {
            application.startService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deliver manual source selection", e)
        }
    }

    fun pauseTranslation() {
        val intent = Intent(application, TranslationService::class.java).apply {
            action = TranslationService.ACTION_PAUSE
        }
        try {
            application.startService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deliver Pause", e)
        }
    }

    fun resumeTranslation() {
        val intent = Intent(application, TranslationService::class.java).apply {
            action = TranslationService.ACTION_RESUME
        }
        try {
            application.startService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to deliver Resume", e)
        }
    }

    fun refreshSavedSessions() {
        viewModelScope.launch {
            _savedSessions.value = runCatching { transcriptStore.listSessions() }.getOrDefault(emptyList())
        }
    }

    fun deleteSavedSession(sessionId: String) {
        viewModelScope.launch {
            runCatching { transcriptStore.delete(sessionId) }
            refreshSavedSessions()
        }
    }

    fun exportSavedSession(sessionId: String, markdown: Boolean) {
        viewModelScope.launch {
            val replay = runCatching { transcriptStore.open(sessionId) }.getOrNull()
            val snapshot = replay?.let { SavedSessionExport.snapshot(it) }
            if (snapshot == null) {
                _exportError.value = application.getString(R.string.error_history_read_failed)
                return@launch
            }
            val content = if (markdown) {
                TranscriptExporter.markdown(snapshot)
            } else {
                TranscriptExporter.plainText(snapshot)
            }
            val extension = if (markdown) "md" else "txt"
            try {
                val file = exportFiles.write(
                    TranscriptExporter.fileName(snapshot.startedAt, extension),
                    content
                )
                _exportArtifact.value = ExportArtifact(
                    file = file,
                    mimeType = if (markdown) "text/markdown" else "text/plain",
                    suggestedName = file.name,
                )
                _exportError.value = null
            } catch (e: Exception) {
                _exportError.value = application.getString(R.string.error_export_failed, e.message)
            }
        }
    }

    fun clearError() {
        translationUiState.setError(null)
    }
}