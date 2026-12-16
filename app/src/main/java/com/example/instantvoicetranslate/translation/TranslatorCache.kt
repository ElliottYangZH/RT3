package com.example.instantvoicetranslate.translation

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Bounded cache of source -> target translator instances.
 *
 * An instance leased by a coroutine is never closed: eviction only selects
 * unleased entries, and [clear] defers closing a leased entry until its last
 * lease is released.
 *
 * Generic so the lease and eviction rules can be unit tested without ML Kit.
 */
class TranslatorCache<T>(
    private val maxEntries: Int,
    private val create: (String, String) -> T,
    private val close: (T) -> Unit,
) {
    private class Entry<T>(val key: String, val value: T) {
        var inUse: Int = 0
        var lastUsed: Long = 0L
        var pendingClose: Boolean = false
    }

    private val mutex = Mutex()
    private val entries = LinkedHashMap<String, Entry<T>>()
    private var clock: Long = 0L

    suspend fun <R> withTranslator(source: String, target: String, block: suspend (T) -> R): R {
        val entry = mutex.withLock { acquire(source, target) }
        return try {
            block(entry.value)
        } finally {
            mutex.withLock { release(entry) }
        }
    }

    suspend fun size(): Int = mutex.withLock { entries.size }

    /** Close pooled instances; leased instances close when their user finishes. */
    suspend fun clear() {
        mutex.withLock {
            val snapshot = entries.values.toList()
            entries.clear()
            for (entry in snapshot) {
                if (entry.inUse == 0) {
                    close(entry.value)
                } else {
                    entry.pendingClose = true
                }
            }
        }
    }

    private fun acquire(source: String, target: String): Entry<T> {
        val key = "$source>$target"
        val existing = entries[key]
        if (existing != null) {
            existing.inUse++
            existing.lastUsed = ++clock
            return existing
        }
        val created = Entry(key, create(source, target))
        created.inUse = 1
        created.lastUsed = ++clock
        entries[key] = created
        evictUnleased()
        return created
    }

    private fun evictUnleased() {
        while (entries.size > maxEntries) {
            val victim = entries.values
                .filter { it.inUse == 0 }
                .minByOrNull { it.lastUsed }
                ?: return // every entry is leased; keep them until released
            entries.remove(victim.key)
            close(victim.value)
        }
    }

    private fun release(entry: Entry<T>) {
        if (entry.inUse > 0) {
            entry.inUse--
        }
        if (entry.pendingClose && entry.inUse == 0) {
            close(entry.value)
        }
    }
}