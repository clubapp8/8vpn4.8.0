package app.vpn8

import java.io.InputStream
import java.math.BigInteger
import java.net.InetAddress
import kotlin.random.Random
import kotlin.random.asJavaRandom

/**
 * CIDR helpers for the clean-IP scanner (plan part P17). Pure Kotlin/JVM: no Android classes, so it is unit-testable.
 * The ranges come from `assets/cf-ranges.txt` (use [parseAll] on the asset's stream); P18 turns the sampled
 * addresses into probes. IPv4 and IPv6 are both handled through [BigInteger], so there is one code path.
 */
object CfCidr {
    /** One network: [base] is the first address (host bits already cleared), [prefix] the mask length. */
    data class Range(val base: BigInteger, val prefix: Int, val v6: Boolean) {
        val hostBits: Int get() = (if (v6) 128 else 32) - prefix

        /** Number of addresses in the range. */
        val size: BigInteger get() = BigInteger.ONE.shiftLeft(hostBits)

        override fun toString() = format(base, v6) + "/" + prefix
    }

    /** "1.2.3.0/24" or "2606:4700::/32" (a bare address counts as /32 or /128). Null if it is not a valid literal. */
    fun parse(line: String): Range? {
        val s = line.substringBefore('#').trim()
        if (s.isEmpty()) return null
        val addr = s.substringBefore('/')
        val v6 = addr.contains(':')
        val bytes = literal(addr, v6) ?: return null
        val max = if (v6) 128 else 32
        val prefix = if (s.contains('/')) s.substringAfter('/').toIntOrNull() ?: return null else max
        if (prefix !in 0..max) return null
        val hostBits = max - prefix
        val mask = BigInteger.ONE.shiftLeft(hostBits).subtract(BigInteger.ONE)
        return Range(BigInteger(1, bytes).andNot(mask), prefix, v6)
    }

    /** All valid lines of a ranges file; comments, blanks and invalid lines are skipped; duplicates removed. */
    fun parseAll(text: String): List<Range> = text.lineSequence().mapNotNull { parse(it) }.distinct().toList()

    fun parseAll(stream: InputStream): List<Range> = parseAll(stream.bufferedReader().use { it.readText() })

    /** Only digits/hex/colons/dots ever reach InetAddress, so this cannot trigger a DNS lookup. */
    private fun literal(a: String, v6: Boolean): ByteArray? {
        if (v6) {
            if (a.count { it == ':' } < 2 || !a.all { it == ':' || it == '.' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            val b = runCatching { InetAddress.getByName(a).address }.getOrNull() ?: return null
            return if (b.size == 16) b else null // "::ffff:1.2.3.4" comes back as 4 bytes: not an IPv6 range
        }
        val p = a.split('.')
        if (p.size != 4) return null
        val out = ByteArray(4)
        for (i in 0..3) {
            if (p[i].isEmpty() || p[i].length > 3 || !p[i].all { it in '0'..'9' }) return null
            val n = p[i].toInt()
            if (n > 255) return null
            out[i] = n.toByte()
        }
        return out
    }

    /** Address text for [v]: dotted quad, or the full colon-hex form (accepted by CfIps.valid). */
    fun format(v: BigInteger, v6: Boolean): String {
        val n = if (v6) 16 else 4
        val raw = v.toByteArray() // may have a leading sign byte, or be shorter than n
        val b = ByteArray(n)
        val len = minOf(raw.size, n)
        System.arraycopy(raw, raw.size - len, b, n - len, len)
        return if (v6) InetAddress.getByAddress(b).hostAddress.substringBefore('%')
        else b.joinToString(".") { (it.toInt() and 0xff).toString() }
    }

    /**
     * Up to [n] distinct random addresses of [r]. The network address (and IPv4 broadcast) is skipped when the range
     * is big enough to have other hosts. A range with fewer usable addresses than [n] yields all of them.
     */
    fun sample(r: Range, n: Int, rnd: Random = Random.Default): List<String> {
        if (n <= 0) return emptyList()
        val skipEnds = !r.v6 && r.hostBits >= 2
        val lo = if (r.hostBits >= 1 && (skipEnds || r.v6)) BigInteger.ONE else BigInteger.ZERO
        val hi = if (skipEnds) r.size.subtract(BigInteger.valueOf(2)) else r.size.subtract(BigInteger.ONE) // inclusive offsets
        val usable = hi.subtract(lo).add(BigInteger.ONE)
        if (usable.signum() <= 0) return emptyList()

        // Small range (or n close to its size): take a shuffled prefix of every address. No retry loop needed.
        if (usable <= BigInteger.valueOf(maxOf(256L, n * 4L))) {
            val all = ArrayList<String>(usable.toInt())
            var o = lo
            while (o <= hi) { all.add(format(r.base.add(o), r.v6)); o = o.add(BigInteger.ONE) }
            all.shuffle(rnd.asJavaRandom())
            return all.take(n)
        }
        val seen = LinkedHashSet<String>()
        val jr = rnd.asJavaRandom()
        var tries = 0
        while (seen.size < n && tries < n * 20) {
            tries++
            var off = BigInteger(r.hostBits, jr)
            off = off.mod(usable).add(lo) // modulo bias is irrelevant for scanning
            seen.add(format(r.base.add(off), r.v6))
        }
        return seen.toList()
    }

    /**
     * [perRange] random addresses from every range, de-duplicated and shuffled. IPv6 is optional because many
     * networks cannot reach it. [limit] (if > 0) caps the total after shuffling.
     */
    fun sampleAll(
        ranges: List<Range>,
        perRange: Int,
        includeV6: Boolean = true,
        limit: Int = 0,
        rnd: Random = Random.Default,
    ): List<String> {
        val all = LinkedHashSet<String>()
        for (r in ranges) if (includeV6 || !r.v6) all.addAll(sample(r, perRange, rnd))
        val out = all.toMutableList()
        out.shuffle(rnd.asJavaRandom())
        return if (limit > 0) out.take(limit) else out
    }
}
