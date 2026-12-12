package io.github.hoons1994.shuttersoundzero.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.diagnostics.DiagnosticEmail
import io.github.hoons1994.shuttersoundzero.diagnostics.DiagnosticReportBuilder.Report
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class DiagnosticPreviewViewModel(private val state: SavedStateHandle) : ViewModel() {
    // Activities have separate previews, but deleting the log invalidates all of them.
    private companion object {
        val clearMutex = Mutex()
        var logRevision by mutableLongStateOf(0L)
    }

    private var previewRevision = 0L
    private var reportRevision by mutableLongStateOf(logRevision)
    private var currentReport by mutableStateOf<Report?>(null, referentialEqualityPolicy())
    val report: Report?
        get() = currentReport.takeIf { reportRevision == logRevision || isClearing }

    val description = state.getStateFlow("diagnosticDescription", "")
    var isClearing by mutableStateOf(false)
        private set

    fun updateDescription(value: String) {
        val limited = value.take(DiagnosticEmail.MAX_DESCRIPTION_CHARS)
        state["diagnosticDescription"] = if (limited.lastOrNull()?.isHighSurrogate() == true) {
            limited.dropLast(1)
        } else limited
    }

    fun showReport(value: Report?) {
        previewRevision++
        reportRevision = logRevision
        currentReport = value
    }

    suspend fun loadReport(build: suspend () -> Report) {
        val request = ++previewRevision
        val revision = logRevision
        val loaded = build()
        if (previewRevision == request && revision == logRevision) showReport(loaded)
    }

    fun leaveSettings() {
        showReport(null)
        updateDescription("")
    }

    fun clearLog(
        clear: suspend () -> Result<Boolean>,
        rebuild: suspend () -> Report,
        notify: (Int) -> Unit
    ) {
        if (report == null || isClearing) return
        val revision = ++previewRevision
        val sourceRevision = reportRevision
        isClearing = true
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var cleared = false
            try {
                // An accepted deletion must invalidate previews even if its Activity closes.
                val deleted = withContext(NonCancellable) {
                    clearMutex.withLock {
                        if (sourceRevision != logRevision) return@withLock null
                        val removed = clear().getOrThrow()
                        logRevision++
                        cleared = true
                        removed
                    }
                } ?: return@launch
                if (previewRevision == revision) loadReport(rebuild)
                notify(if (deleted) R.string.report_logs_deleted else R.string.report_no_logs)
            } catch (error: CancellationException) {
                if (previewRevision == revision) showReport(null)
                throw error
            } catch (_: Exception) {
                if (cleared && previewRevision == revision) showReport(null)
                notify(if (cleared) R.string.report_reload_failed else R.string.report_delete_failed)
            } finally {
                isClearing = false
            }
        }
    }
}
