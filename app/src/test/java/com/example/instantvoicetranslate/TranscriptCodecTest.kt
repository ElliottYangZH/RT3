package com.example.instantvoicetranslate

import com.example.instantvoicetranslate.data.TranslationStatus
import com.example.instantvoicetranslate.data.transcript.TranscriptEvent
import com.example.instantvoicetranslate.data.transcript.TranscriptReader
import com.example.instantvoicetranslate.data.transcript.TranscriptWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TranscriptCodecTest {

    private fun tempFile(): File =
        File.createTempFile("transcript", ".jsonl").apply { deleteOnExit() }

    private fun sessionStart(sessionId: String = "s1") = TranscriptEvent.SessionStart(
        sessionId = sessionId,
        startedAtEpochMs = 1_795_000_000_000L,
        utcOffsetSeconds = 28_800,
        targetLanguage = "en",
        captionMode = "LIVE_TRANSLATED",
    )

    private fun segmentFinal(segmentId: Long, text: String) = TranscriptEvent.SegmentFinal(
        sessionId = "s1",
        segmentId = segmentId,
        epoch = 0,
        startOffsetMs = 12_400L,
        endOffsetMs = 15_800L,
        text = text,
        detectedLanguage = "zh",
        configuredSourceLanguage = "en",
        effectiveSourceLanguage = "zh",
        targetLanguage = "en",
        manualSourceLanguage = null,
        fallbackNote = null,
    )

    @Test
    fun eventsRoundTripThroughJson() {
        val original = segmentFinal(1L, "hello")
        val parsed = TranscriptEvent.fromJson(original.toJson().toString())

        assertTrue(parsed is TranscriptEvent.SegmentFinal)
        val event = parsed as TranscriptEvent.SegmentFinal
        assertEquals(1L, event.segmentId)
        assertEquals("hello", event.text)
        assertEquals("zh", event.detectedLanguage)
        assertEquals(15_800L, event.endOffsetMs)
    }

    @Test
    fun unparsableLineReturnsNull() {
        assertNull(TranscriptEvent.fromJson("{\"type\":\"segment_final\""))
        assertNull(TranscriptEvent.fromJson("not json at all"))
    }

    @Test
    fun replayRebuildsSegmentsAndTranslations() {
        val file = tempFile()
        val writer = TranscriptWriter(file)
        assertTrue(writer.open())
        assertTrue(writer.append(sessionStart()))
        assertTrue(writer.append(segmentFinal(1L, "first")))
        assertTrue(
            writer.append(
                TranscriptEvent.TranslationResult("s1", 1L, "DONE", "translated", null)
            )
        )
        assertTrue(writer.append(segmentFinal(2L, "second")))
        assertTrue(writer.append(TranscriptEvent.SessionEnd("s1", 1_795_000_100_000L)))
        writer.close()

        val replay = TranscriptReader.read(file)

        assertNotNull(replay.session)
        assertEquals(2, replay.segments.size)
        assertEquals("first", replay.segments[0].finalOriginal)
        assertEquals(TranslationStatus.DONE, replay.segments[0].translationStatus)
        assertEquals("translated", replay.segments[0].translatedText)
        assertEquals(TranslationStatus.PENDING, replay.segments[1].translationStatus)
        assertTrue(replay.ended)
        assertFalse(replay.truncatedTail)
    }

    @Test
    fun truncatedFinalRecordKeepsEarlierRecords() {
        val file = tempFile()
        val writer = TranscriptWriter(file)
        assertTrue(writer.open())
        assertTrue(writer.append(sessionStart()))
        assertTrue(writer.append(segmentFinal(1L, "kept")))
        writer.close()

        // Simulate a crash mid-write.
        file.appendText("{\"type\":\"segment_final\",\"segmentId\":2,\"te")

        val replay = TranscriptReader.read(file)

        assertEquals(1, replay.segments.size)
        assertEquals("kept", replay.segments[0].finalOriginal)
        assertTrue(replay.truncatedTail)
        assertEquals(0, replay.ignoredLines)
    }

    @Test
    fun captureGapsAreReplayed() {
        val file = tempFile()
        val writer = TranscriptWriter(file)
        assertTrue(writer.open())
        assertTrue(writer.append(sessionStart()))
        assertTrue(
            writer.append(TranscriptEvent.CaptureGap("s1", "input route lost", 100L, 500L, 0))
        )
        writer.close()

        val replay = TranscriptReader.read(file)

        assertEquals(1, replay.gaps.size)
        assertEquals("input route lost", replay.gaps[0].reason)
        assertEquals(500L, replay.gaps[0].durationMs)
    }

    @Test
    fun failedWriteIsReportedNotClaimed() {
        val file = tempFile()
        val writer = TranscriptWriter(file)
        assertTrue(writer.open())
        writer.close()

        // Writing after close must fail and be counted, never reported as saved.
        val ok = writer.append(segmentFinal(1L, "x"))

        assertFalse(ok)
        assertEquals(1, writer.failedWrites)
    }

    @Test
    fun translationStatusIsRestoredByName() {
        val file = tempFile()
        val writer = TranscriptWriter(file)
        assertTrue(writer.open())
        assertTrue(writer.append(sessionStart()))
        assertTrue(writer.append(segmentFinal(1L, "text")))
        assertTrue(
            writer.append(
                TranscriptEvent.TranslationResult("s1", 1L, "MODEL_NOT_INSTALLED", null, "missing")
            )
        )
        writer.close()

        val replay = TranscriptReader.read(file)

        assertEquals(TranslationStatus.MODEL_NOT_INSTALLED, replay.segments[0].translationStatus)
        assertEquals("missing", replay.segments[0].failure)
    }
}