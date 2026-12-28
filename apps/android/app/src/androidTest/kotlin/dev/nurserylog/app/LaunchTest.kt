package dev.nurserylog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dev.nurserylog.core.Credential
import dev.nurserylog.core.ServerAddress
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LaunchTest : AppTest() {
    @Test
    fun demoFamilyOpensEveryScreen() {
        launch(reset = true)
        tap("welcome-demo")
        find("status")
        tap("tab-journal")
        find("log-activity")
        tap("tab-trends")
        find("insights-trends")
        tap("tab-family")
        scrollTo("family-appearance")

        // Back leaves a tab for Today, where logging starts.
        device.pressBack()
        tap("quick-more")
        tap("pick-diaper")
        find(By.text("Log diaper"))
        device.pressBack()
        assertTrue("The form should close", device.wait(Until.gone(By.text("Log diaper")), TIMEOUT))

        tap("demo-exit")
        find("welcome-demo")
    }

    @Test
    fun unreachableServerCanBeRetriedOrForgotten() {
        // Accepts connections and hangs up, so every attempt to reach the family is counted.
        val attempts = AtomicInteger()
        ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { server ->
            thread {
                try {
                    while (true) server.accept().use { attempts.incrementAndGet() }
                } catch (_: SocketException) {
                    // Closed at the end of the test.
                }
            }
            runBlocking {
                process.credentials.save(Credential(ServerAddress.parse("http://127.0.0.1:${server.localPort}")!!, "nl-local=test"))
                process.session.boot()
            }
            launch(reset = false)

            find("boot-retry")
            val before = attempts.get()
            tap("boot-retry")
            assertTrue("Retry should reach for the server again", device.wait({ attempts.get() > before }, TIMEOUT))
            tap("boot-switch")
            tap("boot-switch-confirm")
            find("welcome-demo")
        }
        assertNull(runBlocking { process.credentials.load() })
    }
}
