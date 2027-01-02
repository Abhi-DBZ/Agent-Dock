package com.agentdock.app.ui

import android.graphics.Paint
import android.os.PowerManager
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.agentdock.app.R
import com.agentdock.app.app
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlin.random.Random

// The themes. Each has its own colours, letters, corners and background. CLASSIC leaves everything as Material draws it.

/** Kept in the settings by its place here, so new ones go to the end. [size] makes its letters as large as the usual ones look. */
enum class Skin(val title: String, internal val size: Float = 1f) {
    CLASSIC("Classic"), TERMINAL("Terminal", 0.88f), PIXEL("Pixel game", 1.18f), MATRIX("Matrix");

    /** Whether it can be light and dark. The others glow, which only works in the dark. */
    val turnsLight get() = this == CLASSIC || this == PIXEL
    fun dark(chosen: Boolean) = !turnsLight || chosen

    /** Its colours. Those of [CLASSIC] are chosen by the user, see AgentTheme. */
    internal fun colours(dark: Boolean, black: Boolean): ColorScheme = when (this) {
        CLASSIC -> if (dark) darkColorScheme() else lightColorScheme()
        TERMINAL -> if (black) Inks(0xFF000000, 0xFF0E0902, 0xFF1D1305, 0xFFFFC266, 0xFFC08F47, 0xFFFFB000, 0xFF241500, 0xFF362207, 0xFFFFE0AE, 0xFF7D5212).scheme(true)
            else Inks(0xFF120C04, 0xFF1D1407, 0xFF2D1F0B, 0xFFFFC266, 0xFFCB9A52, 0xFFFFB000, 0xFF241500, 0xFF49300C, 0xFFFFE0AE, 0xFF8D6019).scheme(true)
        PIXEL -> if (!dark) Inks(0xFFC9D39A, 0xFFB3C07E, 0xFFDCE4B4, 0xFF1C3320, 0xFF3A5437, 0xFF2A5635, 0xFFE6EDC4, 0xFF2F5D3A, 0xFFE9F0C8, 0xFF1C3320).scheme(false)
            else if (black) Inks(0xFF000000, 0xFF0E1610, 0xFF1A281D, 0xFFDCE8B0, 0xFF93A97A, 0xFFA9C46C, 0xFF0C140E, 0xFF2F4A2C, 0xFFF0F6D2, 0xFF6F8750).scheme(true)
            else Inks(0xFF1B2A1F, 0xFF26392A, 0xFF334B37, 0xFFDCE8B0, 0xFFAFC494, 0xFFB3CE76, 0xFF16241A, 0xFF426038, 0xFFF0F6D2, 0xFF8FA869).scheme(true)
        MATRIX -> Inks(0xFF000000, 0xFF040D06, 0xFF0A1F0F, 0xFF5CFF86, 0xFF3DB35E, 0xFF00E64A, 0xFF00210A, 0xFF0B3A18, 0xFFC9FFD6, 0xFF128A37).scheme(true)
    }

    /** The corner of a card that is [round] in the classic look. */
    internal fun corner(round: Dp): CornerBasedShape = when (this) {
        CLASSIC -> RoundedCornerShape(round)
        TERMINAL -> RoundedCornerShape(minOf(round, 4.dp))
        PIXEL -> StairShape(if (round < 13.dp) 4.dp else 6.dp)
        MATRIX -> RoundedCornerShape(minOf(round, 8.dp))
    }

    internal val shapes: Shapes by lazy { if (this == CLASSIC) Shapes() else Shapes(corner(4.dp), corner(8.dp), corner(12.dp), corner(16.dp), corner(28.dp)) }

    internal val letters: Typography by lazy {
        when (this) {
            CLASSIC -> Typography()
            TERMINAL -> Typography().with(FontFamily(Font(R.font.jetbrains_mono)), size, FontFamily(Font(R.font.vt323)), 1.35f, Shadow(Color(0x80FFB000), blurRadius = 18f))
            PIXEL -> FontFamily(Font(R.font.jersey15)).let { Typography().with(it, size, it, 1.25f, null) }
            MATRIX -> FontFamily(Font(R.font.share_tech_mono)).let { Typography().with(it, size, it, 1f, null) }
        }
    }

