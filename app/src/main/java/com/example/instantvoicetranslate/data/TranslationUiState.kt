package com.example.instantvoicetranslate.data

import com.example.instantvoicetranslate.asr.CaptionMode
import com.example.instantvoicetranslate.audio.CaptureGap
import com.example.instantvoicetranslate.audio.InputMode
import com.example.instantvoicetranslate.audio.RouteState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.OffsetDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared UI state for the caption pipeline.
 *
 * [segments] is the source of truth. The text flows are derived views kept for
 * the existing screens: the draft of the newest open segment, the finalized
 * originals, and the translations that have arrived.
 */
@Singleton
class TranslationUiState @Inject constructor() {

    companion object {
        /** Maximum number of recent segments rendered as text. */
        private const val MAX_HISTORY_LINES = 10
        /** Maximum number of capture gaps kept for display. */
        private const val MAX_GAPS = 50
        /** Maximum number of segments retained in memory. */
        private const val MAX_SEGMENTS = 500
    }

    private val _isStarting = MutableStateFlow(false)
    val isStarting: StateFlow<Boolean> = _isStarting.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    private val _originalText = MutableStateFlow("")
    val originalText: StateFlow<String> = _originalText.asStateFlow()

    private val _translatedText = MutableStateFlow("")
    val translatedText: StateFlow<String> = _translatedText.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _routeState = MutableStateFlow(RouteState.IDLE)
    val routeState: StateFlow<RouteState> = _routeState.asStateFlow()

    private val _inputMode = MutableStateFlow(InputMode.PHONE_MICROPHONE)
    val inputMode: StateFlow<InputMode> = _inputMode.asStateFlow()

    private val _interruption = MutableStateFlow<String?>(null)
    val interruption: StateFlow<String?> = _interruption.asStateFlow()

    private val _gaps = MutableStateFlow<List<CaptureGap>>(emptyList())
    val gaps: StateFlow<List<CaptureGap>> = _gaps.asStateFlow()

    private val _segments = MutableStateFlow<List<TranscriptSegment>>(emptyList())
    val segments: StateFlow<List<TranscriptSegment>> = _segments.asStateFlow()

    private val _session = MutableStateFlow<TranscriptSession?>(null)
    val session: StateFlow<TranscriptSession?> = _session.asStateFlow()

    private val _retentionEnabled = MutableStateFlow(false)
    val retentionEnabled: StateFlow<Boolean> = _retentionEnabled.asStateFlow()

    private val _retentionFailed = MutableStateFlow<String?>(null)
    val retentionFailed: StateFlow<String?> = _retentionFailed.asStateFlow()

    private var syntheticSegmentId = 1_000_000L

    // ---------------------------------------------------------------- session

    fun startSession(
        startedAt: OffsetDateTime,
        targetLanguage: String,
        captionMode: CaptionMode
    ): String {
        val id = UUID.randomUUID().toString()
        _session.value = TranscriptSession(id, startedAt, targetLanguage, captionMode)
        _segments.value = emptyList()
        _gaps.value = emptyList()
        _interruption.value = null
        _routeState.value = RouteState.IDLE
        refreshDerivedText()
        return id
    }

    fun sessionId(): String = _session.value?.sessionId ?: ""

    fun setRetentionEnabled(enabled: Boolean) {
        _retentionEnabled.value = enabled
        if (enabled) {
            _retentionFailed.value = null
        }
    }

    fun setRetentionFailed(message: String?) {
        _retentionFailed.value = message
    }

    // ---------------------------------------------------------------- segments

    fun openSegment(
        segmentId: Long,
        epoch: Int,
        startOffsetMs: Long,
        configuredSourceLanguage: String,
        targetLanguage: String
    ) {
        val segment = TranscriptSegment(
            sessionId = sessionId(),
            segmentId = segmentId,
            epoch = epoch,
            startOffsetMs = startOffsetMs,
            endOffsetMs = null,
            draftOriginal = "",
            finalOriginal = null,
            detectedLanguage = null,
            configuredSourceLanguage = configuredSourceLanguage,
            effectiveSourceLanguage = configuredSourceLanguage,
            targetLanguage = targetLanguage,
            translationStatus = TranslationStatus.PENDING,
            translatedText = null,
            failure = null,
        )
        _segments.value = trim(_segments.value + segment)
        refreshDerivedText()
    }

    /** Drafts replace earlier drafts in place. */
    fun updateDraft(segmentId: Long, text: String) {
        update(segmentId) { it.copy(draftOriginal = text) }
    }

    fun closeSegmentBounds(segmentId: Long, startOffsetMs: Long, endOffsetMs: Long) {
        update(segmentId) { it.copy(startOffsetMs = startOffsetMs, endOffsetMs = endOffsetMs) }
    }

