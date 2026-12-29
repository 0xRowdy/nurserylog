package dev.nurserylog.app.ui.connect

import android.graphics.ImageFormat
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
class QrReaderTest {
    private val link = "https://nursery.example:8443/#join=ABCD-EFGH-JKLM-NPQR&as=caregiver"

    @Test
    fun readsACameraFrameWithPaddedRows() {
        val code = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 480, 480)
        assertEquals(link, decode(frame { x, y -> x in 80 until 560 && y < 480 && code[x - 80, y] }.luminance()))
    }

    @Test
    fun findsNothingInAFrameWithoutACode() = assertNull(decode(frame { x, y -> (x / 40 + y / 40) % 2 == 0 }.luminance()))

    /** 640 × 480 like a camera delivers it: each row is padded to 704 bytes, except the last. */
    private fun frame(isDark: (Int, Int) -> Boolean): ImageProxy {
        val bytes = ByteBuffer.allocateDirect(704 * 479 + 640)
        for (y in 0 until 480) for (x in 0 until 640) bytes.put(y * 704 + x, if (isDark(x, y)) 20 else -20)
        val plane = object : ImageProxy.PlaneProxy {
            override val buffer = bytes
            override val rowStride = 704
            override val pixelStride = 1
        }
        return object : ImageProxy {
            override fun getPlanes() = arrayOf<ImageProxy.PlaneProxy>(plane)
            override val width = 640
            override val height = 480
            override val format = ImageFormat.YUV_420_888
            override val cropRect = Rect(0, 0, 640, 480)
            override fun setCropRect(rect: Rect?) = Unit
            override fun getImageInfo() = error("Not used")
            override fun getImage() = null
            override fun close() = Unit
        }
    }
}
