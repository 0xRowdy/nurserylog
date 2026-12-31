package dev.nurserylog.app.ui.components

import android.content.ClipData
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import kotlinx.coroutines.launch

/**
 * A value to read or copy, such as an address or a one-time code. [modifier] goes to the field. A
 * [sensitive] value stays out of Android's clipboard preview, so only the button copies it: text that
 * can be selected could also be copied without that flag.
 */
@Composable
fun CopyValue(title: String, value: String, modifier: Modifier = Modifier, sensitive: Boolean = false) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val field = remember(value) { TextFieldState(value) }
    var copied by remember(value) { mutableStateOf(false) }

    val button = @Composable {
        SecondaryButton(
            if (copied) "Copied" else "Copy",
            {
                scope.launch {
                    clipboard.setClipEntry(clip(title, value, sensitive))
                    copied = true
                }
            },
            Modifier.heightIn(min = 48.dp).semantics { if (copied) liveRegion = LiveRegionMode.Polite },
            icon = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
            spoken = "${if (copied) "Copied" else "Copy"} ${title.lowercase()}",
        )
    }
    val text = @Composable { width: Modifier ->
        if (sensitive) Labelled(title, width.then(modifier).semantics(mergeDescendants = true) {}) {
            InputFrame(focused = false) { Text(value, style = Type.input, color = palette.ink) }
        } else TextInput(title, field, width.then(modifier), readOnly = true)
    }
    BoxWithConstraints {
        if (isCramped) Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            text(Modifier)
            button()
        } else Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.Bottom) {
            text(Modifier.weight(1f))
            button()
        }
    }
}

private fun clip(title: String, value: String, sensitive: Boolean) = ClipEntry(
    ClipData.newPlainText(title, value).apply {
        // The name of ClipDescription.EXTRA_IS_SENSITIVE, which older versions read too.
        if (sensitive) description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    },
)
