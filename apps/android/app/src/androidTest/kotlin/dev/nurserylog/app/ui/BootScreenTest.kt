package dev.nurserylog.app.ui

import android.app.Instrumentation
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.SemanticsMatcher
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.LaunchHooks
import dev.nurserylog.app.NurseryLogApplication
import dev.nurserylog.app.platform.LocalNetwork
import dev.nurserylog.app.theme.NurseryLogTheme
import dev.nurserylog.core.Credential
import dev.nurserylog.core.Phase
import dev.nurserylog.core.ServerAddress
import dev.nurserylog.core.StorageProblem
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

private const val TIMEOUT = 15_000L

@RunWith(AndroidJUnit4::class)
class BootScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** A process that has just started: its session has asked nothing of any server yet. */
    private val process = Instrumentation.newApplication(NurseryLogApplication::class.java, instrumentation.targetContext)
        as NurseryLogApplication
    private val signIn = File(process.noBackupFilesDir, "sign-in")

    @After
    fun cleanUp() = runBlocking {
        signIn.deleteRecursively()
        process.session.forget()
    }

    @Test
    fun asksForTheHomeNetworkBeforeTheFirstRequest() {
        assumeTrue(Build.VERSION.SDK_INT >= 37)
        assumeTrue(process.checkSelfPermission(LocalNetwork.PERMISSION) == PackageManager.PERMISSION_DENIED)
        val address = NetworkInterface.getNetworkInterfaces().asSequence().flatMap { it.inetAddresses.asSequence() }
            .first { it is Inet4Address && it.isSiteLocalAddress }.hostAddress
        // Hangs up on everyone, so each connection is one request that failed.
        val requests = AtomicInteger()
        ServerSocket(0).use { server ->
            thread {
                try {
                    while (true) server.accept().use { requests.incrementAndGet() }
                } catch (_: SocketException) {
                    // Closed at the end of the test.
                }
            }
            runBlocking {
                process.credentials.save(Credential(ServerAddress.parse("https://$address:${server.localPort}")!!, "__Secure-nl=test"))
            }
            open().let { app -> instrumentation.runOnMainSync { app.start(LaunchHooks()) } }

            await(hasText("Allow access"))
            assertEquals("Nothing is sent before Android allows it", 0, requests.get())
            compose.onNodeWithText("Allow access").performClick()
            UiDevice.getInstance(instrumentation)
                .wait(Until.findObject(By.res("com.android.permissioncontroller", "permission_allow_button")), TIMEOUT).click()
            await(hasTestTag("boot-retry"))
            assertEquals("The request follows at once, and only once", 1, requests.get())
        }
    }

    @Test
    fun aSignInThatWasNotSavedCanBeSavedFromBoot() {
        breakStorage()
        join()
        assertEquals(Phase.boot, process.session.snapshot.value.phase)
        solve(open(), StorageProblem.notSaved, "Sign-in saved")
        assertEquals("nl-local=test", runBlocking { process.credentials.load() }?.cookie)
    }

    @Test
    fun aSignInThatWasNotRemovedCanBeRemovedFromWelcome() {
        join()
        breakStorage()
        runBlocking { process.session.forget() }
        val app = open()
        val banner = compose.onNodeWithText(StorageProblem.notRemoved.text).assertIsDisplayed().fetchSemanticsNode()
        val button = compose.onNodeWithTag("welcome-connect").fetchSemanticsNode()
        // On a short screen the button is further down, where bounds are empty.
        assertTrue("The banner stands above the buttons", banner.positionInRoot.y + banner.size.height < button.positionInRoot.y)
        solve(app, StorageProblem.notRemoved, "Sign-in removed")
        assertNull(runBlocking { process.credentials.load() })
    }

    /** Retries once in vain and once with success. */
    private fun solve(app: AppModel, problem: StorageProblem, solved: String) {
        fun banner() = compose.onNodeWithText(problem.text).assertIsDisplayed().fetchSemanticsNode().id
        fun retry() = compose.onNodeWithTag("retry").performClick()
        val first = banner()
        retry()
        compose.waitUntil(TIMEOUT) { app.storageAttempts == 1 }
        assertNotEquals("TalkBack only announces a new banner", first, banner())

        signIn.deleteRecursively()
        retry()
        await(hasText(solved))
        compose.onNodeWithText(problem.text).assertDoesNotExist()
    }

    /** A folder in the file's place makes everything fail. */
    private fun breakStorage() {
        signIn.delete()
        File(signIn, "blocker").run { parentFile!!.mkdirs(); createNewFile() }
    }

    /** Pairs with a server that takes the code but has no journal to show. */
    private fun join() = MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.target == "/api/nl/join") MockResponse.Builder().addHeader("Set-Cookie", "nl-local=test").body("{}").build()
                else MockResponse.Builder().code(500).body("""{"error":"Not now."}""").build()
        }
        server.start()
        runBlocking { process.session.join(ServerAddress.parse("http://127.0.0.1:${server.port}")!!, "ABCD-EFGH-JKLM-NPQR") }
    }

    private fun open(): AppModel {
        lateinit var app: AppModel
        instrumentation.runOnMainSync { app = AppModel(process) }
        compose.setContent { NurseryLogTheme(dark = false) { AppRoot(app) } }
        return app
    }

    private fun await(matcher: SemanticsMatcher) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
}
