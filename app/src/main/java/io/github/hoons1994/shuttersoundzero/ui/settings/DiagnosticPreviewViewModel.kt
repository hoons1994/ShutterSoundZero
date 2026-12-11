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
import java.io.IOException
import java.io.OutputStream
import java.nio.CharBuffer
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class ReportSaveState { IDLE, CHOOSING, WRITING, SAVED, FAILED }

internal class DiagnosticPreviewViewModel(private val state: SavedStateHandle) : ViewModel() {
    // Activities have separate previews, but deleting the log invalidates all of them.
    private companion object {
        val fileOperations = Mutex()
        var logRevision by mutableLongStateOf(0L)
    }

    private var reportRevision by mutableLongStateOf(logRevision)
    private var currentReport by mutableStateOf<Report?>(null, referentialEqualityPolicy())
    val report: Report?
        get() = currentReport.takeIf { reportRevision == logRevision || isClearing }

    val description = state.getStateFlow("diagnosticDescription", "")
    var isClearing by mutableStateOf(false)
        private set
    var saveState by mutableStateOf(ReportSaveState.IDLE)
        private set
    var pickerKey by mutableStateOf(newPickerKey())
        private set

    fun updateDescription(value: String) {
        val limited = value.take(DiagnosticEmail.MAX_DESCRIPTION_CHARS)
        state["diagnosticDescription"] = if (limited.lastOrNull()?.isHighSurrogate() == true) {
            limited.dropLast(1)
        } else limited
    }

    // A late document result must never be delivered to the next preview, even for identical text.
    private fun newPickerKey() = "ssz-diagnostic-" + UUID.randomUUID()

    fun showReport(value: Report?) {
        if (saveState == ReportSaveState.WRITING) return
        pickerKey = newPickerKey()
        saveState = ReportSaveState.IDLE
        reportRevision = logRevision
        currentReport = value
    }

    suspend fun loadReport(build: suspend () -> Report) {
        val key = pickerKey
        val revision = logRevision
        val loaded = build()
        if (pickerKey == key && revision == logRevision) showReport(loaded)
    }

    fun leaveSettings() {
        if (saveState == ReportSaveState.WRITING) return
        if (currentReport != null) showReport(null)
        updateDescription("")
    }

    fun chooseDocument(key: String, launch: () -> Unit) {
        if (key != pickerKey || report == null || isClearing ||
            saveState == ReportSaveState.CHOOSING || saveState == ReportSaveState.WRITING) return
        saveState = ReportSaveState.CHOOSING
        try {
            launch()
        } catch (_: Exception) {
            saveState = ReportSaveState.FAILED
        }
    }

    fun finishDocument(key: String, io: CoroutineDispatcher = Dispatchers.IO, open: (() -> OutputStream?)?) {
        if (key != pickerKey || saveState != ReportSaveState.CHOOSING || isClearing) return
        val snapshot = report ?: return
        if (open == null) {
            saveState = ReportSaveState.IDLE
            return
        }
        saveState = ReportSaveState.WRITING
        viewModelScope.launch {
            try {
                fileOperations.withLock {
                    if (reportRevision != logRevision) {
                        saveState = ReportSaveState.IDLE
                        return@launch
                    }
                    withContext(io) {
                        val encoded = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(snapshot.diagnosticText))
                        val bytes = ByteArray(encoded.remaining())
                        encoded.get(bytes)
                        val stream = open() ?: throw IOException("No output stream")
                        stream.use { it.write(bytes) }
                    }
                    saveState = ReportSaveState.SAVED
                }
            } catch (error: CancellationException) {
                saveState = ReportSaveState.IDLE
                throw error
            } catch (_: Exception) {
                saveState = ReportSaveState.FAILED
            }
        }
    }

    fun clearLog(
        clear: suspend () -> Result<Boolean>,
        rebuild: suspend () -> Report,
        notify: (Int) -> Unit
    ) {
        if (report == null) return
        if (isClearing || saveState == ReportSaveState.WRITING) return
        pickerKey = newPickerKey()
        val revision = pickerKey
        val sourceRevision = reportRevision
        saveState = ReportSaveState.IDLE
        isClearing = true
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var cleared = false
            try {
                // An accepted deletion outlives its Activity, even if a save is still finishing.
                val deleted = withContext(NonCancellable) {
                    fileOperations.withLock {
                        if (sourceRevision != logRevision) return@withLock null
                        val removed = clear().getOrThrow()
                        logRevision++
                        cleared = true
                        removed
                    }
                } ?: return@launch
                if (pickerKey == revision) loadReport(rebuild)
                notify(if (deleted) R.string.report_logs_deleted else R.string.report_no_logs)
            } catch (error: CancellationException) {
                if (pickerKey == revision) showReport(null)
                throw error
            } catch (_: Exception) {
                if (cleared && pickerKey == revision) showReport(null)
                notify(if (cleared) R.string.report_reload_failed else R.string.report_delete_failed)
            } finally {
                isClearing = false
            }
        }
    }
}
