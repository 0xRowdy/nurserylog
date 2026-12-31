package dev.nurserylog.app.ui.care

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.app.Edit
import dev.nurserylog.app.ui.components.ErrorBanner
import dev.nurserylog.app.ui.components.SheetScaffold
import dev.nurserylog.app.ui.components.TextInput
import dev.nurserylog.core.CountFrom
import dev.nurserylog.core.Entry
import dev.nurserylog.core.EntryDraft
import dev.nurserylog.core.FeedMethod
import dev.nurserylog.core.FeedTiming
import dev.nurserylog.core.Kind
import dev.nurserylog.core.Units
import dev.nurserylog.core.volumeFromDisplay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class EntryFormTest : CareScreens() {
    private fun open(edit: Edit) = show { EntryFormScreen(app, it, edit) }

    private val interval get() = compose.onNode(hasText("Interval in minutes") and hasSetTextAction())

    @Test
    fun savesDecimalsFromEveryKeyboard() {
        openDemo()
        open(Edit(Kind.feed))
        compose.onNodeWithTag("choice-bottle").performClick()
        val amount = compose.onNodeWithTag("field-amount").performScrollTo()
        // Arabic, full-width and a European comma, one key at a time.
        for (keys in listOf("١٫٥", "２．５", "3,5")) {
            amount.performTextClearance()
            keys.forEach { amount.performTextInput("$it") }
            assertEquals(3, amount.typed.length)
        }
        amount.performTextClearance()
        "١٫٥".forEach { amount.performTextInput("$it") }
        compose.onNodeWithTag("entry-save").performClick()

        val expected = volumeFromDisplay(1.5, Units.us)
        compose.waitUntil(TIMEOUT) { latest(Kind.feed).let { it.method == FeedMethod.bottle && it.amountMl == expected } }
    }

    @Test
    fun replacesTheErrorOfEveryFailedAttempt() {
        openDemo()
        open(Edit(Kind.temperature))
        fun fail(): Int {
            compose.onNodeWithTag("entry-save").performClick()
            return compose.onNodeWithTag("form-error").assertIsDisplayed().fetchSemanticsNode().id
        }
        assertNotEquals("TalkBack only announces a new banner", fail(), fail())
    }

    @Test
    fun keepsTheTypedIntervalUntilOneIsPicked() {
        openDemo()
        open(Edit(Kind.feed, latest(Kind.feed).copy(nextFeed = FeedTiming(CountFrom.start, 95))))
        compose.onNodeWithText("Newborn mode").performClick()
        interval.performScrollTo().performTextClearance()
        "305".forEach { interval.performTextInput("$it") }
        assertEquals("305", interval.typed)
    }

    @Test
    fun showsThatNewbornModeWasTurnedOnElsewhere() {
        openDemo()
        open(Edit(Kind.feed))
        compose.onNodeWithTag("choice-solids").performClick()
        compose.onNode(hasText("Food and amount") and hasSetTextAction()).performScrollTo().performTextInput("Avocado")

        runBlocking { session.setNewborn(true) }
        awaitText("Newborn mode was turned on while this form was open.")
        awaitText("Next feed at")
        compose.onNodeWithTag("entry-save").performClick()
        compose.waitUntil(TIMEOUT) { latest(Kind.feed).food == "Avocado" }
        assertNotNull(latest(Kind.feed).nextFeed)
    }

    @Test
    fun locksEverythingAndSendsOnceWhileSaving() = withServer { server ->
        server.gate = CountDownLatch(1)
        open(Edit(Kind.milestone))
        val title = compose.onNodeWithTag("field-title")
        title.performTextInput("First smile")

        val save = compose.onNodeWithTag("entry-save").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        // Two taps before the button had a chance to look disabled.
        compose.runOnUiThread { assertTrue(save() && save()) }
        assertNotNull(server.saves.poll(TIMEOUT, TimeUnit.MILLISECONDS))
        compose.onAllNodes(hasClickAction() or hasSetTextAction()).assertAll(isNotEnabled())

        server.gate.countDown()
        awaitText("Not now.")
        compose.onNodeWithTag("entry-save").assertIsEnabled()
        assertEquals("First smile", title.typed)
        assertTrue("Only one of them may be sent", server.saves.isEmpty())
    }

    @Test
    fun repeatsAFailedSaveExactlyUntilTheFormIsEdited() = withServer(newborn = "start 120") { server ->
        openSolids()
        compose.onNodeWithTag("choice-end").performScrollTo().performClick()
        val first = server.nextSave()
        assertTrue(first, first.contains(""""nextFeed":{"from":"end","minutes":120}"""))

        receive(server, "start 180")
        assertEquals("The server accepts only an exact repetition", first, server.nextSave())

        receive(server, "off")
        awaitText("Newborn mode was turned off while this form was open.")
        assertEquals(first, server.nextSave())

        compose.onNodeWithTag("field-note").performScrollTo().performTextInput("Loved it")
        val edited = server.nextSave()
        assertTrue(edited, edited.contains("Loved it"))
        assertFalse(edited, edited.contains("nextFeed"))
    }

    @Test
    fun followsTheFamilysScheduleUntilItIsTouched() = withServer(newborn = "start 120") { server ->
        openSolids()
        receive(server, "end 180")
        awaitText("3h")
        val untouched = server.nextSave()
        assertFalse("The server knows the current schedule", untouched.contains("nextFeed"))

        compose.onNodeWithTag("choice-start").performScrollTo().performClick()
        receive(server, "end 240")
        assertTrue(server.nextSave().contains(""""nextFeed":{"from":"start","minutes":180}"""))
    }

    @Test
    fun offersToReopenAnEntryThatChangedElsewhere() {
        openDemo()
        val entry = latest(Kind.diaper)
        open(Edit(Kind.diaper, entry))
        val note = compose.onNodeWithTag("field-note").performScrollTo()
        note.performTextInput("Typed here")
        // The question about deleting it gives way too.
        compose.onNodeWithTag("entry-delete").performClick()

        changeElsewhere(entry)
        awaitText("You changed this entry. Reopen it before saving.")
        for (tag in listOf("entry-save", "entry-delete", "entry-delete-confirm")) compose.onNodeWithTag(tag).assertDoesNotExist()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.awaitDialog("Leave without saving?")
        compose.onNodeWithText("Your edits here can’t be saved. Copy anything you want to keep before leaving.").assertIsDisplayed()
        compose.onNodeWithText("Leave").assertIsDisplayed()
        compose.onNodeWithText("Stay").performClick()

        compose.onNodeWithText("Reopen entry").performClick()
        compose.awaitDialog("Reopen without saving?")
        compose.onNodeWithText("Your edits here can’t be saved. Copy anything you want to keep before reopening.").assertIsDisplayed()
        compose.onNodeWithText("Stay").performClick()
        assertEquals("Typed here", note.typed)

        compose.onNodeWithText("Reopen entry").performClick()
        compose.awaitDialog("Reopen without saving?")
        compose.onNodeWithText("Reopen").performClick()
        compose.runOnIdle { assertEquals("Written elsewhere", app.edit?.entry?.note) }

        runBlocking { session.deleteEntry(latest(Kind.diaper)) }
        awaitText("This entry was deleted")
        compose.onNodeWithText("Reopen entry").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        compose.awaitDialog("Leave without saving?")
    }

    @Test
    fun showsWhatChangedElsewhereWhileTypingInAShortWindow() {
        openDemo()
        var notice by mutableStateOf<String?>(null)
        // Landscape with the keyboard open, where the whole form scrolls.
        show {
            Box(Modifier.height(200.dp)) {
                SheetScaffold("Edit diaper", {}, notice = notice?.let { { ErrorBanner(it, Modifier.testTag("form-error")) } }) {
                    repeat(4) { i -> TextInput("Field $i", remember { TextFieldState() }, Modifier.testTag("field-$i")) }
                }
            }
        }
        compose.onNodeWithTag("field-3").performScrollTo().performTextInput("Typed here")

        compose.runOnIdle { notice = "You changed this entry. Reopen it before saving." }
        awaitText("You changed this entry.")
        compose.onNodeWithTag("form-error").assertIsDisplayed()
    }

    /** Android restores what the activity saved, while the form itself is gone together with the process. */
    @Test
    fun aPhotoPickedBeforeAndroidEndedTheAppReachesNoOtherForm() {
        openDemo()
        val app = app
        var launched = 0
        fun registry(saved: Bundle?) = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                launched = requestCode
            }
        }.also { it.onRestoreInstanceState(saved) }
        fun open(results: ActivityResultRegistry) = compose.activityRule.scenario.onActivity { activity ->
            val edit = Edit(Kind.note)
            val owner = object : ActivityResultRegistryOwner {
                override val activityResultRegistry = results
            }
            activity.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { Themed(app) { EntryFormScreen(app, it, edit) } }
            }
        }
        val before = registry(null)
        open(before)
        val add = compose.onNodeWithText("Add a photo")
        add.performScrollTo().performClick()
        if (process.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) compose.onNodeWithText("Choose a photo").performClick()
        compose.runOnIdle { assertNotEquals(0, launched) }

        val after = registry(Bundle().also(before::onSaveInstanceState))
        after.dispatchResult(launched, Activity.RESULT_OK, Intent().setData(Uri.parse("content://family.a/photo")))
        compose.activityRule.scenario.recreate()
        open(after)
        add.performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("form-error").assertDoesNotExist()
    }

    @Test
    fun namesEveryPickerOnceWithItsValue() {
        openDemo()
        open(Edit(Kind.sleep))
        compose.onNodeWithTag("choice-manual").performClick()
        val pickers = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList)).fetchSemanticsNodes()
        assertTrue("TalkBack would read the value again", pickers.none { SemanticsProperties.Text in it.config })
        val spoken = pickers.map { it.config[SemanticsProperties.ContentDescription].single() }
        assertEquals(listOf("Start date", "Start time", "End date", "End time"), spoken.map { it.substringBefore(", ") })
        assertTrue("$spoken", spoken.all { it.substringAfter(", ").any(Char::isDigit) })
    }

    @Test
    fun confirmingTheSameTimeChangesNothing() {
        openDemo()
        open(Edit(Kind.diaper))
        compose.onNode(hasContentDescription("Time, ", substring = true)).performScrollTo().performClick()
        compose.onNodeWithText("Set time").performClick()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
    }

    private fun changeElsewhere(entry: Entry) = runBlocking {
        val now = System.currentTimeMillis()
        session.saveEntry(EntryDraft.of(state, entry.kind, now, entry).copy(note = "Written elsewhere").toInput(now), entry)
    }

    private fun withServer(newborn: String = "off", test: (FamilyServer) -> Unit) = FamilyServer().use { server ->
        if (newborn != "off") server.change(newborn)
        runBlocking { session.join(server.address, "CODE") }
        test(server)
    }

    /** Another caregiver changes newborn mode, and the open form hears of it. */
    private fun receive(server: FamilyServer, newborn: String) {
        val before = state.revision
        server.change(newborn)
        runBlocking { session.refresh() }
        compose.waitUntil(TIMEOUT) { app.snapshot.state!!.revision > before }
        compose.waitForIdle()
    }

    private fun openSolids() {
        open(Edit(Kind.feed))
        compose.onNodeWithTag("choice-solids").performClick()
        compose.onNode(hasText("Food and amount") and hasSetTextAction()).performScrollTo().performTextInput("Avocado")
    }

    /** Saves, and returns what arrived once the form can be used again. */
    private fun FamilyServer.nextSave(): String {
        // Not a tap: the keyboard can move the button between finding it and touching it.
        compose.onNodeWithTag("entry-save").performSemanticsAction(SemanticsActions.OnClick)
        val body = saves.poll(TIMEOUT, TimeUnit.MILLISECONDS)
        assertNotNull("Nothing was sent", body)
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasTestTag("entry-save") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        return body!!
    }
}
