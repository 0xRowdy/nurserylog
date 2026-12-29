package dev.nurserylog.app

import android.content.Intent
import android.text.format.DateFormat
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import androidx.test.uiautomator.onElement
import androidx.test.uiautomator.onElementOrNull
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.regex.Pattern

/**
 * Drives the real app from outside, so it also proves that test tags are exposed as resource IDs.
 *
 * A `name` is a tag from "Identifiers for tests" in apps/SPEC.md, or the exact label of a control without one.
 */
abstract class AppTest {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val device = UiDevice.getInstance(instrumentation)
    protected val process = instrumentation.targetContext.applicationContext as NurseryLogApplication
    private var window: ActivityScenario<MainActivity>? = null

    @After
    fun signOut() = runBlocking {
        window?.close()
        process.session.forget()
    }

    protected fun launch(reset: Boolean, appearance: String? = null) {
        // An old window that stops after the new one has started would end the live updates of both.
        window?.close()
        val next = ActivityScenario.launch<MainActivity>(
            Intent(process, MainActivity::class.java).putExtra("nl-reset", reset).putExtra("nl-appearance", appearance),
        )
        window = next
        // Now and then an emulator keeps every new window transparent until it restarts, and no tap arrives.
        // A dialog of the system in front of the app has the same effect.
        if (!device.wait({ next.hasFocus() }, TIMEOUT)) {
            val focus = device.executeShellCommand("dumpsys window").lines().filter { "mCurrentFocus" in it }
            throw AssertionError("Android never showed the app’s window. Restart the emulator. ${focus.joinToString { it.trim() }}")
        }
    }

    private fun ActivityScenario<MainActivity>.hasFocus(): Boolean {
        var focus = false
        onActivity { focus = it.hasWindowFocus() }
        return focus
    }

    /** Opens the app with nothing but what it stored. Leaving the demo makes the session read its sign-in from there. */
    protected fun relaunch() {
        runBlocking {
            process.session.startDemo()
            process.session.logout()
        }
        launch(reset = false)
    }

    /** Loads a family and opens the app signed in as Sam, the "owner", or as Alex, the "partner". */
    protected fun signIn(scenario: String, role: String = "owner") {
        val code = TestServer.load(scenario, role)
        runBlocking { process.session.join(TestServer.address, code) }
        launch(reset = false)
        find("status", containing = "Synced")
    }

    /** Waits until the control is there and has the text [containing] somewhere in it. */
    protected fun find(name: String, containing: String = ""): UiObject2 {
        var found = "nothing"
        val match = device.onElementOrNull(TIMEOUT) {
            isNamed(name) && texts().joinToString().also { found = "“$it”" }.contains(containing)
        }
        return match ?: throw AssertionError("Expected $name containing “$containing” but found $found")
    }

    protected fun find(selector: BySelector): UiObject2 {
        val match = device.wait(Until.findObject(selector), TIMEOUT)
        assertNotNull("$selector should be on screen", match)
        return match
    }

    protected fun isShown(name: String) = device.onElementOrNull(0) { isNamed(name) } != null

    protected fun waitUntilGone(name: String) =
        assertTrue("$name is still there", device.wait({ !isShown(name) }, TIMEOUT))

    protected fun tap(name: String) = find(name).click()

    /** Finds something that may be below the fold, once the list stands still. */
    protected fun scrollTo(name: String): UiObject2 {
        find(By.scrollable(true)).scrollUntil(Direction.DOWN) { true.takeIf { isShown(name) } }
        device.waitForIdle()
        return find(name)
    }

    /** Replaces what the field holds. */
    protected fun type(text: String, into: String) {
        find(into).text = text
    }

    /** Picks an option from a menu. It has no tag, unlike a journal entry that says the same. */
    protected fun choose(option: String, from: String) {
        tap(from)
        device.onElement(TIMEOUT) { viewIdResourceName == null && isClickable && isNamed(option) }.click()
        find(from, containing = option)
    }

    /** Picks a day of this or the previous month in the open calendar. */
    protected fun pickDay(day: LocalDate) {
        if (YearMonth.from(day) != YearMonth.now()) tap("Change to previous month")
        val locale = Locale.getDefault()
        tap(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMMEEEEd"), locale).format(day))
        tap("Set date")
    }

    /** Saves the open entry form, which closes once the server has answered. */
    protected fun save() {
        tap("entry-save")
        waitUntilGone("entry-save")
    }

    /** The code on the open invitation. */
    protected fun pairingCode(): String {
        tap("Can’t scan? Use a code or link")
        scrollTo("pairing-code")
        return find(By.text(Pattern.compile("(\\w{4}-){3}\\w{4}"))).text
    }

    protected companion object {
        const val TIMEOUT = 10_000L
    }
}

private val AccessibilityNodeInfo.children get() = (0 until childCount).asSequence().mapNotNull(::getChild)
private val AccessibilityNodeInfo.ownTexts get() = listOfNotNull(text, contentDescription).map { "$it" }

private fun AccessibilityNodeInfo.texts(): Sequence<String> = ownTexts.asSequence() + children.flatMap { it.texts() }

/** The label of a button or a field is a child of the control itself. */
private fun AccessibilityNodeInfo.isNamed(name: String) =
    viewIdResourceName == name || name in ownTexts || isClickable && children.any { name in it.ownTexts }
