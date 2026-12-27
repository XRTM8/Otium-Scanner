package com.otium.lab.scanner.pdf

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Zero-dependency Android [PrintManager] adapter for printing local/content PDF URIs directly.
 */
object PdfPrintHelper {

    fun printPdf(
        context: Context,
        uri: Uri,
        jobName: String,
        pageCount: Int = PrintDocumentInfo.PAGE_COUNT_UNKNOWN
    ): Boolean {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return false
        val safeName = jobName.ifBlank { "Otium Document" }
        val resolvedPageCount = if (pageCount > 0) pageCount else PrintDocumentInfo.PAGE_COUNT_UNKNOWN

        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder("$safeName.pdf")
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(resolvedPageCount)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                runCatching {
                    val input = if (uri.scheme == "file") {
                        FileInputStream(File(uri.path ?: ""))
                    } else {
                        context.contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("Cannot open PDF stream")
                    }
                    input.use { src ->
                        FileOutputStream(destination.fileDescriptor).use { dst ->
                            val buffer = ByteArray(8192)
                            var read: Int
                            while (src.read(buffer).also { read = it } != -1) {
                                if (cancellationSignal?.isCanceled == true) {
                                    callback.onWriteCancelled()
                                    return
                                }
                                dst.write(buffer, 0, read)
                            }
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                }.onFailure { err ->
                    callback.onWriteFailed(err.localizedMessage ?: "Print failed")
                }
            }
        }

        return runCatching {
            printManager.print(safeName, adapter, null)
            true
        }.getOrDefault(false)
    }
}
