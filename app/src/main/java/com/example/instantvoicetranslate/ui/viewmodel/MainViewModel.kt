package com.example.instantvoicetranslate.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.instantvoicetranslate.asr.CaptionMode
import com.example.instantvoicetranslate.asr.SpeechRecognizer
import com.example.instantvoicetranslate.audio.AudioCaptureManager
import com.example.instantvoicetranslate.audio.CaptureGap
import com.example.instantvoicetranslate.audio.InputMode
import com.example.instantvoicetranslate.audio.RouteState
import com.example.instantvoicetranslate.data.AppSettings
import com.example.instantvoicetranslate.data.ModelDownloader
import com.example.instantvoicetranslate.data.ModelStatus
import com.example.instantvoicetranslate.data.SettingsRepository
import com.example.instantvoicetranslate.data.TranslationUiState
import com.example.instantvoicetranslate.service.TranslationService
import com.example.instantvoicetranslate.translation.NllbModelManager
import com.example.instantvoicetranslate.translation.NllbTranslator
import com.example.instantvoicetranslate.tts.TtsEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
    private val nllbModelManager: NllbModelManager,
    private val nllbTranslator: NllbTranslator,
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
    val modelStatus: StateFlow<ModelStatus> = modelDownloader.status

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    init {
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

            if (currentSettings.offlineMode && nllbModelManager.isModelReady()) {
                modelDownloader.updateStatus(ModelStatus.Initializing("Loading offline translation model..."))
                try {
                    if (!nllbTranslator.isInitialized) {
                        nllbTranslator.initialize()
                    }
                    Log.i(TAG, "NLLB translator pre-loaded for offline mode")
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to pre-load NLLB translator", e)
                }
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
            translationUiState.setError("Microphone permission is required")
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
            translationUiState.setError("Could not start capture: ${e.message}")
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
            translationUiState.setError("Could not start capture: ${e.message}")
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

    fun clearError() {
        translationUiState.setError(null)
    }
}