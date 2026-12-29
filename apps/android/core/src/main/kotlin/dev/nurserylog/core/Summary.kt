package dev.nurserylog.core

fun capitalize(s: String) = s.replaceFirstChar { it.uppercaseChar() }

data class Summary(val title: String, val detail: String)

internal fun join(vararg items: String?) = items.filterNot { it.isNullOrEmpty() }.joinToString(" · ")

fun summary(e: Entry, units: Units): Summary {
    val span = e.end?.let { duration(it - e.start) }
    val side = when (e.side) {
        null -> null
        Side.both -> "Both sides"
        else -> capitalize(e.side.name)
    }
    val amount = e.amountMl?.let { volume(it, units) }
    val milk = if (e.milk == Milk.breast) "Breast milk" else e.milk?.let { capitalize(it.name) }
    return when (e.kind) {
        Kind.feed -> when (e.method) {
            FeedMethod.nursing -> Summary("Nursing", join(side, span))
            FeedMethod.solids -> Summary("Solids", join(e.food, span))
            FeedMethod.bottle, null -> Summary("Bottle", join(amount, milk, span))
            else -> Summary(capitalize(e.method.name), join(side, e.food, amount, milk, span))
        }
        Kind.diaper -> Summary("Diaper", join(if (e.diaper == DiaperType.both) "Wet & dirty" else e.diaper?.let { capitalize(it.name) }, e.color))
        Kind.pump -> Summary("Pumping", join(amount, span, side))
        Kind.growth -> Summary("Growth", join(
            e.weightG?.let { weight(it, units) },
            e.lengthCm?.let { length(it, units) },
            e.headCm?.let { "Head " + length(it, units) },
        ))
        Kind.temperature -> Summary("Temperature", e.tempC?.let { temperature(it, units) }.orEmpty())
        Kind.sleep, Kind.tummy -> Summary(e.kind.label, span.orEmpty())
        Kind.medicine, Kind.vaccine -> Summary(e.kind.label, join(e.title, e.dose))
        Kind.milestone, Kind.visit, Kind.note -> Summary(e.kind.label, e.title.orEmpty())
    }
}

fun since(t: Long, now: Long): String {
    val minutes = Math.floorDiv(now - t, minuteMs)
    if (minutes < 1) return "Just now"
    if (minutes >= 1440) return "${minutes / 1440}d ago"
    return duration(now - t) + " ago"
}
