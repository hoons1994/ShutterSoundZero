package io.github.hoons1994.shuttersoundzero.ui.settings

import java.io.IOException
import java.io.OutputStream
import java.nio.CharBuffer
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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

internal enum class ReportSaveState { IDLE, CHOOSING, WRITING, SAVED, FAILED }

// Null means closed. Save the choice only, never diagnostic contents, file URIs or pending writes.
private const val PREVIEW_KOREAN = "diagnosticPreviewKorean"

internal class DiagnosticPreviewViewModel(private val state: SavedStateHandle) : ViewModel() {
    // Activities have separate previews, but deleting the log invalidates all of them.
    private companion object {
        val clearMutex = Mutex()
        var logRevision by mutableLongStateOf(0L)
    }

    private var previewRevision = 0L
    private var reportRevision by mutableLongStateOf(logRevision)
    private var currentReport by mutableStateOf<Report?>(null, referentialEqualityPolicy())
    private val appReport: Report?
        get() = currentReport.takeIf { reportRevision == logRevision || isClearing }

    private val savedChoice = state.getStateFlow<Boolean?>(PREVIEW_KOREAN, null)
    var isPreparingReport by mutableStateOf(savedChoice.value != null)
        private set
    var useKorean by mutableStateOf(false)
        private set
    val canChooseLanguage get() = appReport?.korean != null
    val report: Report? get() = if (useKorean) appReport?.korean else appReport
    val description = state.getStateFlow("diagnosticDescription", "")
    var isClearing by mutableStateOf(false)
        private set

    var saveState by mutableStateOf(ReportSaveState.IDLE)
        private set
    val canStartSave get() = report != null && !isClearing &&
        saveState != ReportSaveState.CHOOSING && saveState != ReportSaveState.WRITING
    var pickerKey by mutableStateOf(newPickerKey())
        private set

    fun updateDescription(value: String) {
        val limited = value.take(DiagnosticEmail.MAX_DESCRIPTION_CHARS)
        state["diagnosticDescription"] = if (limited.lastOrNull()?.isHighSurrogate() == true) {
            limited.dropLast(1)
        } else limited
    }

    private fun newPickerKey() = "ssz-diagnostic-" + UUID.randomUUID()

    fun requestReport() {
        if (isPreparingReport || isClearing || appReport != null) return
        state[PREVIEW_KOREAN] = false
        isPreparingReport = true
    }

    fun showReport(value: Report?) {
        // A deletion in another Activity can invalidate the preview while its TXT is being written.
        if (saveState == ReportSaveState.WRITING && report != null) return
        previewRevision++
        reportRevision = logRevision
        val restoreKorean = (isPreparingReport && savedChoice.value == true) || (isClearing && useKorean)
        isPreparingReport = false
        currentReport = value
        resetSelection(restoreKorean && canChooseLanguage)
    }

    fun selectKorean(selected: Boolean) {
        if (!canChooseLanguage || useKorean == selected || !canStartSave) return
        resetSelection(selected)
    }

    private fun resetSelection(korean: Boolean) {
        state[PREVIEW_KOREAN] = if (appReport == null) null else korean
        useKorean = korean
        pickerKey = newPickerKey()
        saveState = ReportSaveState.IDLE
    }

    suspend fun loadReport(build: suspend () -> Report) {
        loadReport(++previewRevision, build)
    }

    private suspend fun loadReport(request: Long, build: suspend () -> Report) {
        val revision = logRevision
        val loaded = build()
        if (previewRevision == request) showReport(loaded.takeIf { revision == logRevision })
    }

    fun leaveSettings() {
        if (saveState == ReportSaveState.WRITING && report != null) return
        showReport(null)
        updateDescription("")
    }

    fun chooseDocument(key: String, launch: () -> Unit) {
        if (key != pickerKey || !canStartSave) return
        saveState = ReportSaveState.CHOOSING
        try {
            launch()
        } catch (_: Exception) {
            if (key != pickerKey) return
            pickerKey = newPickerKey()
            saveState = ReportSaveState.FAILED
        }
    }

    fun finishDocument(key: String, io: CoroutineDispatcher = Dispatchers.IO, open: (() -> OutputStream?)?) {
        if (key != pickerKey || saveState != ReportSaveState.CHOOSING || isClearing) return
        val snapshot = report ?: return
        // Consume each request once, even if the next attempt saves the same language.
        pickerKey = newPickerKey()
        if (open == null) {
            saveState = ReportSaveState.IDLE
            return
        }
        saveState = ReportSaveState.WRITING
        val writeKey = pickerKey
        viewModelScope.launch {
            try {
                withContext(io) {
                    val encoded = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(snapshot.diagnosticText))
                    val bytes = ByteArray(encoded.remaining())
                    encoded.get(bytes)
                    val stream = open() ?: throw IOException("No output stream")
                    stream.use { it.write(bytes) }
                }
                if (pickerKey == writeKey) saveState = ReportSaveState.SAVED
            } catch (error: CancellationException) {
                if (pickerKey == writeKey) saveState = ReportSaveState.IDLE
                throw error
            } catch (_: Exception) {
                if (pickerKey == writeKey) saveState = ReportSaveState.FAILED
            }
        }
    }

    fun clearLog(
        clear: suspend () -> Result<Boolean>,
        rebuild: suspend () -> Report,
        notify: (Int) -> Unit
    ) {
        if (report == null || isClearing || saveState == ReportSaveState.WRITING) return
        resetSelection(useKorean)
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
                // Deletion and reload share one request, including the failure path below.
                if (previewRevision == revision) loadReport(revision, rebuild)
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