    /** Finalization commits exactly one original for the segment. */
    fun commitFinal(
        segmentId: Long,
        text: String,
        detectedLanguage: String?,
        targetLanguage: String
    ) {
        update(segmentId) { segment ->
            segment.copy(
                finalOriginal = text,
                draftOriginal = "",
                detectedLanguage = detectedLanguage,
                effectiveSourceLanguage = detectedLanguage ?: segment.configuredSourceLanguage,
                targetLanguage = targetLanguage,
                failure = null,
            )
        }
    }

    /**
     * Manual source selection for an unsupported or unknown language. The
     * detected language is retained; the manual choice becomes the effective
     * translation source and the segment is ready for a new attempt.
     */
    fun setSegmentSourceOverride(segmentId: Long, language: String) {
        update(segmentId) { segment ->
            segment.copy(
                manualSourceLanguage = language,
                effectiveSourceLanguage = language,
                translationStatus = TranslationStatus.PENDING,
                translatedText = null,
                failure = null,
            )
        }
    }

    fun setSegmentFallbackNote(segmentId: Long, note: String?) {
        update(segmentId) { it.copy(fallbackNote = note) }
    }

    fun setTranslation(segmentId: Long, status: TranslationStatus, text: String?) {
        update(segmentId) { it.copy(translationStatus = status, translatedText = text) }
    }

    fun failSegment(segmentId: Long, reason: String) {
        update(segmentId) { segment ->
            if (segment.finalOriginal == null) {
                segment.copy(failure = reason, translationStatus = TranslationStatus.FAILED)
            } else {
                segment.copy(failure = reason)
            }
        }
    }

    // ---------------------------------------------------------------- legacy text API

    /** Append a finalized original for callers that have no segment id. */
    fun updateOriginal(text: String) {
        val id = syntheticSegmentId++
        openSegment(id, epoch = 0, startOffsetMs = 0L, configuredSourceLanguage = "", targetLanguage = "")
        commitFinal(id, text, detectedLanguage = null, targetLanguage = "")
    }

    /** Attach a translation to the newest finalized segment without one. */
    fun updateTranslated(text: String) {
        val target = _segments.value.lastOrNull { it.finalOriginal != null && it.translatedText == null }
            ?: return
        setTranslation(target.segmentId, TranslationStatus.DONE, text)
    }

    fun clearTexts() {
        _segments.value = emptyList()
        _gaps.value = emptyList()
        _interruption.value = null
        _routeState.value = RouteState.IDLE
        refreshDerivedText()
    }

    // ---------------------------------------------------------------- pipeline flags

    fun setStarting(starting: Boolean) {
        _isStarting.value = starting
    }

    fun setRunning(running: Boolean) {
        _isRunning.value = running
        if (running) {
            _isStarting.value = false
        }
        if (!running) {
            _isPaused.value = false
            refreshDerivedText()
        }
    }

    fun setPaused(paused: Boolean) {
        _isPaused.value = paused
    }

    fun setRouteState(state: RouteState) {
        _routeState.value = state
    }

    fun setInputMode(mode: InputMode) {
        _inputMode.value = mode
    }

    fun setInterruption(message: String?) {
        _interruption.value = message
    }

    fun addGap(gap: CaptureGap) {
        val current = _gaps.value
        _gaps.value = if (current.size >= MAX_GAPS) {
            current.drop(current.size - MAX_GAPS + 1) + gap
        } else {
            current + gap
        }
    }

    fun setError(message: String?) {
        _error.value = message
        if (message != null) {
            _isStarting.value = false
        }
    }

    // ---------------------------------------------------------------- internals

    private fun update(segmentId: Long, transform: (TranscriptSegment) -> TranscriptSegment) {
        val list = _segments.value
        val index = list.indexOfFirst { it.segmentId == segmentId }
        if (index < 0) return
        val updated = list.toMutableList()
        updated[index] = transform(updated[index])
        _segments.value = updated
        refreshDerivedText()
    }

    private fun trim(list: List<TranscriptSegment>): List<TranscriptSegment> =
        if (list.size > MAX_SEGMENTS) list.drop(list.size - MAX_SEGMENTS) else list

    private fun refreshDerivedText() {
        val list = _segments.value
        val finalized = list.filter { it.finalOriginal != null }
        _originalText.value = finalized.takeLast(MAX_HISTORY_LINES)
            .joinToString("\n") { it.finalOriginal ?: "" }
        _translatedText.value = finalized.takeLast(MAX_HISTORY_LINES)
            .mapNotNull { it.translatedText }
            .joinToString("\n")
        _partialText.value = list.lastOrNull { it.finalOriginal == null }?.draftOriginal ?: ""
    }
}