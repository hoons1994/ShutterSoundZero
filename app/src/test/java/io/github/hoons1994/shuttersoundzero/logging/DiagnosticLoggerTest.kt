package io.github.hoons1994.shuttersoundzero.logging

import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticLoggerTest {
    @Test fun missingRegistrationAndMissingServiceHaveSeparateDiagnostics() {
        val trace = io.github.hoons1994.shuttersoundzero.core.adb.AdbDiscoveryTrace()
        fun line() = DiagnosticLogger.formatEvent(DiagnosticLogger.Stage.ADB_CONNECT_DISCOVERY,
            DiagnosticLogger.Outcome.FAILURE, trace.failure(), "time")
        assertTrue(line().contains("reason=START_TIMEOUT | nsd_started=false | service_seen=false"))
        trace.started()
        assertTrue(line().contains("reason=NO_SERVICE | nsd_started=true | service_seen=false"))
    }

    @Test fun discoveryAndConditionsOmitEndpointAndKeepUnknownState() {
        val event = DiagnosticLogger.formatEvent(DiagnosticLogger.Stage.ADB_CONNECT_DISCOVERY,
            DiagnosticLogger.Outcome.FAILURE, IOException("127.0.0.1:41001"), "time", 125)
        assertEquals("time | ADB_CONNECT_DISCOVERY | FAILURE | error=IOException | duration_ms=125", event)
        assertEquals(" | wifi_detected=true | wireless_debugging=unknown",
            DiagnosticLogger.formatConditions(true, null))
    }

    @Test fun discoveryFailureRecordsOnlyFixedReasonAndNumericNsdCode() {
        val failure = io.github.hoons1994.shuttersoundzero.core.adb.AdbServiceNotFoundException(
            IOException("192.168.1.5 secret-service-name 123456"),
            io.github.hoons1994.shuttersoundzero.core.adb.AdbDiscoveryReason.RESOLVE_FAILED, 3)
        val line = DiagnosticLogger.formatEvent(DiagnosticLogger.Stage.ADB_CONNECT_DISCOVERY,
            DiagnosticLogger.Outcome.FAILURE, failure, "time", 7000)
        assertTrue(line.contains("reason=RESOLVE_FAILED | nsd_error=3"))
        assertTrue(line.contains("duration_ms=7000"))
        for (secret in listOf("192.168.1.5", "secret-service-name", "123456")) assertFalse(line.contains(secret))
    }

    @Test fun volumeFailureRetainsRequestedAndActualValuesWithoutInventingZeroForReadFailure() {
        val line = DiagnosticLogger.formatSystemVolume(7, null, DiagnosticLogger.Outcome.FAILURE,
            DiagnosticLogger.VolumeReason.READ_FAILED, "time", 500)
        assertTrue(line.contains("requested=7 | actual=unknown | reason=READ_FAILED"))
        assertTrue(line.contains("duration_ms=500"))
        assertFalse(line.contains("actual=0"))
    }

    @Test fun pairingDetailsAreFixedCategoriesWithoutSensitiveExceptionMessages() {
        val error = io.github.muntashirakon.adb.PairingFailureException(
            io.github.muntashirakon.adb.PairingFailureException.Phase.IDENTITY,
            IOException("123456 192.168.1.5 private-key SSID"))
        val line = DiagnosticLogger.formatEvent(DiagnosticLogger.Stage.PAIRING_IDENTITY,
            DiagnosticLogger.Outcome.FAILURE, error, "time", 4)
        assertTrue(line.contains("reason=IDENTITY_UNAVAILABLE"))
        assertTrue(line.contains("duration_ms=4"))
        for (secret in listOf("123456", "192.168.1.5", "private-key", "SSID")) assertFalse(line.contains(secret))
    }

    @Test fun hundredsOfRepeatedSightingsDoNotEvictAnEarlierFailure() {
        val stage = DiagnosticLogger.Stage.CONNECT_SERVICE_DISCOVERED
        val failed = "time | PAIRING | FAILURE | error=IOException"
        var lines = listOf(failed)
        for (repeat in 0..500) {
            lines = DiagnosticLogger.trimForStorage(DiagnosticLogger.appendDiscovery(
                lines, stage, "time-$repeat | CONNECT_SERVICE_DISCOVERED | INFO", repeat))
        }
        assertEquals(2, lines.size)
        assertEquals(failed, lines.first())
        assertTrue(lines.last().startsWith("time-0 | "))
        assertTrue(lines.last().contains("repeats=500 | last_seen=time-500"))
    }

    @Test fun alternatingDiscoveryKindsAreSummarizedIndependentlyAndNewSightingsAreRetained() {
        var lines = emptyList<String>()
        for (repeat in 0..10) {
            for (stage in listOf(DiagnosticLogger.Stage.PAIRING_SERVICE_DISCOVERED,
                DiagnosticLogger.Stage.CONNECT_SERVICE_DISCOVERED)) {
                lines = DiagnosticLogger.appendDiscovery(lines, stage, "time | ${stage.name} | INFO", repeat)
            }
        }
        assertEquals(2, lines.size)
        lines = DiagnosticLogger.appendDiscovery(lines, DiagnosticLogger.Stage.PAIRING_SERVICE_DISCOVERED,
            "later | PAIRING_SERVICE_DISCOVERED | INFO", 0)
        assertEquals(3, lines.size)
    }

    @Test fun lostOrChangedEndpointStartsANewDiscoveryRecord() {
        val state = DiscoveryLogState()
        val stage = DiagnosticLogger.Stage.PAIRING_SERVICE_DISCOVERED
        assertEquals(0, state.found(stage, 37123))
        assertEquals(1, state.found(stage, 37123))
        assertEquals(0, state.found(stage, 48123))
        state.lost(stage)
        assertEquals(0, state.found(stage, 48123))
        state.reset()
        assertEquals(0, state.found(stage, 48123))
    }

    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun interruptedLogWritePreservesCommittedEventsAndCanRetry() {
        val file = temporaryFolder.newFile("events.log").apply { writeText("previous failure\n") }
        val failure = IOException("injected partial write")
        val reported = assertThrows(IOException::class.java) {
            DiagnosticLogger.writeLog(file, listOf("previous failure", "new event")) { target, _ ->
                target.writeText("partial")
                throw failure
            }
        }
        assertSame(failure, reported)
        assertEquals("previous failure\n", file.readText())
        assertFalse(File(file.parentFile, "events.log.tmp").exists())
        DiagnosticLogger.writeLog(file, listOf("previous failure", "new event"))
        assertEquals("previous failure\nnew event\n", file.readText())
    }

    @Test fun failedFirstLogWriteDoesNotPublishPartialData() {
        val file = File(temporaryFolder.root, "new.log")
        assertThrows(IOException::class.java) {
            DiagnosticLogger.writeLog(file, listOf("new event")) { target, _ ->
                target.writeText("partial")
                throw IOException("injected partial write")
            }
        }
        assertFalse(file.exists())
        assertFalse(File(file.parentFile, "new.log.tmp").exists())
    }

    @Test fun clearRemovesStagedEventsEvenWhenTheMainLogIsMissing() {
        val file = temporaryFolder.newFile("events.log")
        val staged = temporaryFolder.newFile("events.log.tmp")
        staged.writeText("interrupted update")
        assertTrue(DiagnosticLogger.clear(file).getOrThrow())
        assertFalse(file.exists())
        assertFalse(staged.exists())
        staged.writeText("interrupted first write")
        assertTrue(DiagnosticLogger.clear(file).getOrThrow())
        assertFalse(staged.exists())
        assertFalse(DiagnosticLogger.clear(file).getOrThrow())
    }

    @Test fun failedStagingCleanupKeepsTheCommittedLogForRetry() {
        val file = temporaryFolder.newFile("events.log").apply { writeText("committed") }
        val blocked = temporaryFolder.newFolder("events.log.tmp")
        File(blocked, "child").writeText("unrelated")
        assertTrue(DiagnosticLogger.clear(file).isFailure)
        assertEquals("committed", file.readText())
        assertTrue(File(blocked, "child").exists())
    }

    @Test
    fun clearDeletesExistingLogAndIsIdempotent() {
        val file = temporaryFolder.newFile("events.log")
        assertTrue(DiagnosticLogger.clear(file).getOrThrow())
        assertFalse(file.exists())
        assertFalse(DiagnosticLogger.clear(file).getOrThrow())
    }

    @Test
    fun clearAlreadyMissingLogSucceedsWithoutCreatingAFile() {
        val file = File(temporaryFolder.root, "missing.log")
        assertFalse(DiagnosticLogger.clear(file).getOrThrow())
        assertFalse(file.exists())
    }

    @Test
    fun failedDeletionDoesNotClaimSuccessOrRemoveRemainingData() {
        val directory = temporaryFolder.newFolder("events.log")
        val child = File(directory, "test-event").apply { createNewFile() }
        val result = DiagnosticLogger.clear(directory)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is IOException)
        assertTrue(child.exists())
    }

    @Test
    fun deletionExceptionIsReturnedAsFailure() {
        val failure = SecurityException("injected deletion denial")
        val file = object : File(temporaryFolder.root, "blocked.log") {
            override fun delete(): Boolean = throw failure
        }
        assertSame(failure, DiagnosticLogger.clear(file).exceptionOrNull())
    }

    @Test
    fun trimForStorage_keepsLatestTwoHundredEvents() {
        val lines = (1..250).map { "event-$it" }

        val result = DiagnosticLogger.trimForStorage(lines)

        assertEquals(DiagnosticLogger.MAX_EVENTS, result.size)
        assertEquals("event-51", result.first())
        assertEquals("event-250", result.last())
    }

    @Test
    fun trimForStorage_limitsIndividualLineLength() {
        val longLine = "x".repeat(800)

        val result = DiagnosticLogger.trimForStorage(listOf(longLine))

        assertEquals(1, result.size)
        assertEquals(512, result.single().length)
    }

    @Test
    fun trimForStorage_respectsByteLimit() {
        val lines = (1..200).map { "가".repeat(500) }

        val result = DiagnosticLogger.trimForStorage(lines)
        val storedBytes = result.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 }

        assertTrue(storedBytes <= DiagnosticLogger.MAX_FILE_BYTES)
        assertTrue(result.size <= DiagnosticLogger.MAX_EVENTS)
    }
}
