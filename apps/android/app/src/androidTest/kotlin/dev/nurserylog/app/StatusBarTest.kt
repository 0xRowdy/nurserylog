package dev.nurserylog.app

import android.app.Activity
import android.view.ViewGroup
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StatusBarTest : AppTest() {
    @Test
    fun theNightSkyStaysBehindItWhenTheActivityStartsAgain() {
        launch(reset = true, appearance = "light")
        find("welcome-connect")
        val old = activity()!!
        assertTrue("Night sky with white icons", device.wait({ hasNightOnTop(old) }, TIMEOUT))

        instrumentation.runOnMainSync { old.recreate() }
        assertTrue("A new activity", device.wait({ activity().let { it != null && it !== old } }, TIMEOUT))
        assertTrue("The same again", device.wait({ activity()?.let(::hasNightOnTop) == true }, TIMEOUT))
    }

    @After
    fun followTheSystemAgain() = launch(reset = true)

    private fun activity(): Activity? = onMain {
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
    }

    /** The content starts at the top edge of the window, and the icons on it are white. */
    private fun hasNightOnTop(activity: Activity) = onMain {
        val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val top = IntArray(2).also(content::getLocationInWindow)[1]
        val icons = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        content.height > 0 && top == 0 && !icons.isAppearanceLightStatusBars
    }

    private fun <T> onMain(read: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(read) }
        return result!!.getOrThrow()
    }
}
