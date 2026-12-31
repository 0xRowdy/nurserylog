package dev.nurserylog.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FixtureTest {
    private fun eachCase(cases: JsonElement, name: String, check: (JsonObject) -> Unit): List<DynamicTest> =
        cases.jsonArray.mapIndexed { index, case -> dynamicTest("$name $index") { check(case.jsonObject) } }

    /** Runs every group of a fixture. A group without a check here is an error. */
    private fun eachGroup(file: String, checks: Map<String, (JsonObject) -> Unit>): List<DynamicTest> =
        fixture(file).flatMap { (name, cases) -> eachCase(cases, name, checks.getValue(name)) }

    // ---- formatting.json ---------------------------------------------------

    private class Args(private val values: JsonArray) {
        fun number(i: Int) = values[i].jsonPrimitive.double
        fun optional(i: Int) = values.getOrNull(i)?.takeUnless { it is JsonNull }?.jsonPrimitive?.double
        fun ms(i: Int) = values[i].jsonPrimitive.long
        fun int(i: Int) = values[i].jsonPrimitive.int
        fun text(i: Int) = values[i].jsonPrimitive.content
        fun units(i: Int) = Units(text(i))
        fun weight(i: Int) = values[i].jsonObject.let {
            WeightForm(it["lb"]?.jsonPrimitive?.double, it["oz"]?.jsonPrimitive?.double, it["kg"]?.jsonPrimitive?.double)
        }
    }

    private val formatting: Map<String, (Args) -> Any?> = mapOf(
        "round" to { a -> round(a.number(0), a.int(1)) },
        "volume" to { a -> volume(a.number(0), a.units(1)) },
        "weight" to { a -> weight(a.number(0), a.units(1)) },
        "length" to { a -> length(a.number(0), a.units(1)) },
        "temperature" to { a -> temperature(a.number(0), a.units(1)) },
        "volumeToDisplay" to { a -> volumeToDisplay(a.number(0), a.units(1)) },
        "volumeFromDisplay" to { a -> volumeFromDisplay(a.number(0), a.units(1), a.optional(2)) },
        "weightToForm" to { a ->
            weightToForm(a.number(0), a.units(1)).let { mapOf("lb" to it.lb, "oz" to it.oz, "kg" to it.kg).filterValues { v -> v != null } }
        },
        "weightFromForm" to { a -> weightFromForm(a.weight(0), a.units(1), a.optional(2)) },
        "lengthToDisplay" to { a -> lengthToDisplay(a.number(0), a.units(1)) },
        "lengthFromDisplay" to { a -> lengthFromDisplay(a.number(0), a.units(1), a.optional(2)) },
        "temperatureToDisplay" to { a -> temperatureToDisplay(a.number(0), a.units(1)) },
        "temperatureFromDisplay" to { a -> temperatureFromDisplay(a.number(0), a.units(1), a.optional(2)) },
        "duration" to { a -> duration(a.ms(0)) },
        "reminderInterval" to { a -> reminderInterval(a.int(0)) },
        "elapsed" to { a -> elapsed(a.ms(0)) },
        "dateKey" to { a -> dateKey(a.ms(0), zone) },
        "age" to { a -> age(a.text(0), a.ms(1), zone) },
        "since" to { a -> since(a.ms(0), a.ms(1)) },
        "localDay" to { a -> localDay(a.ms(0), zone, a.int(1)).toDouble() },
    )

    @TestFactory
    fun formatting() = eachGroup("formatting", formatting.mapValues { (_, function) ->
        { case -> assertEquals(case.getValue("expected").plain(), function(Args(case.getValue("args").jsonArray))) }
    })

    // ---- summaries.json, constants.json, state.json, demo.json ----------------

    @TestFactory
    fun summaries() = eachCase(fixture("summaries").getValue("cases"), "summary") { case ->
        val (title, detail) = summary(case.read<Entry>("entry")!!, case.read<Units>("units")!!)
        assertEquals(case.getValue("expected").plain(), listOf(title, detail))
    }

    @Test
    fun labels() = assertEquals(fixture("summaries").getValue("labels").plain(), Kind.entries.associate { it.name to it.label })

    @Test
    fun constants() {
        val actual = mapOf(
            "zone" to zone.id,
            "kinds" to Kind.entries.map { it.name },
            "timedKinds" to timedKinds.map { it.name },
            "plannedKinds" to plannedKinds.map { it.name },
            "entryLimits" to mapOf(
                "maxNote" to EntryLimits.maxNote.toDouble(),
                "maxText" to EntryLimits.maxText.toDouble(),
                "maxFeedIntervalMinutes" to EntryLimits.maxFeedIntervalMinutes.toDouble(),
                "plannedThresholdMs" to EntryLimits.plannedThresholdMs.toDouble(),
                "serverFutureSlackMs" to EntryLimits.serverFutureSlackMs.toDouble(),
            ),
            "reminderMinutes" to reminderMinutes.map { it.toDouble() },
            "defaultNewborn" to mapOf(
                "enabled" to defaultNewborn.enabled, "from" to defaultNewborn.from.name, "minutes" to defaultNewborn.minutes.toDouble(),
            ),
            "reminderGraceMs" to reminderGraceMs.toDouble(),
        )
        assertEquals(constants.plain(), actual)
    }

    @Test
    fun state() {
        assertEquals(42, sampleState.revision)
        assertEquals(Baby("Riley", "2026-09-20", Units.us), sampleState.baby)
        assertEquals(NewbornMode(true, CountFrom.end, 180), sampleState.newborn)
        assertEquals(listOf(false, false, true), sampleState.members.map { it.revoked })
        assertEquals(fixture("state").getValue("entries").jsonArray.size, sampleState.entries.size)
        assertEquals(118.294, sampleState.entries.single { it.milk == Milk.formula }.amountMl)
    }

    @Test
    fun `unknown kinds and fields never fail decoding, and unknown values keep their name`() {
        val source = fixture("state")
        val feed = source.getValue("entries").jsonArray.first { it.jsonObject.text("kind") == "feed" }.jsonObject
        val changed = JsonObject(source + mapOf(
            "baby" to JsonObject(source.getValue("baby").jsonObject + ("units" to JsonPrimitive("uk"))),
            "future" to JsonObject(mapOf("nested" to JsonPrimitive(1))),
            "entries" to JsonArray(listOf(
                // Everything after an unknown kind must still be read, or the next entry would be lost too.
                JsonObject(feed + mapOf("kind" to JsonPrimitive("bath"), "nextFeed" to JsonObject(mapOf("from" to JsonPrimitive("start"), "minutes" to JsonPrimitive(5))))),
                JsonObject(feed + mapOf("milk" to JsonPrimitive("donor"), "warmth" to JsonPrimitive(37))),
                JsonObject(mapOf("kind" to JsonPrimitive("bath")) + (feed - "kind")),
                JsonObject(feed - "amountMl" + mapOf("kind" to JsonPrimitive("bath"), "amountMl" to JsonPrimitive("full"), "end" to JsonArray(emptyList()))),
            )),
        ))
        val state = json.decodeFromJsonElement<State>(changed)
        assertEquals(state, json.decodeFromString(changed.toString()))
        assertEquals(mapOf("warmth" to JsonPrimitive(37)), state.entries.single().extra)
        assertTrue(sampleState.entries.all { it.extra.isEmpty() })
        val entry = state.entries.single()
        assertEquals(Kind.feed, entry.kind)
        assertEquals("donor", entry.milk?.name)
        assertEquals("Donor", summary(entry, state.baby.units).detail.substringAfter(" · "))
        assertEquals("uk", state.baby.units.name)
        assertEquals("90 ml", volume(90.0, state.baby.units))
    }

    @Test
    fun `an unknown feeding method goes by its own name`() {
        val feed = entry(Kind.feed, 0).copy(method = FeedMethod("tube"), amountMl = 60.0, milk = Milk.breast, end = 600_000)
        assertEquals(Summary("Tube", "60 ml · Breast milk · 10m"), summary(feed, Units.metric))
        assertEquals("Bottle", summary(feed.copy(method = null), Units.metric).title)
    }

    @Test
    fun `choices print as their name, so test tags can use them`() {
        val choices = Units.entries + FeedMethod.entries + Side.entries + Milk.entries + DiaperType.entries + CountFrom.entries
        assertEquals("us metric nursing bottle solids left right both breast formula mixed other wet dirty both dry start end", choices.joinToString(" "))
    }

    @Test
    fun `an impossible birth date has no age`() = assertEquals("", age("2025-02-30", 1_793_647_230_000, zone))

    @Test
    fun demo() {
        val source = fixture("demo")
        val state = source.getValue("state").jsonObject
        val entries = JsonArray(state.getValue("entries").jsonArray.map { JsonObject(it.jsonObject + ("id" to JsonPrimitive(""))) })
        val expected = json.decodeFromJsonElement<State>(JsonObject(state + ("entries" to entries)))
        val actual = demoState(source.getValue("now").jsonPrimitive.long, zone)
        assertEquals(expected, actual.copy(entries = actual.entries.map { it.copy(id = "") }))
        assertEquals(actual.entries.size, actual.entries.map { it.id }.toSet().size)
    }

    // ---- newborn.json --------------------------------------------------------

    /** The fixtures give only the fields a function reads. */
    private fun JsonObject.feed(key: String): Entry? = read<JsonObject>(key)?.let {
        entry(Kind.feed, 0, id = it["id"]?.jsonPrimitive?.content ?: "").copy(nextFeed = it.read("nextFeed"))
    }

    @TestFactory
    fun newborn() = eachGroup("newborn", mapOf(
        "nextFeedAt" to { case ->
            assertEquals(case.read<Long>("expected"), nextFeedAt(case.read("timing")!!, case.read("feed")))
        },
        "effectiveNewborn" to { case ->
            assertEquals(case.read<NewbornMode>("expected"), effectiveNewborn(case.read("stored")!!, case.feed("feed")))
        },
        "isEarlierFeed" to { case ->
            assertEquals(case.read<Boolean>("expected"), isEarlierFeed(case.read("entries")!!, case.text("id"), case.read("start")!!))
        },
        "prepareFeedWrite" to { case ->
            val (entry, settings) = prepareFeedWrite(
                case.feed("entry") ?: entry(Kind.feed, 0), case.read("stored")!!,
                case.feed("previous"), case.feed("priorLatest"), case.read("newbornEnabled"),
            )
            val expected = case.getValue("expected").jsonObject
            assertEquals(expected.read<FeedTiming>("nextFeed"), entry.nextFeed)
            assertEquals(expected.read<NewbornMode>("settingsToSave"), settings)
        },
        "finalizeFeedSchedule" to { case ->
            val (settings, backfill) = finalizeFeedSchedule(
                case.feed("entry")!!, case.read("stored")!!, case.feed("priorLatest"), case.read("isNewest")!!,
            )
            val expected = case.getValue("expected").jsonObject
            assertEquals(expected.read<NewbornMode>("settingsToSave"), settings)
            assertEquals(expected.feed("backfillPriorFeed"), backfill)
        },
        "reminderDueAt" to { case ->
            assertEquals(
                case.read<Long>("expected"),
                reminderDueAt(case.read("kind")!!, case.read("newborn")!!, case.read("lastCare"), case.read("deviceMinutes")!!),
            )
        },
    ))

    // ---- pairing.json ----------------------------------------------------------

    @TestFactory
    fun pairing(): List<DynamicTest> {
        val fixture = fixture("pairing")
        return eachCase(fixture.getValue("accepted"), "accepted") { case ->
            val address = ServerAddress.parse(case.text("origin"))!!
            assertEquals(case.text("origin"), address.origin)
            assertEquals(Pairing(address, PairingKind.valueOf(case.text("kind")), case.text("code")), readPairing(case.text("text")))
        } + eachCase(fixture.getValue("built"), "built") { case ->
            val pairing = Pairing(ServerAddress.parse(case.text("origin"))!!, PairingKind.valueOf(case.text("kind")), case.text("code"))
            assertEquals(case.text("expected"), pairingLink(pairing))
        } + fixture.getValue("rejected").jsonArray.mapIndexed { index, text ->
            dynamicTest("rejected $index") { assertNull(readPairing(text.jsonPrimitive.content)) }
        }
    }

    // ---- analytics.json --------------------------------------------------------

    private fun assertTotals(expected: JsonElement, actual: DailyTotals) {
        val days = expected.jsonObject.getValue("days").jsonArray.map {
            DayTotals(it.jsonObject.getValue("date").jsonPrimitive.long, json.decodeFromJsonElement(it))
        }
        assertEquals(DailyTotals(days, expected.jsonObject.read("total")!!), actual)
    }

    @TestFactory
    fun analytics(): List<DynamicTest> {
        val fixture = fixture("analytics")
        val baby = fixture.read<Baby>("baby")!!
        val scenarios = fixture.getValue("scenarios").jsonArray.map { it.jsonObject }.flatMap { scenario ->
            val name = scenario.text("name")
            val now = scenario.read<Long>("now")!!
            val entries = scenario.read<List<Entry>>("entries")!!
            listOf(
                dynamicTest("$name: today") { assertTotals(scenario.getValue("today"), dailyTotals(entries, now, now, now, zone)) },
                dynamicTest("$name: fortnight") {
                    assertTotals(scenario.getValue("fortnight"), dailyTotals(entries, localDay(now, zone, -13), now, now, zone))
                },
                dynamicTest("$name: estimate") { assertEquals(scenario.read("estimate"), sleepEstimate(entries, now, zone)) },
                dynamicTest("$name: bounds") { assertEquals(scenario.read("bounds"), reportBounds(entries, baby, now, zone)) },
            ) + eachCase(scenario.getValue("reports"), "$name: report") { case ->
                val report = buildReport(entries, baby, case.text("from"), case.text("through"), now, zone)
                assertEquals(case.getValue("valid").jsonPrimitive.boolean, report != null)
                val expected = case.read<JsonObject>("expected") ?: return@eachCase
                val actual = mapOf(
                    "start" to report!!.start.toDouble(),
                    "end" to report.end.toDouble(),
                    "days" to report.days.size.toDouble(),
                    "growth" to report.growth.map { it.id },
                    "medical" to report.medical.map { it.id },
                    "notes" to report.notes.map { it.id },
                    "active" to report.active,
                )
                assertEquals(expected.read<Totals>("total"), report.total)
                assertEquals(JsonObject(expected - "total").plain(), actual)
            }
        }
        return scenarios + eachCase(fixture.getValue("axes"), "axis") { case ->
            val options = case.getValue("options").jsonObject
            val values = case.read<List<Double>>("values")!!
            val axis = computeAxis(values, zero = options.read("zero") ?: false, integer = options.read("integer") ?: false)
            assertEquals(case.read<List<Double>>("ticks"), axis.ticks)
            assertEquals(case.read<List<Double>>("percents"), values.map(axis::percent))
        }
    }
}
