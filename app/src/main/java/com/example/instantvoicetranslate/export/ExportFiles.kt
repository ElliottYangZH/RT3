package com.example.instantvoicetranslate.export

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Temporary export files.
 *
 * Exports are written to a cache directory that the FileProvider is scoped to.
 * Files are removed by age on a later run, never immediately after sharing, so
 * the recipient can still read them.
 */
@Singleton
class ExportFiles @Inject constructor(
    @param:ApplicationContext val context: Context
) {
    companion object {
        private const val DIR_NAME = "exports"
        private const val MAX_AGE_MS = 24L * 60L * 60L * 1000L
    }

    val directory: File
        get() = File(context.cacheDir, DIR_NAME).apply { if (!exists()) mkdirs() }

    val authority: String get() = "${context.packageName}.fileprovider"

    /** Write UTF-8 content without a byte-order mark. */
    fun write(fileName: String, content: String): File {
        val target = uniqueFile(fileName)
        target.writeText(content, Charsets.UTF_8)
        return target
    }

    /** Add a numeric suffix when a name is already taken. */
    fun uniqueFile(fileName: String): File {
        val directory = directory
        val base = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "")
        var candidate = File(directory, fileName)
        var counter = 2
        while (candidate.exists()) {
            val name = if (extension.isEmpty()) "$base-$counter" else "$base-$counter.$extension"
            candidate = File(directory, name)
            counter++
        }
        return candidate
    }

    /** Remove export files older than [MAX_AGE_MS]. */
    fun cleanup() {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        directory.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}