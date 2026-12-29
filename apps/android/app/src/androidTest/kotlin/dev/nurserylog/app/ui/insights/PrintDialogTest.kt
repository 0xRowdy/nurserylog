package dev.nurserylog.app.ui.insights

import android.app.UiAutomation
import android.content.pm.PackageManager
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dev.nurserylog.app.AppTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The report in Android's own print dialog. */
@RunWith(AndroidJUnit4::class)
class PrintDialogTest : AppTest() {
    private val dialog = By.pkg("com.android.printspooler")

    @After
    fun letThePhoneTurnAgain() {
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    @Test
    fun staysOpenWhenThePhoneTurns() {
        assumeTrue(process.packageManager.hasSystemFeature(PackageManager.FEATURE_PRINTING))
        assumeTrue(WebView.getCurrentWebViewPackage() != null)
        launch(reset = true)
        tap("welcome-demo")
        tap("tab-trends")
        tap("insights-report")
        tap("report-print")
        find(dialog)

        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_90)
        assertFalse("The dialog should stay", device.wait(Until.gone(dialog), 3_000))

        device.pressBack()
        find("report-print")
    }
}
