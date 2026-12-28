package dev.nurserylog.app.ui.care

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.Edit
import dev.nurserylog.app.R
import dev.nurserylog.app.platform.openAppSettings
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.components.BottomSheet
import dev.nurserylog.app.ui.components.Choices
import dev.nurserylog.app.ui.components.DangerButton
import dev.nurserylog.app.ui.components.DateTimeInput
import dev.nurserylog.app.ui.components.DialogAction
import dev.nurserylog.app.ui.components.ErrorBanner
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.IconAction
import dev.nurserylog.app.ui.components.NumberInput
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.SelectInput
import dev.nurserylog.app.ui.components.TextInput
import dev.nurserylog.core.CountFrom
import dev.nurserylog.core.DiaperType
import dev.nurserylog.core.Entry
import dev.nurserylog.core.EntryDraft
import dev.nurserylog.core.EntryLimits
import dev.nurserylog.core.FeedMethod
import dev.nurserylog.core.Kind
import dev.nurserylog.core.Milk
import dev.nurserylog.core.Side
import dev.nurserylog.core.State
import dev.nurserylog.core.TimingMode
import dev.nurserylog.core.Units
import dev.nurserylog.core.capitalize
import dev.nurserylog.core.duration
import dev.nurserylog.core.elapsed
import dev.nurserylog.core.lengthUnit
import dev.nurserylog.core.plannedKinds
import dev.nurserylog.core.temperatureUnit
import dev.nurserylog.core.volumeUnit
import java.time.Instant

private val methods = FeedMethod.entries.map { it to capitalize(it.name) }
private val sides = Side.entries.map { it to capitalize(it.name) }
private val diapers = DiaperType.entries.map { it to capitalize(it.name) }
private val milks = Milk.entries.map { it to if (it == Milk.breast) "Breast milk" else capitalize(it.name) }
private val timings = listOf(TimingMode.timer to "Timer", TimingMode.manual to "Start & end")
private val pumpTimings = timings + (TimingMode.amount to "Amount only")

private val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next)

@Composable
fun EntryFormScreen(app: AppModel, state: State, edit: Edit) {
    // When Android ends the app behind a photo picker, it keeps the photo and would hand it to the next form that opens.
    key(edit.id) { EntryFormSheet(app, state, edit) }
}

@Composable
private fun EntryFormSheet(app: AppModel, state: State, edit: Edit) {
    val form = retain(edit) { EntryForm(app, state, edit) }
    val changed by remember(form) { derivedStateOf { form.changed } }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var reopening by rememberSaveable { mutableStateOf(false) }
    val current = edit.entry?.let { opened -> remember(state.entries, opened) { state.entries.find { it.id == opened.id } } }
    // The person's own save arrives as a change too, just before the form closes.
    val outdated = if (form.busy || edit.entry == null) null else outdated(state, edit.entry, current)

    fun leave() {
        leaving = false
        form.cancelPhoto()
        if (reopening && current != null) app.edit(current) else app.edit = null
    }
    fun askToLeave(reopen: Boolean = false) {
        reopening = reopen
        if (changed) leaving = true else leave()
    }
    BottomSheet(
        (if (edit.entry == null) "Log " else "Edit ") + edit.kind.label.lowercase(),
        onClose = ::askToLeave,
        busy = form.busy,
        held = changed,
        notice = outdated?.let { { ErrorBanner(it, Modifier.testTag("form-error")) } },
        actions = {
            when {
                outdated != null -> PrimaryButton(
                    if (current == null) "Close" else "Reopen entry", { askToLeave(reopen = true) },
                    Modifier.testTag("entry-reopen").fillMaxWidth().heightIn(min = 49.dp),
                )
                form.deleting -> ConfirmDelete(form)
                else -> FormActions(form)
            }
        },
    ) {
        edit.entry?.let { History(app, state, it, if (outdated == null) it else current) }
        CareFields(app, state, form)
        TimeFields(app, form)
        TextInput(
            "Notes", form.note, Modifier.testTag("field-note"), "Anything to remember?", minLines = 2, maxLength = EntryLimits.maxNote,
            enabled = !form.busy, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        if (form.draft.showPhoto) PhotoField(app, form)
    }
    if (leaving) {
        val prompt = when {
            outdated == null -> LeavePrompt.Unsaved
            reopening && current != null -> LeavePrompt.Reopening
            else -> LeavePrompt.Unsavable
        }
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(prompt.title) },
            text = { Text(prompt.message) },
            dismissButton = { DialogAction(prompt.stay, { leaving = false }) },
            confirmButton = { DialogAction(prompt.leave, ::leave, color = palette.danger) },
        )
    }
}

/** The question before a form closes with changes in it. */
private enum class LeavePrompt(val title: String, val message: String, val leave: String, val stay: String) {
    Unsaved("Discard changes?", "What you entered here hasn’t been saved.", "Discard", "Keep editing"),

