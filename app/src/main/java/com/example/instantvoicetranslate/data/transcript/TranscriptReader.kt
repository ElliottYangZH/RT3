package com.example.instantvoicetranslate.data.transcript

import com.example.instantvoicetranslate.audio.CaptureGap
import com.example.instantvoicetranslate.data.TranscriptSegment
import com.example.instantvoicetranslate.data.TranslationStatus
import java.io.File

/** State rebuilt by replaying a session transcript. */
data class TranscriptReplay(
    val session: TranscriptEvent.SessionStart?,
    val segments: List<TranscriptSegment>,
    val gaps: List<CaptureGap>,
    val ended: Boolean,
    val truncatedTail: Boolean,
    val ignoredLines: Int,
)

/**
 * Rebuilds session state by replaying events.
 *
 * A truncated final record is tolerated: earlier valid records are kept and the
 * truncation is reported rather than silently treated as success.
 */
object TranscriptReader {

    fun read(file: File): TranscriptReplay {
        if (!file.exists()) {
            return TranscriptReplay(null, emptyList(), emptyList(), ended = false, truncatedTail = false, ignoredLines = 0)
        }

        val lines = file.readLines().filter { it.isNotBlank() }
        val segments = LinkedHashMap<Long, TranscriptSegment>()
        val gaps = mutableListOf<CaptureGap>()
        var session: TranscriptEvent.SessionStart? = null
        var ended = false
        var truncatedTail = false
        var ignored = 0

        lines.forEachIndexed { index, line ->
            val event = TranscriptEvent.fromJson(line)
            if (event == null) {
                if (index == lines.lastIndex) {
                    truncatedTail = true
                } else {
                    ignored++
                }
                return@forEachIndexed
            }
            when (event) {
                is TranscriptEvent.SessionStart -> session = event
                is TranscriptEvent.SessionEnd -> ended = true
                is TranscriptEvent.CaptureGap -> gaps += CaptureGap(
                    reason = event.reason,
                    startOffsetMs = event.startOffsetMs,
                    durationMs = event.durationMs,
                    epoch = event.epoch,
                )

                is TranscriptEvent.SegmentFinal -> segments[event.segmentId] = TranscriptSegment(
                    sessionId = event.sessionId,
                    segmentId = event.segmentId,
                    epoch = event.epoch,
                    startOffsetMs = event.startOffsetMs,
                    endOffsetMs = event.endOffsetMs,
                    draftOriginal = "",
                    finalOriginal = event.text,
                    detectedLanguage = event.detectedLanguage,
                    configuredSourceLanguage = event.configuredSourceLanguage,
                    effectiveSourceLanguage = event.effectiveSourceLanguage,
                    targetLanguage = event.targetLanguage,
                    translationStatus = TranslationStatus.PENDING,
                    translatedText = null,
                    failure = null,
                    manualSourceLanguage = event.manualSourceLanguage,
                    fallbackNote = event.fallbackNote,
                )

                is TranscriptEvent.TranslationResult -> {
                    val existing = segments[event.segmentId] ?: return@forEachIndexed
                    segments[event.segmentId] = existing.copy(
                        translationStatus = statusOf(event.status),
                        translatedText = event.text,
                        failure = event.failure ?: existing.failure,
                    )
                }
            }
        }

        return TranscriptReplay(
            session = session,
            segments = segments.values.toList(),
            gaps = gaps,
            ended = ended,
            truncatedTail = truncatedTail,
            ignoredLines = ignored,
        )
    }

    private fun statusOf(name: String): TranslationStatus =
        runCatching { TranslationStatus.valueOf(name) }.getOrDefault(TranslationStatus.PENDING)
}