package dev.nurserylog.app.ui.care

import android.content.Context
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.core.takePicture
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.ui.components.IconAction
import dev.nurserylog.app.ui.components.available
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** A picture as the sensor saw it. Turn it clockwise by [rotation] degrees to see it upright. */
internal class CameraPhoto(val jpeg: ByteArray, val rotation: Int)

/** The camera for one picture, over the whole window. The picture stays in memory. */
@Composable
internal fun CameraCapture(onPhoto: (CameraPhoto) -> Unit, onFail: () -> Unit, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var capture by remember { mutableStateOf<Job?>(null) }
    // A picture that is still being taken doesn't outlive this.
    fun close() {
        capture?.cancel()
        onClose()
    }
    Dialog(::close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val context = LocalContext.current.applicationContext
        val owner = LocalLifecycleOwner.current
        val currentOnFail by rememberUpdatedState(onFail)
        var front by rememberSaveable { mutableStateOf(false) }
        var camera by remember { mutableStateOf<OpenCamera?>(null) }
        var surface by remember { mutableStateOf<SurfaceRequest?>(null) }
        var streaming by remember { mutableStateOf<SurfaceRequest?>(null) }

        LaunchedEffect(context, owner, front) {
            try {
                openCamera(context, owner, front, { surface = it }) { camera = it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Handled like a camera that stops working.
            }
            // Closing one camera to open the other can look like a failure too.
            ensureActive()
            currentOnFail()
        }
        fun turnAround(from: OpenCamera) {
            capture?.cancel()
            capture = null
            camera = null
            surface = null
            front = !from.front
        }
        fun take(from: OpenCamera) {
            // Two fingers can switch cameras and press the shutter before either button is drawn again.
            if (camera !== from) return
            capture = scope.launch {
                try {
                    onPhoto(from.shutter.takePicture().use { CameraPhoto(it.jpeg(), it.imageInfo.rotationDegrees) })
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ensureActive()
                    currentOnFail()
                }
            }
        }

        LightSystemIcons()
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            // The whole picture is in view, not a part that fills the window.
            surface?.let { request ->
                CameraXViewfinder(
                    request, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                    onStreamStateChanged = { streaming = request.takeIf { _ -> it == Preview.STREAM_STATE_STREAMING } },
                )
            }
            val wide = maxWidth > maxHeight
            val open = camera
            val ready = open != null && surface != null && streaming === surface && capture == null
            val controls = @Composable {
                IconAction(R.drawable.ic_x, "Close camera", ::close, Modifier.overPicture(), Color.White)
                Shutter({ open?.let(::take) }, enabled = ready)
                if (open?.hasOther == true) IconAction(
                    R.drawable.ic_refresh_cw, if (open.front) "Switch to back camera" else "Switch to front camera",
                    { turnAround(open) }, Modifier.overPicture(), Color.White,
                ) else Spacer(Modifier.size(48.dp)) // Keeps the shutter in the middle.
            }
            val edge = Modifier.safeDrawingPadding().padding(Spacing.section)
            if (wide) Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().then(edge),
                verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally,
            ) { controls() }
            else Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(edge),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
            ) { controls() }
        }
    }
}

/** The camera is black in both themes, so the clock and the navigation bar are light on it. */
@Composable
private fun LightSystemIcons() {
    val view = LocalView.current
    SideEffect {
        (view.parent as? DialogWindowProvider)?.window?.let {
            WindowCompat.getInsetsController(it, view).run {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }
}

private fun Modifier.overPicture() = background(Color.Black.copy(alpha = .45f), CircleShape)

/** A white button in a dark ring, so it stands out from a bright picture too. */
@Composable
private fun Shutter(onClick: () -> Unit, enabled: Boolean) = Box(
    Modifier
        .size(80.dp)
        .overPicture()
        .clip(CircleShape)
        .clickable(enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = "Take photo" }
        .available(enabled)
        .padding(6.dp)
        .border(4.dp, Color.White, CircleShape)
        .padding(9.dp)
        .background(Color.White, CircleShape),
)

private class OpenCamera(val shutter: ImageCapture, val front: Boolean, val hasOther: Boolean)

/** Keeps the camera open until it fails or the caller is cancelled. */
private suspend fun openCamera(
    context: Context, owner: LifecycleOwner, front: Boolean, onSurface: (SurfaceRequest) -> Unit, onOpen: (OpenCamera) -> Unit,
) {
    val provider = ProcessCameraProvider.awaitInstance(context)
    val hasBack = provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
    val hasFront = provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
    val facesUser = hasFront && (front || !hasBack)
    val chosen = if (facesUser) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
    val shutter = ImageCapture.Builder().setResolutionSelector(largeEnough).build()
    val session = SessionConfig.Builder(Preview.Builder().build().apply { setSurfaceProvider(onSurface) }, shutter)
        // Someone holding the phone sideways gets an upright picture even while the screen's own rotation is locked.
        .setAutoRotationEnabled(true)
        .build()
    val failed = CompletableDeferred<Unit>()
    val onState = Observer<CameraState> { if (it.error != null) failed.complete(Unit) }
    val state = provider.bindToLifecycle(owner, chosen, session).cameraInfo.cameraState
    try {
        state.observe(owner, onState)
        onOpen(OpenCamera(shutter, facesUser, hasOther = hasBack && hasFront))
        failed.await()
    } finally {
        state.removeObserver(onState)
        provider.unbind(session)
    }
}

/** Somewhat larger than the 1800 pixels that are kept, instead of everything the sensor has. */
private val largeEnough = ResolutionSelector.Builder()
    .setResolutionStrategy(ResolutionStrategy(Size(2560, 1920), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
    .build()

private fun ImageProxy.jpeg(): ByteArray {
    val buffer = planes[0].buffer
    buffer.rewind()
    return ByteArray(buffer.remaining()).also(buffer::get)
}
