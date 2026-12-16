package com.example.instantvoicetranslate

import com.example.instantvoicetranslate.translation.TranslatorCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslatorCacheTest {

    private class FakeTranslator(val id: Int) {
        var closed: Boolean = false
    }

    private fun newCache(maxEntries: Int): Pair<TranslatorCache<FakeTranslator>, MutableList<FakeTranslator>> {
        val created = mutableListOf<FakeTranslator>()
        var nextId = 0
        val cache = TranslatorCache(
            maxEntries = maxEntries,
            create = { _, _ -> FakeTranslator(nextId++).also { created.add(it) } },
            close = { it.closed = true },
        )
        return cache to created
    }

    @Test
    fun samePairReusesTheInstance() = runTest {
        val (cache, created) = newCache(4)

        val first = cache.withTranslator("zh", "en") { it }
        val second = cache.withTranslator("zh", "en") { it }

        assertEquals(first.id, second.id)
        assertEquals(1, created.size)
        assertEquals(1, cache.size())
    }

    @Test
    fun leastRecentlyUsedUnleasedEntryIsEvicted() = runTest {
        val (cache, created) = newCache(2)

        val a = cache.withTranslator("zh", "en") { it }
        cache.withTranslator("ja", "en") { }
        cache.withTranslator("ko", "en") { }

        assertTrue(a.closed)
        assertEquals(2, cache.size())
        assertEquals(3, created.size)
    }

    @Test
    fun leasedInstanceIsNeverClosed() = runTest {
        val (cache, _) = newCache(1)
        val acquired = CompletableDeferred<FakeTranslator>()
        val release = CompletableDeferred<Unit>()

        val lease = launch {
            cache.withTranslator("zh", "en") { translator ->
                acquired.complete(translator)
                release.await()
            }
        }
        val leased = acquired.await()

        cache.withTranslator("ja", "en") { }

        assertFalse(leased.closed)

        release.complete(Unit)
        lease.join()
        assertFalse(leased.closed)
    }

    @Test
    fun clearDefersCloseUntilTheLeaseIsReleased() = runTest {
        val (cache, _) = newCache(4)
        val acquired = CompletableDeferred<FakeTranslator>()
        val release = CompletableDeferred<Unit>()

        val lease = launch {
            cache.withTranslator("zh", "en") { translator ->
                acquired.complete(translator)
                release.await()
            }
        }
        val leased = acquired.await()

        cache.clear()
        assertFalse(leased.closed)

        release.complete(Unit)
        lease.join()
        assertTrue(leased.closed)
    }

    @Test
    fun concurrentLeasesOfTheSamePairShareOneInstance() = runTest {
        val (cache, created) = newCache(4)
        val release = CompletableDeferred<Unit>()
        val seen = mutableListOf<FakeTranslator>()

        val jobs = (1..3).map {
            launch {
                cache.withTranslator("zh", "en") { translator ->
                    synchronized(seen) { seen.add(translator) }
                    release.await()
                }
            }
        }
        release.complete(Unit)
        jobs.forEach { it.join() }

        assertEquals(1, created.size)
        assertEquals(3, seen.size)
        assertTrue(seen.all { it.id == seen.first().id })
        assertFalse(seen.first().closed)
    }
}