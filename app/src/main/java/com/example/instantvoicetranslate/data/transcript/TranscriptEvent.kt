package com.example.instantvoicetranslate.data.transcript

import org.json.JSONObject

/** Schema version for the append-only JSONL transcript log. */
const val TRANSCRIPT_SCHEMA_VERSION = 1

/**
 * One append-only record in a session transcript.
 *
 * Events are written as one JSON object per line. A truncated final record is
 * tolerated by the reader; earlier valid records are never dropped.
 */
sealed class TranscriptEvent {
    abstract val type: String
    abstract fun toJson(): JSONObject

    data class SessionStart(
        val sessionId: String,
        val startedAtEpochMs: Long,
        val utcOffsetSeconds: Int,
        val targetLanguage: String,
        val captionMode: String,
    ) : TranscriptEvent() {
        override val type = "session_start"
        override fun toJson(): JSONObject = JSONObject()
            .put("v", TRANSCRIPT_SCHEMA_VERSION)
            .put("type", type)
            .put("sessionId", sessionId)
            .put("startedAtEpochMs", startedAtEpochMs)
            .put("utcOffsetSeconds", utcOffsetSeconds)
            .put("targetLanguage", targetLanguage)
            .put("captionMode", captionMode)
    }

    data class SegmentFinal(
        val sessionId: String,
        val segmentId: Long,
        val epoch: Int,
        val startOffsetMs: Long,
        val endOffsetMs: Long?,
        val text: String,
        val detectedLanguage: String?,
        val configuredSourceLanguage: String,
        val effectiveSourceLanguage: String,
        val targetLanguage: String,
        val manualSourceLanguage: String?,
        val fallbackNote: String?,
    ) : TranscriptEvent() {
        override val type = "segment_final"
        override fun toJson(): JSONObject = JSONObject()
            .put("v", TRANSCRIPT_SCHEMA_VERSION)
            .put("type", type)
            .put("sessionId", sessionId)
            .put("segmentId", segmentId)
            .put("epoch", epoch)
            .put("startOffsetMs", startOffsetMs)
            .put("endOffsetMs", endOffsetMs ?: JSONObject.NULL)
            .put("text", text)
            .put("detectedLanguage", detectedLanguage ?: JSONObject.NULL)
            .put("configuredSourceLanguage", configuredSourceLanguage)
            .put("effectiveSourceLanguage", effectiveSourceLanguage)
            .put("targetLanguage", targetLanguage)
            .put("manualSourceLanguage", manualSourceLanguage ?: JSONObject.NULL)
            .put("fallbackNote", fallbackNote ?: JSONObject.NULL)
    }

    data class TranslationResult(
        val sessionId: String,
        val segmentId: Long,
        val status: String,
        val text: String?,
        val failure: String?,
    ) : TranscriptEvent() {
        override val type = "translation_result"
        override fun toJson(): JSONObject = JSONObject()
            .put("v", TRANSCRIPT_SCHEMA_VERSION)
            .put("type", type)
            .put("sessionId", sessionId)
            .put("segmentId", segmentId)
            .put("status", status)
            .put("text", text ?: JSONObject.NULL)
            .put("failure", failure ?: JSONObject.NULL)
    }

    data class CaptureGap(
        val sessionId: String,
        val reason: String,
        val startOffsetMs: Long,
        val durationMs: Long,
        val epoch: Int,
    ) : TranscriptEvent() {
        override val type = "capture_gap"
        override fun toJson(): JSONObject = JSONObject()
            .put("v", TRANSCRIPT_SCHEMA_VERSION)
            .put("type", type)
            .put("sessionId", sessionId)
            .put("reason", reason)
            .put("startOffsetMs", startOffsetMs)
            .put("durationMs", durationMs)
            .put("epoch", epoch)
    }

    data class SessionEnd(
        val sessionId: String,
        val endedAtEpochMs: Long,
    ) : TranscriptEvent() {
        override val type = "session_end"
        override fun toJson(): JSONObject = JSONObject()
            .put("v", TRANSCRIPT_SCHEMA_VERSION)
            .put("type", type)
            .put("sessionId", sessionId)
            .put("endedAtEpochMs", endedAtEpochMs)
    }

    companion object {
        /** Parse one line. Returns null when the record is not readable. */
        fun fromJson(line: String): TranscriptEvent? = try {
            val json = JSONObject(line)
            when (json.optString("type")) {
                "session_start" -> SessionStart(
                    sessionId = json.getString("sessionId"),
                    startedAtEpochMs = json.getLong("startedAtEpochMs"),
                    utcOffsetSeconds = json.optInt("utcOffsetSeconds", 0),
                    targetLanguage = json.optString("targetLanguage", ""),
                    captionMode = json.optString("captionMode", ""),
                )

                "segment_final" -> SegmentFinal(
                    sessionId = json.getString("sessionId"),
                    segmentId = json.getLong("segmentId"),
                    epoch = json.optInt("epoch", 0),
                    startOffsetMs = json.getLong("startOffsetMs"),
                    endOffsetMs = if (json.isNull("endOffsetMs")) null else json.getLong("endOffsetMs"),
                    text = json.getString("text"),
                    detectedLanguage = json.optStringOrNull("detectedLanguage"),
                    configuredSourceLanguage = json.optString("configuredSourceLanguage", ""),
                    effectiveSourceLanguage = json.optString("effectiveSourceLanguage", ""),
                    targetLanguage = json.optString("targetLanguage", ""),
                    manualSourceLanguage = json.optStringOrNull("manualSourceLanguage"),
                    fallbackNote = json.optStringOrNull("fallbackNote"),
                )

                "translation_result" -> TranslationResult(
                    sessionId = json.getString("sessionId"),
                    segmentId = json.getLong("segmentId"),
                    status = json.optString("status", ""),
                    text = json.optStringOrNull("text"),
                    failure = json.optStringOrNull("failure"),
                )

                "capture_gap" -> CaptureGap(
                    sessionId = json.getString("sessionId"),
                    reason = json.optString("reason", ""),
                    startOffsetMs = json.getLong("startOffsetMs"),
                    durationMs = json.getLong("durationMs"),
                    epoch = json.optInt("epoch", 0),
                )

                "session_end" -> SessionEnd(
                    sessionId = json.getString("sessionId"),
                    endedAtEpochMs = json.getLong("endedAtEpochMs"),
                )

                else -> null
            }
        } catch (e: Exception) {
            null
        }

        private fun JSONObject.optStringOrNull(key: String): String? =
            if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
    }
}