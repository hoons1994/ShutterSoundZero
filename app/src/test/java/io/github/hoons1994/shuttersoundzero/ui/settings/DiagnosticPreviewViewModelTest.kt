package io.github.hoons1994.shuttersoundzero.ui.settings

import io.github.hoons1994.shuttersoundzero.R
import androidx.lifecycle.SavedStateHandle
import io.github.hoons1994.shuttersoundzero.diagnostics.DiagnosticReportBuilder.Report
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticPreviewViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val before = Report("report", "previous events")
    @get:Rule val folder = TemporaryFolder()

    private fun preview(report: Report = before) = DiagnosticPreviewViewModel(SavedStateHandle()).apply {
        showReport(report)
        updateDescription("합성 설명\n日本語 😀")
    }

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun sendingStaysBlockedUntilTheReplacementReportIsReady() = runTest(dispatcher) {
        val preview = preview()
        val cleared = CompletableDeferred<Result<Boolean>>()
        val refreshed = CompletableDeferred<Report>()
        val messages = mutableListOf<Int>()
        preview.clearLog({ cleared.await() }, { refreshed.await() }, messages::add)
        assertTrue(preview.isClearing)
        cleared.complete(Result.success(true))
        runCurrent()
        assertTrue(preview.isClearing)
        val after = Report("report", "no events")
        refreshed.complete(after)
        runCurrent()
        assertSame(after, preview.report)
        assertFalse(preview.isClearing)
        assertEquals(listOf(R.string.report_logs_deleted), messages)
    }

    @Test fun failedDeleteRetainsReportButFailedRefreshAfterDeletionDiscardsIt() = runTest(dispatcher) {
        val preview = preview()
        val messages = mutableListOf<Int>()
        preview.clearLog({ Result.failure(IOException()) }, { error("Unexpected reload") }, messages::add)
        assertSame(before, preview.report)
        preview.clearLog({ Result.success(true) }, { throw IOException() }, messages::add)
        assertNull(preview.report)
        assertFalse(preview.isClearing)
        assertEquals(listOf(R.string.report_delete_failed, R.string.report_reload_failed), messages)
    }

    @Test fun fileContainsTheWholeReviewedUtf8TextIncludingTheLastNewline() = runTest(dispatcher) {
        val lines = List(100) { "기록 $it " + "한글・日本語😀".repeat(45) }
        val text = lines.joinToString("\r\n") + "\n\n[개인정보 안내]\n합성 안내 끝\n"
        val reviewed = Report("합성", text)
        val preview = preview(reviewed)
        val key = preview.pickerKey
        val file = folder.newFile("report.txt")
        preview.chooseDocument(key) {}
        preview.finishDocument(key, dispatcher) { file.outputStream() }
        assertEquals(ReportSaveState.WRITING, preview.saveState)
        preview.clearLog({ error("Unexpected deletion") }, { error("Unexpected rebuild") }, {})
        runCurrent()
        assertEquals(ReportSaveState.SAVED, preview.saveState)
        assertArrayEquals(text.toByteArray(Charsets.UTF_8), file.readBytes())
        val saved = file.readText(Charsets.UTF_8)
        assertEquals(reviewed.diagnosticText, saved)
        assertTrue(saved.startsWith(lines.first()))
        assertTrue(saved.endsWith(lines.last() + "\n\n[개인정보 안내]\n합성 안내 끝\n"))
    }

    @Test fun cancelAndProviderFailuresKeepThePreviewAndDescription() = runTest(dispatcher) {
        val preview = preview()
        val key = preview.pickerKey
        preview.chooseDocument(key) {}
        preview.finishDocument(key, dispatcher, null)
        assertEquals(ReportSaveState.IDLE, preview.saveState)
        assertSame(before, preview.report)
        assertEquals("합성 설명\n日本語 😀", preview.description.value)
        val failures: List<() -> OutputStream?> = listOf(
            { null }, { throw IOException("open") },
            { object : OutputStream() { override fun write(b: Int) { throw IOException("write") } } },
            { object : ByteArrayOutputStream() { override fun close() { throw IOException("close") } } }
        )
        for (open in failures) {
            preview.chooseDocument(key) {}
            preview.finishDocument(key, dispatcher, open)
            runCurrent()
            assertEquals(ReportSaveState.FAILED, preview.saveState)
            assertSame(before, preview.report)
            assertEquals("합성 설명\n日本語 😀", preview.description.value)
        }
    }

    @Test fun lateDocumentResultsCannotWriteAfterCloseOrLogDeletion() = runTest(dispatcher) {
        val preview = preview()
        val closedKey = preview.pickerKey
        preview.chooseDocument(closedKey) {}
        preview.showReport(null)
        preview.showReport(before)
        val deletedKey = preview.pickerKey
        preview.chooseDocument(deletedKey) {}
        var opens = 0
        val open = { opens++; ByteArrayOutputStream() }
        preview.finishDocument(closedKey, dispatcher, open)
        runCurrent()
        assertEquals(0, opens)
        assertEquals(ReportSaveState.CHOOSING, preview.saveState)
        val cleared = CompletableDeferred<Result<Boolean>>()
        var deletions = 0
        preview.clearLog({ deletions++; cleared.await() }, { before.copy(diagnosticText = "새 보고서") }, {})
        preview.finishDocument(deletedKey, dispatcher, open)
        cleared.complete(Result.success(true))
        runCurrent()
        val newKey = preview.pickerKey
        preview.chooseDocument(newKey) {}
        preview.finishDocument(closedKey, dispatcher, open)
        preview.finishDocument(deletedKey, dispatcher, open)
        runCurrent()
        assertEquals(0, opens)
        assertEquals(1, deletions)
        assertEquals(ReportSaveState.CHOOSING, preview.saveState)
        assertEquals("새 보고서", preview.report?.diagnosticText)
    }
}
