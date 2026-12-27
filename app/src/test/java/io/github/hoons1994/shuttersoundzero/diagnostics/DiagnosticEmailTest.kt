package io.github.hoons1994.shuttersoundzero.diagnostics

import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger
import org.junit.Assert.*
import org.junit.Test

class DiagnosticEmailTest {
    @Test fun latestNotificationBlockIsVisibleSeparatelyFromHistoricalFailures() {
        val old = "2026-12-12T00:00:00Z | ADB_CONNECT | FAILURE"
        val now = "2026-12-13T00:00:00Z"
        val recent = List(60) { "$now | CSC_VERIFY | SUCCESS" }
        val blocked = "$now | PAIRING_CHANNEL_BLOCKED | INFO | ignored=private"
        val records = listOf(old) + recent + blocked + listOf(
            "$now | PAIRING_UNKNOWN | INFO", "$now | PAIRING | INVALID", "invalid | PAIRING | INFO"
        )
        val selected = DiagnosticReportBuilder.selectEvents(records)
        assertEquals(listOf("2026-12-12T00:00:00Z · ADB_CONNECT · FAILURE"), selected.errors)
        assertEquals("$now · PAIRING_CHANNEL_BLOCKED · INFO", selected.latestPairingEvent)
        assertEquals(records.takeLast(50), selected.details)
        assertNull(DiagnosticReportBuilder.selectEvents(listOf(blocked) + recent).latestPairingEvent)
        val next = records + "$now | PAIRING_DISCOVERY | STARTED"
        assertEquals("$now · PAIRING_DISCOVERY · STARTED", DiagnosticReportBuilder.selectEvents(next).latestPairingEvent)
    }

    @Test fun newestFiveErrorsComeFromAllRetainedEventsWhileDetailsKeepFiftyInOrder() {
        val events = (0..249).map { index ->
            val outcome = when (index) {
                49, 50, 60, 70, 80, 90, 249 -> DiagnosticLogger.Outcome.FAILURE
                210 -> DiagnosticLogger.Outcome.TIMEOUT
                245 -> DiagnosticLogger.Outcome.CANCELLED
                else -> DiagnosticLogger.Outcome.SUCCESS
            }
            DiagnosticLogger.formatEvent(
                DiagnosticLogger.Stage.ADB_CONNECT, outcome, null,
                java.time.Instant.ofEpochSecond(index.toLong()).toString(), 123
            )
        }
        val selected = DiagnosticReportBuilder.selectEvents(events)
        assertEquals(200, selected.retainedCount)
        assertEquals(events.subList(200, 250), selected.details)
        assertEquals(listOf(249, 210, 90, 80, 70).map { index ->
            events[index].substringBefore(" | duration_ms=").replace(" | ", " · ")
        }, selected.errors)
        val expired = listOf(events[49]) + List(200) { events[100] }
        assertTrue(DiagnosticReportBuilder.selectEvents(expired).errors.isEmpty())
    }

    @Test fun summaryUsesOnlyFailureFieldsAndIgnoresUnrelatedText() {
        val timestamp = "2026-12-12T00:00:00.123Z"
        val failure = DiagnosticLogger.formatSystemVolume(
            3, null, DiagnosticLogger.Outcome.FAILURE, DiagnosticLogger.VolumeReason.READ_FAILED, timestamp
        )
        val timeout = DiagnosticLogger.formatEvent(
            DiagnosticLogger.Stage.PAIRING, DiagnosticLogger.Outcome.TIMEOUT,
            java.io.IOException("private message"), timestamp
        )
        val records = listOf(
            failure, timeout, "$timestamp | CSC_WRITE | SUCCESS | error=FAILURE",
            "malformed | FAILURE", "$timestamp | ADB_CONNECT | INFO | reason=TIMEOUT"
        )
        val selected = DiagnosticReportBuilder.selectEvents(records)
        assertEquals(records, selected.details)
        assertEquals(listOf(
            "$timestamp · PAIRING · TIMEOUT · IOException",
            "$timestamp · SYSTEM_VOLUME_CHANGE · FAILURE · READ_FAILED"
        ), selected.errors)
        assertTrue(DiagnosticReportBuilder.selectEvents(emptyList()).errors.isEmpty())
    }

    @Test fun draftPreservesDescriptionAndTheEntireReviewedReport() {
        val description = "  한글 설명\n둘째 줄 & + ? # % = 😀  "
        val events = (1..50).map { "기록 $it | " + "한글・日本語😀".repeat(160) }
        val text = events.joinToString("\r\n") + "\n\n[개인정보 안내]\n합성 안내 끝\n"
        assertTrue(text.length > 54_000)
        val report = DiagnosticReportBuilder.Report("제목", text)
        val body = DiagnosticEmail.body(report, description, ::defaultDiagnosticText)
        assertEquals("[사용자 설명]\n$description\n\n$text", body)
    }

    @Test fun descriptionLimitIsIndependentOfTheDiagnosticText() {
        val report = DiagnosticReportBuilder.Report("제목", "첫 기록\n마지막 기록")
        val maximum = "나".repeat(DiagnosticEmail.MAX_DESCRIPTION_CHARS)
        for (input in listOf("", "  ", maximum)) {
            val body = DiagnosticEmail.body(report, input, ::defaultDiagnosticText)
            val description = input.ifEmpty { "작성하지 않음" }
            assertTrue(body.endsWith("[사용자 설명]\n$description\n\n${report.diagnosticText}"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DiagnosticEmail.body(report, maximum + "나", ::defaultDiagnosticText)
        }
    }
}
