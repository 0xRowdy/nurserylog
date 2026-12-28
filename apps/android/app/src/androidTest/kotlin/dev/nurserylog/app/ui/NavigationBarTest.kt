package dev.nurserylog.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.app.Tab
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.ui.care.CareScreens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationBarTest : CareScreens() {
    @Test
    fun labelsShrinkTogether() {
        val size = labelSizeAt(width = 320, fontScale = 2f)
        assertTrue("$size should be smaller than usual", size < Type.navigation.fontSize.value)
    }

    @Test
    fun labelsKeepTheirSizeWhereTheyFit() = assertEquals(Type.navigation.fontSize.value, labelSizeAt(width = 412, fontScale = 1f))

    /** The one size of all labels. */
    private fun labelSizeAt(width: Int, fontScale: Float): Float {
        openDemo()
        val phone = DpSize(width.dp, 640.dp)
        show {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(phone) then DeviceConfigurationOverride.FontScale(fontScale),
            ) { CompositionLocalProvider(LocalWindowInfo provides window(phone)) { AppRoot(app) } }
        }
        return Tab.entries.map { tab ->
            val label = compose.onNode(
                hasText(tab.name) and hasAnyAncestor(hasTestTag("tab-" + tab.name.lowercase())), useUnmergedTree = true,
            ).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(label.config[SemanticsActions.GetTextLayoutResult].action!!(layouts))
            val layout = layouts.single()
            val room = compose.onNodeWithTag("tab-" + tab.name.lowercase()).fetchSemanticsNode().size.width
            assertTrue("${tab.name} should fit", layout.multiParagraph.maxIntrinsicWidth <= room)
            layout.layoutInput.style.fontSize.value
        }.distinct().single()
    }

    /** The size override leaves the window as wide as the phone that runs the test. */
    private fun window(size: DpSize) = object : WindowInfo {
        override val isWindowFocused = true
        override val containerDpSize = size
    }
}
