package dev.nurserylog.app.ui.care

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import dev.nurserylog.core.Entry
import dev.nurserylog.core.State
import java.time.LocalDate

/** Everything but the words of a Journal search. [activity] is a kind, or one of the wider choices in the menu. */
internal data class Filters(val activity: String = ALL, val date: LocalDate? = null, val photos: Boolean = false)

/** The [entries] of [state] that match a search. */
internal class Found(val state: State, val query: String, val filters: Filters, val entries: List<Entry>)

/**
 * What Today and Journal keep for one family while another tab is open. It lives in memory only, so
 * nothing someone searched for reaches the saved state that Android writes to disk.
 */
@Stable
internal class CareMemory {
    val query = TextFieldState()
    var filters by mutableStateOf(Filters())

    // The latest results stay on screen, faded and out of reach, until newer ones are ready. Null before the first.
    var day by mutableStateOf<Day?>(null, referentialEqualityPolicy())
    var found by mutableStateOf<Found?>(null, referentialEqualityPolicy())
}