    companion object { fun of(n: Int) = entries.getOrElse(n) { CLASSIC } }
}

internal val LocalLook = staticCompositionLocalOf { Skin.CLASSIC }

private class Inks(val page: Long, val card: Long, val high: Long, val text: Long, val quiet: Long, val main: Long, val onMain: Long, val bubble: Long, val inBubble: Long, val edge: Long) {
    fun scheme(dark: Boolean): ColorScheme {
        val page = Color(page); val card = Color(card); val high = Color(high); val text = Color(text); val quiet = Color(quiet)
        val main = Color(main); val onMain = Color(onMain); val bubble = Color(bubble); val inBubble = Color(inBubble); val edge = Color(edge)
        return (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = main, onPrimary = onMain, primaryContainer = bubble, onPrimaryContainer = inBubble, inversePrimary = bubble,
            secondary = quiet, onSecondary = page, secondaryContainer = lerp(high, bubble, if (dark) 0.5f else 0.12f), onSecondaryContainer = text,
            tertiary = main, onTertiary = onMain, tertiaryContainer = bubble, onTertiaryContainer = inBubble,
            background = page, onBackground = text, surface = page, onSurface = text, surfaceVariant = high, onSurfaceVariant = quiet, surfaceTint = main,
            inverseSurface = text, inverseOnSurface = page, outline = edge, outlineVariant = lerp(card, edge, 0.6f),
            surfaceBright = high, surfaceDim = page, surfaceContainerLowest = page, surfaceContainerLow = card, surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = high,
        )
    }
}

/** All styles in [body], the large ones in [head]. */
private fun Typography.with(body: FontFamily, size: Float, head: FontFamily, headSize: Float, glow: Shadow?): Typography {
    fun TextStyle.small() = copy(fontFamily = body, fontSize = fontSize * size, letterSpacing = 0.sp)
    fun TextStyle.large() = copy(fontFamily = head, fontSize = fontSize * headSize, lineHeight = lineHeight * maxOf(1f, headSize * 0.9f), letterSpacing = 0.sp, shadow = glow)
    return copy(
        displayLarge = displayLarge.large(), displayMedium = displayMedium.large(), displaySmall = displaySmall.large(),
        headlineLarge = headlineLarge.large(), headlineMedium = headlineMedium.large(), headlineSmall = headlineSmall.large(),
        titleLarge = titleLarge.large(), titleMedium = titleMedium.small(), titleSmall = titleSmall.small(),
        bodyLarge = bodyLarge.small(), bodyMedium = bodyMedium.small(), bodySmall = bodySmall.small(),
        labelLarge = labelLarge.small(), labelMedium = labelMedium.small(), labelSmall = labelSmall.small(),
    )
}

/** Corners that go down in three steps, like in a game from long ago. */
internal class StairShape(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {
    constructor(size: Dp) : this(CornerSize(size), CornerSize(size), CornerSize(size), CornerSize(size))

    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize) = StairShape(topStart, topEnd, bottomEnd, bottomStart)

    override fun createOutline(size: Size, topStart: Float, topEnd: Float, bottomEnd: Float, bottomStart: Float, layoutDirection: LayoutDirection): Outline {
        if (topStart + topEnd + bottomEnd + bottomStart == 0f) return Outline.Rectangle(size.toRect())
        val w = size.width
        val h = size.height
        return Outline.Generic(Path().apply {
            moveTo(0f, topStart)
            for (i in 1..STEPS) { val s = topStart / STEPS; lineTo(s * i, topStart - s * (i - 1)); lineTo(s * i, topStart - s * i) }
            lineTo(w - topEnd, 0f)
            for (i in 1..STEPS) { val s = topEnd / STEPS; lineTo(w - topEnd + s * (i - 1), s * i); lineTo(w - topEnd + s * i, s * i) }
            lineTo(w, h - bottomEnd)
            for (i in 1..STEPS) { val s = bottomEnd / STEPS; lineTo(w - s * i, h - bottomEnd + s * (i - 1)); lineTo(w - s * i, h - bottomEnd + s * i) }
            lineTo(bottomStart, h)
            for (i in 1..STEPS) { val s = bottomStart / STEPS; lineTo(bottomStart - s * (i - 1), h - s * i); lineTo(bottomStart - s * i, h - s * i) }
            close()
        })
    }

    override fun equals(other: Any?) = other is StairShape && topStart == other.topStart && topEnd == other.topEnd && bottomEnd == other.bottomEnd && bottomStart == other.bottomStart
    override fun hashCode() = ((topStart.hashCode() * 31 + topEnd.hashCode()) * 31 + bottomEnd.hashCode()) * 31 + bottomStart.hashCode()

    private companion object { const val STEPS = 3 }
}

