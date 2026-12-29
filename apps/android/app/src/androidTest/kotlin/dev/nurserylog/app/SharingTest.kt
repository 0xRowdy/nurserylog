package dev.nurserylog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.core.DiaperType
import dev.nurserylog.core.Entry
import dev.nurserylog.core.FeedMethod
import dev.nurserylog.core.Kind
import dev.nurserylog.core.LogEntryInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two caregivers change the same journal. This phone belongs to Sam unless a test says otherwise. */
@RunWith(AndroidJUnit4::class)
class SharingTest : AppTest() {
    private val wetDiaper = newEntry(Kind.diaper).copy(diaper = DiaperType.wet)

    @Test
    fun anEntryByAlexAppearsByItself() {
        signIn("empty")
        tap("tab-journal")
        find("Your log is ready")
        TestServer.partnerSaves(wetDiaper)
        find("entry-row", containing = "Alex")
    }

    @Test
    fun alexFinishesATimerStartedHere() {
        signIn("empty")
        tap("quick-sleep")
        save()
        find("timer-sleep")
        TestServer.partnerFinishes(Kind.sleep)
        waitUntilGone("timer-sleep")
        find("last-sleep", containing = "Last sleep")
    }

    @Test
    fun alexFinishesATimerWhoseFormIsOpenHere() {
        signIn("empty")
        tap("quick-feed")
        save()
        tap("timer-feed")
        find("entry-stop")
        TestServer.partnerFinishes(Kind.feed)
        find("form-error", containing = "Alex finished this timer. Reopen the entry to change it.")
        assertFalse(isShown("entry-stop"))
        assertFalse(isShown("entry-save"))

        tap("entry-reopen")
        find("entry-save", containing = "Save changes")
        assertEquals("Only Alex’s change was stored", 2, TestServer.entry(Kind.feed).version)
    }

    @Test
    fun reopeningAnEntryLoadsWhatAlexChanged() {
        signIn("empty")
        TestServer.partnerSaves(wetDiaper)
        openFirstEntry()
        type("From Sam", into = "field-note")
        TestServer.partnerSaves(wetDiaper.copy(note = "From Alex"))
        find("form-error", containing = "Alex changed this entry. Reopen it before saving.")
        assertFalse(isShown("entry-save"))

        tap("entry-reopen")
        tap("Reopen")
        find("field-note", containing = "From Alex")
        find("entry-save")
        assertEquals("From Alex", TestServer.entry(Kind.diaper).note)
    }

    @Test
    fun theServerRefusesAnEditOfAnOldVersion() {
        signIn("empty")
        TestServer.partnerSaves(wetDiaper)
        openFirstEntry()
        type("From Sam", into = "field-note")
        stopLiveUpdates()
        TestServer.partnerSaves(wetDiaper.copy(note = "From Alex"))

        tap("entry-save")
        find("form-error", containing = "Someone changed this entry. Reopen it before saving.")
        find("field-note", containing = "From Sam")
        assertEquals("From Alex", TestServer.entry(Kind.diaper).note)
    }

    @Test
    fun anEditNamesItsEditorAndDeletingAsksFirst() {
        signIn("empty")
        TestServer.partnerSaves(wetDiaper)
        openFirstEntry()
        tap("choice-dirty")
        save()
        find("entry-row", containing = "Alex · Edited by Sam")
        assertEquals(DiaperType.dirty, TestServer.entry(Kind.diaper).diaper)

        tap("entry-row")
        tap("entry-delete")
        tap("entry-delete-confirm")
        find("Your log is ready")
        assertEquals(emptyList<Entry>(), TestServer.state().entries)
    }

    @Test
    fun anUntouchedBottleWithoutMilkStaysAsItWas() =
        savesUntouched(newEntry(Kind.feed).copy(method = FeedMethod.bottle, amountMl = 61.5))

    @Test
    fun anUntouchedPumpWithoutASideStaysAsItWas() = savesUntouched(newEntry(Kind.pump).copy(amountMl = 48.25))

    /** Signs in as Alex, who logged the entry, so that the last editor stays the same too. */
    private fun savesUntouched(entry: LogEntryInput) {
        signIn("empty", role = "partner")
        TestServer.partnerSaves(entry)
        val stored = TestServer.entry(entry.kind)
        openFirstEntry()
        save()
        assertEquals(stored.copy(version = 2), TestServer.entry(entry.kind))
    }

    @Test
    fun aSaveWhoseReplyIsLostIsStoredOnce() {
        signIn("empty")
        openBottle()
        TestServer.loseNextReply()
        tap("entry-save")
        // OkHttp may repeat the request by itself, which closes the form. Otherwise the person does.
        assertTrue(device.wait({ isShown("form-error") || !isShown("entry-save") }, TIMEOUT))
        if (isShown("form-error")) save()
        assertEquals(1, TestServer.entry(Kind.feed).version)
    }

    @Test
    fun savingOfflineKeepsTheFormForARetry() {
        signIn("empty")
        openBottle()
        TestServer.setOffline(true)
        tap("entry-save")
        find("form-error", containing = "Can’t reach your family server")
        find("field-amount", containing = "2")

        TestServer.setOffline(false)
        save()
        find("status", containing = "Synced")
        assertEquals(59.147, TestServer.entry(Kind.feed).amountMl)
    }

    private fun openBottle() {
        tap("quick-feed")
        tap("choice-bottle")
        type("2", into = "field-amount")
    }

    private fun openFirstEntry() {
        tap("tab-journal")
        tap("entry-row")
    }

    /** This phone hears of no later change. The refresh waits until that is so. */
    private fun stopLiveUpdates() {
        process.session.enterBackground()
        runBlocking { process.session.refresh() }
    }
}
