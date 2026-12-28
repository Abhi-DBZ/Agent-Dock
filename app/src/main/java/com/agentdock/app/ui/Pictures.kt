package com.agentdock.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import kotlinx.coroutines.withContext
import java.io.File

/** Finds the file behind a path Claude wrote, as seen from the chat being shown. */
val LocalFile = staticCompositionLocalOf<(String) -> File?> { { null } }

private val PICTURES = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
internal fun isPicture(f: File) = f.extension.lowercase() in PICTURES

private suspend fun decode(f: File, max: Int): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > max) d.setTargetSize((info.size.width.toLong() * max / long).toInt().coerceAtLeast(1), (info.size.height.toLong() * max / long).toInt().coerceAtLeast(1))
        }
    }.getOrNull()
}

private sealed interface Shown { data object Loading : Shown; data object Broken : Shown; class Ready(val bitmap: Bitmap) : Shown }

/** A picture in a chat; tap to see it large. */
@Composable
internal fun Picture(file: File, about: String, modifier: Modifier = Modifier, height: Dp = 320.dp, sharp: Int = 1400) {
    val shown by produceState<Shown>(Shown.Loading, file.path, file.lastModified()) { value = decode(file, sharp)?.let { Shown.Ready(it) } ?: Shown.Broken }
    var large by remember { mutableStateOf(false) }
    when (val s = shown) {
        is Shown.Ready -> Image(s.bitmap.asImageBitmap(), about.ifEmpty { "Picture" }, modifier.heightIn(max = height).clip(RoundedCornerShape(14.dp)).clickable { large = true }, contentScale = ContentScale.Fit)
        Shown.Loading -> Box(modifier.heightIn(min = 48.dp))
        Shown.Broken -> Text("This picture can't be shown: ${file.name}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
    }
    if (large) PictureView(file) { large = false }
}

/** The whole screen for one picture: pinch to zoom, drag to move. */
@Composable
internal fun PictureView(file: File, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bmp by produceState<Bitmap?>(null, file.path) { value = decode(file, 3000) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
        detectTransformGestures { _, pan, z, _ -> zoom = (zoom * z).coerceIn(1f, 8f); move = if (zoom == 1f) Offset.Zero else move + pan }
    }) {
        bmp?.let { Image(it.asImageBitmap(), "Picture", Modifier.fillMaxSize().graphicsLayer(zoom, zoom, translationX = move.x, translationY = move.y), contentScale = ContentScale.Fit) }
        Row(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp)) {
            IconButton(onClick = { scope.launch { ctx.share(file) } }) { Icon(Icons.Outlined.Share, "Share", tint = Color.White) }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close", tint = Color.White) }
        }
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
