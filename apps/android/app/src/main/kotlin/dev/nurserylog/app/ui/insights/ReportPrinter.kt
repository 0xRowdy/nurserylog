package dev.nurserylog.app.ui.insights

import android.app.Activity
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val PRINTING_UNAVAILABLE = "Printing isn’t available on this phone. It needs Android System WebView."
internal const val REPORT_CHANGED = "The report changed while it was being prepared. Print it again."

/** Takes one report at a time from the screen to the print dialog. */
@Stable
internal class ReportPrinter {
    /** The dialog is about to open. */
    var busy by mutableStateOf(false)
        private set

    private var job: Job? = null
    private var open: Printing.Page? = null

    /**
     * Writes the [html] in the background. Opens the dialog only if [isCurrent] still holds after that, and
     * reports a problem otherwise. The page lasts as long as the dialog, and no longer than the screen's [scope].
     */
    fun print(
        printing: Printing, activity: Activity, scope: CoroutineScope, isCurrent: () -> Boolean, onProblem: (String) -> Unit,
        html: () -> String,
    ) {
        job?.cancel()
        // Busy from the first moment, so that a passing minute can't replace the report that was asked for.
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var page: Printing.Page? = null
            try {
                busy = true
                page = try {
                    printing.load(activity, withContext(Dispatchers.Default) { html() })
                } finally {
                    busy = false
                }
                when {
                    page == null -> onProblem(PRINTING_UNAVAILABLE)
                    !isCurrent() -> onProblem(REPORT_CHANGED)
                    else -> {
                        open = page
                        page.print()
                    }
                }
            } finally {
                open = null
                page?.destroy()
            }
        }
    }

    /** Forgets the report, because access to the journal has ended. */
    fun close() {
        val page = open
        job?.cancel()
        page?.close()
    }
}
