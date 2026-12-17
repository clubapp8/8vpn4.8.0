package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure-JVM checks for the account settings added in P20a (JSON read/write uses org.json and is not covered here). */
class CfAccountSettingsTest {
    private fun account() = CfAccount("home", "0123456789abcdef0123456789abcdef", "token")

    @Test
    fun newSettingsDefaultToEmptyMeaningOldBehavior() {
        val a = account()
        assertEquals(CfWorkerOptions(), a.workerOptions)
        assertEquals(emptyList<Int>(), a.fragLen)
        assertEquals(emptyList<Int>(), a.fragInterval)
        assertEquals("", a.fragMode)
        assertEquals("", a.sni)
        assertEquals(emptyList<String>(), a.alpn)
        assertEquals(0, a.keepalive)
        assertEquals(0, a.warm)
    }

    @Test
    fun workerOptionsFollowTheAccount() {
        val a = account().copy(pips = listOf("a.example.com", "1.2.3.4"), fb = "https://site.example/")
        assertEquals(CfWorkerOptions(listOf("a.example.com", "1.2.3.4"), "https://site.example/"), a.workerOptions)
        // an update must carry these again, so they have to survive a copy that changes other fields
        assertEquals(a.workerOptions, a.copy(host = "x.workers.dev", workerVersion = 5).workerOptions)
    }
}
