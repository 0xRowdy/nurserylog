package dev.nurserylog.app.ui.insights

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.app.theme.NurseryLogTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShowWhileTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun anOutdatedResultLeavesOnlyWhenTheNextOneIsSlow() {
        var current by mutableStateOf(true)
        compose.setContent { NurseryLogTheme(dark = false) { Box(Modifier.showWhile(current)) { Text("8 feeds") } } }
        val result = compose.onNodeWithText("8 feeds").assertIsDisplayed()

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { current = false }
        compose.mainClock.advanceTimeBy(100)
        result.assertIsDisplayed()
        compose.mainClock.advanceTimeBy(400)
        result.assertIsNotDisplayed()

        compose.runOnUiThread { current = true }
        compose.mainClock.advanceTimeBy(100)
        result.assertIsDisplayed()
    }
}
