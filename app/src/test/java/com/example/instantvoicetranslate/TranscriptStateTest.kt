package com.example.instantvoicetranslate

import com.example.instantvoicetranslate.asr.CaptionMode
import com.example.instantvoicetranslate.audio.CaptureGap
import com.example.instantvoicetranslate.data.TranslationStatus
import com.example.instantvoicetranslate.data.TranslationUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class TranscriptStateTest {

    private fun newState(): TranslationUiState {
        val state = TranslationUiState()
        state.startSession(OffsetDateTime.now(), "en", CaptionMode.LIVE_TRANSLATED)
        return state
    }

    @Test
    fun draftsReplaceInPlace() {
        val state = newState()
        state.openSegment(1L, 0, 0L, "zh", "en")

        state.updateDraft(1L, "we")
        state.updateDraft(1L, "we confirm")

        val segments = state.segments.value
        assertEquals(1, segments.size)
        assertEquals("we confirm", segments[0].draftOriginal)
        assertNull(segments[0].finalOriginal)
        assertEquals("we confirm", state.partialText.value)
    }

    @Test
    fun oneFinalPerPhrase() {
        val state = newState()
        state.openSegment(1L, 0, 0L, "zh", "en")
        state.updateDraft(1L, "draft")

        state.commitFinal(1L, "final", null, "en")
        state.commitFinal(1L, "final again", null, "en")

        val segments = state.segments.value
        assertEquals(1, segments.size)
        assertEquals("final again", segments[0].finalOriginal)
        assertEquals("", segments[0].draftOriginal)
        assertEquals("", state.partialText.value)
    }

    @Test
    fun translationAttachesToTheSameSegment() {
        val state = newState()
        state.openSegment(1L, 0, 0L, "zh", "en")
        state.commitFinal(1L, "original", null, "en")

        state.setTranslation(1L, TranslationStatus.IN_PROGRESS, null)
        state.setTranslation(1L, TranslationStatus.DONE, "translated")

        val segments = state.segments.value
        assertEquals(1, segments.size)
        assertEquals(TranslationStatus.DONE, segments[0].translationStatus)
        assertEquals("translated", segments[0].translatedText)
        assertEquals("original", state.originalText.value)
        assertEquals("translated", state.translatedText.value)
    }

    @Test
    fun detectedLanguageBecomesTheEffectiveSource() {
        val state = newState()
        state.openSegment(1L, 0, 0L, "en", "en")
        state.commitFinal(1L, "original", "ja", "en")

        val segment = state.segments.value.single()
        assertEquals("en", segment.configuredSourceLanguage)
        assertEquals("ja", segment.detectedLanguage)
        assertEquals("ja", segment.effectiveSourceLanguage)
    }

    @Test
    fun gapsArePreserved() {
        val state = newState()
        state.addGap(CaptureGap("input route lost", 100L, 500L, 0))
        state.addGap(CaptureGap("paused", 900L, 200L, 0))

        assertEquals(2, state.gaps.value.size)
        assertEquals("input route lost", state.gaps.value[0].reason)
    }

    @Test
    fun failingASegmentIsExplicit() {
        val state = newState()
        state.openSegment(1L, 0, 0L, "zh", "en")

        state.failSegment(1L, "no speech recognized")

        val segment = state.segments.value.single()
        assertEquals("no speech recognized", segment.failure)
        assertEquals(TranslationStatus.FAILED, segment.translationStatus)
    }

    @Test
    fun legacyTextApiStillWorks() {
        val state = newState()

        state.updateOriginal("hello")
        state.updateTranslated("privet")

        assertEquals("hello", state.originalText.value)
        assertTrue(state.translatedText.value.isNotEmpty())
    }
}