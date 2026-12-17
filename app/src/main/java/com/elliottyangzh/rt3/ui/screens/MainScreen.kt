package com.elliottyangzh.rt3.ui.screens

import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.elliottyangzh.rt3.R
import com.elliottyangzh.rt3.asr.CaptionMode
import com.elliottyangzh.rt3.audio.AudioCaptureManager
import com.elliottyangzh.rt3.audio.InputMode
import com.elliottyangzh.rt3.audio.RouteState
import com.elliottyangzh.rt3.data.ModelStatus
import com.elliottyangzh.rt3.data.TranscriptSegment
import com.elliottyangzh.rt3.data.TranslationStatus
import com.elliottyangzh.rt3.data.transcript.SavedSession
import com.elliottyangzh.rt3.export.ExportArtifact
import com.elliottyangzh.rt3.ui.utils.LanguageUtils
import com.elliottyangzh.rt3.ui.utils.formatElapsedMs
import com.elliottyangzh.rt3.ui.utils.formatSessionTimestamp
import com.elliottyangzh.rt3.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onNavigateToSettings: () -> Unit,
) {
    val isStarting by viewModel.isStarting.collectAsStateWithLifecycle()
    val isRunning by viewModel.isRunning.collectAsStateWithLifecycle()
    val isPaused by viewModel.isPaused.collectAsStateWithLifecycle()
    val partialText by viewModel.partialText.collectAsStateWithLifecycle()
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
    val savedSessions by viewModel.savedSessions.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showHistory by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()

    val saveMarkdownLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri -> uri?.let { viewModel.writeExportTo(it) } }
    val saveTextLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri -> uri?.let { viewModel.writeExportTo(it) } }
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            viewModel.startTranslationWithProjection(result.resultCode, result.data!!)
        }
    }

    val unsupportedSegment = segments.lastOrNull {
        it.translationStatus == TranslationStatus.UNSUPPORTED_SOURCE
    }
    val canStart = modelStatus is ModelStatus.Ready && !isStarting && !isRunning
    val showDraft = isRunning && settings.captionMode == CaptionMode.LIVE_TRANSLATED &&
        partialText.isNotBlank()

    LaunchedEffect(error) {
        error?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearError()
        }
    }

    LaunchedEffect(segments.size) {
        if (segments.isNotEmpty()) {
            val lastIndex = listState.layoutInfo.totalItemsCount - 1
            if (lastIndex >= 0) listState.animateScrollToItem(lastIndex)
        }
    }

    fun onPrimaryAction() {
        when {
            isRunning -> viewModel.stopTranslation()
            isStarting -> Unit
            settings.audioSource == AudioCaptureManager.Source.SYSTEM_AUDIO -> {
                val projectionManager = context.getSystemService(
                    Context.MEDIA_PROJECTION_SERVICE
                ) as MediaProjectionManager
                mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
            }
            else -> viewModel.startTranslation()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(
                                R.string.language_pair,
                                LanguageUtils.displayName(settings.sourceLanguage),
                                LanguageUtils.displayName(settings.targetLanguage),
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            viewModel.refreshSavedSessions()
                            showHistory = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = stringResource(R.string.action_history),
                        )
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.action_settings),
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (isRunning) {
                        FilledTonalIconButton(
                            onClick = {
                                if (isPaused) viewModel.resumeTranslation()
                                else viewModel.pauseTranslation()
                            },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = stringResource(
                                    if (isPaused) R.string.action_resume else R.string.action_pause
                                ),
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.save_short),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Switch(
                            checked = retentionEnabled,
                            onCheckedChange = { viewModel.setRetentionEnabled(it) },
                        )
                    }

                    Button(
                        onClick = { onPrimaryAction() },
                        enabled = isRunning || canStart,
                        colors = if (isRunning) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier.height(56.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp),
                    ) {
                        if (isStarting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Icon(
                                imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (isRunning) R.string.action_stop else R.string.action_start
                                ),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "status") {
                StatusHeader(
                    isRunning = isRunning,
                    isPaused = isPaused,
                    routeState = routeState,
                    audioSource = settings.audioSource,
                    interruption = interruption,
                    onRetry = { viewModel.retryRoute() },
                    onSwitchToPhone = { viewModel.updateInputMode(InputMode.PHONE_MICROPHONE) },
                )
            }

            item(key = "model") {
                ModelStatusSection(
                    status = modelStatus,
                    onDownload = { viewModel.downloadModel() },
                )
            }

            item(key = "setup") {
                SetupCard(
                    audioSource = settings.audioSource,
                    inputMode = inputMode,
                    captionMode = settings.captionMode,
                    isRunning = isRunning,
                    onAudioSource = { viewModel.updateAudioSource(it) },
                    onInputMode = { viewModel.updateInputMode(it) },
                    onCaptionMode = { viewModel.updateCaptionMode(it) },
                )
            }

            if (unsupportedSegment != null) {
                item(key = "unsupported") {
                    UnsupportedSourceCard(
                        segment = unsupportedSegment,
                        onSelectSource = { language ->
                            viewModel.setSegmentSourceOverride(unsupportedSegment.segmentId, language)
                        },
                    )
                }
            }

            if (segments.isEmpty() && !isRunning) {
                item(key = "empty") { EmptyState() }
            }

            items(
                items = segments,
                key = { "segment-${it.segmentId}" },
            ) { segment ->
                SegmentCard(segment)
            }

            if (showDraft) {
                item(key = "draft") { DraftCard(text = partialText) }
            }

            if (session != null) {
                item(key = "export") {
                    ExportSection(
                        retentionFailed = retentionFailed,
                        exportArtifact = exportArtifact,
                        exportError = exportError,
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
                }
            }
        }
    }

    if (showHistory) {
        ModalBottomSheet(
            onDismissRequest = { showHistory = false },
            sheetState = sheetState,
        ) {
            HistorySheetContent(
                sessions = savedSessions,
                exportArtifact = exportArtifact,
                exportError = exportError,
                onExportMd = { viewModel.exportSavedSession(it, true) },
                onExportTxt = { viewModel.exportSavedSession(it, false) },
                onDelete = { viewModel.deleteSavedSession(it) },
                onSaveFile = { artifact ->
                    if (artifact.mimeType == "text/markdown") {
                        saveMarkdownLauncher.launch(artifact.suggestedName)
                    } else {
                        saveTextLauncher.launch(artifact.suggestedName)
                    }
                },
                onShareFile = { viewModel.shareIntent()?.let { context.startActivity(it) } },
            )
        }
    }
}

