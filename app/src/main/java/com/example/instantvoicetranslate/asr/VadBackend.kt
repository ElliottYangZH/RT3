package com.example.instantvoicetranslate.asr

/** A completed speech segment reported by a VAD backend. */
class VadSegment(val startSample: Int, val samples: FloatArray)

/**
 * Minimal VAD surface used by [PhraseSegmenter].
 *
 * Abstracted so the boundary logic can be unit tested without native code.
 */
interface VadBackend {
    fun accept(samples: FloatArray)
    fun isSpeechDetected(): Boolean
    fun hasCompletedSegment(): Boolean
    fun pollCompletedSegment(): VadSegment?
    fun flush()
    fun reset()
    fun release()
}