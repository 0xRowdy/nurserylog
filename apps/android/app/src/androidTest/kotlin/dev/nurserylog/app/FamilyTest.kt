package dev.nurserylog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.core.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FamilyTest : AppTest() {
    @Before
    fun openFamily() {
        signIn("empty")
        tap("tab-family")
    }

    @Test
    fun anotherCaregiverJoinsWithTheCodeOnTheInvitation() {
        tap("family-invite")
        find("Caregiver invitation QR code")
        TestServer.join(pairingCode(), "Emery")
        tap("Close")
        find("Emery")
        assertEquals(listOf("Sam", "Alex", "Emery"), TestServer.state().members.map { it.name })
    }

    @Test
    fun theOwnerEditsTheProfile() {
        tap("family-profile")
        type("Robin", into = "field-baby")
        choose("Metric · ml, kg, °C", from = "Family units")
        tap("Save profile")
        waitUntilGone("Save profile")
        find("Robin")
        val baby = TestServer.state().baby
        assertEquals("Robin", baby.name)
        assertEquals(Units.metric, baby.units)
    }

    @Test
    fun newbornModeIsTurnedOnForEveryone() {
        tap("family-newborn")
        tap("Turn on newborn mode")
        waitUntilGone("Turn on newborn mode")
        find("family-newborn", containing = "On")
        assertTrue(TestServer.state().newborn.enabled)
    }

    @Test
    fun alertsStayOffUntilSomeoneAsksForThem() {
        tap("family-notifications")
        assertFalse(find("alerts-switch").isChecked)
        assertFalse(isShown("alerts-test"))
    }
}
