package dev.nurserylog.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.app.theme.NurseryLogTheme
import dev.nurserylog.app.ui.FormError
import dev.nurserylog.app.ui.FormRequest
import dev.nurserylog.core.UserError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What TalkBack is told about the controls that the screens share. */
@RunWith(AndroidJUnit4::class)
class TalkBackTest {
    @get:Rule
    val compose = createComposeRule()

    private val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val readOnce = SemanticsMatcher.keyNotDefined(SemanticsProperties.Text)
    private val silent = SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion)

    @Test
    fun everyFailedAttemptIsANewErrorWithTheFocus() {
        val request = FormRequest(CoroutineScope(Dispatchers.Main))
        show {
            Column {
                PrimaryButton("Save", { request.run { throw UserError("Enter your name.") } })
                FormError(request)
            }
        }
        fun fail(): Int {
            compose.onNodeWithText("Save").performClick()
            return compose.onNodeWithTag("form-error").assertIsFocused().fetchSemanticsNode().id
        }
        assertNotEquals("TalkBack only announces a new banner", fail(), fail())
    }

    @Test
    fun theMenuNamesItsSelection() {
        show { SelectInput("After a feed", listOf(0 to "Off", 30 to "30 min"), 30, {}) }
        compose.onNodeWithText("30 min").performClick()
        fun item(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isPopup()))
        item("30 min").assertIsSelected()
        item("Off").assertIsNotSelected()
    }

    @Test
    fun copyingIsAnnouncedOnlyWhenItHappened() {
        show { CopyValue("One-time code", "ABCD-EFGH-JKLM-NPQR", sensitive = true) }
        compose.onNodeWithContentDescription("Copy one-time code").assert(silent).assert(readOnce).performClick()
        compose.onNodeWithContentDescription("Copied one-time code").assert(announced)
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent { NurseryLogTheme(dark = false, content = content) }
}
