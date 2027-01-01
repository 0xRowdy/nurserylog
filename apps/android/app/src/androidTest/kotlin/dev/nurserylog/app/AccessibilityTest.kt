package dev.nurserylog.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.toSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every control on the main screens of the demo family has a name and a target of 48 dp. */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest : AppTest() {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val usualFontScale = process.resources.configuration.fontScale
    private val problems = mutableSetOf<String>()

    @Test
    fun lightTheme() {
        launch(reset = true, "light")
        checkMainScreens()
    }

    @Test
    fun darkTheme() {
        launch(reset = true, "dark")
        checkMainScreens()
    }

    @Test
    fun textAtTwiceItsSize() {
        launch(reset = true, "light")
        setFontScale(2f)
        checkMainScreens()
    }

    @After
    fun restoreSettings() {
        try {
            launch(reset = true)
        } finally {
            setFontScale(usualFontScale)
        }
    }

    /**
     * Needs the app to be open, and waits until Android has opened its window again in the new size. It also restarts
     * the launcher of Android 8, and an app that opens meanwhile may never appear.
     */
    private fun setFontScale(scale: Float) {
        device.executeShellCommand("settings put system font_scale $scale")
        // Without the Compose rule, which can wait forever while the window opens again.
        assertTrue("The app never showed text at $scale times its size", device.wait({ isOpenAt(scale) }, TIMEOUT))
        device.waitForIdle()
    }

    private fun isOpenAt(scale: Float): Boolean {
        var isOpen = false
        instrumentation.runOnMainSync {
            isOpen = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .any { it is MainActivity && it.hasWindowFocus() && it.resources.configuration.fontScale == scale }
        }
        return isOpen
    }

    private fun checkMainScreens() {
        check("Welcome", "welcome-demo")
        open("welcome-demo")
        check("Today", "last-feed")
        open("log-activity")
        check("Activity picker", "pick-feed")
        open("pick-feed")
        check("Feed form", "entry-save")
        compose.onNodeWithContentDescription("Close").performClick()

        open("tab-journal")
        check("Journal", "entry-row")
        open("tab-trends")
        check("Trends", "chart")
        open("insights-growth")
        check("Growth", "choice-headCm")
        open("insights-report")
        check("Report", "report-print")
        open("tab-family")
        check("Family", "family-profile")
        assertEquals("", problems.joinToString("\n"))
    }

    private fun open(tag: String) {
        awaitTag(tag)
        // Also reaches what is below the edge of a short screen, like TalkBack does.
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun awaitTag(tag: String) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    /** Looks at the [screen] half a page at a time, once [tag] is there. Ends at the top again. */
    private fun check(screen: String, tag: String) {
        awaitTag(tag)
        var steps = 0
        do {
            // The bars of a chart may be narrower, because the buttons above it select a day too.
            val controls = compose.onAllNodes(hasClickAction() and !hasAnyAncestor(hasTestTag("chart")))
                .fetchSemanticsNodes().filter { it.isVisible }
            for (control in controls) {
                val problem = control.problem(controls - control) ?: continue
                problems += "$screen: ${control.config.getOrNull(SemanticsProperties.TestTag) ?: control.name} $problem"
            }
            // The rows further down a long journal are all alike.
        } while (scroll(pages = .5f) && ++steps < 20)
        scroll(pages = -100f)
    }

    /** On screen and not cut off by the edge of a list. */
    private val SemanticsNode.isVisible
        get() = boundsInRoot.size == size.toSize() && generateSequence(layoutInfo) { it.parentInfo }.all { it.isPlaced }

    private val SemanticsNode.name
        get() = listOf(SemanticsProperties.ContentDescription, SemanticsProperties.Text)
            .flatMap { config.getOrNull(it).orEmpty() }.joinToString(" ").trim()

    private fun SemanticsNode.problem(others: List<SemanticsNode>): String? {
        val target = touchBoundsInRoot
        return when {
            name.isEmpty() -> "has no name"
            target.width < 48 * density || target.height < 48 * density -> "has a target of ${target.size / density} dp"
            // Compose extends a smaller control to 48 dp, which only works where nothing else is.
            target != boundsInRoot && others.any { it.root == root && it.touchBoundsInRoot.overlaps(target) } ->
                "is too close to another control"
            else -> null
        }
    }

    private val SemanticsNode.density get() = layoutInfo.density.density

    /** Returns whether it moved. */
    private fun scroll(pages: Float): Boolean {
        val list = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onLast()
        fun position() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val before = position()
        val node = list.fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.ScrollBy].action!!(0f, node.size.height * pages) }
        return position() != before
    }
}
