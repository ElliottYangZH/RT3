package com.example.instantvoicetranslate.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.instantvoicetranslate.data.AppSettings
import com.example.instantvoicetranslate.data.SettingsRepository
import com.example.instantvoicetranslate.data.transcript.SavedSession
import com.example.instantvoicetranslate.data.transcript.TranscriptStore
import com.example.instantvoicetranslate.export.ExportArtifact
import com.example.instantvoicetranslate.export.ExportFiles
import com.example.instantvoicetranslate.export.SavedSessionExport
import com.example.instantvoicetranslate.export.TranscriptExporter
import com.example.instantvoicetranslate.translation.MlKitModelManager
import com.example.instantvoicetranslate.ui.theme.ThemeMode
import com.example.instantvoicetranslate.ui.utils.LanguageUtils
import com.google.mlkit.nl.translate.TranslateLanguage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val mlKitModelManager: MlKitModelManager,
    private val transcriptStore: TranscriptStore,
    private val exportFiles: ExportFiles,
) : ViewModel() {

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** Languages whose models are installed on this device. */
    val mlKitDownloaded: StateFlow<Set<String>> = mlKitModelManager.downloaded

    /** App languages that ML Kit actually supports, for pre-download. */
    val mlKitLanguages: List<Pair<String, String>> =
        (LanguageUtils.sourceLanguages + LanguageUtils.onlineTargetLanguages)
            .distinctBy { it.first }
            .filter { TranslateLanguage.fromLanguageTag(it.first) != null }
            .sortedBy { it.second }

    private val _savedSessions = kotlinx.coroutines.flow.MutableStateFlow<List<SavedSession>>(emptyList())
    val savedSessions: StateFlow<List<SavedSession>> = _savedSessions.asStateFlow()

    private val _exportArtifact = kotlinx.coroutines.flow.MutableStateFlow<ExportArtifact?>(null)
    val exportArtifact: StateFlow<ExportArtifact?> = _exportArtifact.asStateFlow()

    private val _exportError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val exportError: StateFlow<String?> = _exportError.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { mlKitModelManager.refresh() }
        }
        refreshSavedSessions()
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

    /** Reopen a saved session and write an export file from it. */
    fun exportSavedSession(sessionId: String, markdown: Boolean) {
        viewModelScope.launch {
            val replay = runCatching { transcriptStore.open(sessionId) }.getOrNull()
            val snapshot = replay?.let { SavedSessionExport.snapshot(it) }
            if (snapshot == null) {
                _exportError.value = "Could not read the saved transcript"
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
                _exportError.value = "Export failed: ${e.message}"
            }
        }
    }

    fun writeExportTo(uri: android.net.Uri) {
        val artifact = _exportArtifact.value ?: return
        viewModelScope.launch {
            try {
                // The application context is reachable through the repository context.
                val resolver = exportFiles.context.contentResolver
                resolver.openOutputStream(uri)?.use { out -> out.write(artifact.file.readBytes()) }
                    ?: throw IllegalStateException("could not open destination")
                _exportError.value = null
            } catch (e: Exception) {
                _exportError.value = "Save failed: ${e.message}"
            }
        }
    }

    fun shareIntent(): android.content.Intent? {
        val artifact = _exportArtifact.value ?: return null
        val uri = androidx.core.content.FileProvider.getUriForFile(
            exportFiles.context,
            exportFiles.authority,
            artifact.file,
        )
        return android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = artifact.mimeType
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Share transcript"
        )
    }

    fun downloadMlKitLanguage(code: String) {
        viewModelScope.launch {
            runCatching { mlKitModelManager.download(code) }
        }
    }

    fun deleteMlKitLanguage(code: String) {
        viewModelScope.launch {
            runCatching { mlKitModelManager.delete(code) }
        }
    }

    fun updateOfflineMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateOfflineMode(enabled)
            if (!enabled) {
                val currentTarget = settings.value.targetLanguage
                val onlineCodes = LanguageUtils.onlineTargetLanguages.map { it.first }
                if (currentTarget !in onlineCodes) {
                    settingsRepository.updateTargetLanguage("ru")
                }
            }
        }
    }

    fun updateCantoneseFallback(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateCantoneseFallback(enabled) }
    }

    fun updateTtsSpeed(speed: Float) {
        viewModelScope.launch { settingsRepository.updateTtsSpeed(speed) }
    }

    fun updateTtsPitch(pitch: Float) {
        viewModelScope.launch { settingsRepository.updateTtsPitch(pitch) }
    }

    fun updateTtsVolume(volume: Float) {
        viewModelScope.launch { settingsRepository.updateTtsVolume(volume) }
    }

    fun updateThemeMode(mode: ThemeMode) {
        viewModelScope.launch { settingsRepository.updateThemeMode(mode) }
    }

    fun updateShowOriginalText(show: Boolean) {
        viewModelScope.launch { settingsRepository.updateShowOriginalText(show) }
    }

    fun updateShowPartialText(show: Boolean) {
        viewModelScope.launch { settingsRepository.updateShowPartialText(show) }
    }

    fun updateAutoSpeak(auto: Boolean) {
        viewModelScope.launch { settingsRepository.updateAutoSpeak(auto) }
    }

    fun updateSourceLanguage(lang: String) {
        viewModelScope.launch { settingsRepository.updateSourceLanguage(lang) }
    }

    fun updateTargetLanguage(lang: String) {
        viewModelScope.launch { settingsRepository.updateTargetLanguage(lang) }
    }

    fun updateMuteMicDuringTts(mute: Boolean) {
        viewModelScope.launch { settingsRepository.updateMuteMicDuringTts(mute) }
    }

    fun updateDuckAudio(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateDuckAudio(enabled) }
    }

    fun updateAudioDiagnostics(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateAudioDiagnostics(enabled) }
    }

    fun updateDiagOutputDir(dir: String) {
        viewModelScope.launch { settingsRepository.updateDiagOutputDir(dir) }
    }
}