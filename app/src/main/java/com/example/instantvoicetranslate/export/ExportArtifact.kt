package com.example.instantvoicetranslate.export

import com.example.instantvoicetranslate.data.transcript.TranscriptReplay
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** A written export file ready to be saved or shared. */
data class ExportArtifact(
    val file: File,
    val mimeType: String,
    val suggestedName: String,
)

/** Builds an export snapshot from a replayed saved session. */
object SavedSessionExport {
    fun snapshot(replay: TranscriptReplay): TranscriptSnapshot? {
        val session = replay.session ?: return null
        val startedAt = OffsetDateTime.ofInstant(
            Instant.ofEpochMilli(session.startedAtEpochMs),
            ZoneOffset.ofTotalSeconds(session.utcOffsetSeconds)
        )
        return TranscriptSnapshot(
            sessionId = session.sessionId,
            startedAt = startedAt,
            captionMode = session.captionMode,
            segments = replay.segments,
            gaps = replay.gaps,
        )
    }
}