package dev.nurserylog.app.ui.care

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.nurserylog.app.Edit
import dev.nurserylog.core.EntryDraft
import dev.nurserylog.core.Kind
import dev.nurserylog.core.PhotoEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PhotosTest : CareScreens() {
    /** Blue, with a red left half. */
    private fun picture(width: Int, height: Int): ByteArray {
        val bitmap = createBitmap(width, height).applyCanvas {
            drawColor(Color.BLUE)
            clipRect(0, 0, width / 2, height)
            drawColor(Color.RED)
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    @Test
    fun turnsAndShrinksWhatTheCameraSaw() = runBlocking {
        val jpeg = preparePhoto(CameraPhoto(picture(4000, 3000), rotation = 90))

        val upright = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(1350 to 1800, upright.width to upright.height)
        // What was on the left is now on top.
        assertTrue(Color.red(upright[675, 100]) > 200)
        assertTrue(Color.blue(upright[675, 1700]) > 200)
        assertEquals(ExifInterface.ORIENTATION_UNDEFINED, ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt("Orientation", 0))
    }

    @Test
    fun keepsThumbnailsNoLargerThanTheyAreShown() = runBlocking {
        openDemo()
        val now = System.currentTimeMillis()
        val draft = EntryDraft.of(state, Kind.note, now).copy(title = "Photo", photo = PhotoEdit.Replace(picture(1800, 1350)))
        session.saveEntry(draft.toInput(now))

        val thumbnail = Thumbnails(app, side = 105).load(state.entries.first { it.id == draft.id })
        assertNotNull(thumbnail)
        assertEquals(105 to 105, thumbnail!!.width to thumbnail.height)
    }

    @Test
    fun forgetsTheOldestThumbnailsFirst() = runBlocking {
        openDemo()
        val entries = List(3) { i ->
            val now = System.currentTimeMillis() - i
            val draft = EntryDraft.of(state, Kind.note, now).copy(title = "$i", photo = PhotoEdit.Replace(picture(400, 300)))
            session.saveEntry(draft.toInput(now))
            state.entries.first { it.id == draft.id }
        }
        // Each takes 100 × 100 × 4 bytes, so two fit.
        val thumbnails = Thumbnails(app, side = 100, bytes = 100_000)
        for (entry in entries) assertNotNull(thumbnails.load(entry))
        assertEquals(listOf(false, true, true), entries.map { thumbnails[it] != null })
    }

    @Test
    fun ignoresAPhotoThatWasCancelled() {
        openDemo()
        val form = EntryForm(app, state, Edit(Kind.note))
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val done = CountDownLatch(1)
        onMain {
            form.attach {
                try {
                    // A provider that can't be interrupted, like one that waits for the cloud.
                    withContext(Dispatchers.IO) { asked.countDown(); answer.await(); picture(40, 30) }
                } finally {
                    done.countDown()
                }
            }
        }
        assertTrue(asked.await(TIMEOUT, TimeUnit.MILLISECONDS))
        onMain {
            assertTrue(form.preparing && !form.busy)
            form.save()
            assertFalse("Saving now would lose the photo", form.busy)
            form.cancelPhoto()
            assertFalse("The form is free again before the provider answers", form.preparing)
        }
        answer.countDown()
        assertTrue(done.await(TIMEOUT, TimeUnit.MILLISECONDS))
        onMain { assertEquals(PhotoEdit.Keep to "", form.draft.photo to form.error) }

        onMain { form.attach { picture(40, 30) } }
        onMain { assertTrue(form.draft.hasPhoto && !form.preparing) }
    }

    private fun onMain(work: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(work)
}
