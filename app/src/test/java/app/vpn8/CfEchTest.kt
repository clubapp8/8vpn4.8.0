package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CfEchTest {
    @Test
    fun rewriteMovesOnlyCloudflareApiUrls() {
        assertEquals("http://127.0.0.1:41000/client/v4/accounts/x/workers/scripts?a=1",
            CfEch.rewriteUrl("https://api.cloudflare.com/client/v4/accounts/x/workers/scripts?a=1", 41000))
        assertEquals("http://127.0.0.1:41000/client/v4/graphql", CfEch.rewriteUrl("https://api.cloudflare.com/client/v4/graphql", 41000))
        assertEquals("https://example.com/client/v4/x", CfEch.rewriteUrl("https://example.com/client/v4/x", 41000))
        assertEquals("https://api.cloudflare.com.evil.com/client/v4/x", CfEch.rewriteUrl("https://api.cloudflare.com.evil.com/client/v4/x", 41000))
        assertEquals("https://api.cloudflare.com", CfEch.rewriteUrl("https://api.cloudflare.com", 41000))
    }

    @Test
    fun blockedLooksLikeNetworkNotCredentials() {
        assertTrue(CfEch.looksBlocked("Unable to resolve host \"api.cloudflare.com\": No address associated with hostname"))
        assertTrue(CfEch.looksBlocked("failed to connect to api.cloudflare.com/104.19.192.29 (port 443) after 30000ms"))
        assertTrue(CfEch.looksBlocked("javax.net.ssl.SSLHandshakeException: Connection closed by peer"))
        assertTrue(CfEch.looksBlocked("Read timed out"))
        assertFalse(CfEch.looksBlocked("verify: Cloudflare 401 (code 10000): Authentication error"))
        assertFalse(CfEch.looksBlocked("The Account ID must be 32 hex characters."))
    }
}
