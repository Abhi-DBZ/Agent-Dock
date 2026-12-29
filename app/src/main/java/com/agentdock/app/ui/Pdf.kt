package com.agentdock.app.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** The pages of an open document. */
internal interface Pages {
    val count: Int
    /** Draws page [n], [long] pixels on its longer side. */
    fun draw(n: Int, long: Int): Bitmap
    fun close()
}

private class PdfPages(file: File) : Pages {
    private val pdf = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let { f -> try { PdfRenderer(f) } catch (e: Exception) { f.close(); throw e } }
    override val count get() = pdf.pageCount
    override fun draw(n: Int, long: Int): Bitmap = pdf.openPage(n).use { p ->
        val scale = long.toFloat() / maxOf(p.width, p.height, 1)
        Bitmap.createBitmap((p.width * scale).toInt().coerceAtLeast(1), (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
            it.eraseColor(android.graphics.Color.WHITE) // Pages have no colour of their own.
            p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }
    override fun close() = pdf.close()
}

/** Tests on the PC have no PDF reader, and put their own here. */
internal var readPdf: (File) -> Pages = ::PdfPages

/** Android reads one page at a time, and none after closing. */
private class OpenPdf(private val pages: Pages) {
    private val one = Mutex()
    private var closed = false
    val count = pages.count
    suspend fun page(n: Int): Look? = withContext(Dispatchers.IO) { one.withLock { if (closed) null else runCatching { Look(pages.draw(n, 2600)) }.getOrNull() } }
    fun close() { CoroutineScope(Dispatchers.IO).launch { one.withLock { if (!closed) { closed = true; runCatching { pages.close() } } } } }
}

/** A PDF on the whole screen, page by page. One that can't be read here, such as one with a password, goes to another app. */
@Composable
internal fun PdfView(file: File, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    val ctx = LocalContext.current
    val pdf by produceState<OpenPdf?>(null, file) {
        val p = withContext(Dispatchers.IO) { runCatching { OpenPdf(readPdf(file)) }.getOrNull() }
        if (p == null || p.count == 0) { p?.close(); ctx.share(file, open = true); onClose(); return@produceState }
        value = p
        awaitDispose { p.close() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        val p = pdf
        if (p == null) { CircularProgressIndicator(color = Color.White); ViewerTop("", file, onClose) }
        else {
            val pager = rememberPagerState { p.count }
            var zoomed by remember { mutableStateOf(false) }
            HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 16.dp, userScrollEnabled = !zoomed) { n ->
                Zoomable(n, { p.page(n) }, "Page ${n + 1} of ${p.count}", shown = pager.settledPage == n) { if (pager.currentPage == n) zoomed = it }
            }
            ViewerTop("${pager.currentPage + 1} of ${p.count}", file, onClose)
        }
    }
}
