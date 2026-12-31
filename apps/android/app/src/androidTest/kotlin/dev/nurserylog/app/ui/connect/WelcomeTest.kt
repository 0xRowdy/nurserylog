package dev.nurserylog.app.ui.connect

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.NurseryLogApplication
import dev.nurserylog.app.theme.NurseryLogTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WelcomeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theHeadingFitsItsLinesOnASmallPhoneWithLargeText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        lateinit var app: AppModel
        instrumentation.runOnMainSync { app = AppModel(instrumentation.targetContext.applicationContext as NurseryLogApplication) }
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 640.dp)) then DeviceConfigurationOverride.FontScale(2f),
            ) { NurseryLogTheme(dark = false) { ConnectScreen(app) } }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        val heading = compose.onNode(hasText("Baby care,", substring = true)).fetchSemanticsNode()
        assertTrue(heading.config[SemanticsActions.GetTextLayoutResult].action!!(layouts))
        assertEquals("One line for each of its two", 2, layouts.single().lineCount)
        assertFalse(layouts.single().hasVisualOverflow)
    }
}