    /** For a form that can't be saved any more. */
    Unsavable("Leave without saving?", "Your edits here can’t be saved. Copy anything you want to keep before leaving.", "Leave", "Stay"),
    Reopening(
        "Reopen without saving?", "Your edits here can’t be saved. Copy anything you want to keep before reopening.", "Reopen", "Stay",
    ),
}

/** What happened to the entry since the form opened, when saving it would now undo someone's work. */
private fun outdated(state: State, opened: Entry, current: Entry?): String? {
    if (current == null) return "This entry was deleted, so it can’t be saved. You can still copy what you typed."
    if (current.version == opened.version) return null
    val who = if (current.updatedBy == state.me.id) "You" else state.nameOf(current.updatedBy).ifEmpty { "Someone" }
    return if (opened.running && !current.running) "$who finished this timer. Reopen the entry to change it."
    else "$who changed this entry. Reopen it before saving."
}

/** [current] is the entry as it is now, or null when it is gone. */
@Composable
private fun History(app: AppModel, state: State, entry: Entry, current: Entry?) {
    val editor = if (entry.updatedBy == entry.author) "" else " · Last edited by " + state.nameOf(entry.updatedBy)
    Text("Logged by " + state.nameOf(entry.author) + editor, style = Type.small, color = palette.muted)
    val end = current?.end
    if (entry.running && current != null) FlowRow(
        Modifier
            .fillMaxWidth()
            .background(palette.soft, RoundedCornerShape(Radius.field))
            .padding(horizontal = 15.dp, vertical = 13.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val style = Type.strong.copy(fontSize = Type.subheading.fontSize)
        Text(if (current.running) "Timer running" else "Timer finished", Modifier.padding(end = 10.dp), color = palette.accent)
        if (current.running) Elapsed(app, current.start, style, palette.accent)
        else if (end != null) Clock(elapsed(end - current.start), duration(end - current.start), style, palette.accent)
    }
}

/** What was done, in the order of the web form. */
@Composable
private fun CareFields(app: AppModel, state: State, form: EntryForm) {
    val draft = form.draft
    val enabled = !form.busy
    val pump = draft.kind == Kind.pump
    if (draft.kind == Kind.feed) {
        Choices(
            "Feeding method", methods, draft.method, { it?.let { form.draft = draft.withMethod(it) } }, tag = { choice(it?.name) },
            enabled = enabled,
        )
        FeedSchedule(app, state, form)
    }
    if (draft.nursing || pump) Choices(
        "Side", sides, draft.side, { form.draft = draft.copy(side = it) }, tag = { choice(it?.name) }, enabled = enabled,
    )
    if (draft.timed) Choices(
        "Timing", if (pump) pumpTimings else timings, draft.mode, { form.draft = draft.copy(mode = it) }, enabled = enabled,
    )
    if (draft.bottle) SelectInput(
        "Milk", milks, draft.milk, { form.draft = draft.copy(milk = it) }, enabled = enabled,
        // A newer server may know more kinds of milk than this list.
        placeholder = draft.milk?.let { capitalize(it.name) } ?: "Not recorded",
    )
    if (pump || draft.bottle) NumberInput(
        "Amount (${volumeUnit(draft.units)})" + if (pump && draft.mode != TimingMode.amount) " · Optional" else "",
        form.amount, Modifier.testTag("field-amount"), enabled = enabled,
    )
    if (draft.solids) ShortText("Food and amount", form.food, enabled, placeholder = "Avocado, 2 teaspoons")
    if (draft.kind == Kind.diaper) {
        Choices(
            "Diaper type", diapers, draft.diaper, { form.draft = draft.copy(diaper = it) }, tag = { choice(it?.name) }, enabled = enabled,
        )
        if (draft.showColor) ShortText("Stool color · Optional", form.color, enabled)
    }
    if (draft.kind == Kind.growth) GrowthFields(form, draft.units, enabled)
    if (draft.kind == Kind.temperature) NumberInput("Temperature (${temperatureUnit(draft.units)})", form.temp, enabled = enabled)
    draft.kind.titleLabel?.let { ShortText(it, form.title, enabled, Modifier.testTag("field-title")) }
    if (draft.kind == Kind.vaccine || draft.kind == Kind.medicine) ShortText("Dose · Optional", form.dose, enabled)
}

private fun choice(value: String?) = "choice-$value"

private val Kind.titleLabel
    get() = when (this) {
        Kind.note -> "Title"
        Kind.milestone -> "Milestone"
        Kind.visit -> "Visit or doctor"
        Kind.vaccine -> "Vaccine name"
        Kind.medicine -> "Medicine name"
        else -> null
    }

@Composable
private fun ShortText(label: String, state: TextFieldState, enabled: Boolean, modifier: Modifier = Modifier, placeholder: String = "") =
    TextInput(label, state, modifier, placeholder, maxLength = EntryLimits.maxText, enabled = enabled, keyboardOptions = sentences)

@Composable
private fun GrowthFields(form: EntryForm, units: Units, enabled: Boolean) {
    if (units == Units.us) EvenGrid(columns = 2, gap = 9.dp, rowGap = Spacing.stack) {
        NumberInput("Weight (lb)", form.lb, enabled = enabled)
        NumberInput("Plus ounces", form.oz, enabled = enabled)
    } else NumberInput("Weight (kg)", form.kg, enabled = enabled)
    EvenGrid(columns = 2, gap = 9.dp, rowGap = Spacing.stack) {
        NumberInput("Length (${lengthUnit(units)})", form.length, enabled = enabled)
        NumberInput("Head circumference (${lengthUnit(units)})", form.head, enabled = enabled)
    }
}

@Composable
private fun TimeFields(app: AppModel, form: EntryForm) {
    val draft = form.draft
    // Only a visit or a vaccine can be planned ahead.
    val today = Instant.ofEpochMilli(app.minute).atZone(LocalFormats.current.zone).toLocalDate()
    val enabled = !form.busy
    val hasStart = draft.timed && draft.mode != TimingMode.amount
    DateTimeInput(
        if (hasStart) "Start" else "Date and time", draft.start, { form.draft = draft.withStart(it) },
        max = today.takeIf { draft.kind !in plannedKinds }, enabled = enabled, name = if (hasStart) "Start" else "",
    )
    if (draft.manual) DateTimeInput("End", draft.end, { form.draft = draft.copy(end = it) }, max = today, enabled = enabled)
    if (draft.showOptionalEnd) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DateTimeInput(
            "End time · Optional", draft.optionalEnd, { form.draft = draft.copy(optionalEnd = it) }, max = today,
            onClear = { form.draft = draft.copy(optionalEnd = null) }, enabled = enabled, name = "End",
        )
        if (draft.newborn && draft.countFrom == CountFrom.end) {
            Text("Leave blank to count from the logged time.", style = Type.small, color = palette.muted)
        }
    }
}

