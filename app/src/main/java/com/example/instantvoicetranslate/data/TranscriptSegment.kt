package com.example.instantvoicetranslate.data

import com.example.instantvoicetranslate.asr.CaptionMode
import java.time.OffsetDateTime

/** Outcome of the translation attempt for one finalized segment. */
enum class TranslationStatus {
    PENDING,
    IN_PROGRESS,
    DONE,
    SAME_AS_TARGET,
    MODEL_NOT_INSTALLED,
    UNSUPPORTED_SOURCE,
    FAILED
}

/**
 * One phrase.
 *
 * Draft and finalized original are separate states. A later translation result
 * updates this same segment instead of creating a new line. Offsets are derived
 * from source audio positions on a monotonic session timeline and never from
 * translation completion time.
 */
data class TranscriptSegment(
    val sessionId: String,
    val segmentId: Long,
    val epoch: Int,
    val startOffsetMs: Long,
    val endOffsetMs: Long?,
    val draftOriginal: String,
    val finalOriginal: String?,
    val detectedLanguage: String?,
    val configuredSourceLanguage: String,
    val effectiveSourceLanguage: String,
    val targetLanguage: String,
    val translationStatus: TranslationStatus,
    val translatedText: String?,
    val failure: String?,
    /** Explicit user-selected source language for an unsupported or unknown language. */
    val manualSourceLanguage: String? = null,
    /** Label for a best-effort language pivot, if one was used. */
    val fallbackNote: String? = null
) {
    val isFinalized: Boolean get() = finalOriginal != null
}

/** Session metadata. The start time carries a UTC offset. */
data class TranscriptSession(
    val sessionId: String,
    val startedAt: OffsetDateTime,
    val targetLanguage: String,
    val captionMode: CaptionMode
)