package com.agentdock.app.ui

import kotlin.math.roundToInt
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.BoxScope
import android.os.Looper
import android.os.Handler
import android.graphics.drawable.Drawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.AnimatedImageDrawable
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Finds the file behind a path Claude wrote, as seen from the chat being shown. */
val LocalFile = staticCompositionLocalOf<(String) -> File?> { { null } }

/** Every picture in the chat being shown, oldest first. */
val LocalPictures = staticCompositionLocalOf<() -> List<File>> { { emptyList() } }

private val PICTURES = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
internal fun isPicture(f: File) = f.extension.lowercase() in PICTURES

/** One picture is read at a time, so a chat full of them never needs the memory for all at once. */
private val reading = Mutex()

/** A picture that is ready to be drawn. [moving] is there for one that plays, such as a GIF. */
internal class Look(private val still: Bitmap?, private val moving: AnimatedImageDrawable? = null) {
    val width get() = still?.width ?: moving!!.intrinsicWidth
    val height get() = still?.height ?: moving!!.intrinsicHeight

    /** Something that plays does so for as long as it is shown. */
    @Composable
    fun painter(): Painter {
        val p = remember(this) { moving?.let(::MovingPainter) ?: BitmapPainter(still!!.asImageBitmap()) }
        DisposableEffect(p) { (p as? MovingPainter)?.start(); onDispose { (p as? MovingPainter)?.stop() } }
        return p
    }
}

private class MovingPainter(private val d: AnimatedImageDrawable) : Painter() {
    private var frame by mutableIntStateOf(0)
    private val main = Handler(Looper.getMainLooper())
    private val redraw = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) { frame++ }
        override fun scheduleDrawable(who: Drawable, what: Runnable, at: Long) { main.postAtTime(what, at) }
        override fun unscheduleDrawable(who: Drawable, what: Runnable) { main.removeCallbacks(what) }
    }
    fun start() { d.callback = redraw; d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; d.start() }
    fun stop() { d.stop(); d.callback = null }
    override val intrinsicSize get() = Size(d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
    override fun DrawScope.onDraw() {
        frame.let { } // Read here, so a new one is drawn.
        d.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
        drawIntoCanvas { d.draw(it.nativeCanvas) }
    }
}

private suspend fun decode(f: File, max: Int): Look? = withContext(Dispatchers.IO) {
    reading.withLock { runCatching {
        val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > max) d.setTargetSize((info.size.width.toLong() * max / long).toInt().coerceAtLeast(1), (info.size.height.toLong() * max / long).toInt().coerceAtLeast(1))
        }
        if (d is AnimatedImageDrawable) Look(null, d) else Look((d as BitmapDrawable).bitmap)
    }.getOrNull() }
}

private sealed interface Shown { data object Loading : Shown; data object Broken : Shown; class Ready(val look: Look) : Shown }

/** A picture in a chat; tap to see it large. A video plays where it is. */
@Composable
internal fun Picture(file: File, about: String, modifier: Modifier = Modifier, height: Dp = 320.dp, sharp: Int = 1400) {
    if (isVideo(file)) { Video(file, about, modifier, height); return }
    val shown by produceState<Shown>(Shown.Loading, file.path, file.lastModified()) { value = decode(file, sharp)?.let { Shown.Ready(it) } ?: Shown.Broken }
    var large by remember { mutableStateOf(false) }
    when (val s = shown) {
        is Shown.Ready -> Image(s.look.painter(), about.ifEmpty { "Picture" }, modifier.heightIn(max = height).clip(RoundedCornerShape(14.dp)).clickable { large = true }, contentScale = ContentScale.Fit)
        Shown.Loading -> Box(modifier.heightIn(min = 48.dp))
        Shown.Broken -> Text("This picture can't be shown: ${file.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
    }
    if (large) PictureView(file, LocalPictures.current()) { large = false }
}

private const val CLOSE = 2.5f

/** The whole screen for one picture: swipe for the ones [among] which it is, double tap or pinch to zoom, drag to move. */
@Composable
internal fun PictureView(file: File, among: List<File> = emptyList(), onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    // As it was when opened, so nothing moves while someone looks.
    val files = remember { among.takeIf { l -> l.any { it.path == file.path } } ?: listOf(file) }
    val pager = rememberPagerState(files.indexOfFirst { it.path == file.path }.coerceAtLeast(0)) { files.size }
    var zoomed by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 16.dp, userScrollEnabled = !zoomed) { n ->
            Zoomable(files[n].path, { decode(files[n], 3000) }, "Picture ${n + 1} of ${files.size}", shown = pager.settledPage == n) { if (pager.currentPage == n) zoomed = it }
        }
        ViewerTop(if (files.size > 1) "${pager.currentPage + 1} of ${files.size}" else "", files[pager.currentPage], onClose)
    }
}