@Composable
private fun FormActions(form: EntryForm) {
    val draft = form.draft
    val running = draft.timer && form.previous?.running == true
    val enabled = !form.busy && !form.preparing
    FormError(form)
    if (running) PrimaryButton(
        "Stop & save", { form.save(stop = true) }, Modifier.testTag("entry-stop").fillMaxWidth().heightIn(min = 49.dp),
        icon = R.drawable.ic_square, enabled = enabled,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        if (form.previous != null) IconAction(
            R.drawable.ic_trash_2, "Delete entry", { form.deleting = true }, Modifier.testTag("entry-delete"), palette.danger, !form.busy,
        )
        val label = saveLabel(form, draft)
        val icon = if (draft.timer && !running) R.drawable.ic_play else R.drawable.ic_check
        val modifier = Modifier.testTag("entry-save").weight(1f).heightIn(min = 49.dp)
        if (running) SecondaryButton(label, { form.save() }, modifier, icon, enabled = enabled)
        else PrimaryButton(label, { form.save() }, modifier, icon, enabled = enabled)
    }
}

/**
 * A new banner for every failed attempt, because TalkBack stays silent about one that didn't change. It leaves
 * the focus in the field that may need a correction, and only scrolls into view on a short window.
 */
@Composable
private fun FormError(form: EntryForm) {
    if (form.error.isNotEmpty()) key(form.attempt) {
        val view = remember { BringIntoViewRequester() }
        ErrorBanner(form.error, Modifier.testTag("form-error").bringIntoViewRequester(view))
        LaunchedEffect(Unit) { view.bringIntoView() }
    }
    if (form.needsSettings) {
        val context = LocalContext.current
        SecondaryButton("Open Settings", context::openAppSettings, Modifier.fillMaxWidth().heightIn(min = 49.dp))
    }
}

private fun saveLabel(form: EntryForm, draft: EntryDraft) = when {
    form.busy -> "Saving…"
    draft.timer && form.previous?.running != true -> "Start timer"
    form.previous != null -> "Save changes"
    else -> "Save " + draft.kind.label.lowercase()
}

@Composable
private fun ConfirmDelete(form: EntryForm) {
    FormError(form)
    Text("Delete this entry for everyone? This can’t be undone.", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    EvenGrid(columns = 2, gap = 9.dp) {
        SecondaryButton("Keep entry", { form.deleting = false }, Modifier.heightIn(min = 49.dp), enabled = !form.busy)
        DangerButton(
            "Delete entry", { form.delete() }, Modifier.testTag("entry-delete-confirm").heightIn(min = 49.dp), enabled = !form.busy,
        )
    }
}
