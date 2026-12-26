package io.github.hoons1994.shuttersoundzero.diagnostics

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.testing.localizedTestContext
import java.util.Locale
import io.github.hoons1994.shuttersoundzero.logging.DiagnosticLogger
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Builds real reports and intents without launching an email app or touching the real log. */
class DiagnosticReportInstrumentedTest {
    private val context = localizedTestContext(Locale.KOREAN)
    private val time = ZonedDateTime.parse("2026-11-01T21:30:15+09:00[Asia/Seoul]")

    @Test fun localizedDraftsIncludeTheReviewedReportAndDescription() = runBlocking {
        val events = (0..204).map { "$it | ADB_CONNECT | SUCCESS | &=+" }
        val description = "  한글・日本語 & + ? # %\nSecond line  "
        for ((locale, heading) in listOf(
            Locale.KOREAN to "ShutterSoundZero 오류 진단 정보",
            Locale.JAPANESE to "ShutterSoundZero 診断レポート",
            Locale.ENGLISH to "ShutterSoundZero diagnostic report"
        )) {
            val localized = localizedTestContext(locale)
            var reads = 0
            var timestamps = 0
            val report = DiagnosticReportBuilder.build(
                localized,
                readEvents = { reads++; Result.success(events) },
                now = { timestamps++; time }
            )
            assertEquals(1, reads)
            assertEquals(1, timestamps)
            assertEquals(heading, report.diagnosticText.lineSequence().first())
            assertTrue(report.diagnosticText.contains("2026-11-01T21:30:15+09:00 [Asia/Seoul]"))
            assertTrue(report.diagnosticText.contains("WRITE_SECURE_SETTINGS:"))
            assertEquals(events.takeLast(50), report.diagnosticText.lines().filter { "| ADB_CONNECT |" in it })

            if (locale == Locale.KOREAN) {
                assertNull(report.korean)
            } else {
                val korean = requireNotNull(report.korean)
                assertEquals("ko", korean.languageTags)
                assertTrue(korean.subject.startsWith("ShutterSoundZero 오류 신고 - v"))
                assertTrue(korean.diagnosticText.startsWith(context.getString(R.string.diag_title)))
                assertTrue(korean.diagnosticText.contains(context.getString(R.string.diag_included, 200, 50)))
                assertTrue(korean.diagnosticText.contains("2026-11-01T21:30:15+09:00 [Asia/Seoul]"))
                assertEquals(events.takeLast(50), korean.diagnosticText.lines().filter { "| ADB_CONNECT |" in it })
                assertEquals(heading, localized.getString(R.string.diag_title))
            }
            report.korean?.let { selected ->
                val mail = DiagnosticEmail.intent(localized, selected, description)
                val query = requireNotNull(mail.data).encodedSchemeSpecificPart.substringAfter('?')
                val decoded = query.split('&').associate {
                    Uri.decode(it.substringBefore('=')) to Uri.decode(it.substringAfter('='))
                }
                assertEquals(selected.subject, decoded["subject"])
                assertEquals(context.getString(R.string.diag_description) + "\n" + description +
                    "\n\n" + selected.diagnosticText, decoded["body"])
            }
            val draft = DiagnosticEmail.intent(localized, report, description)
            assertEquals(Intent.ACTION_SENDTO, draft.action)
            val uri = requireNotNull(draft.data)
            assertEquals("mailto", uri.scheme)
            val address = uri.encodedSchemeSpecificPart.substringBefore('?')
            assertEquals(DiagnosticReportBuilder.SUPPORT_EMAIL, Uri.decode(address))
            val fields = uri.encodedSchemeSpecificPart.substringAfter('?').split('&').associate {
                Uri.decode(it.substringBefore('=')) to Uri.decode(it.substringAfter('='))
            }
            assertEquals(setOf("subject", "body"), fields.keys)
            assertEquals(report.subject, fields["subject"])
            val body = fields.getValue("body")
            assertTrue(body.startsWith(localized.getString(R.string.diag_description) + "\n"))
            assertTrue(body.contains(localized.getString(R.string.diag_no_errors)))
            assertTrue(body.endsWith("$description\n\n${report.diagnosticText}"))
            assertEquals(events.takeLast(50), body.lines().filter { "| ADB_CONNECT |" in it })
            val otherLocale = if (locale == Locale.ENGLISH) Locale.JAPANESE else Locale.ENGLISH
            val afterSwitch = DiagnosticEmail.intent(localizedTestContext(otherLocale), report, description)
            assertEquals("An open draft must keep its original language", draft.data, afterSwitch.data)
        }
    }

