package io.github.hoons1994.shuttersoundzero.ui.settings

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import io.github.hoons1994.shuttersoundzero.R
import androidx.lifecycle.SavedStateHandle
import io.github.hoons1994.shuttersoundzero.diagnostics.DiagnosticReportBuilder.Report
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
    @get:Rule val folder = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher()
    private val before = Report("report", "previous events")

    private fun preview(report: Report = before) = DiagnosticPreviewViewModel(SavedStateHandle()).apply {
        showReport(report)
        updateDescription("합성 설명\n日本語 😀")
    }

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun deletingFromAnotherScreenInvalidatesTheReviewedReportOnlyOnSuccess() = runTest(dispatcher) {
        val other = preview()
        val deleting = preview()
        deleting.clearLog({ Result.failure(IOException()) }, { error("Unexpected reload") }, {})
        assertSame(before, other.report)

        val fresh = Report("report", "no events")
        deleting.clearLog({ Result.success(true) }, { fresh }, {})
        runCurrent()
        assertNull(other.report)
        assertEquals("합성 설명\n日本語 😀", other.description.value)
        assertSame(fresh, deleting.report)
    }

    @Test fun failedReloadAfterDeletionDoesNotReopenThePreviewOnRecreation() = runTest(dispatcher) {
        val state = SavedStateHandle()
        val model = DiagnosticPreviewViewModel(state)
        model.showReport(Report("Issue", "old", "en", Report("신고", "이전", "ko")))
        model.selectKorean(true)
        model.updateDescription("draft")
        model.clearLog({ Result.success(true) }, { throw IOException() }, {})
        runCurrent()
        assertNull(model.report)
        val restored = DiagnosticPreviewViewModel(state)
        assertFalse(restored.isPreparingReport)
        assertEquals("draft", restored.description.value)
    }

    @Test fun invalidatedWriteCannotBlockOrMarkANewPreviewAsSaved() = runTest(dispatcher) {
        val model = preview()
        val output = ByteArrayOutputStream()
        val key = model.pickerKey
        model.chooseDocument(key) {}
        model.finishDocument(key, dispatcher) { output }
        preview().clearLog({ Result.success(true) }, { Report("cleared", "empty") }, {})
        assertNull(model.report)
        assertEquals(ReportSaveState.WRITING, model.saveState)

        val fresh = Report("new", "new events")
        model.requestReport()
        model.loadReport { fresh }
        runCurrent()
        assertFalse(model.isPreparingReport)
        assertSame(fresh, model.report)
        assertEquals(ReportSaveState.IDLE, model.saveState)
        assertEquals(before.diagnosticText, output.toString("UTF-8"))
    }

    @Test fun leavingSettingsDiscardsLateReportAndDescription() = runTest(dispatcher) {
        val model = preview()
        val pending = CompletableDeferred<Report>()
        val read = launch { model.loadReport { pending.await() } }
        runCurrent()
        model.leaveSettings()
        pending.complete(before)
        read.join()
        assertNull(model.report)
        assertEquals("", model.description.value)
    }

    @Test fun reportReadBeforeDeletionCannotReappearAfterItCompletes() = runTest(dispatcher) {
        val loading = DiagnosticPreviewViewModel(SavedStateHandle())
        val pending = CompletableDeferred<Report>()
        val read = launch { loading.loadReport { pending.await() } }
        runCurrent()
        preview().clearLog({ Result.success(true) }, { Report("report", "empty") }, {})
        pending.complete(before)
        read.join()
        assertNull(loading.report)
        loading.loadReport { Report("report", "new event") }
        assertEquals("new event", loading.report?.diagnosticText)
    }

    @Test fun descriptionLimitNeverSplitsAnEmoji() {
        val preview = preview()
        val fits = "가".repeat(1998) + "😀"
        preview.updateDescription(fits + "끝")
        assertEquals(fits, preview.description.value)
        val prefix = "가".repeat(1999)
        preview.updateDescription(prefix + "😀")
        assertEquals(prefix, preview.description.value)
        assertTrue(Charsets.UTF_8.newEncoder().canEncode(preview.description.value))
        preview.updateDescription(prefix + "일본어")
        assertEquals(prefix + "일", preview.description.value)
    }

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

    @Test fun languageSwitchResetsSavedStateAndLocksTheSelectedTextDuringSave() = runTest(dispatcher) {
        val korean = Report("신고", "기기: A\n接続 | SUCCESS 😀\n", "ko")
        val app = Report("報告", "端末：A\n接続 | SUCCESS 😀\n", "ja", korean)
        val preview = preview(app)
        assertSame(app, preview.report)
        assertTrue(preview.canChooseLanguage)
        val originalKey = preview.pickerKey
        preview.selectKorean(true)
        val cancelKey = preview.pickerKey
        assertNotEquals(originalKey, cancelKey)
        assertSame(korean, preview.report)

        preview.chooseDocument(cancelKey) {}
        preview.selectKorean(false)
        assertSame(korean, preview.report)
        preview.finishDocument(cancelKey, dispatcher, null)
        assertEquals(ReportSaveState.IDLE, preview.saveState)
        val failedKey = preview.pickerKey
        preview.chooseDocument(failedKey) {}
        preview.finishDocument(failedKey, dispatcher) { throw IOException("failed") }
        runCurrent()
        assertEquals(ReportSaveState.FAILED, preview.saveState)
        assertSame(korean, preview.report)

        val output = ByteArrayOutputStream()
        val key = preview.pickerKey
        preview.chooseDocument(key) {}
        for (stale in listOf(originalKey, cancelKey, failedKey)) {
            preview.finishDocument(stale, dispatcher) { error("Stale result") }
        }
        assertEquals(ReportSaveState.CHOOSING, preview.saveState)
        preview.finishDocument(key, dispatcher) { output }
        preview.selectKorean(false)
        assertSame(korean, preview.report)
        runCurrent()
        assertArrayEquals(korean.diagnosticText.toByteArray(Charsets.UTF_8), output.toByteArray())
        preview.selectKorean(true)
        assertEquals(ReportSaveState.SAVED, preview.saveState)
        preview.selectKorean(false)
        assertSame(app, preview.report)
        assertEquals(ReportSaveState.IDLE, preview.saveState)
        assertNotEquals(key, preview.pickerKey)
        assertEquals("합성 설명\n日本語 😀", preview.description.value)
    }

    @Test fun recreatedPreviewRebuildsOnlyTheSelectedLanguageAndRejectsTheOldPicker() = runTest(dispatcher) {
        for (language in listOf("en", "ja")) {
            for (korean in listOf(false, true)) {
                val state = SavedStateHandle()
                val first = DiagnosticPreviewViewModel(state)
                first.requestReport()
                first.showReport(Report("old", "old events", language, Report("이전", "이전 기록", "ko")))
                assertFalse(first.useKorean)
                first.selectKorean(korean)
                first.updateDescription("  説明 & 😀\n  ")
                val previousKey = first.pickerKey
                first.chooseDocument(previousKey) {}

                val restored = DiagnosticPreviewViewModel(state)
                assertTrue(restored.isPreparingReport)
                assertNull(restored.report)
                assertEquals(ReportSaveState.IDLE, restored.saveState)
                assertEquals("  説明 & 😀\n  ", restored.description.value)
                val fresh = Report("new", "new events", language, Report("새 제목", "새 기록", "ko"))
                restored.showReport(fresh)
                assertFalse(restored.isPreparingReport)
                assertSame(if (korean) fresh.korean else fresh, restored.report)
                val key = restored.pickerKey
                restored.chooseDocument(key) {}
                restored.finishDocument(previousKey, dispatcher) { error("Old picker must not write") }
                assertEquals(ReportSaveState.CHOOSING, restored.saveState)
                restored.finishDocument(key, dispatcher, null)
                restored.showReport(null)
                assertFalse(DiagnosticPreviewViewModel(state).isPreparingReport)
            }
        }
    }

    @Test fun recreationDoesNotRestoreSavedStatusOrReopenAfterLeavingSettings() = runTest(dispatcher) {
        val state = SavedStateHandle()
        val first = DiagnosticPreviewViewModel(state)
        val app = Report("Issue", "new", "en", Report("신고", "새 기록", "ko"))
        first.showReport(app)
        first.selectKorean(true)
        first.updateDescription("draft")
        val key = first.pickerKey
        first.chooseDocument(key) {}
        first.finishDocument(key, dispatcher) { ByteArrayOutputStream() }
        runCurrent()
        assertEquals(ReportSaveState.SAVED, first.saveState)

        val restored = DiagnosticPreviewViewModel(state)
        restored.showReport(requireNotNull(app.korean))
        assertSame(app.korean, restored.report)
        assertFalse(restored.canChooseLanguage)
        assertEquals(ReportSaveState.IDLE, restored.saveState)
        val preparing = DiagnosticPreviewViewModel(state)
        assertTrue(preparing.isPreparingReport)
        preparing.leaveSettings()
        val closed = DiagnosticPreviewViewModel(state)
        assertFalse(closed.isPreparingReport)
        assertEquals("", closed.description.value)
    }

    @Test fun clearingRefreshesBothLanguagesAndReopeningDefaultsToAppLanguage() = runTest(dispatcher) {
        val app = Report("Issue", "old", "en", Report("신고", "이전", "ko"))
        val refreshed = Report("Issue", "empty", "en", Report("신고", "없음", "ko"))
        val preview = preview(app)
        preview.selectKorean(true)
        val cleared = CompletableDeferred<Result<Boolean>>()
        preview.clearLog({ cleared.await() }, { refreshed }, {})
        preview.selectKorean(false)
        assertSame(app.korean, preview.report)
        cleared.complete(Result.success(true))
        runCurrent()
        assertSame(refreshed.korean, preview.report)
        preview.selectKorean(false)
        assertSame(refreshed, preview.report)
        preview.selectKorean(true)
        preview.showReport(null)
        preview.showReport(app)
        assertSame(app, preview.report)
        preview.showReport(app.korean)
        assertFalse(preview.canChooseLanguage)
        preview.selectKorean(true)
        assertSame(app.korean, preview.report)
        assertFalse(preview.useKorean)
    }

    @Test fun fileContainsTheWholeReviewedUtf8TextIncludingTheLastNewline() = runTest(dispatcher) {
        val lines = List(50) { "기록 $it " + "한글・日本語😀".repeat(160) }
        val text = lines.joinToString("\r\n") + "\n\n[개인정보 안내]\n합성 안내 끝\n"
        assertTrue(text.length > 54_000)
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
            val retryKey = preview.pickerKey
            preview.chooseDocument(retryKey) {}
            preview.finishDocument(retryKey, dispatcher, open)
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
