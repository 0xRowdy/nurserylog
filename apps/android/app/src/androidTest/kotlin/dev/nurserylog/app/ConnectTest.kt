package dev.nurserylog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import dev.nurserylog.core.Baby
import dev.nurserylog.core.Units
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ConnectTest : AppTest() {
    @Test
    fun setsUpAFamilyByAddressAndCode() {
        val code = TestServer.load("new", "setup")
        val birth = LocalDate.now().minusDays(1)
        launch(reset = true)
        openForm()
        type("AAAA-BBBB-CCCC-DDDD", into = "field-code")
        type("Avery", into = "field-name")
        type("Robin", into = "field-baby")
        tap("field-birth")
        pickDay(birth)
        tap("connect-submit")
        find("form-error", containing = INVALID_CODE)

        type(code, into = "field-code")
        tap("connect-submit")
        find("Robin’s day")

        tap("tab-family")
        tap("family-link")
        TestServer.adopt(pairingCode())
        val state = TestServer.state()
        assertEquals(Baby("Robin", "$birth", Units.us), state.baby)
        assertEquals("Avery", state.me.name)
        assertTrue(state.me.owner)
    }

    @Test
    fun anAddressWithoutAServerCanBeCorrected() {
        TestServer.load("empty", "owner")
        launch(reset = true)
        tap("welcome-connect")
        tap("connect-manual")
        type("http://127.0.0.1:9199", into = "field-address")
        tap("connect-continue")
        find("form-error", containing = "Can’t reach your family server")

        type(TestServer.ORIGIN, into = "field-address")
        tap("connect-continue")
        find("field-code")
    }

    @Test
    fun joiningLastsUntilSigningOutAndSpendsTheCode() {
        val code = TestServer.load("empty", "caregiver")
        launch(reset = true)
        openForm()
        type(code, into = "field-code")
        type("Casey", into = "field-name")
        tap("connect-submit")
        find("status", containing = "Synced")
        assertEquals(listOf("Sam", "Alex", "Casey"), TestServer.state().members.map { it.name })

        TestServer.setOffline(true)
        relaunch()
        find("boot-retry")
        TestServer.setOffline(false)
        tap("boot-retry")
        find("status", containing = "Synced")

        tap("tab-family")
        find("Casey (you)")
        scrollTo("family-signout").click()
        tap("signout-confirm")
        find("welcome-connect")

        relaunch()
        openForm()
        type(code, into = "field-code")
        tap("connect-submit")
        find("form-error", containing = INVALID_CODE)
    }

    @Test
    fun removalByTheOwnerClosesALinkedPhoneWithAFormOpen() {
        val code = TestServer.load("family", "partner")
        launch(reset = true)
        openForm()
        type(code, into = "field-code")
        tap("connect-submit")
        find("status", containing = "Synced")
        assertEquals("Linking a device adds no caregiver", listOf("Sam", "Alex"), TestServer.state().members.map { it.name })
        tap("quick-diaper")
        type("Unsaved", into = "field-note")

        TestServer.removeCaregiver("Alex")
        find("welcome-connect")
        assertFalse(isShown("field-note"))
        assertNull(runBlocking { process.credentials.load() })
    }

    /** From Welcome to the form that asks for the code and says which server gets it. */
    private fun openForm() {
        tap("welcome-connect")
        tap("connect-manual")
        type(TestServer.ORIGIN, into = "field-address")
        tap("connect-continue")
        find(By.res("field-address").text("127.0.0.1:9190"))
    }

    private companion object {
        const val INVALID_CODE = "This code is incorrect, expired, or already used."
    }
}
