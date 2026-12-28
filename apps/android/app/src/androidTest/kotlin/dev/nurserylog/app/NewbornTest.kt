package dev.nurserylog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.core.CountFrom
import dev.nurserylog.core.FeedMethod
import dev.nurserylog.core.FeedTiming
import dev.nurserylog.core.Kind
import dev.nurserylog.core.NewbornMode
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NewbornTest : AppTest() {
    @Before
    fun openAFamilyInNewbornMode() = signIn("newborn")

    @Test
    fun aFeedWithACustomIntervalStartsTheCountdown() {
        find("next-feed", containing = "2h from feed start")
        find("feed-alerts")

        openBottle(amount = "2")
        tap("Next feed after")
        find("30m")
        scrollTo("Custom").click()
        type("95", into = "Interval in minutes")
        save()
        find("next-feed", containing = "1h 35m from feed start")
        find("next-feed", containing = "in 1h 3")
        assertEquals(NewbornMode(enabled = true, CountFrom.start, 95), TestServer.state().newborn)
    }

    @Test
    fun aNewerScheduleSurvivesAFormThatWasAlreadyOpen() {
        openBottle(amount = "3")
        // After the family's last feed and before the one in the form.
        val byAlex = newEntry(Kind.feed, start = System.currentTimeMillis() - 5 * 60_000)
        TestServer.partnerSaves(byAlex.copy(method = FeedMethod.bottle, amountMl = 30.0, nextFeed = FeedTiming(CountFrom.end, 150)))
        find("Next feed after", containing = "2h 30m")
        save()
        find("next-feed", containing = "2h 30m from logged time")

        val state = TestServer.state()
        assertEquals(NewbornMode(enabled = true, CountFrom.end, 150), state.newborn)
        assertEquals(88.721, state.entries.first().amountMl)
        assertEquals(FeedTiming(CountFrom.end, 150), state.entries.first().nextFeed)
    }

    private fun openBottle(amount: String) {
        tap("quick-feed")
        tap("choice-bottle")
        type(amount, into = "field-amount")
    }
}
