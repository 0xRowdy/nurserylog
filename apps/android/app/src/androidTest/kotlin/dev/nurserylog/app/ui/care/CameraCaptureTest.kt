package dev.nurserylog.app.ui.care

import android.Manifest
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.nurserylog.app.theme.NurseryLogTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CameraCaptureTest {
    @get:Rule
    val compose = createComposeRule()

    private fun awaitButton(label: String) = compose.waitUntil(TIMEOUT) {
        compose.onAllNodes(hasContentDescription(label) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    }

    private fun click(label: String) =
        compose.onNodeWithContentDescription(label).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!

    @Test
    fun switchingWinsOverAShutterPressedAtTheSameMoment() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Emulators claim to have a front camera even when they don't.
        val cameras = instrumentation.targetContext.getSystemService(CameraManager::class.java)
        val facing = cameras.cameraIdList.map { cameras.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] }
        assumeTrue(facing.containsAll(listOf(CameraCharacteristics.LENS_FACING_BACK, CameraCharacteristics.LENS_FACING_FRONT)))
        UiDevice.getInstance(instrumentation)
            .executeShellCommand("pm grant ${instrumentation.targetContext.packageName} ${Manifest.permission.CAMERA}")

        var failed = false
        compose.setContent { NurseryLogTheme(dark = false) { CameraCapture(onPhoto = {}, onFail = { failed = true }, onClose = {}) } }
        awaitButton("Take photo")
        val switch = click("Switch to front camera")
        val shutter = click("Take photo")
        compose.runOnUiThread { assertTrue(switch() && shutter()) }

        awaitButton("Switch to back camera")
        awaitButton("Take photo")
        assertFalse("A shutter that comes too late doesn’t mean the camera is broken", failed)
    }
}
