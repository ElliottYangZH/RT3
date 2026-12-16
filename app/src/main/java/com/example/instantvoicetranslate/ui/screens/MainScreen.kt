package com.example.instantvoicetranslate.ui.screens

import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.instantvoicetranslate.R
import com.example.instantvoicetranslate.asr.CaptionMode
import com.example.instantvoicetranslate.audio.AudioCaptureManager
import com.example.instantvoicetranslate.export.ExportArtifact
import com.example.instantvoicetranslate.audio.InputMode
import com.example.instantvoicetranslate.audio.RouteState
import com.example.instantvoicetranslate.data.ModelStatus
import com.example.instantvoicetranslate.data.TranscriptSegment
import com.example.instantvoicetranslate.data.TranslationStatus
import com.example.instantvoicetranslate.ui.utils.LanguageUtils
import com.example.instantvoicetranslate.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onNavigateToSettings: () -> Unit,
) {
    val isStarting by viewModel.isStarting.collectAsStateWithLifecycle()
    val isRunning by viewModel.isRunning.collectAsStateWithLifecycle()
    val partialText by viewModel.partialText.collectAsStateWithLifecycle()
    val originalText by viewModel.originalText.collectAsStateWithLifecycle()
    val translatedText by viewModel.translatedText.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val routeState by viewModel.routeState.collectAsStateWithLifecycle()
    val inputMode by viewModel.inputMode.collectAsStateWithLifecycle()
    val interruption by viewModel.interruption.collectAsStateWithLifecycle()
    val segments by viewModel.segments.collectAsStateWithLifecycle()
    val retentionEnabled by viewModel.retentionEnabled.collectAsStateWithLifecycle()
    val retentionFailed by viewModel.retentionFailed.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val exportArtifact by viewModel.exportArtifact.collectAsStateWithLifecycle()
    val exportError by viewModel.exportError.collectAsStateWithLifecycle()

    val saveMarkdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri -> uri?.let { viewModel.writeExportTo(it) } }
    val saveTextLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> uri?.let { viewModel.writeExportTo(it) } }
    val unsupportedSegment = segments.lastOrNull {
        it.translationStatus == TranslationStatus.UNSUPPORTED_SOURCE
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    // MediaProjection consent launcher for system audio.
    // On Android 14+ the MediaProjection must be created inside a foreground
    // service, so we only forward the resultCode + data Intent to the service.
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            viewModel.startTranslationWithProjection(result.resultCode, result.data!!)
        }
    }

    LaunchedEffect(error) {
        error?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearError()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = LanguageUtils.displayName(settings.sourceLanguage),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = " \u2192 ",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = LanguageUtils.displayName(settings.targetLanguage),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.action_settings))
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (modelStatus is ModelStatus.Ready) {
                FloatingActionButton(
                    onClick = {
                        if (isRunning) {
                            viewModel.stopTranslation()
                        } else if (!isStarting) {
                            if (settings.audioSource == AudioCaptureManager.Source.SYSTEM_AUDIO) {
                                val projectionManager = context.getSystemService(
                                    Context.MEDIA_PROJECTION_SERVICE
                                ) as MediaProjectionManager
                                mediaProjectionLauncher.launch(
                                    projectionManager.createScreenCaptureIntent()
                                )
                            } else {
                                viewModel.startTranslation()
                            }
                        }
                    },
                    containerColor = when {
                        isRunning -> MaterialTheme.colorScheme.error
                        isStarting -> MaterialTheme.colorScheme.surfaceVariant
                        else -> MaterialTheme.colorScheme.primary
                    }
                ) {
                    when {
                        isStarting -> CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        isRunning -> Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = stringResource(R.string.action_stop),
                        )
                        else -> Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = stringResource(R.string.action_start),
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Audio source selector
            AudioSourceSelector(
                selected = settings.audioSource,
                onSelect = { viewModel.updateAudioSource(it) },
                enabled = !isRunning,
            )

            if (settings.audioSource == AudioCaptureManager.Source.MICROPHONE) {
                Spacer(modifier = Modifier.height(8.dp))
                InputModeSelector(
                    selected = inputMode,
                    onSelect = { viewModel.updateInputMode(it) },
                )
                Spacer(modifier = Modifier.height(8.dp))
                CaptionModeSelector(
                    selected = settings.captionMode,
                    onSelect = { viewModel.updateCaptionMode(it) },
                    enabled = !isRunning,
                )
                Spacer(modifier = Modifier.height(8.dp))
                RouteStateCard(
                    routeState = routeState,
                    interruption = interruption,
                    isRunning = isRunning,
                    onRetry = { viewModel.retryRoute() },
                    onSwitchToPhone = { viewModel.updateInputMode(InputMode.PHONE_MICROPHONE) },
                )
                Spacer(modifier = Modifier.height(8.dp))
                TranscriptSection(
                    retentionEnabled = retentionEnabled,
                    retentionFailed = retentionFailed,
                    hasSession = session != null,
                    exportArtifact = exportArtifact,
                    exportError = exportError,
                    onToggleRetention = { viewModel.setRetentionEnabled(it) },
                    onExportMarkdown = { viewModel.exportSnapshot(true) },
                    onExportText = { viewModel.exportSnapshot(false) },
                    onSaveFile = { artifact ->
                        if (artifact.mimeType == "text/markdown") {
                            saveMarkdownLauncher.launch(artifact.suggestedName)
                        } else {
                            saveTextLauncher.launch(artifact.suggestedName)
                        }
                    },
                    onShareFile = { viewModel.shareIntent()?.let { context.startActivity(it) } },
                )
                if (unsupportedSegment != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    UnsupportedSourceCard(
                        segment = unsupportedSegment,
                        onSelectSource = { language ->
                            viewModel.setSegmentSourceOverride(unsupportedSegment.segmentId, language)
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Model status
            when (val status = modelStatus) {
                is ModelStatus.NotDownloaded -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                stringResource(R.string.model_not_downloaded),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FilledTonalButton(onClick = { viewModel.downloadModel() }) {
                                Text(stringResource(R.string.model_download_button))
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                is ModelStatus.Downloading -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.model_downloading),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                status.currentFile,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { status.progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "${(status.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.align(Alignment.End)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                is ModelStatus.Initializing -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                stringResource(R.string.model_initializing),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (status.step.isNotBlank()) {
                                Text(
                                    status.step,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                is ModelStatus.Error -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                stringResource(R.string.model_download_error, status.message),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FilledTonalButton(onClick = { viewModel.downloadModel() }) {
                                Text(stringResource(R.string.action_retry))
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                ModelStatus.Ready -> { /* Ready, no card needed */ }
            }

            // --- Text sections (each scrollable, fill remaining space equally) ---

            // Translation (always visible)
            TextSection(
                label = stringResource(R.string.label_translation),
                text = translatedText,
                placeholder = stringResource(R.string.placeholder_translation),
                textStyle = MaterialTheme.typography.headlineSmall,
                textColor = MaterialTheme.colorScheme.onPrimaryContainer,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.weight(1f),
            )

            // Original text
            if (settings.showOriginalText) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                TextSection(
                    label = stringResource(R.string.label_original),
                    text = originalText,
                    placeholder = stringResource(R.string.placeholder_ellipsis),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                    textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }

            // Partial ASR
            if (settings.showPartialText) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                TextSection(
                    label = stringResource(R.string.label_partial_asr),
                    text = if (isRunning) partialText else "",
                    placeholder = stringResource(R.string.placeholder_ellipsis),
                    textStyle = MaterialTheme.typography.bodySmall,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.weight(1f),
                )
            }

            // Listening indicator
            AnimatedVisibility(
                visible = isRunning,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.status_listening),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(80.dp)) // Space for FAB
        }
    }
}

@Composable
private fun TextSection(
    label: String,
    text: String,
    placeholder: String,
    textStyle: TextStyle,
    textColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()

    LaunchedEffect(text) {
        if (text.isNotBlank()) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = textColor.copy(alpha = 0.6f),
                modifier = Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 4.dp),
            ) {
                Text(
                    text = text.ifBlank { placeholder },
                    style = textStyle,
                    color = if (text.isBlank()) textColor.copy(alpha = 0.4f) else textColor,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSourceSelector(
    selected: AudioCaptureManager.Source,
    onSelect: (AudioCaptureManager.Source) -> Unit,
    enabled: Boolean,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
            selected = selected == AudioCaptureManager.Source.MICROPHONE,
            onClick = { onSelect(AudioCaptureManager.Source.MICROPHONE) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            enabled = enabled,
            icon = {
                Icon(
                    Icons.Default.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        ) {
            Text(stringResource(R.string.audio_source_microphone))
        }
        SegmentedButton(
            selected = selected == AudioCaptureManager.Source.SYSTEM_AUDIO,
            onClick = { onSelect(AudioCaptureManager.Source.SYSTEM_AUDIO) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            enabled = enabled,
            icon = {
                Icon(
                    Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        ) {
            Text(stringResource(R.string.audio_source_system_audio))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InputModeSelector(
    selected: InputMode,
    onSelect: (InputMode) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
            selected = selected == InputMode.PHONE_MICROPHONE,
            onClick = { onSelect(InputMode.PHONE_MICROPHONE) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            icon = {
                Icon(
                    Icons.Default.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        ) {
            Text(stringResource(R.string.input_mode_phone))
        }
        SegmentedButton(
            selected = selected == InputMode.HEADSET_MICROPHONE,
            onClick = { onSelect(InputMode.HEADSET_MICROPHONE) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            icon = {
                Icon(
                    Icons.Default.Headset,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        ) {
            Text(stringResource(R.string.input_mode_headset))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptionModeSelector(
    selected: CaptionMode,
    onSelect: (CaptionMode) -> Unit,
    enabled: Boolean,
) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
            selected = selected == CaptionMode.LIVE_TRANSLATED,
            onClick = { onSelect(CaptionMode.LIVE_TRANSLATED) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            enabled = enabled,
        ) {
            Text(stringResource(R.string.caption_mode_live))
        }
        SegmentedButton(
            selected = selected == CaptionMode.PHRASE_ONLY,
            onClick = { onSelect(CaptionMode.PHRASE_ONLY) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            enabled = enabled,
        ) {
            Text(stringResource(R.string.caption_mode_phrase))
        }
    }
}

@Composable
private fun TranscriptSection(
    retentionEnabled: Boolean,
    retentionFailed: String?,
    hasSession: Boolean,
    exportArtifact: ExportArtifact?,
    exportError: String?,
    onToggleRetention: (Boolean) -> Unit,
    onExportMarkdown: () -> Unit,
    onExportText: () -> Unit,
    onSaveFile: (ExportArtifact) -> Unit,
    onShareFile: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.save_transcript_label),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = retentionEnabled, onCheckedChange = onToggleRetention)
            }
            if (retentionFailed != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.retention_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onExportMarkdown,
                    enabled = hasSession,
                ) { Text(stringResource(R.string.export_markdown)) }
                FilledTonalButton(
                    onClick = onExportText,
                    enabled = hasSession,
                ) { Text(stringResource(R.string.export_text)) }
            }

            if (exportArtifact != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = exportArtifact.suggestedName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { onSaveFile(exportArtifact) }) {
                        Text(stringResource(R.string.save_file))
                    }
                    FilledTonalButton(onClick = onShareFile) {
                        Text(stringResource(R.string.share_file))
                    }
                }
            }

            if (exportError != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = exportError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnsupportedSourceCard(
    segment: TranscriptSegment,
    onSelectSource: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = stringResource(R.string.unsupported_source_title),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = segment.finalOriginal ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LanguageUtils.sourceLanguages.forEach { (code, name) ->
                    FilledTonalButton(onClick = { onSelectSource(code) }) {
                        Text(name)
                    }
                }
            }
        }
    }
}

@Composable
private fun RouteStateCard(
    routeState: RouteState,
    interruption: String?,
    isRunning: Boolean,
    onRetry: () -> Unit,
    onSwitchToPhone: () -> Unit,
) {
    val label = when (routeState) {
        RouteState.IDLE -> stringResource(R.string.route_state_idle)
        RouteState.VERIFYING -> stringResource(R.string.route_state_verifying)
        RouteState.PHONE_ACTIVE -> stringResource(R.string.route_state_phone_active)
        RouteState.HEADSET_ACTIVE -> stringResource(R.string.route_state_headset_active)
        RouteState.ROUTE_LOST -> stringResource(R.string.route_state_route_lost)
        RouteState.UNAVAILABLE -> stringResource(R.string.route_state_unavailable)
    }
    val needsAction = isRunning &&
        (routeState == RouteState.ROUTE_LOST || routeState == RouteState.UNAVAILABLE)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            if (interruption != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = interruption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (needsAction) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onRetry) {
                        Text(stringResource(R.string.action_retry_headset))
                    }
                    FilledTonalButton(onClick = onSwitchToPhone) {
                        Text(stringResource(R.string.action_switch_to_phone))
                    }
                }
            }
        }
    }
}
