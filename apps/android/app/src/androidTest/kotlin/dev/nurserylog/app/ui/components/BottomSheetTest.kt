package dev.nurserylog.app.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.app.theme.NurseryLogTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BottomSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var busy by mutableStateOf(false)
    private var closed = 0

    private fun close(meanwhile: () -> Unit) {
        compose.setContent { NurseryLogTheme(dark = false) { BottomSheet("Log feed", { closed++ }, busy) { Text("Amount") } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Close").performClick()
        compose.mainClock.advanceTimeBy(60)
        compose.runOnUiThread(meanwhile)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun closesOnce() {
        close {}
        assertEquals(1, closed)
    }

    @Test
    fun comesBackWhenARequestStartsOnItsWayOut() {
        close { busy = true }
        assertEquals("Its answer would be lost", 0, closed)
        compose.onNodeWithText("Amount").assertIsDisplayed()
    }
}
