package dev.nurserylog.app.ui.family

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.nurserylog.app.ui.care.CareScreens
import dev.nurserylog.app.ui.care.awaitDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfileSheetTest : CareScreens() {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val title get() = compose.onNodeWithText("Edit baby profile")

    @Before
    fun openProfile() {
        openDemo()
        show { FamilyScreen(app, it) }
        compose.onNodeWithTag("family-profile").performClick()
    }

    @Test
    fun closesAtOnceWithoutEdits() {
        compose.onNodeWithContentDescription("Close").performClick()
        title.assertDoesNotExist()
        assertFalse(app.unsaved)
    }

    @Test
    fun asksBeforeItDropsEdits() {
        compose.onNodeWithTag("field-baby").performTextInput("Jo ")
        compose.waitForIdle()
        assertTrue("An alert must not lead away from it", app.unsaved)

        compose.onNodeWithContentDescription("Close").performClick()
        compose.awaitDialog("Discard changes?")
        compose.onNodeWithText("Keep editing").performClick()

        title.performTouchInput { swipeDown() }
        compose.waitForIdle()
        title.assertIsDisplayed()

        // The first press may only close the keyboard.
        val question = hasText("Discard changes?")
        repeat(2) {
            if (compose.onAllNodes(question).fetchSemanticsNodes().isEmpty()) device.pressBack()
            compose.waitForIdle()
        }
        compose.awaitDialog("Discard changes?")
        compose.onNodeWithText("Discard").performClick()
        title.assertDoesNotExist()
        assertEquals("Riley", state.baby.name)
        assertFalse(app.unsaved)
    }
}
