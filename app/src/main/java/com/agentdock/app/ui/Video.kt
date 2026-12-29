package com.agentdock.app.ui

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.text.format.DateUtils
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val VIDEOS = setOf("mp4", "m4v", "webm", "mkv", "mov", "3gp")
internal fun isVideo(f: File) = f.extension.lowercase() in VIDEOS

/** What a video looks like before it plays. */
private class Still(val picture: Bitmap?, val ratio: Float, val length: Int)

private suspend fun stillOf(f: File): Still = withContext(Dispatchers.IO) {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(f.path)
        fun number(key: Int) = r.extractMetadata(key)?.toIntOrNull() ?: 0
        val b = r.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 960, 960)
        val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
        val ratio = if (w > 0 && h > 0) (if (turned) h.toFloat() / w else w.toFloat() / h) else if (b != null) b.width.toFloat() / b.height else 16f / 9
        Still(b, ratio.coerceIn(0.3f, 4f), number(MediaMetadataRetriever.METADATA_KEY_DURATION))
    } catch (e: Exception) { Still(null, 16f / 9, 0) } finally { runCatching { r.release() } }
}

/** Plays one file. Nothing is opened before the first [toggle]. Only for the main thread. */
private class Player(private val file: File, from: Int = 0) {
    var begun by mutableStateOf(false); private set
    /** There is a frame of the video on the screen. */
    var visible by mutableStateOf(false); private set
    var playing by mutableStateOf(false); private set
    var broken by mutableStateOf(false); private set
    var at by mutableIntStateOf(from); private set
    var length by mutableIntStateOf(0); private set
    private var media: MediaPlayer? = null
    private var ready = false
    private var wanted = false

    fun open(on: Surface) {
        close()
        val m = MediaPlayer()
        media = m
        try {
            m.setOnPreparedListener {
                ready = true
                length = m.duration.coerceAtLeast(0)
                if (at > 0) m.seekTo(at.toLong(), MediaPlayer.SEEK_CLOSEST)
                if (wanted) { m.start(); playing = true }
            }
            m.setOnInfoListener { _, what, _ -> if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) visible = true; false }
            m.setOnCompletionListener { playing = false; wanted = false; at = 0 }
            m.setOnErrorListener { _, _, _ -> fail(); true }
            m.setDataSource(file.path)
            m.setSurface(on)
            m.prepareAsync()
        } catch (e: Exception) { fail() }
    }

    private fun fail() { close(); broken = true }

    fun toggle() {
        if (playing) { pause(); return }
        wanted = true
        begun = true
        if (ready) { media?.start(); playing = true }
    }

    fun pause() {
        wanted = false
        if (playing) { tick(); runCatching { media?.pause() }; playing = false }
    }

    fun seek(to: Int) { at = to; if (ready) media?.seekTo(to.toLong(), MediaPlayer.SEEK_CLOSEST) }

    fun tick() { if (ready && playing) runCatching { media?.currentPosition }.getOrNull()?.let { at = it } }

    fun close() {
        ready = false; playing = false; visible = false
        media?.release()
        media = null
    }
}

@Composable
private fun rememberPlayer(file: File, from: Int = 0): Player {
    val player = remember(file.path) { Player(file, from) }
    DisposableEffect(player) { onDispose { player.close() } }
    LifecycleResumeEffect(player) { onPauseOrDispose { player.pause() } }
    LaunchedEffect(player.playing) { while (player.playing) { player.tick(); delay(250) } }
    return player
}

private fun time(ms: Int) = DateUtils.formatElapsedTime(ms / 1000L)

@Composable
private fun BoxScope.Moving(player: Player, still: Still?) {
    if (player.begun && !player.broken) AndroidView({ ctx ->
        TextureView(ctx).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                private var on: Surface? = null
                override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) { on = Surface(t).also(player::open) }
                override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) = Unit
                override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
                override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean { player.pause(); player.close(); on?.release(); return true }
            }
        }
    }, Modifier.matchParentSize(), update = { it.keepScreenOn = player.playing })
    if (!player.visible) still?.picture?.let { Image(it.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Fit) }
    if (player.broken) Text("This video can't be played here. Tap to open it in another app.", Modifier.align(Alignment.Center).padding(16.dp), color = Color.White, style = MaterialTheme.typography.bodySmall)
    else if (!player.playing) Box(Modifier.align(Alignment.Center).size(52.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), Alignment.Center) {
        Icon(Icons.Outlined.PlayArrow, null, Modifier.size(30.dp), tint = Color.White)
    }
}

/** A video in a chat: tap to play it right there. */
@Composable
internal fun Video(file: File, about: String = "", modifier: Modifier = Modifier, height: Dp = 320.dp) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val still by produceState<Still?>(null, file.path, file.lastModified()) { value = stillOf(file) }
    val player = rememberPlayer(file)
    var large by remember { mutableStateOf(false) }
    val s = still
    if (s == null) Box(modifier.heightIn(min = 48.dp))
    else Box(modifier.heightIn(max = height).aspectRatio(s.ratio).clip(RoundedCornerShape(14.dp)).background(Color.Black)
        .clickable(onClickLabel = (if (player.playing) "Pause " else "Play ") + about.ifEmpty { file.name }) { if (player.broken) scope.launch { ctx.share(file, open = true) } else player.toggle() }) {
        Moving(player, s)
        if (!player.broken) {
            val length = maxOf(s.length, player.length)
            if (length > 0) Text(time(if (player.begun) player.at else length), Modifier.align(Alignment.BottomStart).padding(8.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall)
            IconButton(onClick = { player.pause(); large = true }, Modifier.align(Alignment.BottomEnd)) { Icon(Icons.Outlined.Fullscreen, "Full screen", tint = Color.White) }
        }
    }
    if (large) VideoView(file, player.at) { large = false }
}

/** The whole screen for one video. It starts by itself. */
@Composable
internal fun VideoView(file: File, from: Int = 0, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val still by produceState<Still?>(null, file.path) { value = stillOf(file) }
    val player = rememberPlayer(file, from)
    LaunchedEffect(player) { player.toggle() }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        still?.let { s ->
            Box(Modifier.aspectRatio(s.ratio).clickable(onClickLabel = if (player.playing) "Pause" else "Play") { if (player.broken) scope.launch { ctx.share(file, open = true) } else player.toggle() }) { Moving(player, s) }
        }
        ViewerTop("", file, onClose)
        if (!player.broken) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = player::toggle) { Icon(if (player.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (player.playing) "Pause" else "Play", tint = Color.White) }
            val length = maxOf(player.length, still?.length ?: 0, 1)
            Slider(player.at.toFloat().coerceIn(0f, length.toFloat()), { player.seek(it.toInt()) }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..length.toFloat())
            Text("${time(player.at)} / ${time(length)}", Modifier.padding(end = 12.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
    }
}