@Composable
internal fun corners(round: Dp): Shape = LocalLook.current.corner(round)

/** As round as it gets, where the theme has round corners. */
@Composable
internal fun oval(): Shape = LocalLook.current.let { if (it == Skin.CLASSIC) CircleShape else it.corner(28.dp) }

/** What the user said has one pointed corner, in the classic look. */
@Composable
internal fun bubble(): Shape = LocalLook.current.let { if (it == Skin.CLASSIC) RoundedCornerShape(22.dp, 22.dp, 6.dp, 22.dp) else it.corner(22.dp) }

/** The line around a card. The classic look has none. */
@Composable
internal fun rim(): BorderStroke? = when (LocalLook.current) {
    Skin.CLASSIC -> null
    Skin.PIXEL -> BorderStroke(2.dp, MaterialTheme.colorScheme.outline)
    else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
}

@Composable
internal fun Modifier.rim(shape: Shape): Modifier = rim()?.let { border(it, shape) } ?: this

/** Behind the one of a list that is open now. */
internal val ColorScheme.current: Color @Composable get() = if (LocalLook.current == Skin.CLASSIC) primaryContainer.copy(alpha = 0.6f) else secondaryContainer

// Material's buttons are always oval. These follow the theme, and take their place in the whole package.

@Composable
internal fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, colors: ButtonColors = ButtonDefaults.buttonColors(), content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    androidx.compose.material3.Button(onClick, modifier, enabled, oval(), colors, content = content)

@Composable
internal fun FilledTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    androidx.compose.material3.FilledTonalButton(onClick, modifier, enabled, oval(), content = content)

@Composable
internal fun FilledTonalIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, colors: IconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(), content: @Composable () -> Unit) =
    androidx.compose.material3.FilledTonalIconButton(onClick, modifier, enabled, oval(), colors, content = content)

@Composable
internal fun FilledIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, colors: IconButtonColors = IconButtonDefaults.filledIconButtonColors(), content: @Composable () -> Unit) =
    androidx.compose.material3.FilledIconButton(onClick, modifier, enabled, oval(), colors, content = content)

/** A picture of [wide] by [high] pixels, drawn once and then repeated over the whole area. */
private fun tile(wide: Int, high: Int, draw: Canvas.(androidx.compose.ui.graphics.Paint) -> Unit): ShaderBrush {
    val picture = ImageBitmap(maxOf(1, wide), maxOf(1, high))
    Canvas(picture).draw(androidx.compose.ui.graphics.Paint())
    return ShaderBrush(ImageShader(picture, TileMode.Repeated, TileMode.Repeated))
}

/** The fine dark lines of an old screen, over everything. Only in the terminal theme. */
@Composable
internal fun Modifier.scanlines(): Modifier = if (LocalLook.current != Skin.TERMINAL) this else drawWithCache {
    val lines = tile(1, 2.dp.roundToPx()) { p -> p.color = Color.Black.copy(alpha = 0.2f); drawRect(0f, 0f, 1f, maxOf(1f, 0.6.dp.toPx()), p) }
    onDrawWithContent { drawContent(); drawRect(lines) }
}

