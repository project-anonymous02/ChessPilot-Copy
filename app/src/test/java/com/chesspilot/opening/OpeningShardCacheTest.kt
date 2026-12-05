package com.chesspilot.opening

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningShardCacheTest {
    @Test fun leastRecentlyUsedUnpinnedShardIsEvictedAtCapacity() {
        val cache = BoundedPinnedCache<Int, String>(2)
        cache.put(1, "one")
        cache.put(2, "two")
        cache.get(1) // make key 2 the least recently used
        val evicted = cache.put(3, "three")

        assertEquals(listOf("two"), evicted)
        assertEquals("one", cache.get(1))
        assertNull(cache.get(2))
        assertEquals("three", cache.get(3))
        assertEquals(2, cache.size())
    }

    @Test fun activeRepertoireShardsRemainPinnedUntilSelectionIsCleared() {
        val cache = BoundedPinnedCache<Int, String>(2)
        cache.put(1, "one")
        cache.put(2, "two")
        cache.pin(listOf(1))
        val evicted = cache.put(3, "three")

        assertEquals(listOf("two"), evicted)
        assertEquals("one", cache.get(1))
        assertTrue(cache.get(3) != null)
        assertTrue(cache.clearPins().isEmpty())
        assertEquals(listOf("one"), cache.put(4, "four"))
        assertNull(cache.get(1))
        assertEquals(2, cache.size())
    }
}
