package io.github.hoons1994.shuttersoundzero.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.hoons1994.shuttersoundzero.R
import io.github.hoons1994.shuttersoundzero.camera.ChangeCameraMute
import io.github.hoons1994.shuttersoundzero.core.adb.AdbConnectionResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/** Owned by one screen's view model. Only the current lookup may be cancelled. */
internal class CameraSearchController {
    class Search(val attempt: Int, val owner: Job)

    private val active = MutableStateFlow<Search?>(null)
    val search = active.asStateFlow()

    suspend fun run(change: ChangeCameraMute, muted: Boolean) = try {
        val owner = currentCoroutineContext().job
        change(muted) { attempt ->
            withContext(Dispatchers.Main.immediate) {
                active.value = attempt?.let { Search(it, owner) }
            }
        }
    } finally {
        active.value = null
    }

    fun cancel(search: Search) {
        if (active.value?.owner === search.owner) search.owner.cancel()
    }
}

@Composable
internal fun CameraSearchDialog(search: CameraSearchController.Search, onCancel: () -> Unit) {
    AlertDialog(
        shape = AppDialogShape,
        onDismissRequest = onCancel,
        text = {
            Text(stringResource(R.string.connection_search_progress, search.attempt, AdbConnectionResolver.MAX_SEARCHES))
        },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel_connection_search)) }
        }
    )
}
