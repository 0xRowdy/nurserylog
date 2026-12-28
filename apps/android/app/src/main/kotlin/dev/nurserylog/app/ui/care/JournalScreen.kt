package dev.nurserylog.app.ui.care

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.ScreenScaffold
import dev.nurserylog.app.ui.components.DateInput
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.IconToggle
import dev.nurserylog.app.ui.components.SelectInput
import dev.nurserylog.app.ui.components.TextAction
import dev.nurserylog.app.ui.components.TextInput
import dev.nurserylog.app.ui.components.divided
import dev.nurserylog.app.ui.components.rememberKeyboardDismissal
import dev.nurserylog.core.DateFormats
import dev.nurserylog.core.Entry
import dev.nurserylog.core.Kind
import dev.nurserylog.core.State
import dev.nurserylog.core.dateKey
import dev.nurserylog.core.localDay
import dev.nurserylog.core.summary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

internal const val ALL = "all"
private const val UPCOMING = "upcoming"
private val activities = listOf(ALL to "All activities", UPCOMING to "Upcoming") + Kind.entries.map { it.name to it.label }

@Composable
fun JournalScreen(app: AppModel, state: State) {
    val formats = LocalFormats.current
    val memory = app.care
    val query = memory.query.text.trim().toString().lowercase()
    val found = search(memory, state, query, rememberNow(app, state), formats.zone)
    val entries = found.entries
    val current = found.state === state && found.query == query && found.filters == memory.filters
    val fade = Modifier.fadeWhile(!current)
    val thumbnails = rememberThumbnails(app)
    val list = rememberLazyListState()
    val dismissKeyboard = rememberKeyboardDismissal()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) dismissKeyboard() }

    ScreenScaffold(app, "Journal", showLog = true, listState = list) {
        item("filters") {
            FilterFields(memory.query, memory.filters) {
                dismissKeyboard()
                memory.filters = it
            }
        }
        item("result") {
            ResultLine(entries.size, fade, filtered = memory.query.text.isNotEmpty() || memory.filters != Filters()) {
                dismissKeyboard()
                memory.query.clearText()
                memory.filters = Filters()
            }
        }
        when {
            state.entries.isEmpty() -> item("empty") { EmptyLog(app) }
            entries.isEmpty() -> item("no-match") {
                if (current) Text("No entries match these filters.", Modifier.padding(top = Spacing.gutter))
            }
            else -> itemsIndexed(entries, key = { _, entry -> entry.id }, contentType = { _, _ -> "entry" }) { i, entry ->
                Column(fade) {
                    val day = dateKey(entry.start, formats.zone)
                    if (i == 0 || dateKey(entries[i - 1].start, formats.zone) != day) {
                        DayHeading(dayName(day, entry.start, app.minute, formats))
                    }
                    EntryRow(app, state, entry, thumbnails, enabled = current)
                }
            }
        }
    }
}

@Composable
private fun FilterFields(query: TextFieldState, filters: Filters, onChange: (Filters) -> Unit) {
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.icon)) {
        TextInput(
            "Search journal", query, Modifier.testTag("journal-search"), "Search notes and activities", showLabel = false,
            icon = R.drawable.ic_search, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { focus.clearFocus() }, clearable = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.icon), verticalAlignment = Alignment.CenterVertically) {
            EvenGrid(columns = 2, gap = Spacing.icon, modifier = Modifier.weight(1f)) {
                SelectInput(
                    "Activity", activities, filters.activity, { onChange(filters.copy(activity = it)) },
                    Modifier.testTag("journal-kind"), showLabel = false,
                )
                DateInput(
                    "Journal date", filters.date, { onChange(filters.copy(date = it)) }, Modifier.testTag("journal-date"),
                    placeholder = "All dates", showLabel = false, onClear = { onChange(filters.copy(date = null)) },
                )
            }
            IconToggle(
                R.drawable.ic_image, "Photos only", filters.photos, { onChange(filters.copy(photos = it)) },
                Modifier.testTag("journal-photos"),
            )
        }
    }
}

@Composable
private fun ResultLine(count: Int, modifier: Modifier, filtered: Boolean, onClear: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().divided().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (count == 1) "1 entry" else "$count entries",
            modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = Type.small, color = palette.muted,
        )
        if (filtered) TextAction("Clear filters", onClear, icon = R.drawable.ic_x)
    }
}

@Composable
private fun DayHeading(name: String) {
    Text(
        name, Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp).semantics { heading() },
        style = Type.subheading, color = palette.accent,
    )
}

private fun dayName(day: String, start: Long, now: Long, formats: DateFormats) = when (day) {
    dateKey(now, formats.zone) -> "Today"
    dateKey(localDay(now, formats.zone, -1), formats.zone) -> "Yesterday"
    else -> formats.fullDate(start)
}

/** Without a filter this is the journal itself. Otherwise what was found before comes back until the new search is done. */
@Composable
private fun search(memory: CareMemory, state: State, query: String, now: Long, zone: ZoneId): Found {
    val filters = memory.filters
    val everything = query.isEmpty() && filters == Filters()
    val index = remember(state) { SearchIndex(state) }
    LaunchedEffect(memory, index, query, filters, now, zone) {
        memory.found = if (everything) null
        else withContext(Dispatchers.Default) { Found(state, query, filters, index.find(query, filters, now, zone)) }
    }
    return memory.found.takeIf { !everything } ?: Found(state, "", Filters(), state.entries)
}

private class SearchIndex(private val state: State) {
    /** The words of every entry, written out for the first search after the journal changed. */
    private val words by lazy {
        state.entries.map { entry ->
            val (title, detail) = summary(entry, state.baby.units)
            listOf(title, detail, entry.note.orEmpty(), state.nameOf(entry.author)).joinToString(" ").lowercase()
        }
    }

    fun find(query: String, filters: Filters, now: Long, zone: ZoneId): List<Entry> {
        val day = filters.date?.let { date ->
            fun LocalDate.start() = atStartOfDay(zone).toInstant().toEpochMilli()
            date.start()..<date.plusDays(1).start()
        }
        return state.entries.filterIndexed { i, entry ->
            when (filters.activity) {
                ALL -> true
                UPCOMING -> entry.start > now
                else -> entry.kind.name == filters.activity
            } && (day == null || entry.start in day) && (!filters.photos || entry.hasPhoto) && (query.isEmpty() || query in words[i])
        }
    }
}
