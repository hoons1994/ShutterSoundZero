package io.github.hoons1994.shuttersoundzero.core.adb

import org.junit.Assert.*
import org.junit.Test

class AdbDiscoveryTraceTest {
    @Test fun retriesStayWithinSupportedPlatformApisAndKeepTheDefaultFallback() {
        fun modes(sdk: Int) = (1..AdbConnectionResolver.MAX_SEARCHES).map { AdbDiscoveryMode.forAttempt(sdk, it) }
        val default = AdbDiscoveryMode.DEFAULT
        val wifi = AdbDiscoveryMode.WIFI
        assertEquals(List(5) { default }, modes(32))
        for (sdk in 33..36) assertEquals(listOf(default, wifi, default, wifi, default), modes(sdk))
        assertEquals(listOf(default, wifi, AdbDiscoveryMode.SERVICE_INFO, wifi, default), modes(37))
    }

    @Test fun missingStartCallbackDiffersFromAnEmptyRunningSearch() {
        val trace = AdbDiscoveryTrace()
        assertEquals(false, trace.failure().nsdStarted)
        assertEquals(AdbDiscoveryReason.START_TIMEOUT, trace.failure().reason)
        trace.started()
        val empty = trace.failure()
        assertEquals(true, empty.nsdStarted)
        assertEquals(false, empty.serviceSeen)
        trace.serviceFound()
        assertEquals(true, trace.failure().serviceSeen)
        assertEquals(false, empty.serviceSeen)
    }

    @Test fun noServiceAndUnresolvedServiceHaveDifferentTimeoutReasons() {
        val trace = AdbDiscoveryTrace()
        trace.started()
        assertEquals(AdbDiscoveryReason.NO_SERVICE, trace.failure().reason)
        trace.serviceFound()
        assertEquals(AdbDiscoveryReason.RESOLVE_TIMEOUT, trace.failure().reason)
    }

    @Test fun unrelatedEndpointsDoNotHideAResolutionFailureOrItsCode() {
        val trace = AdbDiscoveryTrace()
        trace.serviceFound()
        trace.failed(AdbDiscoveryReason.RESOLVE_FAILED, 3)
        trace.failed(AdbDiscoveryReason.NO_LOCAL_ENDPOINT)
        assertEquals(AdbDiscoveryReason.RESOLVE_FAILED, trace.failure().reason)
        assertEquals(3, trace.failure().nsdErrorCode)
    }

    @Test fun startFailureIsNotOverwrittenByLateCallbacks() {
        val trace = AdbDiscoveryTrace()
        trace.failed(AdbDiscoveryReason.START_FAILED, 2)
        trace.serviceFound()
        trace.failed(AdbDiscoveryReason.RESOLVE_FAILED, 3)
        assertEquals(AdbDiscoveryReason.START_FAILED, trace.failure().reason)
        assertEquals(2, trace.failure().nsdErrorCode)
    }
}
