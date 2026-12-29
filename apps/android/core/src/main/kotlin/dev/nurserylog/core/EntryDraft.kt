package dev.nurserylog.core

import java.time.Instant
import java.util.UUID

enum class TimingMode { timer, manual, amount }

/**
 * The entry form. Create it with [of] when the form opens, change it with [copy], [withMethod] and
 * [withStart], and submit [toInput]. After a failed save, submit the same draft again: the server
 * recognizes the repeated entry by its unchanged id and fields.
 *
 * Editing keeps every stored value the person does not change. A choice that was never recorded is
 * null, and one that a newer server added keeps its name.
 *
 * Numbers are kept as typed. Times are epoch milliseconds from a picker with minute precision.
 */
data class EntryDraft(
    val id: String,
    val kind: Kind,
    /** The entry being edited, as it was when the form opened. Its version guards the save. */
    val previous: Entry?,
    val units: Units,
    /** The family's newborn mode when the form opened. */
    val family: NewbornMode,
    /** The stored start, or when the form opened. */
    val opened: Long,
    val end: Long,
    val mode: TimingMode,
    /** End of a feed that has no timer. */
    val optionalEnd: Long?,
    val method: FeedMethod?,
    val side: Side?,
    val diaper: DiaperType?,
    val milk: Milk?,
    /** Set only when the person moves the newborn mode switch. */
    val newbornChoice: Boolean? = null,
    val countFrom: CountFrom,
    /** Minutes until the next feed, picked or typed. */
    val interval: String,
    val amount: String = "",
    val food: String = "",
    val color: String = "",
    val lb: String = "",
    val oz: String = "",
    val kg: String = "",
    val length: String = "",
    val head: String = "",
    val temp: String = "",
    val title: String = "",
    val dose: String = "",
    val note: String = "",
    val photo: PhotoEdit = PhotoEdit.Keep,
    // What was picked. A new timer starts now, so its start is kept apart from that of care that is over.
    private val timerStart: Long? = null,
    private val pastStart: Long? = null,
) {
    val newborn: Boolean get() = newbornChoice ?: family.enabled

    /** The schedule on the form. Null until the interval is a whole number of minutes from 1 to 1440. */
    val timing: FeedTiming? get() = wholeNumber(interval)?.takeIf { it in intervals }?.let { FeedTiming(countFrom, it) }

    val nursing: Boolean get() = kind == Kind.feed && method == FeedMethod.nursing
    val bottle: Boolean get() = kind == Kind.feed && method == FeedMethod.bottle
    val solids: Boolean get() = kind == Kind.feed && method == FeedMethod.solids

    /** The form offers a timer. A feed whose timer is already running keeps it, whatever the method. */
    val timed: Boolean
        get() = nursing || kind == Kind.pump || kind == Kind.sleep || kind == Kind.tummy || previous?.running == true
    val timer: Boolean get() = timed && mode == TimingMode.timer
    val manual: Boolean get() = timed && mode == TimingMode.manual
    val showOptionalEnd: Boolean
        get() = kind == Kind.feed && !timed &&
            ((newborn && countFrom == CountFrom.end) || previous?.end != null || optionalEnd != null)

    /** A color stored with any other type shows, and stays, until the type changes. */
    val showColor: Boolean
        get() = kind == Kind.diaper && (diaper == DiaperType.both || diaper == DiaperType.dirty ||
            (previous?.color != null && diaper == previous.diaper))
    val showPhoto: Boolean get() = kind == Kind.milestone || kind == Kind.note || previous?.hasPhoto == true
    val hasPhoto: Boolean
        get() = when (photo) {
            PhotoEdit.Keep -> previous?.hasPhoto == true
            PhotoEdit.Remove -> false
            is PhotoEdit.Replace -> true
        }

    private val startsNow: Boolean get() = previous == null && timer

    val start: Long
        get() = pastStart.takeIf { !startsNow } ?: timerStart ?: when {
            previous != null || mode != TimingMode.manual -> opened
            else -> wholeMinute(opened - (if (kind == Kind.sleep) 60 else 10) * minuteMs)
        }

    fun withStart(picked: Long): EntryDraft {
        val usual = if (startsNow) copy(timerStart = null) else copy(pastStart = null)
        return when {
            wholeMinute(picked) == wholeMinute(usual.start) -> usual
            startsNow -> copy(timerStart = picked)
            else -> copy(pastStart = picked)
        }
    }

    /** Moved back, the switch is no choice, and the feed follows the family again. */
    fun withNewborn(on: Boolean): EntryDraft = copy(newbornChoice = on.takeIf { it != family.enabled })

    /** The start to save, with the stored seconds unless another minute was picked. */
    val startTime: Long get() = keepSeconds(start, opened)
    private val endTime
        get() = when {
            manual -> end
            showOptionalEnd -> optionalEnd
            else -> null
        }?.let { keepSeconds(it, previous?.end) }

    /** When the next feed is due under this draft. Null until a feed counted from its end has ended. */
    val nextFeedDue: Long? get() = timing?.let { nextFeedAt(it, CareSnapshot(startTime, endTime, timer)) }

    /** True when a later feed already sets the countdown. */
    fun isEarlierFeed(entries: List<Entry>): Boolean = isEarlierFeed(entries, id, startTime)

    /** The end moves along between the timing of a nursing feed and the optional end of the others. */
    fun withMethod(next: FeedMethod): EntryDraft {
        val changed = copy(method = next)
        return when {
            changed.timed == timed -> changed
            !changed.timed -> changed.copy(optionalEnd = endTime)
            // The start on the form belongs to this end.
            optionalEnd != null -> changed.copy(
                mode = TimingMode.manual, end = optionalEnd, pastStart = if (previous != null || mode == TimingMode.manual) pastStart else start,
            )
            else -> changed.copy(mode = TimingMode.timer)
        }
    }

    /** The form says the same, whatever was tried out in between. */
    fun saysTheSameAs(other: EntryDraft): Boolean = start == other.start && visible() == other.visible()

    // Only one of the two ends shows. The other follows it when the method changes.
    private fun visible(): EntryDraft {
        return if (timed) copy(end = wholeMinute(end), optionalEnd = null)
        else copy(mode = TimingMode.timer, end = 0, optionalEnd = optionalEnd?.let(::wholeMinute))
    }

    /** [stop] ends a running timer now. Throws [UserError] with what to correct. */
    fun toInput(now: Long, stop: Boolean = false): LogEntryInput {
        val running = timer && !stop
        val end = endTime ?: if (timer && stop) now else null
        checkTimes(now, running, end)
        if (photo is PhotoEdit.Replace && photo.jpeg.size > EntryLimits.maxPhotoBytes) throw UserError("Photos must be under 3 MB.")
        val stored = previous?.toInput() ?: LogEntryInput(id, kind, startTime)
        val base = stored.copy(
            start = startTime, end = end, running = running,
            note = text(note, previous?.note, "note", EntryLimits.maxNote), photo = photo,
        )
        // How the numbers looked before the person typed anything.
        val shown = previous?.let { of(units, family, kind, now, it) }
        return when (kind) {
            Kind.feed -> feedInput(base, shown)
            Kind.pump -> base.copy(side = side, amountMl = amountMl(shown, "the pumped amount", required = mode == TimingMode.amount))
            Kind.sleep, Kind.tummy -> base
            Kind.diaper -> base.copy(
                diaper = diaper ?: throw UserError("Choose a diaper type."),
                color = if (showColor) text(color, previous?.color, "color") else null,
            )
            Kind.growth -> growthInput(base, shown)
            Kind.temperature -> base.copy(tempC = tempC(shown))
            Kind.medicine, Kind.vaccine -> base.copy(
                title = text(title, previous?.title, "title") ?: throw UserError("Enter a name."),
                dose = text(dose, previous?.dose, "dose"),
            )
            Kind.milestone, Kind.visit, Kind.note -> {
                val title = text(title, previous?.title, "title")
                if (title == null && base.note == null && !hasPhoto) throw UserError("Add a title, note, or photo.")
                base.copy(title = title)
            }
        }
    }

    /** Only a changed time can be too late, because this phone's clock may be behind the one that stored it. */
    private fun checkTimes(now: Long, running: Boolean, end: Long?) {
        val latest = now + EntryLimits.plannedThresholdMs
        if (startTime != previous?.start) {
            if (startTime > latest && kind !in plannedKinds) throw UserError("Choose a time that has already passed.")
            if (startTime <= earliestStart || startTime > latestPlan) throw UserError("Check the date and time.")
        }
        if (end != null && (end <= startTime || (end > latest && end != previous?.end))) {
            throw UserError("End time must be after the start and no later than now.")
        }
        if (running || end != null) return
        if (nursing) throw UserError("Enter a nursing duration or start the timer.")
        if (kind == Kind.sleep || kind == Kind.tummy) throw UserError("Enter a duration or start the timer.")
    }

    private fun feedInput(base: LogEntryInput, shown: EntryDraft?): LogEntryInput {
        // An untouched schedule is left out, so the server applies the family's current one instead of the one this form shows.
        val scheduled = newborn &&
            (newbornChoice == true || countFrom != (shown?.countFrom ?: family.from) || interval != (shown?.interval ?: "${family.minutes}"))
        // Another method has other details. The ones that stay belong to the same method.
        val feed = if (method == previous?.method) base else base.copy(side = null, milk = null, amountMl = null, food = null)
        val timed = feed.copy(
            method = method ?: throw UserError("Choose a feeding method."),
            newbornEnabled = newbornChoice,
            nextFeed = if (scheduled) checkedTiming() else previous?.nextFeed,
        )
        return when {
            nursing -> timed.copy(side = side ?: throw UserError("Choose a side."))
            bottle -> timed.copy(milk = milk, amountMl = amountMl(shown, "the bottle amount", required = true))
            solids -> timed.copy(food = text(food, previous?.food, "a food") ?: throw UserError("Enter a food."))
            else -> timed
        }
    }

    private fun checkedTiming(): FeedTiming {
        if (wholeNumber(interval) == null) throw UserError("Choose a whole number of minutes for the next feed.")
        return timing ?: throw UserError("Check the time until the next feed (1–${EntryLimits.maxFeedIntervalMinutes} minutes).")
    }

    private fun amountMl(shown: EntryDraft?, label: String, required: Boolean): Double? {
        val stored = previous?.amountMl
        if (stored != null && amount == shown?.amount) return stored
        val typed = number(amount, label)
        if (required && (typed == null || typed == 0.0)) throw UserError("Enter the amount of milk.")
        if (typed != null && typed < 0.001) throw UserError("Check $label.")
        return typed?.let { inRange(volumeFromDisplay(it, units, stored), label, 5000.0) }
    }

    private fun tempC(shown: EntryDraft?): Double {
        val stored = previous?.tempC
        if (stored != null && temp == shown?.temp) return stored
        val typed = number(temp, "the temperature") ?: throw UserError("Check the temperature.")
        return inRange(temperatureFromDisplay(typed, units, stored), "the temperature", 55.0, above = 10.0)
    }

    private fun growthInput(base: LogEntryInput, shown: EntryDraft?): LogEntryInput {
        fun size(typed: String, before: String?, stored: Double?, label: String): Double? =
            if (stored != null && typed == before) stored
            else number(typed, label)?.let { lengthFromDisplay(it, units, stored) }

        val storedG = previous?.weightG
        val weightG = if (storedG != null && lb == shown?.lb && oz == shown.oz && kg == shown.kg) storedG else {
            val ounces = number(oz, "the weight")
            if (ounces != null && ounces > 15.999) throw UserError("Check the weight.")
            weightFromForm(WeightForm(number(lb, "the weight"), ounces, number(kg, "the weight")), units, storedG)
        }
        val lengthCm = size(length, shown?.length, previous?.lengthCm, "the length")
        val headCm = size(head, shown?.head, previous?.headCm, "the head size")
        if (listOfNotNull(weightG, lengthCm, headCm).all { it == 0.0 }) throw UserError("Add at least one measurement.")
        return base.copy(
            weightG = weightG?.let { inRange(it, "the weight", 250_000.0) },
            lengthCm = lengthCm?.let { inRange(it, "the length", 300.0) },
            headCm = headCm?.let { inRange(it, "the head size", 150.0) },
        )
    }

    companion object {
        private val earliestStart = Instant.parse("1900-01-01T00:00:00Z").toEpochMilli()
        private val latestPlan = Instant.parse("2100-01-01T00:00:00Z").toEpochMilli()
        private val intervals = 1..EntryLimits.maxFeedIntervalMinutes
        private val whole = Regex("[0-9]{1,9}")
        private val decimal = Regex("[0-9]{1,9}(?:\\.[0-9]*)?|\\.[0-9]+")

        /** [entry] is the one to edit. Leave it out to log a new one, which starts with the usual choices. */
        fun of(state: State, kind: Kind, now: Long, entry: Entry? = null): EntryDraft =
            of(state.baby.units, state.newborn, kind, now, entry)

        private fun of(units: Units, family: NewbornMode, kind: Kind, now: Long, entry: Entry?): EntryDraft {
            val timing = entry?.nextFeed ?: feedTiming(family)
            val form = EntryDraft(
                id = entry?.id ?: UUID.randomUUID().toString(),
                kind = kind,
                previous = entry,
                units = units,
                family = family,
                opened = entry?.start ?: now,
                end = entry?.end ?: wholeMinute(now),
                mode = when {
                    entry == null || entry.running -> TimingMode.timer
                    entry.end != null -> TimingMode.manual
                    else -> TimingMode.amount
                },
                optionalEnd = entry?.end.takeIf { kind == Kind.feed },
                method = FeedMethod.nursing,
                side = if (kind == Kind.pump) Side.both else Side.left,
                diaper = DiaperType.wet,
                milk = Milk.breast,
                countFrom = timing.from,
                interval = timing.minutes.toString(),
            )
            if (entry == null) return form
            val weight = entry.weightG?.let { weightToForm(it, units) }
            return form.copy(
                method = entry.method,
                side = entry.side,
                diaper = entry.diaper,
                milk = entry.milk,
                amount = shown(entry.amountMl?.let { volumeToDisplay(it, units) }),
                food = entry.food.orEmpty(),
                color = entry.color.orEmpty(),
                lb = shown(weight?.lb),
                oz = shown(weight?.oz),
                kg = shown(weight?.kg),
                length = shown(entry.lengthCm?.let { lengthToDisplay(it, units) }),
                head = shown(entry.headCm?.let { lengthToDisplay(it, units) }),
                temp = shown(entry.tempC?.let { temperatureToDisplay(it, units) }),
                title = entry.title.orEmpty(),
                dose = entry.dose.orEmpty(),
                note = entry.note.orEmpty(),
            )
        }

        private fun shown(value: Double?) = value?.let(::numberText).orEmpty()

        private fun wholeMinute(ms: Long) = Math.floorDiv(ms, minuteMs) * minuteMs

        /** A picker shows minutes. Picking the same minute again keeps the exact stored time. */
        private fun keepSeconds(picked: Long, stored: Long?) =
            if (stored != null && wholeMinute(picked) == wholeMinute(stored)) stored else picked

        private fun text(typed: String, stored: String?, label: String, limit: Int = EntryLimits.maxText): String? {
            if (stored != null && typed == stored) return stored
            val text = typed.trim()
            if (text.length > limit || '\u0000' in text) throw UserError("Use up to $limit characters for $label.")
            return text.ifEmpty { null }
        }

        /** Latin digits and a point, whichever digits and decimal separator the keyboard writes. */
        private fun plainNumber(typed: String): String = buildString {
            typed.trim().codePoints().forEach { char ->
                val digit = Character.digit(char, 10)
                when {
                    digit >= 0 -> append(digit)
                    char in decimalSeparators -> append('.')
                    else -> appendCodePoint(char)
                }
            }
        }

        private val decimalSeparators = ",٫，．".map { it.code }.toSet()

        private fun wholeNumber(typed: String): Int? = plainNumber(typed).takeIf(whole::matches)?.toInt()

        private fun number(typed: String, label: String): Double? {
            val text = plainNumber(typed)
            if (text.isEmpty()) return null
            if (!decimal.matches(text)) throw UserError("Check $label.")
            return text.toDouble()
        }

        private fun inRange(value: Double, label: String, max: Double, above: Double = 0.0): Double {
            if (value <= above || value > max) throw UserError("Check $label.")
            return value
        }
    }
}
