package io.github.hoons1994.shuttersoundzero.core.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingDiscoveryPortStateTest {
    @Test fun lateStartResultsCannotWriteDiagnosticsForAnotherDiscovery() {
        val ports = PairingDiscoveryPortState()
        val old = ports.begin()
        val current = ports.begin()
        val recorded = mutableListOf<String>()
        fun report(owner: Any, source: PairingDiscoverySource, result: String) {
            ports.onStartResult(owner, source) { recorded += result }
        }
        report(old, PairingDiscoverySource.CONNECT, "late failure")
        report(old, PairingDiscoverySource.PAIRING, "late pairing failure")
        report(current, PairingDiscoverySource.PAIRING, "current")
        ports.stopCodes()
        report(current, PairingDiscoverySource.PAIRING, "already consumed")
        report(current, PairingDiscoverySource.CONNECT, "connect still active")
        ports.stop()
        report(current, PairingDiscoverySource.CONNECT, "late success")
        assertEquals(listOf("current", "connect still active"), recorded)
    }

    @Test fun connectResultDuringCodeAuthenticationIsRetainedUntilApply() {
        val ports = PairingDiscoveryPortState()
        val session = ports.begin()
        ports.onPairingPort(session, 37123) {}
        ports.stopCodes()
        assertNull(ports.pairingPort)
        assertFalse(ports.onPairingPort(session, 38123) { error("late pairing result") })
        assertTrue(ports.onConnectPort(session, 41000) {})
        ports.stop()
        assertEquals(41000, ports.connectPort)
        assertFalse(ports.onConnectPort(session, 41111) { error("late connection result") })
        val next = ports.begin()
        assertTrue(ports.onPairingPort(next, 37123) {})
        assertNull(ports.connectPort)
    }

    @Test fun losingSelectedNetworkKeepsTheOtherResolvedEndpointAvailable() {
        val ports = PairingDiscoveryPortState()
        val session = ports.begin()
        ports.onPairingPort(session, 37123, "adb|_adb-tls-pairing._tcp|wifi") {}
        ports.onPairingPort(session, 48123, "adb|_adb-tls-pairing._tcp|ethernet") {}
        ports.onConnectPort(session, 37124, "adb|_adb-tls-connect._tcp|wifi") {}
        ports.onConnectPort(session, 48124, "adb|_adb-tls-connect._tcp|ethernet") {}

        assertTrue(ports.onPairingLost(session, "adb|_adb-tls-pairing._tcp|ethernet") { error("Wi-Fi remains") })
        assertTrue(ports.onConnectLost(session, "adb|_adb-tls-connect._tcp|ethernet") { error("Wi-Fi remains") })
        assertEquals(37123, ports.pairingPort)
        assertEquals(37124, ports.connectPort)

        assertTrue(ports.onPairingLost(session, "adb|_adb-tls-pairing._tcp|wifi") {})
        assertTrue(ports.onConnectLost(session, "adb|_adb-tls-connect._tcp|wifi") {})
        assertNull(ports.pairingPort)
        assertNull(ports.connectPort)
    }

    @Test fun onlyTheCurrentServiceLossInvalidatesItsPort() {
        val ports = PairingDiscoveryPortState()
        val session = ports.begin()
        ports.onPairingPort(session, 37123, "old") {}
        ports.onPairingPort(session, 48123, "current") {}
        ports.onConnectPort(session, 48124, "connect") {}
        var losses = 0
        assertFalse(ports.onPairingLost(session, "old") { losses++ })
        assertEquals(48123, ports.pairingPort)
        assertTrue(ports.onPairingLost(session, "current") { losses++ })
        assertNull(ports.pairingPort)
        assertEquals(48124, ports.connectPort)
        assertFalse(ports.onPairingLost(session, "current") { losses++ })
        assertEquals(1, losses)
        assertTrue(ports.onConnectLost(session, "connect") { losses++ })
        assertNull(ports.connectPort)
        ports.onPairingPort(session, 58123, "current") {}
        assertEquals(58123, ports.pairingPort)
    }

    @Test fun lateLossFromAnOlderOrStoppedSessionCannotInvalidateTheNewEndpoint() {
        val ports = PairingDiscoveryPortState()
        val old = ports.begin()
        ports.onPairingPort(old, 37123, "service") {}
        val current = ports.begin()
        ports.onPairingPort(current, 48123, "service") {}
        assertFalse(ports.onPairingLost(old, "service") { error("stale loss") })
        assertEquals(48123, ports.pairingPort)
        ports.stop()
        assertFalse(ports.onPairingLost(current, "service") { error("stopped loss") })
        assertEquals(48123, ports.pairingPort)
    }
    @Test
    fun lateCallbacksFromPreviousSessionCannotOverwriteNewPortsOrNotify() {
        val ports = PairingDiscoveryPortState()
        val oldSession = ports.begin()
        ports.onPairingPort(oldSession, 37123) {}
        ports.onConnectPort(oldSession, 37124) {}

        ports.stop()
        val newSession = ports.begin()
        var notifications = 0
        assertTrue(ports.onPairingPort(newSession, 48123) { notifications++ })
        assertTrue(ports.onConnectPort(newSession, 48124) { notifications++ })

        assertFalse(ports.onPairingPort(oldSession, 37123) { notifications++ })
        assertFalse(ports.onConnectPort(oldSession, 37124) { notifications++ })
        assertEquals(48123, ports.pairingPort)
        assertEquals(48124, ports.connectPort)
        assertEquals(2, notifications)
    }

    @Test
    fun stoppedSessionRejectsLateCallbacksButKeepsConnectPortForFollowup() {
        val ports = PairingDiscoveryPortState()
        val session = ports.begin()
        ports.onConnectPort(session, 37124) {}

        ports.stop()

        assertFalse(ports.onConnectPort(session, 48124) {})
        assertEquals(37124, ports.connectPort)
        ports.rememberConnectedPort(48124)
        assertEquals(48124, ports.connectPort)

        ports.clearPorts()
        assertNull(ports.pairingPort)
        assertNull(ports.connectPort)
    }
}
