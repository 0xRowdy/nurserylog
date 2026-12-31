package dev.nurserylog.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import kotlin.math.floor

const val mlPerOz = 29.5735295625
const val gramsPerOz = 28.349523125
private const val cmPerIn = 2.54

internal const val minuteMs = 60_000L

/** JavaScript's `Number(n.toFixed(places))`: rounds the exact binary value, halves away from zero. */
fun round(n: Double, places: Int = 1): Double = BigDecimal(n).setScale(places, RoundingMode.HALF_UP).toDouble()

/** A number as JavaScript prints it: no trailing zeros and no exponent. */
fun numberText(n: Double): String = BigDecimal(n.toString()).stripTrailingZeros().toPlainString()

fun plural(n: Int, unit: String) = "$n $unit${if (n == 1) "" else "s"}"

fun volumeUnit(units: Units) = if (units == Units.us) "fl oz" else "ml"
fun weightUnit(units: Units) = if (units == Units.us) "lb" else "kg"
fun lengthUnit(units: Units) = if (units == Units.us) "in" else "cm"
fun temperatureUnit(units: Units) = if (units == Units.us) "°F" else "°C"

/** Pass null [places] for the unrounded value a chart needs. */
fun volumeToDisplay(ml: Double, units: Units, places: Int? = 2): Double {
    val value = ml / (if (units == Units.us) mlPerOz else 1.0)
    return if (places == null) value else round(value, places)
}

/** A value the caregiver did not change keeps its stored precision. The other `FromDisplay` functions do the same. */
fun volumeFromDisplay(value: Double, units: Units, previousMl: Double? = null): Double {
    if (previousMl != null && value == volumeToDisplay(previousMl, units)) return previousMl
    return round(value * (if (units == Units.us) mlPerOz else 1.0), 3)
}

fun weightToChart(g: Double, units: Units) = g / (if (units == Units.us) gramsPerOz * 16 else 1000.0)

/** Pounds and ounces, or kilograms, depending on the units. */
data class WeightForm(val lb: Double? = null, val oz: Double? = null, val kg: Double? = null)

fun weightToForm(g: Double, units: Units): WeightForm {
    if (units != Units.us) return WeightForm(kg = g / 1000)
    val imperialOz = round(g / gramsPerOz, 2)
    return WeightForm(lb = floor(imperialOz / 16), oz = round(imperialOz % 16, 2))
}

fun weightFromForm(input: WeightForm, units: Units, previousG: Double? = null): Double? {
    if (units == Units.us) {
        if (input.lb == null && input.oz == null) return null
        val shown = WeightForm(input.lb ?: 0.0, input.oz ?: 0.0)
        // Added up, pounds and ounces can miss the stored weight by a rounding error.
        if (previousG != null && shown == weightToForm(previousG, units)) return previousG
        return round((shown.lb!! * 16 + shown.oz!!) * gramsPerOz, 2)
    }
    if (input.kg == null) return null
    if (previousG != null && input.kg == previousG / 1000) return previousG
    return round(input.kg * 1000, 2)
}

fun lengthToDisplay(cm: Double, units: Units, places: Int? = 2): Double {
    val value = cm / (if (units == Units.us) cmPerIn else 1.0)
    return if (places == null) value else round(value, places)
}

fun lengthFromDisplay(value: Double, units: Units, previousCm: Double? = null): Double {
    if (previousCm != null && value == lengthToDisplay(previousCm, units)) return previousCm
    return round(value * (if (units == Units.us) cmPerIn else 1.0), 3)
}

fun temperatureToDisplay(c: Double, units: Units) = round(if (units == Units.us) c * 1.8 + 32 else c, 2)

fun temperatureFromDisplay(value: Double, units: Units, previousC: Double? = null): Double {
    if (previousC != null && value == temperatureToDisplay(previousC, units)) return previousC
    return round(if (units == Units.us) (value - 32) / 1.8 else value, 3)
}

fun weight(g: Double, units: Units): String {
    if (units != Units.us) return numberText(round(g / 1000, 3)) + " kg"
    val oz = round(g / gramsPerOz)
    return "${floor(oz / 16).toInt()} lb ${numberText(round(oz % 16))} oz"
}

fun volume(ml: Double, units: Units) =
    if (units == Units.us) numberText(round(ml / mlPerOz, 2)) + " fl oz" else numberText(round(ml)) + " ml"

fun length(cm: Double, units: Units) =
    if (units == Units.us) numberText(round(cm / cmPerIn, 2)) + " in" else numberText(round(cm, 2)) + " cm"

fun temperature(c: Double, units: Units) =
    if (units == Units.us) numberText(round(c * 1.8 + 32)) + " °F" else numberText(round(c)) + " °C"

fun duration(ms: Long): String {
    if (ms < minuteMs) return if (ms > 0) "<1m" else "0m"
    val minutes = ms / minuteMs
    return listOfNotNull(
        "${minutes / 60}h".takeIf { minutes >= 60 },
        "${minutes % 60}m".takeIf { minutes % 60 > 0 },
    ).joinToString(" ")
}

fun reminderInterval(minutes: Int): String {
    if (minutes == 0) return "Off"
    return listOfNotNull(
        "${minutes / 60} hr".takeIf { minutes >= 60 },
        "${minutes % 60} min".takeIf { minutes % 60 > 0 },
    ).joinToString(" ")
}

fun elapsed(ms: Long): String {
    val seconds = maxOf(0, ms / 1000)
    return listOf(seconds / 3600, seconds / 60 % 60, seconds % 60).joinToString(":") { it.toString().padStart(2, '0') }
}

/**
 * Localized dates and times. The app supplies the functions, because only the platform knows the
 * locale's patterns and the 24-hour setting, and `java.time` cannot read every pattern Android returns.
 */
class DateFormats(
    val zone: ZoneId,
    val time: (Long) -> String,
    val shortDate: (Long) -> String,
    val fullDate: (Long) -> String,
)

/** Null when the text is not a real date written as YYYY-MM-DD. */
internal fun parseDate(text: String): LocalDate? = try {
    LocalDate.parse(text)
} catch (_: DateTimeParseException) {
    null
}

internal fun localDate(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

/** The local date as YYYY-MM-DD. */
fun dateKey(ms: Long, zone: ZoneId): String = localDate(ms, zone).toString()

/** Empty when [birth] is not a date. */
fun age(birth: String, now: Long, zone: ZoneId): String {
    val b = parseDate(birth) ?: return ""
    val d = localDate(now, zone)
    val days = ChronoUnit.DAYS.between(b, d).toInt()
    if (days < 1) return "Born today"
    if (days < 14) return plural(days, "day") + " old"
    if (days < 84) return plural(days / 7, "week") + " old"
    val months = (d.year - b.year) * 12 + d.monthValue - b.monthValue - (if (d.dayOfMonth < b.dayOfMonth) 1 else 0)
    return plural(months, "month") + " old"
}
