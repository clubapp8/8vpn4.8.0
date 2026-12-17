package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Test

class CfMergeIpsTest {
    @Test
    fun foundGoesFirstWithoutDuplicates() {
        assertEquals(listOf("1.1.1.1", "2.2.2.2", "3.3.3.3"), cfMergeIps(listOf("1.1.1.1", "2.2.2.2"), listOf("2.2.2.2", "3.3.3.3")))
    }

    @Test
    fun listIsCappedAndKeepsTheNewBestFirst() {
        val found = (1..10).map { "9.9.9.$it" }
        val old = (1..15).map { "8.8.8.$it" }
        val merged = cfMergeIps(found, old)
        assertEquals(CF_MAX_CLEAN_IPS, merged.size)
        assertEquals(found, merged.take(10))
        assertEquals(old.take(10), merged.drop(10))
    }

    @Test
    fun emptyFoundChangesNothing() {
        assertEquals(listOf("1.1.1.1"), cfMergeIps(emptyList(), listOf("1.1.1.1")))
    }
}
