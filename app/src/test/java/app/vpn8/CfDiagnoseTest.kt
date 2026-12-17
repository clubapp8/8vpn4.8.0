package app.vpn8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CfDiagnoseTest {
    private fun r(kind: CfTestKind, status: Int = 0) = CfIpResult("1.1.1.1", kind, if (kind == CfTestKind.OK) 80 else 0, status)
    private fun many(kind: CfTestKind, n: Int) = List(n) { r(kind) }

    @Test fun emptyIsNone() = assertEquals(CfDiagnosis.NONE, CfDiagnose.of(emptyList()))

    @Test fun allWorking() = assertEquals(CfDiagnosis.OK, CfDiagnose.of(many(CfTestKind.OK, 3)))

    @Test fun oneWorkingMeansTheWorkerIsFine() =
        assertEquals(CfDiagnosis.SOME_OK, CfDiagnose.of(many(CfTestKind.TIMEOUT, 5) + r(CfTestKind.OK)))

    @Test fun cloudflareAnswersButNotAsTheWorker() =
        assertEquals(CfDiagnosis.NOT_DEPLOYED, CfDiagnose.of(many(CfTestKind.NOT_WORKER, 4) + r(CfTestKind.TIMEOUT)))

    @Test fun timeoutsAndTlsErrorsPointToAFilter() =
        assertEquals(CfDiagnosis.FILTERED, CfDiagnose.of(many(CfTestKind.TIMEOUT, 3) + many(CfTestKind.TLS, 2)))

    @Test fun nothingConnectsAtAll() =
        assertEquals(CfDiagnosis.UNREACHABLE, CfDiagnose.of(many(CfTestKind.UNREACHABLE, 4) + r(CfTestKind.TIMEOUT)))

    @Test fun noClearMajorityIsMixed() =
        assertEquals(CfDiagnosis.MIXED, CfDiagnose.of(many(CfTestKind.NOT_WORKER, 2) + many(CfTestKind.TIMEOUT, 2) + many(CfTestKind.OTHER, 2)))

    // The advice is only as good as the rule: a tie is not a majority.
    @Test fun exactlyHalfIsNotAMajority() =
        assertEquals(CfDiagnosis.MIXED, CfDiagnose.of(many(CfTestKind.NOT_WORKER, 2) + many(CfTestKind.OTHER, 2)))
}

class CfChooseAccountTest {
    private val a = CfAccountInfo("0123456789abcdef0123456789abcdef", "Work")
    private val b = CfAccountInfo("fedcba9876543210fedcba9876543210", "Home")

    @Test fun theOnlyAccountIsUsed() = assertEquals(a.id, CfDeploy.chooseAccount(listOf(a)))

    @Test fun noAccountAsksForTheId() {
        try { CfDeploy.chooseAccount(emptyList()); fail() } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("no Cloudflare account"))
        }
    }

    @Test fun severalAccountsAreNamed() {
        try { CfDeploy.chooseAccount(listOf(a, b)); fail() } catch (e: IllegalArgumentException) {
            val m = e.message!!
            assertTrue(m.contains("Work (${a.id})") && m.contains("Home (${b.id})"))
        }
    }
}
