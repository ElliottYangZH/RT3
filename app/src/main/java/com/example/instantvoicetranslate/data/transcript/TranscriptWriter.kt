package com.example.instantvoicetranslate.data.transcript

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream

/**
 * Append-only writer for one session transcript.
 *
 * One writer per session. Each event is written as one line, flushed and synced
 * before the write is reported as successful, so "saved" is never claimed for a
 * write that did not reach storage.
 */
class TranscriptWriter(private val file: File) : Closeable {

    private var stream: FileOutputStream? = null

    var failedWrites: Int = 0
        private set

    var lastError: String? = null
        private set

    fun open(): Boolean = try {
        file.parentFile?.mkdirs()
        stream = FileOutputStream(file, true)
        true
    } catch (e: Exception) {
        lastError = e.message
        false
    }

    /** Append one event. Returns false when the write failed. */
    fun append(event: TranscriptEvent): Boolean {
        val out = stream
        if (out == null) {
            failedWrites++
            lastError = "transcript writer is not open"
            return false
        }
        return try {
            val line = event.toJson().toString() + "\n"
            out.write(line.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
            true
        } catch (e: Exception) {
            failedWrites++
            lastError = e.message
            false
        }
    }

    override fun close() {
        try {
            stream?.flush()
            stream?.close()
        } catch (_: Exception) {
        }
        stream = null
    }
}