package dev.nurserylog.app.ui.components

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.runtime.Composable

/** Returns a function that opens the system photo picker. [onPick] gets null when nothing was chosen. */
@Composable
fun rememberImagePicker(onPick: (Uri?) -> Unit): () -> Unit {
    val library = rememberLauncherForActivityResult(PickVisualMedia(), onPick)
    val files = rememberLauncherForActivityResult(GetContent(), onPick)
    return {
        try {
            library.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            // Not every system has the photo picker, even where Android promises one.
            files.launch("image/*")
        }
    }
}
