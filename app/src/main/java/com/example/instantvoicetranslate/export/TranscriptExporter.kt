package com.example.instantvoicetranslate.export

import com.example.instantvoicetranslate.audio.CaptureGap
import com.example.instantvoicetranslate.data.TranscriptSegment
import com.example.instantvoicetranslate.data.TranslationStatus
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A frozen, immutable view of a session at export time.
 *
 * Later translations cannot change a file that is already being written, and an
 * exported snapshot is never silently rewritten.
 */
data class TranscriptSnapshot(
    val sessionId: String,
    val startedAt: OffsetDateTime,
    val captionMode: String,
    val segments: List<TranscriptSegment>,
    val gaps: List<CaptureGap>,
)

object TranscriptExporter {

    private val SESSION_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val FILE_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.US)

    fun fileName(startedAt: OffsetDateTime, extension: String): String {
        val offset = startedAt.offset
        val offsetText = String.format(
            Locale.US,
            "UTC%c%02d%02d",
            if (offset.totalSeconds < 0) '-' else '+',
            Math.abs(offset.totalSeconds) / 3600,
            (Math.abs(offset.totalSeconds) % 3600) / 60,
        )
        return "Transcript_${FILE_FORMAT.format(startedAt)}_$offsetText.$extension"
    }

    fun markdown(snapshot: TranscriptSnapshot): String {
        val builder = StringBuilder()
        builder.append("# Multilingual transcript\n")
        builder.append("Session started: ").append(sessionStartText(snapshot.startedAt)).append('\n')
        builder.append("Caption mode: ").append(snapshot.captionMode).append('\n')
        builder.append("Target language: ").append(targetLanguages(snapshot)).append('\n')
        builder.append("Source languages: ").append(sourceLanguages(snapshot)).append('\n')
        if (snapshot.gaps.isNotEmpty()) {
            builder.append("Capture gaps: ").append(snapshot.gaps.size).append('\n')
        }
        builder.append('\n')

        snapshot.segments.forEach { segment ->
            builder.append("## ")
                .append(elapsed(segment.startOffsetMs))
                .append(ENDASH)
                .append(elapsed(segment.endOffsetMs ?: segment.startOffsetMs))
                .append('\n')
            val sourceLabel = sourceLabel(segment)
            builder.append("Original (").append(sourceLabel).append("): ")
                .append(MarkdownEscaper.escape(segment.finalOriginal ?: ""))
                .append('\n')
            segment.fallbackNote?.let { note ->
                builder.append("Language fallback: ").append(MarkdownEscaper.escape(note)).append('\n')
            }
            builder.append("Translated (").append(segment.targetLanguage).append("): ")
                .append(MarkdownEscaper.escape(translationText(segment)))
                .append("\n\n")
        }

        if (snapshot.gaps.isNotEmpty()) {
            builder.append("## Capture gaps\n")
            snapshot.gaps.forEach { gap ->
                builder.append("- ")
                    .append(elapsed(gap.startOffsetMs))
                    .append(ENDASH)
                    .append(elapsed(gap.startOffsetMs + gap.durationMs))
                    .append(": ")
                    .append(MarkdownEscaper.escape(gap.reason))
                    .append('\n')
            }
        }
        return builder.toString()
    }

    fun plainText(snapshot: TranscriptSnapshot): String {
        val builder = StringBuilder()
        builder.append("Multilingual transcript\n")
        builder.append("Session started: ").append(sessionStartText(snapshot.startedAt)).append('\n')
        builder.append("Caption mode: ").append(snapshot.captionMode).append('\n')
        builder.append("Target language: ").append(targetLanguages(snapshot)).append('\n')
        builder.append("Source languages: ").append(sourceLanguages(snapshot)).append('\n')
        builder.append('\n')

        snapshot.segments.forEach { segment ->
            builder.append(elapsed(segment.startOffsetMs))
                .append(ENDASH)
                .append(elapsed(segment.endOffsetMs ?: segment.startOffsetMs))
                .append('\n')
            builder.append("Original (").append(sourceLabel(segment)).append("): ")
                .append(flatten(segment.finalOriginal ?: ""))
                .append('\n')
            segment.fallbackNote?.let { note ->
                builder.append("Language fallback: ").append(flatten(note)).append('\n')
            }
            builder.append("Translated (").append(segment.targetLanguage).append("): ")
                .append(flatten(translationText(segment)))
                .append("\n\n")
        }

        if (snapshot.gaps.isNotEmpty()) {
            builder.append("Capture gaps\n")
            snapshot.gaps.forEach { gap ->
                builder.append("- ")
                    .append(elapsed(gap.startOffsetMs))
                    .append(ENDASH)
                    .append(elapsed(gap.startOffsetMs + gap.durationMs))
                    .append(": ")
                    .append(flatten(gap.reason))
                    .append('\n')
            }
        }
        return builder.toString()
    }

    private fun sessionStartText(startedAt: OffsetDateTime): String {
        val offset = startedAt.offset
        val offsetText = String.format(
            Locale.US,
            "UTC%c%02d:%02d",
            if (offset.totalSeconds < 0) '-' else '+',
            Math.abs(offset.totalSeconds) / 3600,
            (Math.abs(offset.totalSeconds) % 3600) / 60,
        )
        return SESSION_FORMAT.format(startedAt) + " " + offsetText
    }

    private fun elapsed(ms: Long): String {
        val safe = if (ms < 0) 0 else ms
        val hours = safe / 3_600_000
        val minutes = (safe % 3_600_000) / 60_000
        val seconds = (safe % 60_000) / 1000
        val millis = safe % 1000
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
    }

    private fun sourceLabel(segment: TranscriptSegment): String {
        val language = segment.detectedLanguage ?: segment.configuredSourceLanguage
        val origin = when {
            segment.manualSourceLanguage != null -> "manual"
            segment.detectedLanguage != null -> "detected"
            else -> "configured"
        }
        return "$language, $origin"
    }

    private fun sourceLanguages(snapshot: TranscriptSnapshot): String {
        val entries = snapshot.segments.map { segment ->
            val language = segment.detectedLanguage ?: segment.configuredSourceLanguage
            val origin = when {
                segment.manualSourceLanguage != null -> "manual"
                segment.detectedLanguage != null -> "detected"
                else -> "configured"
            }
            "$language ($origin)"
        }.distinct()
        return if (entries.isEmpty()) "none" else entries.joinToString(", ")
    }

    private fun targetLanguages(snapshot: TranscriptSnapshot): String {
        val entries = snapshot.segments.map { it.targetLanguage }.distinct()
        return if (entries.isEmpty()) "none" else entries.joinToString(", ")
    }

    private fun translationText(segment: TranscriptSegment): String = when (segment.translationStatus) {
        TranslationStatus.DONE -> segment.translatedText ?: ""
        TranslationStatus.SAME_AS_TARGET -> "(Same as target language)"
        TranslationStatus.MODEL_NOT_INSTALLED -> "Model not installed"
        TranslationStatus.UNSUPPORTED_SOURCE -> "Unsupported source"
        TranslationStatus.PENDING, TranslationStatus.IN_PROGRESS -> "Pending"
        TranslationStatus.FAILED ->
            "Translation failed" + (segment.failure?.let { ": $it" } ?: "")
    }

    private fun flatten(text: String): String =
        text.replace('\n', ' ').replace('\r', ' ').trim()

    private const val ENDASH = "\u2013"
}