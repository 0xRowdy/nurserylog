package dev.nurserylog.app.ui.care

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ThumbnailUtils
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.ui.components.SymbolBadge
import dev.nurserylog.core.Entry
import dev.nurserylog.core.EntryLimits
import dev.nurserylog.core.UserError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt

private const val MAX_SIDE = 1800
private const val JPEG_QUALITY = 84
private val thumbnailSize = 40.dp

/** Photos cut to the square a row shows, [side] pixels wide, up to [bytes] of them. They are gone when the screen is. */
internal class Thumbnails(private val app: AppModel, private val side: Int, bytes: Int = 8 * 1024 * 1024) {
    private val decoded = object : LruCache<String, Bitmap>(bytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    operator fun get(entry: Entry): ImageBitmap? = decoded[entry.photoKey]?.asImageBitmap()

    /** Null when the photo can't be loaded right now. */
    suspend fun load(entry: Entry): ImageBitmap? = get(entry) ?: try {
        val jpeg = app.session.photo(entry)
        withContext(Dispatchers.Default) {
            decodeSampled(side * 2) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, it) }
                ?.let { ThumbnailUtils.extractThumbnail(it, side, side, ThumbnailUtils.OPTIONS_RECYCLE_INPUT) }
        }?.also { decoded.put(entry.photoKey, it) }?.asImageBitmap()
    } catch (_: UserError) {
        null
    }

    private val Entry.photoKey get() = "$id:$version"
}

@Composable
internal fun rememberThumbnails(app: AppModel): Thumbnails {
    val side = with(LocalDensity.current) { thumbnailSize.roundToPx() }
    return remember(app, side) { Thumbnails(app, side) }
}

/** The attached photo, or the activity's icon until there is one to show. */
@Composable
internal fun Thumbnail(app: AppModel, entry: Entry, thumbnails: Thumbnails) = key(entry.id, entry.version) {
    val photo by produceState(thumbnails[entry], thumbnails, entry, app.snapshot.connected) {
        val loaded = thumbnails.load(entry)
        // A failure arrives even after this was replaced by a newer photo.
        ensureActive()
        // Losing the connection doesn't take away what is on screen.
        if (loaded != null) value = loaded
    }
    photo?.let {
        Image(it, "Attached photo", Modifier.size(thumbnailSize).clip(RoundedCornerShape(Radius.photo)))
    } ?: SymbolBadge(entry.kind.icon, tone = entry.kind.tone)
}

internal suspend fun decodePhoto(jpeg: ByteArray, longSide: Int): ImageBitmap? = withContext(Dispatchers.Default) {
    decodeSampled(longSide) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, it) }?.asImageBitmap()
}

/** Skips pixels while decoding, so the long side ends up between [longSide] and twice that and the full image is never in memory. */
internal fun decodeSampled(longSide: Int, decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = decode(options)
    options.inSampleSize = Integer.highestOneBit((maxOf(options.outWidth, options.outHeight) / longSide).coerceAtLeast(1))
    options.inJustDecodeBounds = false
    return decode(options)
}

/** Any picture the phone can read, ready to attach. */
internal suspend fun preparePhoto(context: Context, uri: Uri): ByteArray {
    fun open() = context.contentResolver.openInputStream(uri) ?: throw IOException("No image")
    return prepare({ options -> open().use { BitmapFactory.decodeStream(it, null, options) } }) {
        open().use(::ExifInterface).let { Turn(it.rotationDegrees, it.isFlipped) }
    }
}

internal suspend fun preparePhoto(photo: CameraPhoto): ByteArray =
    prepare({ BitmapFactory.decodeByteArray(photo.jpeg, 0, photo.jpeg.size, it) }) { Turn(photo.rotation) }

/** What makes stored pixels upright: mirror them when [flipped], then turn them clockwise. */
private class Turn(val degrees: Int, val flipped: Boolean = false)

/**
 * Draws a picture again as an upright JPEG that fits the server's limits, which leaves the camera's
 * metadata behind, including where it was taken.
 */
private suspend fun prepare(decode: (BitmapFactory.Options) -> Bitmap?, turn: () -> Turn): ByteArray = withContext(Dispatchers.IO) {
    try {
        val source = decodeSampled(MAX_SIDE, decode) ?: throw IOException("Not an image")
        val turned = turn()
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(source.width, source.height))
        val upright = Matrix().apply {
            postScale(if (turned.flipped) -scale else scale, scale)
            postRotate(turned.degrees.toFloat())
        }
        val frame = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat()).also(upright::mapRect)
        val result = createBitmap(frame.width().roundToInt(), frame.height().roundToInt()).applyCanvas {
            drawColor(Color.WHITE)
            translate(-frame.left, -frame.top)
            drawBitmap(source, upright, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        source.recycle()
        val jpeg = ByteArrayOutputStream().also { result.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        result.recycle()
        if (jpeg.size > EntryLimits.maxPhotoBytes) throw IOException("Too large")
        jpeg
    } catch (_: Exception) {
        // A provider can fail in its own ways. None of them says more to the person than this.
        throw UserError("Couldn’t prepare this photo. Try a smaller JPEG or PNG.")
    }
}