/** The line above something that fills the screen. */
@Composable
internal fun BoxScope.ViewerTop(label: String, file: File, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().safeDrawingPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(start = 12.dp), color = Color.White, style = MaterialTheme.typography.titleSmall)
        SaveButton(file, Color.White)
        IconButton(onClick = { scope.launch { ctx.share(file) } }) { Icon(Icons.Outlined.Share, "Share", tint = Color.White) }
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close", tint = Color.White) }
    }
}

@Composable
internal fun Zoomable(key: Any, load: suspend () -> Look?, about: String, shown: Boolean, onZoomed: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    val bmp by produceState<Look?>(null, key) { value = load() }
    var zoom by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var moving by remember { mutableStateOf<Job?>(null) }

    /** Keeps the picture's edges from coming inside the screen's. */
    fun within(to: Offset, z: Float): Offset {
        val b = bmp ?: return Offset.Zero
        val fit = minOf(box.width.toFloat() / b.width, box.height.toFloat() / b.height)
        val x = maxOf(0f, (b.width * fit * z - box.width) / 2)
        val y = maxOf(0f, (b.height * fit * z - box.height) / 2)
        return Offset(to.x.coerceIn(-x, x), to.y.coerceIn(-y, y))
    }
    /** Zooms so that what is under [at] stays there. */
    fun change(to: Float, at: Offset, pan: Offset = Offset.Zero) {
        val z = to.coerceIn(1f, 8f)
        val from = at - Offset(box.width / 2f, box.height / 2f)
        move = within((move - from) * (z / zoom) + from + pan, z)
        zoom = z
        onZoomed(z > 1f)
    }
    LaunchedEffect(shown) { if (!shown) { moving?.cancel(); zoom = 1f; move = Offset.Zero } else onZoomed(zoom > 1f) }

    Box(Modifier.fillMaxSize().onSizeChanged { box = it }
        .semantics { stateDescription = if (zoom > 1f) "Zoomed in" else "Whole picture" }
        .pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { at ->
                moving?.cancel()
                val to = if (zoom > 1.05f) 1f else CLOSE
                moving = scope.launch { animate(zoom, to, animationSpec = tween(220)) { z, _ -> change(z, at) } }
            })
        }
        .pointerInput(Unit) {
            // One finger on a whole picture is left to the pages around it.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var past = false
                var pulled = Offset.Zero
                do {
                    val e = awaitPointerEvent()
                    val two = e.changes.count { it.pressed } > 1
                    if (two || zoom > 1f) {
                        val pan = e.calculatePan()
                        pulled += pan
                        if (two || pulled.getDistance() > viewConfiguration.touchSlop) { if (!past) moving?.cancel(); past = true }
                        if (past) {
                            val at = e.calculateCentroid(useCurrent = false)
                            if (at.isSpecified) change(zoom * e.calculateZoom(), at, pan)
                            e.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                } while (e.changes.any { it.pressed })
            }
        }, contentAlignment = Alignment.Center) {
        bmp?.let { Image(it.painter(), about, Modifier.fillMaxSize().graphicsLayer(zoom, zoom, translationX = move.x, translationY = move.y), contentScale = ContentScale.Fit) }
    }
}

internal fun mime(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

/** Hands a copy of [file] to another app, so none ever gets at the real one. [open] shows it there instead of sending it on. */
internal suspend fun Context.share(file: File, open: Boolean = false) {
    val ok = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(cacheDir, "share")
            // Older copies may still be in use by the app they went to; a day later they are not.
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60 * 1000L }?.forEach { it.deleteRecursively() }
            // Pictures kept from a chat have no ending of their own.
            val name = if (file.parentFile?.name == "pictures" && file.extension.isEmpty()) "picture.jpg" else file.name
            file.copyTo(File(File(dir, System.nanoTime().toString()).apply { mkdirs() }, name))
        }.getOrNull()
    }
    runCatching {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", ok!!)
        val i = if (open) Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime(ok.name)) else Intent(Intent.ACTION_SEND).setType(mime(ok.name)).putExtra(Intent.EXTRA_STREAM, uri)
        i.clipData = android.content.ClipData.newRawUri(null, uri)
        startActivity(Intent.createChooser(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(this, "The file could not be shared", Toast.LENGTH_LONG).show() }
}

internal fun Context.shareText(text: String) {
    runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
