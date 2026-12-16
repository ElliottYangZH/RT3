package com.example.instantvoicetranslate

import com.example.instantvoicetranslate.audio.CaptureGap
import com.example.instantvoicetranslate.data.TranscriptSegment
import com.example.instantvoicetranslate.data.TranslationStatus
import com.example.instantvoicetranslate.export.TranscriptExporter
import com.example.instantvoicetranslate.export.TranscriptSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset

class TranscriptExporterTest {

    private val startedAt = OffsetDateTime.of(
        2026, 12, 13, 10, 29, 0, 0, ZoneOffset.ofHours(8)
    )

    private val chinese = "\u6211\u4EEC\u5148\u786E\u8BA4\u4EA4\u4ED8\u65E5\u671F\u3002"
    private val japanese = "\u3053\u3093\u306B\u3061\u306F"
    private val korean = "\uC548\uB155\uD558\uC138\uC694"
    private val cantonese = "\u7CA4\u8BED"

    private fun segment(
        id: Long,
        text: String,
        status: TranslationStatus,
        translated: String? = null,
        detected: String? = "zh",
        start: Long = 12_400L,
        end: Long? = 15_800L,
        fallback: String? = null,
    ) = TranscriptSegment(
        sessionId = "s1",
        segmentId = id,
        epoch = 0,
        startOffsetMs = start,
        endOffsetMs = end,
        draftOriginal = "",
        finalOriginal = text,
        detectedLanguage = detected,
        configuredSourceLanguage = "en",
        effectiveSourceLanguage = detected ?: "en",
        targetLanguage = "en",
        translationStatus = status,
        translatedText = translated,
        failure = null,
        manualSourceLanguage = null,
        fallbackNote = fallback,
    )

    private fun snapshot(
        segments: List<TranscriptSegment>,
        gaps: List<CaptureGap> = emptyList(),
    ) = TranscriptSnapshot(
        sessionId = "s1",
        startedAt = startedAt,
        captionMode = "LIVE_TRANSLATED",
        segments = segments,
        gaps = gaps,
    )

    @Test
    fun fileNameCarriesTimestampAndUtcOffset() {
        assertEquals(
            "Transcript_2026-12-13_10-29-00_UTC+0800.md",
            TranscriptExporter.fileName(startedAt, "md")
        )
    }

    @Test
    fun markdownHeaderCarriesSessionStartTargetAndSources() {
        val text = TranscriptExporter.markdown(
            snapshot(listOf(segment(1L, "hello", TranslationStatus.DONE, "hi")))
        )

        assertTrue(text.startsWith("# Multilingual transcript"))
        assertTrue(text.contains("Session started: 2026-12-13 10:29:00 UTC+08:00"))
        assertTrue(text.contains("Target language: en"))
        assertTrue(text.contains("Source languages: zh (detected)"))
    }

    @Test
    fun segmentTimestampsUseElapsedFormat() {
        val text = TranscriptExporter.markdown(
            snapshot(listOf(segment(1L, "hello", TranslationStatus.DONE, "hi")))
        )

        assertTrue(text.contains("## 00:00:12.400\u201300:00:15.800"))
    }

    @Test
    fun statusLabelsAreExplicit() {
        val text = TranscriptExporter.markdown(
            snapshot(
                listOf(
                    segment(1L, "a", TranslationStatus.PENDING),
                    segment(2L, "b", TranslationStatus.MODEL_NOT_INSTALLED, start = 20_000L),
                    segment(3L, "c", TranslationStatus.UNSUPPORTED_SOURCE, start = 30_000L),
                    segment(4L, "d", TranslationStatus.SAME_AS_TARGET, start = 40_000L),
                )
            )
        )

        assertTrue(text.contains("Translated (en): Pending"))
        assertTrue(text.contains("Translated (en): Model not installed"))
        assertTrue(text.contains("Translated (en): Unsupported source"))
        assertTrue(text.contains("Translated (en): (Same as target language)"))
    }

    @Test
    fun nonLatinScriptsSurviveExport() {
        val text = TranscriptExporter.markdown(
            snapshot(
                listOf(
                    segment(1L, chinese, TranslationStatus.DONE, "Let us confirm."),
                    segment(2L, japanese, TranslationStatus.DONE, "Hello", detected = "ja"),
                    segment(3L, korean, TranslationStatus.DONE, "Hello", detected = "ko"),
                )
            )
        )

        assertTrue(text.contains(chinese))
        assertTrue(text.contains(japanese))
        assertTrue(text.contains(korean))
    }

    @Test
    fun captureGapsAreListed() {
        val text = TranscriptExporter.markdown(
            snapshot(
                listOf(segment(1L, "hello", TranslationStatus.DONE, "hi")),
                gaps = listOf(CaptureGap("input route lost", 19_100L, 1_200L, 0)),
            )
        )

        assertTrue(text.contains("Capture gaps: 1"))
        assertTrue(text.contains("## Capture gaps"))
        assertTrue(text.contains("input route lost"))
    }

    @Test
    fun languageFallbackIsLabelled() {
        val text = TranscriptExporter.markdown(
            snapshot(
                listOf(
                    segment(
                        1L,
                        cantonese,
                        TranslationStatus.DONE,
                        "Cantonese as Chinese",
                        detected = "yue",
                        fallback = "yue -> zh (best-effort Chinese translation)",
                    )
                )
            )
        )

        assertTrue(text.contains("Language fallback: yue -\\> zh (best-effort Chinese translation)"))
        assertTrue(text.contains("Original (yue, detected):"))
        assertTrue(text.contains(cantonese))
    }

    @Test
    fun plainTextCarriesTheSameFacts() {
        val text = TranscriptExporter.plainText(
            snapshot(listOf(segment(1L, "hello", TranslationStatus.DONE, "hi")))
        )

        assertTrue(text.startsWith("Multilingual transcript"))
        assertTrue(text.contains("Session started: 2026-12-13 10:29:00 UTC+08:00"))
        assertTrue(text.contains("Original (zh, detected): hello"))
        assertTrue(text.contains("Translated (en): hi"))
    }

    @Test
    fun snapshotIsAnIndependentCopy() {
        val original = mutableListOf(segment(1L, "hello", TranslationStatus.PENDING))
        val frozen = snapshot(original.toList())

        original.add(segment(2L, "later", TranslationStatus.PENDING))

        assertEquals(1, frozen.segments.size)
    }
}