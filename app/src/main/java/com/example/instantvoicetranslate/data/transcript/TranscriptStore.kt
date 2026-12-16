package com.example.instantvoicetranslate.data.transcript

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** One saved session on disk. */
data class SavedSession(
    val sessionId: String,
    val file: File,
    val startedAtEpochMs: Long,
    val segmentCount: Int,
    val ended: Boolean,
)

/**
 * App-private storage for retained transcripts.
 *
 * Files live in `filesDir/transcripts/`. Nothing here is raw audio and no
 * provisional drafts are ever written.
 */
@Singleton
class TranscriptStore @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    companion object {
        private const val DIR_NAME = "transcripts"
        private const val EXTENSION = ".jsonl"
    }

    val directory: File get() = File(context.filesDir, DIR_NAME)

    fun sessionFile(sessionId: String): File = File(directory, "$sessionId$EXTENSION")

    fun newWriter(sessionId: String): TranscriptWriter = TranscriptWriter(sessionFile(sessionId))

    fun listSessions(): List<SavedSession> {
        val files = directory.listFiles { file -> file.isFile && file.name.endsWith(EXTENSION) }
            ?: return emptyList()
        return files.mapNotNull { file ->
            val replay = TranscriptReader.read(file)
            val session = replay.session ?: return@mapNotNull null
            SavedSession(
                sessionId = session.sessionId,
                file = file,
                startedAtEpochMs = session.startedAtEpochMs,
                segmentCount = replay.segments.size,
                ended = replay.ended,
            )
        }.sortedByDescending { it.startedAtEpochMs }
    }

    fun open(sessionId: String): TranscriptReplay? {
        val file = sessionFile(sessionId)
        if (!file.exists()) return null
        return TranscriptReader.read(file)
    }

    fun delete(sessionId: String): Boolean {
        val file = sessionFile(sessionId)
        return file.exists() && file.delete()
    }
}