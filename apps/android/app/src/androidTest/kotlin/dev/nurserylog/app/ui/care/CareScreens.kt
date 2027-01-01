package dev.nurserylog.app.ui.care

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.platform.app.InstrumentationRegistry
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.NurseryLogApplication
import dev.nurserylog.app.theme.NurseryLogTheme
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.rememberFormats
import dev.nurserylog.core.Kind
import dev.nurserylog.core.State
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule

internal const val TIMEOUT = 10_000L

/** For a dialog that just opened. It has a window of its own, so its text can exist before anyone can see it. */
internal fun ComposeTestRule.awaitDialog(title: String) =
    waitUntil("the dialog “$title” is visible", TIMEOUT) { onNodeWithText(title).isDisplayed() }

/** Not a tap: after typing, the keyboard can move a control between finding it and touching it. */
internal fun SemanticsNodeInteraction.press() = performSemanticsAction(SemanticsActions.OnClick)

/** Shows one screen of the app on its own, with the process's real session behind it. */
abstract class CareScreens {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    internal val process = instrumentation.targetContext.applicationContext as NurseryLogApplication
    internal val session get() = process.session
    internal val state get() = session.snapshot.value.state!!

    internal val app by lazy {
        lateinit var model: AppModel
        instrumentation.runOnMainSync { model = AppModel(process) }
        model
    }

    @After
    fun signOut() = runBlocking { session.forget() }

    internal fun openDemo() = runBlocking { session.startDemo() }

    internal fun show(content: @Composable (State) -> Unit) = app.let { app -> compose.setContent { Themed(app, content) } }

    @Composable
    internal fun Themed(app: AppModel, content: @Composable (State) -> Unit) = NurseryLogTheme(dark = false) {
        CompositionLocalProvider(LocalFormats provides rememberFormats()) { app.snapshot.state?.let { content(it) } }
    }

    internal fun latest(kind: Kind) = state.entries.first { it.kind == kind }

    /** Waits for something that arrives through the session, which Compose doesn't know about. */
    internal fun awaitText(text: String) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    internal val SemanticsNodeInteraction.typed get() = fetchSemanticsNode().config[SemanticsProperties.EditableText].text
}
