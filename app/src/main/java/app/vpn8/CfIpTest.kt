package app.vpn8

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.SecureRandom
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class CfTestKind { OK, TIMEOUT, UNREACHABLE, TLS, NOT_WORKER, OTHER }

/** [ms] is the whole round trip (connect + TLS + WebSocket upgrade). [status] is the HTTP status when one came back. */
data class CfIpResult(val entry: String, val kind: CfTestKind, val ms: Long = 0, val status: Int = 0) {
    val ok get() = kind == CfTestKind.OK
}

/**
 * Part 3 of v9.8: the "Test clean IPs" button.
 *
 * Does what the core does, once per IP: connects to the IP, starts TLS with the Worker's name as SNI and asks the Worker
 * for a WebSocket upgrade. Only a "101" answer counts, because that proves the whole chain (IP -> Cloudflare -> your Worker).
 * Any other answer means Cloudflare is reachable but this is not (or not yet) your Worker. No secret is sent: the UUID
 * is not needed for the upgrade, so the test cannot leak it.
 */
object CfIpTest {
    private const val CONNECT_MS = 4_000
    private const val READ_MS = 5_000
    private const val PARALLEL = 4

    /** "1.2.3.4", "1.2.3.4:8443", "[::1]:443" or "::1" -> address and port (443 by default). Only IP literals get here, so there is no DNS lookup. */
    fun parse(s: String): Pair<String, Int> {
        if (s.startsWith("[")) {
            val e = s.indexOf(']')
            return s.substring(1, e) to (s.substring(e + 1).removePrefix(":").toIntOrNull() ?: 443)
        }
        return if (s.count { it == ':' } == 1) s.substringBefore(':') to (s.substringAfter(':').toIntOrNull() ?: 443) else s to 443
    }

    /** Tests every entry (a few at a time) and returns the results in the same order. Never throws for a single bad IP. */
    suspend fun run(workerHost: String, entries: List<String>): List<CfIpResult> = coroutineScope {
        val gate = Semaphore(PARALLEL)
        entries.map { e -> async(Dispatchers.IO) { gate.withPermit { probe(workerHost, e) } } }.awaitAll()
    }

    /** One TLS + WebSocket-upgrade probe (blocking). [CfScanner] (P18) reuses it. */
    internal fun probe(host: String, entry: String): CfIpResult {
        val (ip, port) = parse(entry)
        val t0 = System.nanoTime()
        var sock: Socket? = null
        try {
            val raw = Socket()
            sock = raw
            raw.connect(InetSocketAddress(InetAddress.getByName(ip), port), CONNECT_MS)
            raw.soTimeout = READ_MS
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
            sock = tls
            val p = tls.sslParameters
            p.serverNames = listOf(SNIHostName(host))
            p.endpointIdentificationAlgorithm = "HTTPS"  // the certificate must be for the Worker's name
            tls.sslParameters = p
            tls.startHandshake()

            val key = Base64.encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }, Base64.NO_WRAP)
            val req = "GET / HTTP/1.1\r\nHost: $host\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\nUser-Agent: 8vpn\r\n\r\n"
            tls.outputStream.apply { write(req.toByteArray()); flush() }

            val status = readLine(tls.inputStream).split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            val ms = (System.nanoTime() - t0) / 1_000_000
            return if (status == 101) CfIpResult(entry, CfTestKind.OK, ms, status)
            else CfIpResult(entry, CfTestKind.NOT_WORKER, ms, status)
        } catch (_: SocketTimeoutException) {
            return CfIpResult(entry, CfTestKind.TIMEOUT)
        } catch (_: SSLException) {
            return CfIpResult(entry, CfTestKind.TLS)
        } catch (_: SocketException) {
            return CfIpResult(entry, CfTestKind.UNREACHABLE)
        } catch (_: Exception) {
            return CfIpResult(entry, CfTestKind.OTHER)
        } finally {
            try { sock?.close() } catch (_: Exception) { }
        }
    }

    /** First line of the HTTP answer (the status line), at most 200 bytes. */
    private fun readLine(i: InputStream): String {
        val sb = StringBuilder()
        while (sb.length < 200) {
            val b = i.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }
}
