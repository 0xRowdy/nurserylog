package dev.nurserylog.app.ui.components

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimeInputDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.core.capitalize
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** A date behind a Material date picker. Pass [onClear] when an empty date is allowed. */
@Composable
fun DateInput(
    label: String, value: LocalDate?, onChange: (LocalDate) -> Unit, modifier: Modifier = Modifier,
    placeholder: String = "Choose a date", showLabel: Boolean = true, min: LocalDate? = null, max: LocalDate? = null,
    onClear: (() -> Unit)? = null, enabled: Boolean = true,
) {
    val formats = LocalFormats.current
    var open by rememberSaveable { mutableStateOf(false) }
    PickerField(
        label, value?.let { formats.fullDate(it.atStartOfDay(formats.zone).toInstant().toEpochMilli()) } ?: placeholder,
        { open = true }, modifier, showLabel, trailingIcon = R.drawable.ic_calendar_days, enabled = enabled, muted = value == null,
        unbreakable = true,
    )
    if (open) DateDialog(value, min, max, onClear, close = { open = false }, onChange)
}

/**
 * A date and a time side by side, each behind its own Material picker. [value] is in epoch milliseconds
 * and keeps its seconds until the time is changed. With [onClear] it may be empty. [name] says what the
 * two parts belong to, as in "Start date". Leave it empty for a plain "Date" and "Time".
 */
@Composable
fun DateTimeInput(
    label: String, value: Long?, onChange: (Long) -> Unit, modifier: Modifier = Modifier,
    min: LocalDate? = null, max: LocalDate? = null, onClear: (() -> Unit)? = null, enabled: Boolean = true, name: String = label,
) {
    fun part(text: String) = capitalize("$name $text".trim())
    val formats = LocalFormats.current
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    Labelled(label, modifier, enabled) {
        if (value == null) {
            PickerField(
                label, "Add a time", { onChange(System.currentTimeMillis()) }, showLabel = false,
                trailingIcon = R.drawable.ic_plus, enabled = enabled, muted = true,
            )
            return@Labelled
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.inset), verticalAlignment = Alignment.CenterVertically) {
            EvenGrid(columns = 2, gap = 9.dp, modifier = Modifier.weight(1f)) {
                PickerField(
                    part("date"), formats.fullDate(value), { dialog = "date" }, showLabel = false,
                    trailingIcon = R.drawable.ic_calendar_days, enabled = enabled, unbreakable = true,
                )
                PickerField(
                    part("time"), formats.time(value), { dialog = "time" }, showLabel = false,
                    trailingIcon = R.drawable.ic_alarm_clock, enabled = enabled, unbreakable = true,
                )
            }
            onClear?.let { IconAction(R.drawable.ic_x, "Clear ${part("time").lowercase()}", it, enabled = enabled) }
        }
        val local = Instant.ofEpochMilli(value).atZone(formats.zone)
        when (dialog) {
            "date" -> DateDialog(local.toLocalDate(), min, max, onClear = null, close = { dialog = null }) {
                onChange(local.with(it).toInstant().toEpochMilli())
            }
            "time" -> TimeDialog(part("time"), local.toLocalTime(), close = { dialog = null }) {
                // Confirming the same minute isn't a change, whatever its seconds.
                if (it.hour != local.hour || it.minute != local.minute) onChange(local.with(it).toInstant().toEpochMilli())
            }
        }
    }
}

