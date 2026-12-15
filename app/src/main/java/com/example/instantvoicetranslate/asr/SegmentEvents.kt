package com.example.instantvoicetranslate.asr

/** Revisable text for an open segment. */
data class SegmentDraft(val segmentId: Long, val epoch: Int, val text: String)

/** Finalized original text for a closed segment. */
data class SegmentFinal(
    val segmentId: Long,
    val epoch: Int,
    val text: String,
    val detectedLanguage: String?
)

/**
 * Lifecycle events emitted by the single boundary owner.
 *
 * Audio is not a data class because it carries a mutable array.
 */
sealed interface SegmentEvent {
    val segmentId: Long
    val epoch: Int

    data class Started(
        override val segmentId: Long,
        override val epoch: Int,
        val startOffsetMs: Long
    ) : SegmentEvent

    class Audio(
        override val segmentId: Long,
        override val epoch: Int,
        val samples: FloatArray
    ) : SegmentEvent

    /**
     * @param forced true when the segment ended for a reason other than a natural
     * silence endpoint: maximum phrase duration, stop, or an input change.
     */
    data class Ended(
        override val segmentId: Long,
        override val epoch: Int,
        val startOffsetMs: Long,
        val endOffsetMs: Long,
        val forced: Boolean
    ) : SegmentEvent
}