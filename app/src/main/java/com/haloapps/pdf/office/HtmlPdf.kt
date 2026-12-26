package com.haloapps.pdf.office

import android.annotation.SuppressLint
import android.content.Context
import android.print.PdfPrint
import android.print.PrintAttributes
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** HTML (our own, or a web page) → PDF using the phone's built-in Chromium print engine. */
object HtmlPdf {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun render(
        ctx: Context, out: File, widthIn: Float, heightIn: Float,
        html: String? = null, url: String? = null
    ): File = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val wv = WebView(ctx)
            wv.settings.javaScriptEnabled = url != null
            wv.settings.allowFileAccess = false
            wv.settings.loadsImagesAutomatically = true
            wv.layout(0, 0, 1080, 1920)
            var started = false

            fun print() {
                try {
                    val adapter = wv.createPrintDocumentAdapter("Halo PDF")
                    val attrs = PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize("halo_page", "Page", (widthIn * 1000).toInt().coerceAtLeast(1000), (heightIn * 1000).toInt().coerceAtLeast(1000)))
                        .setResolution(PrintAttributes.Resolution("pdf", "pdf", 600, 600))
                        .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                        .build()
                    PdfPrint.write(adapter, attrs, out, object : PdfPrint.Callback {
                        override fun onDone() {
                            wv.destroy()
                            if (cont.isActive) cont.resume(out)
                        }

                        override fun onFailed(message: String) {
                            wv.destroy()
                            if (cont.isActive) cont.resumeWithException(IllegalStateException("Couldn't make the PDF ($message)"))
                        }
                    })
                } catch (e: Throwable) {
                    wv.destroy()
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }

            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, finishedUrl: String?) {
                    if (started) return
                    started = true
                    // Give web pages a moment for late images and fonts.
                    view.postDelayed({ print() }, if (url != null) 2000L else 400L)
                }
            }
            cont.invokeOnCancellation { wv.post { wv.stopLoading(); wv.destroy() } }
            if (url != null) wv.loadUrl(url) else wv.loadDataWithBaseURL(null, html ?: "", "text/html", "utf-8", null)
        }
    }
}
