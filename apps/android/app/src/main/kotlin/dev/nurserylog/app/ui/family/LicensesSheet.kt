package dev.nurserylog.app.ui.family

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.ui.components.BottomSheet
import dev.nurserylog.app.ui.components.SectionHeading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val licenses = listOf(
    "Nunito" to "Nunito-OFL.txt",
    "Figtree" to "Figtree-OFL.txt",
    "Lucide" to "Lucide-ISC.txt",
    "AndroidX, Kotlin, OkHttp and ZXing" to "Apache-2.0.txt",
)

/** A line break inside a paragraph of the license files, which are wrapped for a terminal. */
private val hardWrap = Regex("(?<=[^\n]{60})\n(?=\\S)")

/** The licenses of the fonts, the icons and the libraries ask that their text travels with the app. */
@Composable
internal fun LicensesSheet(onClose: () -> Unit) {
    val assets = LocalContext.current.assets
    val texts by produceState(emptyList<Pair<String, String>>()) {
        value = withContext(Dispatchers.IO) {
            licenses.map { (name, file) -> name to assets.open(file).bufferedReader().use { it.readText() } }
        }
    }
    BottomSheet("Open-source licenses", onClose) {
        texts.forEach { (name, text) ->
            SectionHeading(name)
            Text(text.replace(hardWrap, " "), style = Type.small)
        }
    }
}
