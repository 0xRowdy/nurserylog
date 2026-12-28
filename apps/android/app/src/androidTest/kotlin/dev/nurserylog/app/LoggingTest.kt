package dev.nurserylog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.core.DiaperType
import dev.nurserylog.core.FeedMethod
import dev.nurserylog.core.Kind
import dev.nurserylog.core.Milk
import dev.nurserylog.core.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Logs each common kind through its form and compares what the server stored. */
@RunWith(AndroidJUnit4::class)
class LoggingTest : AppTest() {
    @Before
    fun openAnEmptyJournal() = signIn("empty")

    @Test
    fun aNursingTimerFromStartToFinish() {
        tap("quick-feed")
        tap("choice-right")
        save()
        find("last-feed", containing = "Active feed")
        val started = TestServer.entry(Kind.feed)
        assertEquals(FeedMethod.nursing, started.method)
        assertEquals(Side.right, started.side)
        assertTrue(started.running)
        assertNull(started.end)

        tap("timer-feed")
        tap("entry-stop")
        waitUntilGone("entry-stop")
        find("last-feed", containing = "Last feed")
        assertFalse(isShown("timer-feed"))
        val finished = TestServer.entry(Kind.feed)
        assertEquals(started.copy(running = false, end = finished.end, version = 2), finished)
        assertTrue(finished.end!! > finished.start)
    }

    @Test
    fun aBottleInUsUnits() {
        tap("quick-feed")
        tap("choice-bottle")
        choose("Formula", from = "Milk")
        type("3.25", into = "field-amount")
        save()
        find("last-feed", containing = "3.25")
        val bottle = TestServer.entry(Kind.feed)
        assertEquals(FeedMethod.bottle, bottle.method)
        assertEquals(96.114, bottle.amountMl)
        assertEquals(Milk.formula, bottle.milk)
    }

    @Test
    fun aPumpWithAnAmountInArabicDigits() {
        tap("quick-pump")
        tap("choice-amount")
        type("١٫٥", into = "field-amount")
        save()
        val pump = TestServer.entry(Kind.pump)
        assertEquals("1.5 fl oz, not 15", 44.36, pump.amountMl)
        assertEquals(Side.both, pump.side)
    }

    @Test
    fun aDiaper() {
        tap("quick-diaper")
        tap("choice-dirty")
        type("Yellow", into = "Stool color · Optional")
        save()
        val diaper = TestServer.entry(Kind.diaper)
        assertEquals(DiaperType.dirty, diaper.diaper)
        assertEquals("Yellow", diaper.color)
    }

    @Test
    fun aSleepWithAStartAndAnEnd() {
        tap("quick-sleep")
        tap("choice-manual")
        save()
        val sleep = TestServer.entry(Kind.sleep)
        assertEquals(3_600_000, sleep.end!! - sleep.start)
    }

    @Test
    fun growthFromThePicker() {
        tap("quick-more")
        tap("pick-growth")
        type("9", into = "Weight (lb)")
        type("6.5", into = "Plus ounces")
        type("21.5", into = "Length (in)")
        save()
        val growth = TestServer.entry(Kind.growth)
        assertEquals(4266.6, growth.weightG)
        assertEquals(54.61, growth.lengthCm)
        assertNull(growth.headCm)
    }

    @Test
    fun aMedicineFromTheLogButton() {
        // On Today it makes way for the quick log, which a short screen has in the same place.
        tap("tab-journal")
        tap("log-activity")
        tap("pick-medicine")
        type("Vitamin D", into = "field-title")
        type("1 drop", into = "Dose · Optional")
        save()
        val medicine = TestServer.entry(Kind.medicine)
        assertEquals("Vitamin D", medicine.title)
        assertEquals("1 drop", medicine.dose)
    }

    @Test
    fun aNote() {
        tap("quick-more")
        tap("pick-note")
        type("Slept through the storm", into = "field-note")
        save()
        tap("tab-journal")
        find("entry-row", containing = "Slept through the storm")
        assertEquals("Slept through the storm", TestServer.entry(Kind.note).note)
    }
}
