package app.vpn8

/** What a "Test clean IPs" run most likely means. [OK] and [SOME_OK] need no explanation; the others get advice in the UI. */
enum class CfDiagnosis {
    NONE,

    /** Every IP gave the Worker's 101. */
    OK,

    /** At least one IP works: the Worker is fine, the others are just bad IPs. */
    SOME_OK,

    /** Most IPs completed TLS (the certificate was the Worker's name) but the answer was not the Worker's 101: the Worker is missing, disabled or not on workers.dev. */
    NOT_DEPLOYED,

    /** Most IPs timed out or failed TLS: a filter on this network probably drops this name (SNI) or Cloudflare. */
    FILTERED,

    /** Most IPs could not even be connected to: no internet, or these IPs are blocked. */
    UNREACHABLE,

    /** Nothing works and no single cause leads. */
    MIXED,
}

/** Reads the results of [CfIpTest.run] (or the first IPs of a scan) as one cause, so the person is told what to do instead of seeing a wall of failed lines. */
object CfDiagnose {
    fun of(results: List<CfIpResult>): CfDiagnosis {
        if (results.isEmpty()) return CfDiagnosis.NONE
        val ok = results.count { it.ok }
        if (ok == results.size) return CfDiagnosis.OK
        if (ok > 0) return CfDiagnosis.SOME_OK
        fun most(vararg kinds: CfTestKind) = results.count { it.kind in kinds } * 2 > results.size
        return when {
            most(CfTestKind.NOT_WORKER) -> CfDiagnosis.NOT_DEPLOYED
            most(CfTestKind.UNREACHABLE) -> CfDiagnosis.UNREACHABLE
            most(CfTestKind.TIMEOUT, CfTestKind.TLS, CfTestKind.UNREACHABLE) -> CfDiagnosis.FILTERED
            else -> CfDiagnosis.MIXED
        }
    }
}
