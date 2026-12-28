package dev.nurserylog.app.ui.connect

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Size
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.nurserylog.app.ui.care.decodeSampled
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * The live camera, for as long as this is on screen. It ends with [onRead] at the first QR code, or
 * with [onFail] when the camera can't start or stops working.
 */
@Composable
internal fun CameraScanner(onRead: (String) -> Unit, onFail: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val owner = LocalLifecycleOwner.current
    val currentOnRead by rememberUpdatedState(onRead)
    val currentOnFail by rememberUpdatedState(onFail)
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }

    LaunchedEffect(context, owner) {
        val text = try {
            scan(context, owner) { surface = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (text != null) currentOnRead(text) else currentOnFail()
    }
    Box(modifier) { surface?.let { CameraXViewfinder(it, Modifier.fillMaxSize()) } }
}

/** Returns the text of the first QR code, or null when the camera fails. */
private suspend fun scan(context: Context, owner: LifecycleOwner, onSurface: (SurfaceRequest) -> Unit): String? {
    val provider = ProcessCameraProvider.awaitInstance(context)
    val found = CompletableDeferred<String?>()
    val preview = Preview.Builder().build().apply { setSurfaceProvider(onSurface) }
    val analysis = ImageAnalysis.Builder().setResolutionSelector(frames).build().apply {
        setAnalyzer(Dispatchers.Default.asExecutor()) { frame -> frame.use { decode(it.luminance()) }?.let(found::complete) }
    }
    val onState = Observer<CameraState> { if (it.error != null) found.complete(null) }
    val back = CameraSelector.DEFAULT_BACK_CAMERA
    val camera = provider.bindToLifecycle(
        owner, if (provider.hasCamera(back)) back else CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis,
    )
    try {
        camera.cameraInfo.cameraState.observe(owner, onState)
        return found.await()
    } finally {
        camera.cameraInfo.cameraState.removeObserver(onState)
        provider.unbind(preview, analysis)
    }
}

/** Sharp enough for the small squares of a long address, and quick to search. */
private val frames = ResolutionSelector.Builder()
    .setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
    .build()

internal fun ImageProxy.luminance(): LuminanceSource {
    val plane = planes[0]
    val bytes = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
    return PlanarYUVLuminanceSource(bytes, plane.rowStride, height, 0, 0, width, height, false)
}

/** The text of a QR code in a picture, which stays on this phone. Null when there is none to read. */
internal suspend fun readQr(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    try {
        decodeSampled(1500) { options ->
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }?.let { image ->
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            decode(RGBLuminanceSource(image.width, image.height, pixels))
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

internal fun decode(source: LuminanceSource): String? = try {
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
} catch (_: ReaderException) {
    null
}
