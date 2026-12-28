package dev.nurserylog.app.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.nurserylog.core.message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Runs one request at a time and keeps its error for the form. Keep it in `retain { }`, so it outlives a rotation. */
@Stable
class FormRequest(private val scope: CoroutineScope) {
    private var job: Job? = null

    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set

    /** Tells two failures with the same message apart. */
    var attempt by mutableIntStateOf(0)
        private set

    fun run(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        begin()
        job = scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = message(e)
            } finally {
                busy = false
            }
        }
    }

    fun fail(reason: String) {
        begin()
        error = reason
    }

    fun clear() {
        error = ""
    }

    private fun begin() {
        clear()
        attempt++
    }

    fun cancel() {
        job?.cancel()
    }
}
