package dev.nurserylog.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntryDraftTest {
    private val now = 1_793_647_230_000 // 14:20:30
    private val minute = 60_000L
    private val state = sampleState.copy(newborn = defaultNewborn)
    private val family = state.copy(newborn = NewbornMode(true, CountFrom.end, 180))
    private val metric = state.copy(baby = state.baby.copy(units = Units.metric))

    private fun new(kind: Kind, from: State = state) = EntryDraft.of(from, kind, now)
    private fun edit(entry: Entry, from: State = state) = EntryDraft.of(from, entry.kind, now, entry)
    private fun assertError(text: String, draft: EntryDraft, stop: Boolean = false) =
        assertEquals(text, assertFailsWith<UserError> { draft.toInput(now, stop) }.message)

    @Test
    fun `a new timer starts when the form opened and keeps its payload on retry`() {
        val draft = new(Kind.sleep)
        val first = draft.toInput(now)
        assertTrue(first.running)
        assertEquals(now, first.start)
        assertNull(first.end)
        assertEquals(first.toJson(), draft.toInput(now + 5 * minute).toJson())
        assertNotEquals(draft.id, new(Kind.sleep).id)
    }

    @Test
    fun `a photo entry repeats the identical payload`() {
        val draft = new(Kind.note).copy(photo = PhotoEdit.Replace(ByteArray(100) { it.toByte() }))
        assertEquals(draft.toInput(now).toJson().toString(), draft.toInput(now + minute).toJson().toString())
    }

    @Test
    fun `mode switches move the start only while it is untouched`() {
        val whole = now - now % minute
        val manual = new(Kind.feed).copy(mode = TimingMode.manual)
        assertEquals(whole - 10 * minute, manual.toInput(now).start)
        assertEquals(whole, manual.toInput(now).end)
        assertEquals(whole - 60 * minute, new(Kind.sleep).copy(mode = TimingMode.manual).toInput(now).start)
        assertEquals(now, manual.copy(mode = TimingMode.timer).toInput(now).start)
        val picked = new(Kind.sleep).withStart(whole - 90 * minute).copy(mode = TimingMode.manual)
        assertEquals(whole - 90 * minute, picked.toInput(now).start)
        val stored = entry(Kind.pump, now - 30 * minute).copy(running = true, side = Side.left)
        assertEquals(stored.start, edit(stored).copy(mode = TimingMode.manual).toInput(now).start)
    }

    @Test
    fun `a picked start is there again after trying another timing`() {
        val whole = now - now % minute
        val picked = new(Kind.pump).copy(mode = TimingMode.manual).withStart(whole - 600 * minute)
        val timer = picked.copy(mode = TimingMode.timer)
        assertEquals(now, timer.start)
        assertEquals(whole - 600 * minute, timer.copy(mode = TimingMode.manual).start)
        assertEquals(whole - 600 * minute, picked.copy(mode = TimingMode.amount).start)
        assertEquals(now, new(Kind.pump).copy(mode = TimingMode.manual).copy(mode = TimingMode.amount).start)

        // A feed: the timer keeps its own start, and what was picked last for a feed that is over stays with it.
        val feed = new(Kind.feed).withStart(whole - 20 * minute).copy(mode = TimingMode.manual)
        assertEquals(whole - 20 * minute, feed.start)
        val nursed = feed.withStart(whole - 90 * minute).copy(mode = TimingMode.timer)
        assertEquals(whole - 20 * minute, nursed.start)
        val bottle = nursed.withMethod(FeedMethod.bottle).withStart(whole - 70 * minute).copy(optionalEnd = whole - 50 * minute)
        val back = bottle.withMethod(FeedMethod.nursing)
        assertEquals(listOf(whole - 70 * minute, whole - 50 * minute), listOf(back.start, back.end))
        assertEquals(whole - 70 * minute, back.withMethod(FeedMethod.bottle).start)
        val cleared = bottle.copy(optionalEnd = null).withMethod(FeedMethod.nursing)
        assertEquals(TimingMode.timer to whole - 20 * minute, cleared.mode to cleared.start)
        assertNull(cleared.withMethod(FeedMethod.bottle).optionalEnd)
        // One that looks like a suggestion stays picked.
        val suggested = new(Kind.feed).withMethod(FeedMethod.bottle).withStart(whole - 10 * minute).copy(optionalEnd = whole - 5 * minute)
            .withMethod(FeedMethod.nursing).copy(mode = TimingMode.timer).withStart(whole - 20 * minute)
        assertEquals(whole - 10 * minute, suggested.copy(mode = TimingMode.manual).start)
        // The start a bottle shows stays with its end.
        val short = new(Kind.feed).withMethod(FeedMethod.bottle).copy(optionalEnd = whole + minute).withMethod(FeedMethod.nursing)
        assertEquals(listOf(TimingMode.manual, whole, whole + minute), listOf(short.mode, short.start / minute * minute, short.end))
    }

    @Test
    fun `trying out choices and coming back changes nothing`() {
        val sleep = new(Kind.sleep)
        assertTrue(sleep.copy(mode = TimingMode.manual).copy(mode = TimingMode.timer).saysTheSameAs(sleep))
        val bottle = edit(entry(Kind.feed, now).copy(method = FeedMethod.bottle, amountMl = 60.0))
        assertTrue(bottle.withMethod(FeedMethod.nursing).withMethod(FeedMethod.bottle).saysTheSameAs(bottle))
        assertTrue(!bottle.withMethod(FeedMethod.nursing).saysTheSameAs(bottle))
        assertTrue(!bottle.copy(amount = "70").saysTheSameAs(bottle))
        for (end in listOf(null, now - 10 * minute)) {
            val opened = edit(entry(Kind.feed, now - 20 * minute).copy(method = FeedMethod.bottle, amountMl = 60.0, end = end))
            val nursed = opened.copy(optionalEnd = now - 5 * minute).withMethod(FeedMethod.nursing)
            assertTrue(!nursed.saysTheSameAs(opened))
            assertTrue(nursed.withMethod(FeedMethod.bottle).copy(optionalEnd = end).saysTheSameAs(opened))
        }
        val nursing = new(Kind.feed)
        val tried = nursing.copy(mode = TimingMode.manual).withMethod(FeedMethod.bottle).withMethod(FeedMethod.nursing)
        assertTrue(tried.copy(mode = TimingMode.timer).saysTheSameAs(nursing))
        // Without its end, this bottle still starts ten minutes earlier than one that never had a timing.
        val earlier = nursing.copy(mode = TimingMode.manual).withMethod(FeedMethod.bottle).copy(optionalEnd = null)
        assertTrue(!earlier.saysTheSameAs(nursing.withMethod(FeedMethod.bottle)))
        // A start that shows again with another timing is still something to lose.
        val picked = sleep.copy(mode = TimingMode.manual).withStart(now - 90 * minute).copy(mode = TimingMode.timer)
        assertTrue(!picked.saysTheSameAs(sleep))
    }

    @Test
    fun `nursing never stays amount only`() {
        val bottle = entry(Kind.feed, now).copy(method = FeedMethod.bottle, amountMl = 60.0)
        assertEquals(TimingMode.amount, edit(bottle).mode)
        assertEquals(TimingMode.timer, edit(bottle).withMethod(FeedMethod.nursing).mode)
    }

    @Test
    fun `sides default by activity`() {
        assertEquals(Side.left, new(Kind.feed).toInput(now).side)
        assertEquals(Side.both, new(Kind.pump).toInput(now).side)
        assertEquals(Side.right, edit(entry(Kind.pump, now - minute).copy(running = true, side = Side.right)).side)
    }

    @Test
    fun `stopping a timer ends it now`() {
        val running = entry(Kind.feed, now - 12 * minute).copy(method = FeedMethod.nursing, side = Side.right, running = true)
        val stopped = edit(running).toInput(now, stop = true)
        assertFalse(stopped.running)
        assertEquals(now, stopped.end)
        assertTrue(edit(running).toInput(now).running)
        assertError("End time must be after the start and no later than now.", edit(running.copy(start = now)), stop = true)
    }

    @Test
    fun `picking the same minute keeps the stored seconds`() {
        val stored = entry(Kind.sleep, now - 60 * minute + 7).copy(end = now - 5 * minute + 9)
        val draft = edit(stored)
        val same = draft.withStart(stored.start / minute * minute).copy(end = stored.end!! / minute * minute).toInput(now)
        assertTrue(draft.saysTheSameAs(draft.withStart(now - 90 * minute).withStart(stored.start / minute * minute).copy(end = stored.end / minute * minute)))
        assertEquals(stored.start, same.start)
        assertEquals(stored.end, same.end)
        assertEquals(now - 120 * minute, draft.withStart(now - 120 * minute).toInput(now).start)
    }

    @Test
    fun `unedited measurements keep their stored value`() {
        val growth = entry(Kind.growth, now).copy(weightG = 4490.0, lengthCm = 55.0, headCm = 36.35)
        val draft = edit(growth)
        assertEquals(listOf("9", "14.38", "21.65"), listOf(draft.lb, draft.oz, draft.length))
        val same = draft.toInput(now)
        assertEquals(listOf(4490.0, 55.0, 36.35), listOf(same.weightG, same.lengthCm, same.headCm))
        assertEquals(50.8, draft.copy(length = "20").toInput(now).lengthCm)
        val kilograms = edit(growth.copy(weightG = 3407.85), metric)
        assertEquals("3.40785", kilograms.kg)
        assertEquals(3407.85, kilograms.toInput(now).weightG)

        val bottle = edit(entry(Kind.feed, now).copy(method = FeedMethod.bottle, amountMl = 74.0))
        assertEquals("2.5", bottle.amount)
        assertEquals(74.0, bottle.toInput(now).amountMl)
        assertEquals(118.294, bottle.copy(amount = "4").toInput(now).amountMl)
        assertEquals(73.934, new(Kind.feed).withMethod(FeedMethod.bottle).copy(amount = "2,5").toInput(now).amountMl)
        val fever = edit(entry(Kind.temperature, now).copy(tempC = 37.777))
        assertEquals("100", fever.temp)
        assertEquals(37.777, fever.toInput(now).tempC)
    }

    @Test
    fun `only the visible fields are sent`() {
        val draft = new(Kind.feed).withMethod(FeedMethod.solids).copy(food = " Avocado ", amount = "3", note = " ")
        val solids = draft.toInput(now)
        assertEquals(LogEntryInput(draft.id, Kind.feed, now, method = FeedMethod.solids, food = "Avocado"), solids)
        val dirty = new(Kind.diaper).copy(diaper = DiaperType.dirty, color = "Mustard")
        assertEquals("Mustard", dirty.toInput(now).color)
        assertNull(dirty.copy(diaper = DiaperType.wet).toInput(now).color)
        assertEquals(setOf("id", "kind", "start", "diaper"), new(Kind.diaper).toInput(now).toJson().keys)
    }

    @Test
    fun `an end time is optional for feeds without a timer`() {
        val bottle = new(Kind.feed).withMethod(FeedMethod.bottle).copy(amount = "3")
        assertFalse(bottle.showOptionalEnd)
        assertTrue(bottle.copy(newbornChoice = true, countFrom = CountFrom.end).showOptionalEnd)
        val stored = entry(Kind.feed, now - 30 * minute).copy(method = FeedMethod.bottle, amountMl = 60.0, end = now - 10 * minute)
        assertEquals(stored.end, edit(stored).toInput(now).end)
        assertTrue(edit(stored).copy(optionalEnd = null).showOptionalEnd)
        assertNull(edit(stored).copy(optionalEnd = null).toInput(now).end)
        val nursed = edit(stored.copy(method = FeedMethod.nursing, side = Side.left))
        assertEquals(stored.end, nursed.withMethod(FeedMethod.bottle).toInput(now).end)
    }

    @Test
    fun `newborn timing is sent with the mode and the switch only when moved`() {
        val off = new(Kind.feed).toInput(now)
        assertNull(off.nextFeed)
        assertNull(off.newbornEnabled)
        val on = EntryDraft.of(family, Kind.feed, now)
        // Another caregiver may have changed the schedule, and the server knows the current one.
        assertNull(on.toInput(now).nextFeed)
        assertNull(on.toInput(now).newbornEnabled)
        assertEquals(FeedTiming(CountFrom.start, 180), on.copy(countFrom = CountFrom.start).toInput(now).nextFeed)
        assertEquals(FeedTiming(CountFrom.end, 180), on.copy(newbornChoice = true).toInput(now).nextFeed)
        assertNull(on.nextFeedDue)
        assertEquals(now + 90 * minute, on.copy(countFrom = CountFrom.start, interval = "90").nextFeedDue)
        assertNull(on.withNewborn(false).withNewborn(true).toInput(now).newbornEnabled)
        assertEquals(true, new(Kind.feed).withNewborn(true).toInput(now).newbornEnabled)
        val turnedOff = on.copy(newbornChoice = false, interval = "")
        assertEquals(false, turnedOff.toInput(now).newbornEnabled)
        assertNull(turnedOff.toInput(now).nextFeed)
    }

    @Test
    fun `the typed interval must be a whole number of minutes in range`() {
        val on = EntryDraft.of(family, Kind.feed, now).copy(countFrom = CountFrom.start)
        assertEquals(FeedTiming(CountFrom.start, 95), on.copy(interval = " 95 ").toInput(now).nextFeed)
        for (typed in listOf("", "1.5", "1,5", "-5", "90 min", "99999999999")) {
            assertNull(on.copy(interval = typed).nextFeedDue, typed)
            assertError("Choose a whole number of minutes for the next feed.", on.copy(interval = typed))
        }
        for (typed in listOf("0", "1441")) {
            assertNull(on.copy(interval = typed).nextFeedDue, typed)
            assertError("Check the time until the next feed (1–1440 minutes).", on.copy(interval = typed))
        }
        assertEquals(now + 1440 * minute, on.copy(interval = "1440").nextFeedDue)
    }

    // ---- editing keeps what is stored -------------------------------------------------------------

    /** What the server stored, without the parts it keeps itself. */
    private fun stored(entry: Entry) =
        JsonObject(json.encodeToJsonElement(entry).jsonObject - setOf("author", "updatedBy", "version", "hasPhoto"))

    private val unusual = listOf(
        entry(Kind.feed, now - 9 * minute).copy(method = FeedMethod.bottle, amountMl = 60.0, running = true, title = "Night feed"),
        entry(Kind.feed, now - 9 * minute).copy(method = FeedMethod.solids, food = "Pear", end = now - minute + 7, nextFeed = FeedTiming(CountFrom.end, 45)),
        entry(Kind.feed, now).copy(method = FeedMethod.bottle, amountMl = 0.01, note = " two  spaces "),
        entry(Kind.diaper, now).copy(diaper = DiaperType.wet, color = "Yellow", title = "Before bath"),
        entry(Kind.pump, now).copy(amountMl = 88.123),
        entry(Kind.pump, now - 9 * minute).copy(end = now - minute),
        entry(Kind.temperature, now).copy(tempC = 37.777, title = "After nap", dose = "None"),
        entry(Kind.growth, now).copy(lengthCm = 55.123, title = "Clinic"),
        entry(Kind.sleep, now - 60 * minute).copy(running = true, title = "Crib", color = "Blue"),
        entry(Kind.note, now).copy(hasPhoto = true),
        // Logged by a phone whose clock is ahead of this one.
        entry(Kind.diaper, now + 4 * minute).copy(diaper = DiaperType.dry),
    )

    @Test
    fun `saving an untouched form sends back exactly what is stored`() {
        for (entry in sampleState.entries + unusual) for (units in Units.entries) for (mode in listOf(defaultNewborn, family.newborn)) {
            val open = EntryDraft.of(state.copy(baby = state.baby.copy(units = units), newborn = mode), entry.kind, now, entry)
            assertEquals(stored(entry), open.toInput(now).toJson(), "$entry in $units")
        }
    }

    @Test
    fun `changing one thing leaves the rest as stored`() {
        for (entry in sampleState.entries + unusual) {
            val changed = edit(entry).copy(note = "Changed").toInput(now)
            assertEquals(stored(entry.copy(note = "Changed")), changed.toJson(), "$entry")
        }
        val bottle = unusual[0]
        assertEquals(stored(bottle.copy(amountMl = 118.294)), edit(bottle).copy(amount = "4").toInput(now).toJson())
        assertEquals(stored(bottle.copy(milk = Milk.formula)), edit(bottle).copy(milk = Milk.formula).toInput(now).toJson())
        val stopped = edit(bottle).toInput(now, stop = true)
        assertEquals(stored(bottle.copy(running = false, end = now)), stopped.toJson())
    }

    @Test
    fun `a choice that was never recorded stays open until the person makes it`() {
        assertNull(edit(unusual[0]).milk)
        assertNull(edit(unusual[4]).side)
        val nursing = edit(unusual[2]).withMethod(FeedMethod.nursing)
        assertNull(nursing.side)
        assertError("Choose a side.", nursing)
        assertEquals(Side.left, nursing.copy(side = Side.left).toInput(now).side)
        assertNull(nursing.copy(side = Side.left).toInput(now).amountMl)
        assertEquals(Milk.breast, new(Kind.feed).withMethod(FeedMethod.bottle).copy(amount = "3").toInput(now).milk)
    }

    @Test
    fun `a stored color stays with its diaper type`() {
        val wet = edit(unusual[3])
        assertTrue(wet.showColor)
        assertNull(wet.copy(color = "").toInput(now).color)
        assertFalse(wet.copy(diaper = DiaperType.dry).showColor)
        assertFalse(new(Kind.diaper).showColor)
        for (type in listOf(DiaperType.dirty, DiaperType.both)) {
            val stool = edit(entry(Kind.diaper, now).copy(diaper = type, color = "Mustard"))
            for (next in listOf(DiaperType.wet, DiaperType.dry)) {
                assertFalse(stool.copy(diaper = next).showColor)
                assertNull(stool.copy(diaper = next).toInput(now).color)
            }
            assertEquals("Mustard", stool.copy(diaper = DiaperType.wet).copy(diaper = type).toInput(now).color)
        }
    }

    @Test
    fun `the end moves along when the feeding method changes`() {
        val nursed = edit(entry(Kind.feed, now - 60 * minute).copy(method = FeedMethod.nursing, side = Side.left, end = now - 30 * minute))
        val later = nursed.copy(end = now - 20 * minute)
        val bottle = later.withMethod(FeedMethod.bottle).copy(amount = "3")
        assertEquals(now - 20 * minute, bottle.toInput(now).end)
        val back = bottle.copy(optionalEnd = now - 10 * minute).withMethod(FeedMethod.solids).withMethod(FeedMethod.nursing)
        assertEquals(now - 10 * minute, back.toInput(now).end)
        assertEquals(TimingMode.manual, back.mode)
        assertNull(bottle.copy(optionalEnd = null).toInput(now).end)
        assertEquals(TimingMode.timer, bottle.copy(optionalEnd = null).withMethod(FeedMethod.nursing).mode)
    }

    @Test
    fun `a stored end ahead of this phone's clock does not block other changes`() {
        val ahead = entry(Kind.sleep, now - 60 * minute).copy(end = now + 4 * minute)
        val changed = edit(ahead).withStart(now - 90 * minute).toInput(now)
        assertEquals(ahead.end, changed.end)
        val order = "End time must be after the start and no later than now."
        assertError(order, edit(ahead).copy(end = now + 3 * minute))
        val soon = entry(Kind.sleep, now - 60 * minute).copy(end = now - 50 * minute)
        assertError(order, edit(soon).withStart(now - 40 * minute))
    }

    @Test
    fun `fields from a newer server are sent back, and known ones win`() {
        val text = """{"id":"e1","kind":"diaper","start":$now,"diaper":"wet","author":"m2","updatedBy":"m2","version":3,"hasPhoto":true,
            |"photo":"data:image/jpeg;base64,AAAA","newbornEnabled":true,"warmth":{"c":[36.5,null]},"mood":"calm"}""".trimMargin()
        val state = json.decodeFromString<State>(
            """{"baby":{"name":"Riley","birthDate":"2026-09-20","units":"us"},"newborn":{"enabled":false,"from":"start","minutes":120},
            |"me":{"id":"m1","name":"Sam","owner":true},"members":[],"entries":[$text],"revision":1}""".trimMargin(),
        )
        val stored = state.entries.single()
        assertEquals(setOf("warmth", "mood"), stored.extra.keys)
        val sent = EntryDraft.of(state, Kind.diaper, now, stored).copy(diaper = DiaperType.dry).toInput(now).toJson(version = 3)
        assertEquals(
            json.parseToJsonElement("""{"id":"e1","kind":"diaper","start":$now,"diaper":"dry","warmth":{"c":[36.5,null]},"mood":"calm","version":3}"""), sent,
        )
        val clash = stored.toInput().copy(extra = mapOf("diaper" to JsonPrimitive("both"), "version" to JsonPrimitive(9)))
        assertEquals(JsonPrimitive("wet"), clash.toJson(version = 3)["diaper"])
        assertEquals(JsonPrimitive(3), clash.toJson(version = 3)["version"])
    }

    @Test
    fun `values from a newer server are kept until another is picked`() {
        fun received(kind: String, vararg values: Pair<String, String>) = json.decodeFromString<Entry>(
            """{"id":"e1","kind":"$kind","start":$now,"author":"m2","updatedBy":"m2","version":1,"hasPhoto":false""" +
                values.joinToString("") { ",\"${it.first}\":${it.second}" } + "}",
        )
        val feed = received("feed", "method" to "\"tube\"", "milk" to "\"donor\"", "amountMl" to "60", "nextFeed" to """{"from":"middle","minutes":90}""")
        val bottle = received("feed", "method" to "\"bottle\"", "milk" to "\"donor\"", "amountMl" to "60")
        for (entry in listOf(
            feed, bottle, received("diaper", "diaper" to "\"blowout\""), received("pump", "side" to "\"alternating\"", "amountMl" to "60"),
        )) assertEquals(stored(entry), edit(entry).toInput(now).toJson())
        assertEquals("donor", edit(bottle).copy(amount = "4").toInput(now).milk?.name)
        assertEquals(Milk.mixed, edit(bottle).copy(milk = Milk.mixed).toInput(now).milk)
    }

    @Test
    fun `an old schedule changes only when the person changes it`() {
        val feed = entry(Kind.feed, now - 9 * minute).copy(method = FeedMethod.bottle, amountMl = 60.0)
        val open = EntryDraft.of(family, Kind.feed, now, feed)
        assertNull(open.toInput(now).nextFeed)
        assertEquals(FeedTiming(CountFrom.end, 90), open.copy(interval = "90").toInput(now).nextFeed)
        assertEquals(FeedTiming(CountFrom.start, 120), edit(feed).copy(newbornChoice = true).toInput(now).nextFeed)
        val timed = feed.copy(nextFeed = FeedTiming(CountFrom.start, 60))
        assertEquals(timed.nextFeed, EntryDraft.of(family, Kind.feed, now, timed).timing)
        assertEquals(timed.nextFeed, edit(timed).copy(newbornChoice = false).toInput(now).nextFeed)
    }

    @Test
    fun `an earlier feed is judged by its exact start`() {
        val latest = entry(Kind.feed, now, id = "latest").copy(method = FeedMethod.bottle, amountMl = 60.0)
        val whole = now - now % minute
        val open = edit(latest).withStart(whole)
        assertEquals(now, open.startTime)
        assertFalse(open.isEarlierFeed(listOf(latest, entry(Kind.feed, now - 10_000, id = "other"))))
        assertTrue(new(Kind.feed).withStart(whole - minute).isEarlierFeed(listOf(latest)))
    }

    @Test
    fun `numbers can be typed with any digits and decimal separator`() {
        val bottle = new(Kind.feed, metric).withMethod(FeedMethod.bottle)
        for (typed in listOf("60.5", "60,5", "٦٠٫٥", "۶۰٫۵", "६०.५", "６０．５")) {
            assertEquals(60.5, bottle.copy(amount = typed).toInput(now).amountMl, typed)
        }
        assertEquals(90, EntryDraft.of(family, Kind.feed, now).copy(interval = "٩٠").toInput(now).nextFeed?.minutes)
        assertError("Check the bottle amount.", bottle.copy(amount = "١٬٠٠٠"))
    }

    @Test
    fun `typed numbers follow the limits of the web form`() {
        val bottle = new(Kind.feed).withMethod(FeedMethod.bottle)
        assertError("Check the bottle amount.", bottle.copy(amount = "0.0009"))
        assertEquals(0.03, bottle.copy(amount = "0.001").toInput(now).amountMl)
        assertError("Check the pumped amount.", new(Kind.pump).copy(amount = "0.0005"))
        assertEquals(3628.71, new(Kind.growth).copy(lb = "7", oz = "15.999").toInput(now).weightG)
        assertError("Check the weight.", new(Kind.growth).copy(lb = "7", oz = "15.9995"))
    }

    @Test
    fun `care that takes time needs a timer or an end`() {
        fun untimed(kind: Kind) = edit(entry(kind, now - minute).copy(method = FeedMethod.nursing.takeIf { kind == Kind.feed }, side = Side.left))
        assertError("Enter a duration or start the timer.", untimed(Kind.sleep))
        assertError("Enter a duration or start the timer.", untimed(Kind.tummy))
        assertError("Enter a nursing duration or start the timer.", untimed(Kind.feed))
        assertError("Enter a duration or start the timer.", new(Kind.sleep).copy(mode = TimingMode.amount))
    }

    @Test
    fun `text with a null character is refused`() {
        assertError("Use up to 4000 characters for note.", new(Kind.note).copy(note = "a\u0000b"))
        assertError("Use up to 200 characters for a food.", new(Kind.feed).withMethod(FeedMethod.solids).copy(food = "a\u0000"))
    }

    @Test
    fun `times outside the allowed range are refused`() {
        assertError("Choose a time that has already passed.", new(Kind.diaper).withStart(now + 2 * minute))
        assertEquals(now + minute, new(Kind.diaper).withStart(now + minute).toInput(now).start)
        assertEquals(now + 100 * minute, new(Kind.visit).withStart(now + 100 * minute).copy(title = "Checkup").toInput(now).start)
        assertError("Check the date and time.", new(Kind.visit).withStart(4_102_444_800_001).copy(title = "Checkup"))
        assertError("Check the date and time.", new(Kind.diaper).withStart(-2_208_988_800_000))
        val manual = new(Kind.sleep).copy(mode = TimingMode.manual)
        assertError("End time must be after the start and no later than now.", manual.copy(end = manual.start))
        assertError("End time must be after the start and no later than now.", manual.copy(end = now + 2 * minute))
    }

    @Test
    fun `missing and unreadable values explain themselves`() {
        val bottle = new(Kind.feed).withMethod(FeedMethod.bottle)
        assertError("Enter the amount of milk.", bottle)
        assertError("Enter the amount of milk.", bottle.copy(amount = "0"))
        assertError("Check the bottle amount.", bottle.copy(amount = "3..5"))
        assertError("Check the bottle amount.", bottle.copy(amount = "170"))
        assertError("Enter the amount of milk.", new(Kind.pump).copy(mode = TimingMode.amount))
        assertNull(new(Kind.pump).toInput(now).amountMl)
        assertError("Check the pumped amount.", new(Kind.pump).copy(amount = "0"))
        assertError("Enter a food.", new(Kind.feed).withMethod(FeedMethod.solids))
        assertError("Enter a name.", new(Kind.medicine).copy(note = "Morning"))
        assertError("Enter a name.", new(Kind.vaccine).copy(title = " "))
        assertError("Add a title, note, or photo.", new(Kind.milestone))
        assertError("Check the temperature.", new(Kind.temperature))
        assertError("Check the temperature.", new(Kind.temperature).copy(temp = "37"))
        assertEquals(37.0, new(Kind.temperature, metric).copy(temp = "37").toInput(now).tempC)
        assertError("Add at least one measurement.", new(Kind.growth))
        assertError("Add at least one measurement.", new(Kind.growth).copy(lb = "0"))
        assertError("Check the weight.", new(Kind.growth).copy(lb = "7", oz = "16"))
        assertError("Check the weight.", new(Kind.growth).copy(lb = "999999999999"))
        assertError("Check the length.", new(Kind.growth, metric).copy(length = "301"))
        assertError("Check the head size.", new(Kind.growth, metric).copy(length = "50", head = "0"))
        assertError("Use up to 4000 characters for note.", new(Kind.note).copy(note = "x".repeat(4001)))
        assertError("Use up to 200 characters for title.", new(Kind.note).copy(title = "x".repeat(201)))
        assertError("Use up to 200 characters for dose.", new(Kind.medicine).copy(title = "Vitamin D", dose = "x".repeat(201)))
        assertError("Use up to 200 characters for color.", new(Kind.diaper).copy(diaper = DiaperType.both, color = "x".repeat(201)))
        assertError("Photos must be under 3 MB.", new(Kind.note).copy(photo = PhotoEdit.Replace(ByteArray(EntryLimits.maxPhotoBytes + 1))))
    }

    @Test
    fun `a photo can be kept, removed or replaced`() {
        val stored = entry(Kind.note, now).copy(hasPhoto = true)
        val draft = edit(stored)
        assertTrue(draft.hasPhoto)
        assertFalse("photo" in draft.toInput(now).toJson())
        val removed = draft.copy(photo = PhotoEdit.Remove)
        assertFalse(removed.hasPhoto)
        assertTrue(removed.showPhoto)
        assertError("Add a title, note, or photo.", removed)
        assertEquals(JsonNull, removed.copy(note = "Smile").toInput(now).toJson()["photo"])
        val jpeg = ByteArray(200) { it.toByte() }
        val replaced = draft.copy(photo = PhotoEdit.Replace(jpeg)).toInput(now).toJson(version = 3)
        assertEquals(JsonPrimitive("data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(jpeg)), replaced["photo"])
        assertEquals(JsonPrimitive(3), replaced["version"])
    }
}