@Composable
private fun StatusHeader(
    isRunning: Boolean,
    isPaused: Boolean,
    routeState: RouteState,
    audioSource: AudioCaptureManager.Source,
    interruption: String?,
    onRetry: () -> Unit,
    onSwitchToPhone: () -> Unit,
) {
    val showRoute = audioSource == AudioCaptureManager.Source.MICROPHONE &&
        (isRunning || routeState != RouteState.IDLE)
    if (!isRunning && routeState == RouteState.IDLE && interruption == null) return

    val container: Color = when {
        routeState == RouteState.ROUTE_LOST || routeState == RouteState.UNAVAILABLE ->
            MaterialTheme.colorScheme.errorContainer
        isRunning && !isPaused -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val content: Color = when {
        routeState == RouteState.ROUTE_LOST || routeState == RouteState.UNAVAILABLE ->
            MaterialTheme.colorScheme.onErrorContainer
        isRunning && !isPaused -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isRunning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isPaused) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary)
                    )
                    Text(
                        text = stringResource(
                            if (isPaused) R.string.status_paused else R.string.status_listening
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = content,
                    )
                }
            }

            if (showRoute) {
                Text(
                    text = routeLabel(routeState),
                    style = MaterialTheme.typography.bodyMedium,
                    color = content,
                )
            }

            interruption?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = content,
                )
            }

            if (isRunning && (routeState == RouteState.ROUTE_LOST || routeState == RouteState.UNAVAILABLE)) {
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

@Composable
private fun routeLabel(state: RouteState): String = when (state) {
    RouteState.IDLE -> stringResource(R.string.route_state_idle)
    RouteState.VERIFYING -> stringResource(R.string.route_state_verifying)
    RouteState.PHONE_ACTIVE -> stringResource(R.string.route_state_phone_active)
    RouteState.HEADSET_ACTIVE -> stringResource(R.string.route_state_headset_active)
    RouteState.ROUTE_LOST -> stringResource(R.string.route_state_route_lost)
    RouteState.UNAVAILABLE -> stringResource(R.string.route_state_unavailable)
}

@Composable
private fun ModelStatusSection(
    status: ModelStatus,
    onDownload: () -> Unit,
) {
    when (status) {
        ModelStatus.Ready -> Unit

        is ModelStatus.NotDownloaded -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.model_not_downloaded),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    FilledTonalButton(onClick = onDownload) {
                        Text(stringResource(R.string.model_download_button))
                    }
                }
            }
        }

        is ModelStatus.Downloading -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.model_downloading),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = status.currentFile,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(
                        progress = { status.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        is ModelStatus.Initializing -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.model_initializing),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (status.step.isNotBlank()) {
                        Text(
                            text = status.step,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        is ModelStatus.Error -> {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                ),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.model_download_error, status.message),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    FilledTonalButton(onClick = onDownload) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupCard(
    audioSource: AudioCaptureManager.Source,
    inputMode: InputMode,
    captionMode: CaptionMode,
    isRunning: Boolean,
    onAudioSource: (AudioCaptureManager.Source) -> Unit,
    onInputMode: (InputMode) -> Unit,
    onCaptionMode: (CaptionMode) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SelectorLabel(stringResource(R.string.label_audio_source))
            AudioSourceSelector(
                selected = audioSource,
                onSelect = onAudioSource,
                enabled = !isRunning,
            )

            if (audioSource == AudioCaptureManager.Source.MICROPHONE) {
                SelectorLabel(stringResource(R.string.label_microphone))
                InputModeSelector(
                    selected = inputMode,
                    onSelect = onInputMode,
                )
                SelectorLabel(stringResource(R.string.label_captions))
                CaptionModeSelector(
                    selected = captionMode,
                    onSelect = onCaptionMode,
                    enabled = !isRunning,
                )
            }
        }
    }
}