@Composable
private fun DateDialog(
    value: LocalDate?, min: LocalDate?, max: LocalDate?, onClear: (() -> Unit)?, close: () -> Unit, onChange: (LocalDate) -> Unit,
) {
    // The Material picker works in UTC days.
    fun LocalDate.utc() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val years = (min?.year ?: 1900)..(max?.year ?: 2100)
    val locale = LocalConfiguration.current.locales[0]
    // Another phone's clock can be ahead. What it stored can still be chosen.
    val latest = max?.let { maxOf(it, value ?: it) }
    val state = retain(value, min, latest, locale) {
        DatePickerState(
            locale,
            initialSelectedDateMillis = value?.utc(),
            initialDisplayedMonthMillis = (value ?: max ?: LocalDate.now()).utc(),
            yearRange = years,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) =
                    (min == null || utcTimeMillis >= min.utc()) && (latest == null || utcTimeMillis <= latest.utc())
                override fun isSelectableYear(year: Int) = year in years
            },
        )
    }
    DatePickerDialog(
        onDismissRequest = close,
        confirmButton = {
            DialogAction("Set date", {
                state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                close()
            }, enabled = state.selectedDateMillis != null)
        },
        dismissButton = {
            // The slot stacks its children, so two buttons need a row of their own.
            Row {
                if (onClear != null && value != null) DialogAction("Clear", { onClear(); close() })
                DialogAction("Cancel", close)
            }
        },
    ) {
        Unsaved {
            val scroll = Modifier.verticalScroll(rememberScrollState())
            // On its side a phone shows two weeks below the heading and four without it. The calendar marks the date too.
            val short = LocalWindowInfo.current.containerDpSize.height < 480.dp
            if (short && state.displayMode == DisplayMode.Picker) {
                DatePicker(state, scroll, title = null, headline = null, showModeToggle = false)
            } else DatePicker(state, scroll)
        }
    }
}

@Composable
private fun TimeDialog(title: String, value: LocalTime, close: () -> Unit, onChange: (LocalTime) -> Unit) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val state = retain(value, is24Hour) { TimePickerState(value.hour, value.minute, is24Hour) }
    // The clock face needs room. Typing always fits.
    val window = LocalWindowInfo.current.containerDpSize
    val roomy = window.width >= 360.dp && window.height >= 560.dp && LocalDensity.current.fontScale < 1.5f
    var typing by rememberSaveable { mutableStateOf(false) }
    val clock = roomy && !typing
    TimePickerDialog(
        onDismissRequest = close,
        title = { Text(title, style = Type.label) },
        // The keyboard can leave less room than the dialog needs, buttons included.
        modifier = if (clock) Modifier else Modifier.verticalScroll(rememberScrollState()),
        modeToggleButton = {
            if (roomy) TimePickerDialogDefaults.DisplayModeToggle(
                { typing = !typing }, if (clock) TimePickerDisplayMode.Picker else TimePickerDisplayMode.Input,
            )
        },
        dismissButton = { DialogAction("Cancel", close) },
        confirmButton = { DialogAction("Set time", { onChange(LocalTime.of(state.hour, state.minute)); close() }) },
    ) { Unsaved { if (clock) ClockFace(state) else TypedTime(state) } }
}

@Composable
private fun ClockFace(state: TimePickerState) = TimePicker(
    state,
    colors = TimePickerDefaults.colors(
        timeSelectorSelectedContainerColor = palette.accent, timeSelectorSelectedContentColor = palette.onAccent,
        periodSelectorSelectedContainerColor = palette.accent, periodSelectorSelectedContentColor = palette.onAccent,
    ),
)

/** The number being typed looks like a focused field. */
@Composable
private fun TypedTime(state: TimePickerState) = TimeInput(
    state,
    colors = TimeInputDefaults.colors(
        periodSelectorSelectedContainerColor = palette.accent, periodSelectorSelectedContentColor = palette.onAccent,
        timeTextFieldColors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.ink, unfocusedTextColor = palette.ink, cursorColor = palette.accent,
            focusedContainerColor = palette.paper, unfocusedContainerColor = palette.soft,
            focusedBorderColor = palette.focus, unfocusedBorderColor = Color.Transparent,
        ),
    ),
)

/** Android may write saved instance state to disk. The pickers' own copies of a birth date or a time stay out of it. */
@Composable
private fun Unsaved(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalSaveableStateRegistry provides null, content = content)
