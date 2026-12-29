package dev.nurserylog.app.ui.insights

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintJob
import android.print.PrintManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CompletableDeferred

/** The system logs it and suggests it as the file name, so it never names the baby. */
private const val JOB_NAME = "Pediatrician report"

/** Android's side of printing. Tests bring their own. */
internal interface Printing {
    /** Whether this phone can print right now. */
    fun isAvailable(activity: Activity): Boolean

    /** Lays out the [html]. Null when that turns out to be impossible. */
    suspend fun load(activity: Activity, html: String): Page?

    interface Page {
        /** Opens the print dialog, and returns when it has closed and needs nothing more from the page. */
        suspend fun print()

        /** Closes the dialog. */
        fun close()

        fun destroy()
    }
}

internal val LocalPrinting = staticCompositionLocalOf<Printing> { WebPrinting }

/** The system print dialog, which also saves PDFs. Its pages come from a web view, which people can turn off. */
private object WebPrinting : Printing {
    override fun isAvailable(activity: Activity) =
        activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PRINTING) && WebView.getCurrentWebViewPackage() != null

    override suspend fun load(activity: Activity, html: String): Printing.Page? {
        val view = try {
            WebView(activity)
        } catch (_: RuntimeException) {
            // Turned off or being updated since the last check. Android names no narrower type for this.
            return null
        }
        val page = WebPage(activity, view)
        var ready = false
        try {
            ready = page.load(html)
        } finally {
            if (!ready) page.destroy()
        }
        return page.takeIf { ready }
    }
}

private class WebPage(private val activity: Activity, private val view: WebView) : Printing.Page {
    private val loaded = CompletableDeferred<Boolean>()
    private val finished = CompletableDeferred<Unit>()
    private var job: PrintJob? = null

    /** False when the page was lost on the way. */
    suspend fun load(html: String): Boolean {
        view.settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                loaded.complete(true)
            }

            // Unhandled, this ends the app when Android takes the page's memory back behind the dialog.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                loaded.complete(false)
                finished.complete(Unit)
                return true
            }
        }
        view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        return loaded.await()
    }

    override suspend fun print() {
        if (activity.isFinishing) return
        val document = PageDocument(view.createPrintDocumentAdapter(JOB_NAME), finished)
        job = activity.getSystemService(PrintManager::class.java).print(JOB_NAME, document, null)
        if (job == null) return
        try {
            // Turning the phone starts the activity again, and Android closes the dialog together with it.
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
            finished.await()
        } finally {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            document.page = null
        }
    }

    /**
     * Android ignores a cancelled job while its dialog is still open, and closes that dialog only together
     * with the activity that opened it.
     */
    override fun close() {
        job?.cancel()
        activity.recreate()
    }

    override fun destroy() = view.destroy()
}

/** The document of a [page] that may go away while the dialog is still asking for it. */
private class PageDocument(var page: PrintDocumentAdapter?, private val finished: CompletableDeferred<Unit>) : PrintDocumentAdapter() {
    override fun onStart() {
        page?.onStart()
    }

    override fun onLayout(
        oldAttributes: PrintAttributes?, newAttributes: PrintAttributes, cancellation: CancellationSignal,
        callback: LayoutResultCallback, extras: Bundle?,
    ) {
        val page = page ?: return callback.onLayoutFailed(null)
        page.onLayout(oldAttributes, newAttributes, cancellation, callback, extras)
    }

    override fun onWrite(
        pages: Array<out PageRange>, destination: ParcelFileDescriptor, cancellation: CancellationSignal,
        callback: WriteResultCallback,
    ) {
        val page = page ?: return callback.onWriteFailed(null)
        page.onWrite(pages, destination, cancellation, callback)
    }

    override fun onFinish() {
        page?.onFinish()
        finished.complete(Unit)
    }
}
