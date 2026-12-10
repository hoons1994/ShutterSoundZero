package io.github.hoons1994.shuttersoundzero.ui.settings

import androidx.compose.runtime.getValue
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ReportSaveState { IDLE, CHOOSING, WRITING, SAVED, FAILED }

internal class DiagnosticPreviewViewModel(private val state: SavedStateHandle) : ViewModel() {
    var report by mutableStateOf<Report?>(null, referentialEqualityPolicy())
        private set
    val description = state.getStateFlow("diagnosticDescription", "")
    var isClearing by mutableStateOf(false)
        private set
    var saveState by mutableStateOf(ReportSaveState.IDLE)
        private set
    var pickerKey by mutableStateOf(newPickerKey())
        private set

    fun updateDescription(value: String) {
        state["diagnosticDescription"] = value.take(DiagnosticEmail.MAX_DESCRIPTION_CHARS)
    }

    // A late document result must never be delivered to the next preview, even for identical text.
    private fun newPickerKey() = "ssz-diagnostic-" + UUID.randomUUID()

    fun showReport(value: Report?) {
        if (saveState == ReportSaveState.WRITING) return
        pickerKey = newPickerKey()
        saveState = ReportSaveState.IDLE
        report = value
    }

    fun leaveSettings() {
        if (saveState == ReportSaveState.WRITING) return
        if (report != null) showReport(null)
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
                withContext(io) {
                    val encoded = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(snapshot.diagnosticText))
                    val bytes = ByteArray(encoded.remaining())
                    encoded.get(bytes)
                    val stream = open() ?: throw IOException("No output stream")
                    stream.use { it.write(bytes) }
                }
                saveState = ReportSaveState.SAVED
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
        saveState = ReportSaveState.IDLE
        isClearing = true
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var cleared = false
            try {
                val deleted = clear().getOrThrow()
                cleared = true
                if (pickerKey == revision) {
                    val refreshed = rebuild()
                    if (pickerKey == revision) showReport(refreshed)
                }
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
