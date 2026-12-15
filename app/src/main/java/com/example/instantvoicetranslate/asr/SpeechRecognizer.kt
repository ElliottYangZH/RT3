package com.example.instantvoicetranslate.asr

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Segment-driven ASR engine.
 *
 * The boundary owner decides when a phrase starts and ends; an engine only
 * fills in text for the segment it is given. Drafts are revisable and are
 * replaced in place by the finalized original.
 */
interface SpeechRecognizer {
    /** Whether the model is loaded and ready. */
    val isReady: StateFlow<Boolean>

    /** The language the engine is currently configured for. */
    val currentLanguage: StateFlow<String>

    /** Revisable text for the open segment. */
    val drafts: SharedFlow<SegmentDraft>

    /** Load the model from the given directory for the specified source language. */
    suspend fun initialize(modelDir: String, language: String = "en")

    /** Initialize punctuation restoration model (optional, no-op by default). */
    fun initializePunctuation(modelDir: String) {}

    fun onSegmentStarted(segmentId: Long, epoch: Int)

    fun onSegmentAudio(segmentId: Long, samples: FloatArray)

    /**
     * Finalize the open segment and return its original text, or null when
     * nothing was recognized. Returned rather than emitted so the caller can
     * commit the final and start translation without a race.
     */
    suspend fun onSegmentEnded(segmentId: Long, epoch: Int): SegmentFinal?

    /** Drop the open segment without finalizing it (route change, stop, error). */
    fun abortOpenSegment()

    /** Release all native resources. */
    fun release()
}