package dev.nurserylog.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.core.Baby
import dev.nurserylog.core.Units
import dev.nurserylog.core.UserError
import java.time.LocalDate
import java.time.format.DateTimeParseException

private val units = listOf(Units.us to "US · oz, lb, °F", Units.metric to "Metric · ml, kg, °C")
private val earliestBirth = LocalDate.of(1900, 1, 1)

/** The baby's profile while it is being filled in. Keep it in `retain { }`, which never reaches storage. */
@Stable
class BabyForm(baby: Baby? = null) {
    val name = TextFieldState(baby?.name.orEmpty())
    var birthDate by mutableStateOf(
        try {
            baby?.let { LocalDate.parse(it.birthDate) }
        } catch (_: DateTimeParseException) {
            null
        },
    )
    var units by mutableStateOf(baby?.units ?: Units.us)

    /** Throws a [UserError] that says what is missing. */
    fun toBaby(): Baby {
        val name = name.text.trim().toString().ifEmpty { throw UserError("Enter a baby name.") }
        return Baby(name, birthDate?.toString() ?: throw UserError("Enter a valid birth date."), units)
    }
}

/** Name, birth date and units, for setting up a family and for editing the profile. */
@Composable
fun BabyFields(form: BabyForm, enabled: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.stack)) {
        TextInput(
            "Baby’s name", form.name, Modifier.testTag("field-baby"), "A nickname works, too", maxLength = 60, enabled = enabled,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
        )
        EvenGrid(columns = 2, gap = 9.dp, rowGap = Spacing.stack) {
            DateInput(
                "Birth date", form.birthDate, { form.birthDate = it }, Modifier.testTag("field-birth"),
                min = earliestBirth, max = LocalDate.now(LocalFormats.current.zone), enabled = enabled,
            )
            SelectInput("Family units", units, form.units, { form.units = it }, enabled = enabled)
        }
    }
}
