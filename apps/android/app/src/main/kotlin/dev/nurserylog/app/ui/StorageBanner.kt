package dev.nurserylog.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.ui.components.RetryBanner

/** Says that this phone couldn't save or remove the sign-in, and offers to try again. Empty when all is well. */
@Composable
fun StorageBanner(app: AppModel, modifier: Modifier = Modifier) {
    val problem = app.snapshot.storageProblem ?: return
    // TalkBack only announces a new banner, so every failed try gets one.
    key(app.storageAttempts) { RetryBanner(problem.text, app::retryStorage, modifier) }
}
