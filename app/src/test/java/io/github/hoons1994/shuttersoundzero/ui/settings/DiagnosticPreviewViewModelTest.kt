package io.github.hoons1994.shuttersoundzero.ui.settings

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

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticPreviewViewModelTest {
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
}