/** What is behind a chat. [start] is for a page with little text on it, where the background may be stronger. Code only falls there, and while Claude is [working]. */
@Composable
internal fun Backdrop(start: Boolean, working: Boolean) {
    val page = MaterialTheme.colorScheme.surface
    when (LocalLook.current) {
        Skin.PIXEL -> {
            val dot = lerp(page, MaterialTheme.colorScheme.outline, 0.1f)
            Box(Modifier.fillMaxSize().background(page).drawWithCache {
                val half = 4.dp.roundToPx()
                val size = 1.dp.toPx()
                val dots = tile(2 * half, 2 * half) { p -> p.color = dot; drawRect(0f, 0f, size, size, p); drawRect(half.toFloat(), half.toFloat(), half + size, half + size, p) }
                onDrawBehind { drawRect(dots) }
            })
        }
        Skin.MATRIX -> Rain(page, if (start) 0.62f else 0.26f, falls = start || working)
        else -> Box(Modifier.fillMaxSize().background(page))
    }
}

private const val SIGNS = "\u30A2\u30A4\u30A6\u30A8\u30AA\u30AB\u30AD\u30AF\u30B1\u30B3\u30B5\u30B7\u30B9\u30BB\u30BD\u30BF\u30C1\u30C4\u30C6\u30C8\u30CA\u30CB\u30CC\u30CD\u30CE\u30CF\u30D2\u30D5\u30D8\u30DB\u30DE\u30DF\u30E0\u30E1\u30E2\u30E4\u30E6\u30E8\u30E9\u30EA\u30EB\u30EC\u30ED\u30EF\u30F30123456789"
private const val LONGEST = 34

/** One column of falling signs. */
private class Drop(r: Random) {
    val from = r.nextInt(1000)
    val pace = if (r.nextInt(3) == 0) 2 else 1
    val length = r.nextInt(12, LONGEST)
    val near = if (r.nextInt(3) == 0) 0.6f else 1f
    val signs = List(64) { SIGNS[r.nextInt(SIGNS.length)].toString() }
}

/** Falls only while somebody can see it, and never when the phone saves battery or its animations are off. */
@Composable
private fun Rain(page: Color, power: Float, falls: Boolean) {
    val ctx = LocalContext.current
    val wanted by ctx.app.settings.moving.collectAsState()
    var saving by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { saving = ctx.getSystemService(PowerManager::class.java).isPowerSaveMode; onPauseOrDispose {} }
    val time = remember { mutableIntStateOf(0) }
    val run = falls && wanted && !saving
    LaunchedEffect(run) {
        if (!run || currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        // Waiting for the next picture of the screen also stops it while the app is in the background.
        while (true) { withInfiniteAnimationFrameMillis {}; time.intValue++; delay(90) }
    }
    val drops = remember { Random(7).let { r -> List(160) { Drop(r) } } }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val green = MaterialTheme.colorScheme.primary
    val bright = MaterialTheme.colorScheme.onPrimaryContainer
    // A layer of its own, so nothing else is drawn again with each step.
    Box(Modifier.fillMaxSize().graphicsLayer().background(page).drawBehind {
        val wide = 12.6.dp.toPx()
        val high = 13.7.dp.toPx()
        val rows = (size.height / high).toInt() + 1
        val way = rows + LONGEST
        paint.textSize = 11.dp.toPx()
        drawIntoCanvas { c ->
            for (n in 0..minOf((size.width / wide).toInt(), drops.lastIndex)) {
                val d = drops[n]
                val head = (d.from + d.pace * time.intValue) % way
                for (k in 0 until d.length) {
                    val row = head - k
                    if (row < 0 || row >= rows) continue
                    val fade = 1f - k.toFloat() / d.length
                    paint.color = lerp(page, if (k == 0) bright else green, (fade * power * d.near).coerceIn(0f, 1f)).toArgb()
                    c.nativeCanvas.drawText(d.signs[(row + n) % d.signs.size], n * wide + 3.dp.toPx(), (row + 1) * high, paint)
                }
            }
        }
    })
}
