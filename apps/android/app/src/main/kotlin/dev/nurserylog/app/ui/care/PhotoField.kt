package dev.nurserylog.app.ui.care

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.components.Glyph
import dev.nurserylog.app.ui.components.SecondaryButton
import dev.nurserylog.app.ui.components.rememberImagePicker
import dev.nurserylog.app.ui.components.rememberKeyboardDismissal
import dev.nurserylog.core.PhotoEdit
import dev.nurserylog.core.UserError
import kotlinx.coroutines.ensureActive

@Composable
internal fun PhotoField(app: AppModel, form: EntryForm) {
    if (form.preparing) return PreparingPhoto(form)
    if (!form.draft.hasPhoto) return AddPhoto(form)
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.controls), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AttachedPhoto(app, form)
        SecondaryButton(
            "Remove photo",
            { form.draft = form.draft.copy(photo = if (form.previous?.hasPhoto == true) PhotoEdit.Remove else PhotoEdit.Keep) },
            icon = R.drawable.ic_x, enabled = !form.busy,
        )
    }
}

/** The rest of the form stays usable, because a photo from the cloud can take as long as it likes. */
@Composable
private fun PreparingPhoto(form: EntryForm) = Column(
    Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(Spacing.controls), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Box(
        Modifier.fillMaxWidth().height(160.dp).background(palette.soft, RoundedCornerShape(Radius.photo)), Alignment.Center,
    ) { Text("Preparing photo…", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = palette.muted) }
    SecondaryButton("Cancel photo", { form.cancelPhoto() }, icon = R.drawable.ic_x)
}

@Composable
private fun AttachedPhoto(app: AppModel, form: EntryForm) {
    val photo = form.draft.photo
    val shape = RoundedCornerShape(Radius.photo)
    var image by remember(form, photo) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(form, photo, app.snapshot.connected) {
        if (image != null) return@LaunchedEffect
        val loaded = try {
            val jpeg = if (photo is PhotoEdit.Replace) photo.jpeg else form.previous?.let { app.session.photo(it) }
            jpeg?.let { decodePhoto(it, longSide = 1200) }
        } catch (_: UserError) {
            null
        }
        // A failure arrives even after this was replaced by a newer photo.
        ensureActive()
        image = loaded
    }
    image?.let { Image(it, "Attached memory", Modifier.heightIn(max = 340.dp).clip(shape)) }
        ?: Box(Modifier.fillMaxWidth().height(160.dp).background(palette.soft, shape), Alignment.Center) {
            Glyph(R.drawable.ic_image, size = 32.dp)
        }
}

@Composable
private fun AddPhoto(form: EntryForm) {
    val context = LocalContext.current.applicationContext
    val dismissKeyboard = rememberKeyboardDismissal()
    var choosing by remember { mutableStateOf(false) }
    var camera by rememberSaveable { mutableStateOf(false) }

    val openLibrary = rememberImagePicker { uri -> if (uri != null) form.attach { preparePhoto(context, uri) } }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        camera = granted
        if (!granted) form.fail("Camera access is off. Allow it in Settings or choose a photo.", inSettings = true)
    }

    Box {
        SecondaryButton(
            "Add a photo",
            {
                dismissKeyboard()
                if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) choosing = true else openLibrary()
            },
            Modifier.fillMaxWidth(), icon = R.drawable.ic_camera, enabled = !form.busy,
        )
        DropdownMenu(
            choosing, { choosing = false }, shape = RoundedCornerShape(Radius.button), containerColor = palette.paper,
            border = BorderStroke(1.dp, palette.line),
        ) {
            SourceItem("Take a photo", R.drawable.ic_camera) { choosing = false; permission.launch(Manifest.permission.CAMERA) }
            SourceItem("Choose a photo", R.drawable.ic_image) { choosing = false; openLibrary() }
        }
    }
    if (camera) CameraCapture(
        onPhoto = { photo -> camera = false; form.attach { preparePhoto(photo) } },
        onFail = { camera = false; form.fail("Camera unavailable. Choose a photo instead.") },
        onClose = { camera = false },
    )
}

@Composable
private fun SourceItem(label: String, @DrawableRes icon: Int, onClick: () -> Unit) =
    DropdownMenuItem({ Text(label, style = Type.input) }, onClick, leadingIcon = { Glyph(icon) })
