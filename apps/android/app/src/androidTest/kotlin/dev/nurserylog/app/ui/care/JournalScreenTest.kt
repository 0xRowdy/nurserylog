package dev.nurserylog.app.ui.care

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class JournalScreenTest : CareScreens() {
    @Test
    fun searchesStayInMemoryAndEndWithTheFamily() {
        openDemo()
        val registry = SaveableStateRegistry(restoredValues = null) { true }
        show { state ->
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                // What the search and its filters would look like if they were saved.
                rememberTextFieldState("control text")
                rememberSaveable { mutableStateOf(LocalDate.of(2001, 2, 3)) }
                JournalScreen(app, state)
            }
        }
        compose.onNodeWithTag("journal-search").performTextInput("walk")
        awaitText("1 entry")
        compose.runOnIdle { app.care.filters = Filters(date = LocalDate.of(2004, 5, 6)) }
        awaitText("No entries match these filters.")

        val saved = compose.runOnIdle { leaves(registry.performSave()) }
        assertTrue("The test must see what is saved: $saved", saved.containsAll(listOf("control text", "2001-02-03")))
        assertTrue("Android may write this to disk: $saved", saved.none { "walk" in it || "2004-05-06" in it })

        runBlocking { session.logout() }
        compose.waitUntil(TIMEOUT) { app.snapshot.state == null }
        openDemo()
        compose.waitUntil(TIMEOUT) { app.snapshot.state != null }
        assertEquals("", compose.onNodeWithTag("journal-search").typed)
        assertEquals(Filters(), app.care.filters)
    }

    @Test
    fun theLogButtonLeavesTheTimesReadableWhileSomeoneReadsOn() {
        openDemo()
        show { JournalScreen(app, it) }
        val button = compose.onNodeWithTag("log-activity").assertIsDisplayed()
        val list = compose.onNode(hasScrollToNodeAction())
        list.performTouchInput { swipeUp() }
        button.assertIsNotDisplayed()
        // Back up a little, not all the way to the top.
        list.performTouchInput { swipeDown(startY = centerY, endY = centerY + height / 5) }
        button.assertIsDisplayed()

        list.performTouchInput { swipeUp() }
        button.assertIsNotDisplayed()
        // The list goes on by itself after a flick that is over before it has gone far.
        list.performTouchInput { swipeDown(startY = centerY, endY = centerY + 26.dp.toPx(), durationMillis = 30) }
        button.assertIsDisplayed()
    }

    @Test
    fun theLogButtonStaysWhenSomeoneTurnsAroundAtTheEnd() {
        openDemo()
        show { JournalScreen(app, it) }
        val button = compose.onNodeWithTag("log-activity")
        val list = compose.onNode(hasScrollToNodeAction())
        list.performTouchInput { swipeUp() }
        button.assertIsNotDisplayed()
        list.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, 1_000_000f)) }
        button.assertIsDisplayed()
        list.performTouchInput {
            down(center)
            repeat(3) { moveBy(Offset(0f, 12.dp.toPx())) }
        }
        button.assertIsDisplayed()
        list.performTouchInput { up() }
    }

    @Test
    fun theLogButtonStaysWhileTalkBackScrolls() {
        openDemo()
        show { JournalScreen(app, it) }
        val list = compose.onNode(hasScrollToNodeAction())
        list.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, 1_500f)) }
        compose.onNodeWithTag("journal-search").assertIsNotDisplayed()
        compose.onNodeWithTag("log-activity").assertIsDisplayed()
    }

    /** Every single value inside what Compose hands to Android, as text. */
    private fun leaves(value: Any?): List<String> = when (value) {
        is Map<*, *> -> value.flatMap { leaves(it.key) + leaves(it.value) }
        is Iterable<*> -> value.flatMap(::leaves)
        is Array<*> -> value.flatMap(::leaves)
        is State<*> -> leaves(value.value)
        else -> listOf("$value")
    }
}
