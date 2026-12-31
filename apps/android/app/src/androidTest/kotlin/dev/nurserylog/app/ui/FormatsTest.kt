package dev.nurserylog.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.core.DateFormats
import dev.nurserylog.core.dateKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.TimeZone

@RunWith(AndroidJUnit4::class)
class FormatsTest {
    @get:Rule
    val compose = createComposeRule()

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private val phone = TimeZone.getDefault()

    @After
    fun returnHome() = TimeZone.setDefault(phone)

    @Test
    fun followsATripThatEndedInTheBackground() {
        val owner = Owner()
        lateinit var formats: DateFormats
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { formats = rememberFormats() } }
        compose.waitForIdle()
        val evening = 1_798_170_000_000 // December 25, 2026 at 03:40 UTC
        assertEquals("2026-12-25", dateKey(evening, formats.zone))

        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            TimeZone.setDefault(TimeZone.getTimeZone("America/Denver"))
            owner.lifecycle.currentState = Lifecycle.State.STARTED
        }
        compose.waitForIdle()
        assertEquals("2026-12-24", dateKey(evening, formats.zone))
    }
}