    @Test fun actualBuilderIncludesFieldsTimestampRangeAndReadFailureWithoutExceptionText() = runBlocking {
        val report = DiagnosticReportBuilder.build(context, { Result.failure(IOException("private failure details")) }, { time })
        for (field in listOf("앱 버전:", "기기:", "Android:", "One UI:", "보안 패치:", "소프트웨어 빌드:",
            "WRITE_SECURE_SETTINGS:", "CSC 카메라 무음 설정값:", "실제 촬영음: 앱에서 자동 확인하지 않음",
            "개발자 옵션:", "무선 디버깅:", "로컬 네트워크 접근:", "마지막 ADB 연결 포트:",
            "시스템 음량:", "소리 모드:", "방해 금지:", "최근 최대 200개 보관 / 마지막 최대 50개 포함",
            "2026-11-01T21:30:15+09:00 [Asia/Seoul]", "진단 기록을 읽지 못했습니다.")) {
            assertTrue("Missing report field: $field", report.diagnosticText.contains(field))
        }
        assertFalse(report.diagnosticText.contains("기록된 진단 이벤트가 없습니다"))
        assertFalse(report.diagnosticText.contains("private failure details"))
        assertFalse(report.diagnosticText.contains(context.getString(R.string.diag_no_errors)))
    }

    @Test fun actualLogReadDistinguishesMissingAndUnreadableFilesAndKeepsFifoEvents() = runBlocking {
        val root = File(context.cacheDir, "diagnostic-report-${System.nanoTime()}")
        assertTrue(root.mkdir())
        val isolated = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
        }
        try {
            val empty = DiagnosticReportBuilder.build(isolated)
            assertTrue(empty.diagnosticText.contains("기록된 진단 이벤트가 없습니다"))
            val blocked = File(root, "diagnostics/events.log")
            assertTrue(blocked.mkdirs())
            val failed = DiagnosticReportBuilder.build(isolated)
            assertTrue(failed.diagnosticText.contains("진단 기록을 읽지 못했습니다"))
            assertTrue(blocked.delete())
            for (index in 0..249) {
                DiagnosticLogger.recordSystemVolume(isolated, index, index, DiagnosticLogger.Outcome.SUCCESS,
                    DiagnosticLogger.VolumeReason.INDEX_APPLIED)
            }
            val populated = DiagnosticReportBuilder.build(isolated)
            assertTrue(populated.diagnosticText.contains("보관된 200개 중 마지막 50개"))
            assertTrue(populated.diagnosticText.contains("requested=200 |"))
            assertTrue(populated.diagnosticText.contains("requested=249 |"))
            assertFalse(populated.diagnosticText.contains("requested=199 |"))
        } finally {
            // All accepted writes precede this FIFO read, then only our unique fixture is removed.
            DiagnosticLogger.read(isolated)
            root.deleteRecursively()
        }
    }

    @Test fun errorSummaryPrecedesCurrentStateAndKeepsOlderErrorsOutOfDetails() = runBlocking {
        val older = "2026-12-12T01:02:03.000Z | CSC_VERIFY | FAILURE | error=IOException | duration_ms=123"
        val newer = "2026-12-12T01:05:06.000Z | PAIRING | TIMEOUT"
        val events = listOf(older) + List(50) { "$it | ADB_CONNECT | SUCCESS" } + newer
        val report = DiagnosticReportBuilder.build(context, { Result.success(events) }, { time })
        val text = report.diagnosticText
        val summary = text.substringAfter(context.getString(R.string.diag_error_summary))
            .substringBefore(context.getString(R.string.diag_state_section))
        assertTrue(text.indexOf(context.getString(R.string.diag_error_summary)) in
            1 until text.indexOf(context.getString(R.string.diag_state_section)))
        assertTrue(summary.contains("CSC_VERIFY · FAILURE · IOException"))
        assertTrue(summary.indexOf("PAIRING · TIMEOUT") in 0 until summary.indexOf("CSC_VERIFY"))
        assertFalse(text.contains("duration_ms=123"))
        assertEquals(events.takeLast(50), text.lines().filter { " | " in it })
    }

    @Test fun largeDraftPreservesTheLastFiftyEventsAndPrivacyNotice() = runBlocking {
        val events = (0..249).map { "$it | " + "가&+?#%=😀".repeat(150) }
        val report = DiagnosticReportBuilder.build(context, { Result.success(events) }, { time })
        assertTrue(report.diagnosticText.length > 54_000)
        assertEquals(events.takeLast(50), report.diagnosticText.lines().filter { " | 가&" in it })
        val description = "  한글 & + ? # % = 😀\n다음 줄  "
        val intent = DiagnosticEmail.intent(context, report, description)
        assertEquals(Intent.ACTION_SENDTO, intent.action)
        assertEquals("mailto", intent.data!!.scheme)
        val parts = intent.data!!.encodedSchemeSpecificPart.substringAfter('?').split('&').associate {
            val pair = it.split('=', limit = 2)
            Uri.decode(pair[0]) to Uri.decode(pair[1])
        }
        assertEquals(setOf("subject", "body"), parts.keys)
        assertEquals(report.subject, parts["subject"])
        val body = parts.getValue("body")
        assertTrue(body.endsWith("$description\n\n${report.diagnosticText}"))
        assertTrue(body.endsWith(context.getString(R.string.diag_privacy_detail)))
        assertEquals(events.takeLast(50), body.lines().filter { " | 가&" in it })
        assertFalse(intent.hasExtra(Intent.EXTRA_STREAM))
    }
}
