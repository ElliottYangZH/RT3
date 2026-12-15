package com.example.instantvoicetranslate.asr

import com.example.instantvoicetranslate.audio.CaptureGap

/**
 * The single owner of phrase boundaries and segment IDs.
 *
 * The VAD backend decides when speech starts and ends. This class converts that
 * into segment lifecycle events carrying audio-derived offsets on a monotonic
 * session timeline. Capture gaps extend the timeline, so timestamps survive
 * route loss, pause and backpressure.
 *
 * Speech is never merged across an input change: [reset] closes the open
 * segment and rebases the VAD stream.
 */
class PhraseSegmenter(
    private val backend: VadBackend,
    private val sampleRate: Int = 16000,
) {
    private var nextSegmentId = 1L
    private var fedSamples = 0L
    private var vadBaseSample = 0L
    private var gapOffsetMs = 0L
    private var epoch = 0

    private var openSegmentId = -1L
    private var openStartSample = 0L

    val hasOpenSegment: Boolean get() = openSegmentId >= 0

    /** Extend the timeline for audio that was never captured. */
    fun noteGap(gap: CaptureGap) {
        gapOffsetMs += gap.durationMs
    }

    /** Begin a session on the given input epoch. */
    fun start(newEpoch: Int) {
        epoch = newEpoch
        fedSamples = 0L
        vadBaseSample = 0L
        gapOffsetMs = 0L
        openSegmentId = -1L
        openStartSample = 0L
        nextSegmentId = 1L
        backend.reset()
    }

    /** Close any open segment and rebase the VAD stream for a new input epoch. */
    fun reset(newEpoch: Int): List<SegmentEvent> {
        val events = mutableListOf<SegmentEvent>()
        closeOpenSegment(events, forced = true, endSample = fedSamples)
        epoch = newEpoch
        backend.reset()
        vadBaseSample = fedSamples
        return events
    }

    /** Feed one captured chunk and return the resulting segment events. */
    fun accept(samples: FloatArray): List<SegmentEvent> {
        val events = mutableListOf<SegmentEvent>()
        val chunkStartSample = fedSamples
        fedSamples += samples.size

        backend.accept(samples)

        val speechNow = backend.isSpeechDetected()
        val completed = backend.hasCompletedSegment()

        if (openSegmentId < 0 && (speechNow || completed)) {
            openSegmentId = nextSegmentId++
            openStartSample = chunkStartSample
            events += SegmentEvent.Started(openSegmentId, epoch, offsetMs(openStartSample))
        }

        if (openSegmentId >= 0) {
            events += SegmentEvent.Audio(openSegmentId, epoch, samples)
        }

        while (backend.hasCompletedSegment()) {
            val vadSegment = backend.pollCompletedSegment() ?: break
            closeWithVadSegment(events, vadSegment, forced = backend.isSpeechDetected())
        }

        return events
    }

    /** End of session: finalize buffered speech where the backend supports it. */
    fun flush(): List<SegmentEvent> {
        val events = mutableListOf<SegmentEvent>()
        backend.flush()
        while (backend.hasCompletedSegment()) {
            val vadSegment = backend.pollCompletedSegment() ?: break
            closeWithVadSegment(events, vadSegment, forced = false)
        }
        closeOpenSegment(events, forced = true, endSample = fedSamples)
        return events
    }

    private fun closeWithVadSegment(
        events: MutableList<SegmentEvent>,
        vadSegment: VadSegment,
        forced: Boolean
    ) {
        val startSample = vadBaseSample + vadSegment.startSample
        val endSample = startSample + vadSegment.samples.size

        if (openSegmentId < 0) {
            // The VAD completed a segment whose audio was never streamed.
            // Replay it so no finalized original is lost.
            openSegmentId = nextSegmentId++
            events += SegmentEvent.Started(openSegmentId, epoch, offsetMs(startSample))
            events += SegmentEvent.Audio(openSegmentId, epoch, vadSegment.samples)
        }

        val id = openSegmentId
        openSegmentId = -1L
        events += SegmentEvent.Ended(id, epoch, offsetMs(startSample), offsetMs(endSample), forced)
    }

    private fun closeOpenSegment(
        events: MutableList<SegmentEvent>,
        forced: Boolean,
        endSample: Long
    ) {
        val id = openSegmentId
        if (id < 0) return
        openSegmentId = -1L
        events += SegmentEvent.Ended(id, epoch, offsetMs(openStartSample), offsetMs(endSample), forced)
    }

    private fun offsetMs(sessionSample: Long): Long =
        (sessionSample * 1000L) / sampleRate + gapOffsetMs
}