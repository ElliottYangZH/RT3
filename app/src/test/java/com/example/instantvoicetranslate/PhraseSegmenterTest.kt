package com.example.instantvoicetranslate

import com.example.instantvoicetranslate.asr.PhraseSegmenter
import com.example.instantvoicetranslate.asr.SegmentEvent
import com.example.instantvoicetranslate.asr.VadBackend
import com.example.instantvoicetranslate.asr.VadSegment
import com.example.instantvoicetranslate.audio.CaptureGap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhraseSegmenterTest {

    private class FakeVadBackend : VadBackend {
        var speech = false
        val completed = ArrayDeque<VadSegment>()
        var flushed = false
        var resets = 0
        var released = false
        val accepted = mutableListOf<FloatArray>()

        override fun accept(samples: FloatArray) {
            accepted.add(samples)
        }

        override fun isSpeechDetected(): Boolean = speech

        override fun hasCompletedSegment(): Boolean = completed.isNotEmpty()

        override fun pollCompletedSegment(): VadSegment? = completed.removeFirstOrNull()

        override fun flush() {
            flushed = true
        }

        override fun reset() {
            resets++
        }

        override fun release() {
            released = true
        }
    }

    private fun chunk(size: Int = 1600) = FloatArray(size) { 0.1f }

    @Test
    fun silenceProducesNoSegment() {
        val backend = FakeVadBackend()
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)

        val events = segmenter.accept(chunk())

        assertTrue(events.isEmpty())
        assertFalse(segmenter.hasOpenSegment)
    }

    @Test
    fun speechOpensSegmentAndStreamsAudio() {
        val backend = FakeVadBackend()
        backend.speech = true
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)

        val events = segmenter.accept(chunk())

        assertEquals(2, events.size)
        assertTrue(events[0] is SegmentEvent.Started)
        assertTrue(events[1] is SegmentEvent.Audio)
        assertEquals(1L, events[0].segmentId)
    }

    @Test
    fun completedSegmentEndsWithAudioDerivedOffsets() {
        val backend = FakeVadBackend()
        backend.speech = true
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)
        segmenter.accept(chunk())

        backend.speech = false
        backend.completed.addLast(VadSegment(0, FloatArray(3200)))
        val events = segmenter.accept(chunk())

        val ended = events.last() as SegmentEvent.Ended
        assertEquals(0L, ended.startOffsetMs)
        assertEquals(200L, ended.endOffsetMs)
        assertFalse(ended.forced)
    }

    @Test
    fun ongoingSpeechMarksForcedEndpoint() {
        val backend = FakeVadBackend()
        backend.speech = true
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)
        segmenter.accept(chunk())

        backend.completed.addLast(VadSegment(0, FloatArray(1600)))
        val events = segmenter.accept(chunk())

        val ended = events.last() as SegmentEvent.Ended
        assertTrue(ended.forced)
    }

    @Test
    fun gapExtendsTheTimeline() {
        val backend = FakeVadBackend()
        backend.speech = true
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)
        segmenter.accept(chunk())

        segmenter.noteGap(CaptureGap("input route lost", 100L, 500L, 0))

        backend.speech = false
        backend.completed.addLast(VadSegment(0, FloatArray(1600)))
        val events = segmenter.accept(chunk())

        val ended = events.last() as SegmentEvent.Ended
        assertEquals(500L, ended.startOffsetMs)
        assertEquals(600L, ended.endOffsetMs)
    }

    @Test
    fun resetClosesOpenSegmentInTheOldEpoch() {
        val backend = FakeVadBackend()
        backend.speech = true
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)
        segmenter.accept(chunk())

        val events = segmenter.reset(1)

        val ended = events.last() as SegmentEvent.Ended
        assertTrue(ended.forced)
        assertEquals(0, ended.epoch)
        assertFalse(segmenter.hasOpenSegment)
        assertTrue(backend.resets >= 2)
    }

    @Test
    fun flushFinalizesOpenSegment() {
        val backend = FakeVadBackend()
        backend.speech = true
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)
        segmenter.accept(chunk())

        val events = segmenter.flush()

        assertTrue(backend.flushed)
        assertTrue(events.any { it is SegmentEvent.Ended })
        assertFalse(segmenter.hasOpenSegment)
    }

    @Test
    fun completedSegmentWithoutOpenSegmentReplaysAudio() {
        val backend = FakeVadBackend()
        backend.speech = false
        backend.completed.addLast(VadSegment(0, FloatArray(1600)))
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)

        val events = segmenter.accept(chunk())

        assertTrue(events.any { it is SegmentEvent.Started })
        assertTrue(events.any { it is SegmentEvent.Audio })
        assertTrue(events.any { it is SegmentEvent.Ended })
    }

    @Test
    fun segmentIdsAreMonotonic() {
        val backend = FakeVadBackend()
        val segmenter = PhraseSegmenter(backend)
        segmenter.start(0)

        backend.speech = true
        segmenter.accept(chunk())
        backend.speech = false
        backend.completed.addLast(VadSegment(0, FloatArray(1600)))
        segmenter.accept(chunk())

        backend.speech = true
        val events = segmenter.accept(chunk())

        val started = events.first { it is SegmentEvent.Started }
        assertEquals(2L, started.segmentId)
    }
}