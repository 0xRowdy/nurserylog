package dev.nurserylog.app.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.nurserylog.app.NurseryLogApplication

/**
 * Looks for changes while the app is closed. It asks for no network constraint, because Android only
 * counts one with internet access, and a family server may be on one without.
 */
class RefreshWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val process = applicationContext as NurseryLogApplication
        if (!process.isServerBlocked()) process.alerts.refresh()
        return Result.success()
    }
}