@Composable
private fun SelectorLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(32.dp),
            )
        }
        Text(
            text = stringResource(R.string.empty_state_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = stringResource(R.string.empty_state_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

@Composable
private fun SegmentCard(segment: TranscriptSegment) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = segmentTimeRange(segment),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = languagePairLabel(segment),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val original = segment.finalOriginal ?: segment.draftOriginal
            if (original.isNotBlank()) {
                Text(
                    text = original,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                )
            }

            segment.fallbackNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            TranslationLine(segment)
        }
    }
}

@Composable
private fun TranslationLine(segment: TranscriptSegment) {
    when (segment.translationStatus) {
        TranslationStatus.DONE -> {
            val translated = segment.translatedText
            if (!translated.isNullOrBlank()) {
                Text(
                    text = translated,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        TranslationStatus.SAME_AS_TARGET ->
            StatusLabel(stringResource(R.string.status_translation_same))

        TranslationStatus.MODEL_NOT_INSTALLED ->
            StatusLabel(
                text = stringResource(R.string.status_translation_model_missing),
                color = MaterialTheme.colorScheme.error,
            )

        TranslationStatus.UNSUPPORTED_SOURCE ->
            StatusLabel(
                text = stringResource(R.string.status_translation_unsupported),
                color = MaterialTheme.colorScheme.error,
            )

        TranslationStatus.FAILED ->
            StatusLabel(
                text = stringResource(R.string.status_translation_failed),
                color = MaterialTheme.colorScheme.error,
            )

        TranslationStatus.PENDING, TranslationStatus.IN_PROGRESS ->
            StatusLabel(stringResource(R.string.status_translation_pending))
    }
}

@Composable
private fun StatusLabel(
    text: String,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
    )
}

private fun segmentTimeRange(segment: TranscriptSegment): String {
    val start = formatElapsedMs(segment.startOffsetMs)
    val end = segment.endOffsetMs?.let { formatElapsedMs(it) }
    return if (end != null) "$start \u2013 $end" else start
}

private fun languagePairLabel(segment: TranscriptSegment): String {
    val source = segment.detectedLanguage
        ?: segment.manualSourceLanguage
        ?: segment.configuredSourceLanguage
    val target = segment.targetLanguage
    if (source.isBlank() || target.isBlank()) return ""
    return "${source.uppercase()} \u2192 ${target.uppercase()}"
}

@Composable
private fun DraftCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.label_draft),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun ExportSection(
    retentionFailed: String?,
    exportArtifact: ExportArtifact?,
    exportError: String?,
    onExportMarkdown: () -> Unit,
    onExportText: () -> Unit,
    onSaveFile: (ExportArtifact) -> Unit,
    onShareFile: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.export_section_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (retentionFailed != null) {
                Text(
                    text = stringResource(R.string.retention_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onExportMarkdown) {
                    Text(stringResource(R.string.export_markdown))
                }
                FilledTonalButton(onClick = onExportText) {
                    Text(stringResource(R.string.export_text))
                }
            }

            if (exportArtifact != null) {
                SaveShareRow(
                    artifact = exportArtifact,
                    onSaveFile = onSaveFile,
                    onShareFile = onShareFile,
                )
            }

            if (exportError != null) {
                Text(
                    text = exportError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun SaveShareRow(
    artifact: ExportArtifact,
    onSaveFile: (ExportArtifact) -> Unit,
    onShareFile: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = artifact.suggestedName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { onSaveFile(artifact) }) {
                Text(stringResource(R.string.save_file))
            }
            FilledTonalButton(onClick = onShareFile) {
                Text(stringResource(R.string.share_file))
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.unsupported_source_title),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = segment.finalOriginal ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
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
private fun HistorySheetContent(
    sessions: List<SavedSession>,
    exportArtifact: ExportArtifact?,
    exportError: String?,
    onExportMd: (String) -> Unit,
    onExportTxt: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSaveFile: (ExportArtifact) -> Unit,
    onShareFile: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.saved_transcripts_title),
            style = MaterialTheme.typography.titleLarge,
        )

        if (sessions.isEmpty()) {
            Text(
                text = stringResource(R.string.no_saved_sessions),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        sessions.forEach { session ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = formatSessionTimestamp(session.startedAtEpochMs),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = stringResource(R.string.saved_session_segments, session.segmentCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onExportMd(session.sessionId) }) {
                            Text(stringResource(R.string.export_markdown))
                        }
                        TextButton(onClick = { onExportTxt(session.sessionId) }) {
                            Text(stringResource(R.string.export_text))
                        }
                        TextButton(onClick = { onDelete(session.sessionId) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.action_delete_session),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        if (exportArtifact != null) {
            SaveShareRow(
                artifact = exportArtifact,
                onSaveFile = onSaveFile,
                onShareFile = onShareFile,
            )
        }

        if (exportError != null) {
            Text(
                text = exportError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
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
                    imageVector = Icons.Default.Mic,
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
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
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
                    imageVector = Icons.Default.Mic,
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
                    imageVector = Icons.Default.Headset,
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
