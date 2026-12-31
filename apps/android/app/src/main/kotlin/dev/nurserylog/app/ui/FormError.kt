package dev.nurserylog.app.ui

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import dev.nurserylog.app.ui.components.ErrorBanner

/** Why the last attempt failed. It takes the focus, which scrolls it into view and closes the keyboard. */
@Composable
fun FormError(error: String, attempt: Int = 0) {
    if (error.isNotEmpty()) key(attempt) {
        val focus = remember { FocusRequester() }
        ErrorBanner(error, Modifier.testTag("form-error").focusRequester(focus).focusable())
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@Composable
fun FormError(request: FormRequest) = FormError(request.error, request.attempt)
