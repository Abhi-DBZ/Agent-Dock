package com.agentdock.app.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.agentdock.app.data.Settings
import com.materialkolor.PaletteStyle

/** App colours offered in Settings (wallpaper colours come first, on Android 12+). */
val APP_COLOURS = listOf(
    "Claude" to CLAUDE, "Monochrome" to MONOCHROME,
    "Navy" to 0xFF1F3A73, "Indigo" to 0xFF3D4FC4, "Blue" to 0xFF1E88E5, "Sky" to 0xFF4FC3F7,
    "Cyan" to 0xFF00ACC1, "Teal" to 0xFF00897B, "Mint" to 0xFF4DB6AC, "Forest" to 0xFF1B5E20,
    "Green" to 0xFF43A047, "Lime" to 0xFF7CB342, "Olive" to 0xFF827717, "Yellow" to 0xFFFDD835,
    "Amber" to 0xFFFFB300, "Orange" to 0xFFF4511E, "Coral" to 0xFFFF7F6B, "Red" to 0xFFE53935,
    "Wine" to 0xFF7B1F3A, "Rose" to 0xFFF06292, "Pink" to 0xFFD81B60, "Magenta" to 0xFFC218C9,
    "Purple" to 0xFF8E24AA, "Violet" to 0xFF5E35B1, "Lavender" to 0xFF9FA8DA, "Brown" to 0xFF6D4C41,
    "Sand" to 0xFFC2A878, "Slate" to 0xFF546E7A,
).map { (n, c) -> n to c.toInt() }

private const val CLAUDE = 0xFFD97757
private const val MONOCHROME = 0xFF2B2B2B

/** Claude's own look: warm paper greys with a clay orange. */
private fun ColorScheme.claude(dark: Boolean) = if (dark) copy(
    primary = Color(0xFFE39A7E), onPrimary = Color(0xFF3B1709), primaryContainer = Color(0xFF5C3526), onPrimaryContainer = Color(0xFFFFDBCF),
    secondaryContainer = Color(0xFF4A3B33), onSecondaryContainer = Color(0xFFF3DFD4),
    background = Color(0xFF262624), onBackground = Color(0xFFF5F4EF), surface = Color(0xFF262624), onSurface = Color(0xFFF5F4EF),
    onSurfaceVariant = Color(0xFFC2BFB3), outline = Color(0xFF8F8C81), outlineVariant = Color(0xFF4B4A45),
    surfaceContainerLowest = Color(0xFF1B1B19), surfaceContainerLow = Color(0xFF2D2D2A), surfaceContainer = Color(0xFF31312E),
    surfaceContainerHigh = Color(0xFF393936), surfaceContainerHighest = Color(0xFF43433F),
) else copy(
    primary = Color(0xFFB0512F), onPrimary = Color.White, primaryContainer = Color(0xFFF4DCD1), onPrimaryContainer = Color(0xFF4A2012),
    secondaryContainer = Color(0xFFEFDFD5), onSecondaryContainer = Color(0xFF4D3A31),
    background = Color(0xFFFAF9F5), onBackground = Color(0xFF1F1E1D), surface = Color(0xFFFAF9F5), onSurface = Color(0xFF1F1E1D),
    onSurfaceVariant = Color(0xFF5E5D59), outline = Color(0xFF87857C), outlineVariant = Color(0xFFD9D6CA),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF5F3EC), surfaceContainer = Color(0xFFF0EEE6),
    surfaceContainerHigh = Color(0xFFEBE8DE), surfaceContainerHighest = Color(0xFFE4E0D4),
)

/** Black backgrounds. Everything on them is a darker shade of the chosen colours, so they still belong together. */
private fun ColorScheme.pureBlack(): ColorScheme {
    fun Color.dim(keep: Float) = lerp(Color.Black, this, keep)
    return copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black,
        surfaceContainerLow = surfaceContainerLow.dim(0.64f), surfaceContainer = surfaceContainer.dim(0.64f),
        surfaceContainerHigh = surfaceContainerHigh.dim(0.66f), surfaceContainerHighest = surfaceContainerHighest.dim(0.78f), surfaceBright = surfaceBright.dim(0.75f),
        primaryContainer = primaryContainer.dim(0.76f), secondaryContainer = secondaryContainer.dim(0.75f), outlineVariant = outlineVariant.dim(0.7f),
    )
}

private fun ColorScheme.towards(to: ColorScheme, part: Float): ColorScheme {
    fun mix(a: Color, b: Color) = lerp(a, b, part)
    return to.copy(
        primary = mix(primary, to.primary), onPrimary = mix(onPrimary, to.onPrimary), primaryContainer = mix(primaryContainer, to.primaryContainer), onPrimaryContainer = mix(onPrimaryContainer, to.onPrimaryContainer),
        inversePrimary = mix(inversePrimary, to.inversePrimary), secondary = mix(secondary, to.secondary), onSecondary = mix(onSecondary, to.onSecondary), secondaryContainer = mix(secondaryContainer, to.secondaryContainer),
        onSecondaryContainer = mix(onSecondaryContainer, to.onSecondaryContainer), tertiary = mix(tertiary, to.tertiary), onTertiary = mix(onTertiary, to.onTertiary), tertiaryContainer = mix(tertiaryContainer, to.tertiaryContainer),
        onTertiaryContainer = mix(onTertiaryContainer, to.onTertiaryContainer), background = mix(background, to.background), onBackground = mix(onBackground, to.onBackground), surface = mix(surface, to.surface),
        onSurface = mix(onSurface, to.onSurface), surfaceVariant = mix(surfaceVariant, to.surfaceVariant), onSurfaceVariant = mix(onSurfaceVariant, to.onSurfaceVariant), surfaceTint = mix(surfaceTint, to.surfaceTint),
        inverseSurface = mix(inverseSurface, to.inverseSurface), inverseOnSurface = mix(inverseOnSurface, to.inverseOnSurface), error = mix(error, to.error), onError = mix(onError, to.onError),
        errorContainer = mix(errorContainer, to.errorContainer), onErrorContainer = mix(onErrorContainer, to.onErrorContainer), outline = mix(outline, to.outline), outlineVariant = mix(outlineVariant, to.outlineVariant),
        surfaceBright = mix(surfaceBright, to.surfaceBright), surfaceDim = mix(surfaceDim, to.surfaceDim), surfaceContainerLowest = mix(surfaceContainerLowest, to.surfaceContainerLowest), surfaceContainerLow = mix(surfaceContainerLow, to.surfaceContainerLow),
        surfaceContainer = mix(surfaceContainer, to.surfaceContainer), surfaceContainerHigh = mix(surfaceContainerHigh, to.surfaceContainerHigh), surfaceContainerHighest = mix(surfaceContainerHighest, to.surfaceContainerHighest),
    )
}

/** Goes over to a newly chosen look in a moment instead of at once. */
@Composable
private fun eased(to: ColorScheme): ColorScheme {
    var now by remember { mutableStateOf(to) }
    LaunchedEffect(to) {
        val from = now
        if (from !== to) { animate(0f, 1f, animationSpec = tween(280)) { part, _ -> now = from.towards(to, part) }; now = to }
    }
    return now
}

@Composable
private fun wantsDark(mode: Int) = when (mode) {
    Settings.MODE_LIGHT -> false
    Settings.MODE_DARK -> true
    else -> isSystemInDarkTheme()
}

private fun schemeOf(ctx: Context, look: Skin, dark: Boolean, black: Boolean, dynamic: Boolean, seed: Int): ColorScheme {
    if (look != Skin.CLASSIC) return look.colours(dark, black)
    val wallpaper = dynamic && Build.VERSION.SDK_INT >= 31
    var scheme = if (wallpaper) { if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) }
        else com.materialkolor.dynamicColorScheme(seedColor = Color(seed), isDark = dark, isAmoled = false,
            style = if (seed == MONOCHROME.toInt()) PaletteStyle.Monochrome else PaletteStyle.TonalSpot)
    if (!wallpaper && seed == CLAUDE.toInt()) scheme = scheme.claude(dark)
    return if (dark && black) scheme.pureBlack() else scheme
}

/** All themes as small pictures of a chat, in the light or dark that is set. */
@Composable
internal fun LookPicker(settings: Settings, onPick: (Skin) -> Unit) {
    val ctx = LocalContext.current
    val now = Skin.of(settings.look.collectAsState().value)
    val mode by settings.themeMode.collectAsState()
    val black by settings.pureBlack.collectAsState()
    val dynamic by settings.dynamicColor.collectAsState()
    val seed by settings.seedColor.collectAsState()
    val chosen = MaterialTheme.colorScheme
    val dark = wantsDark(mode)
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
        Skin.entries.chunked(2).forEach { two ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                two.forEach { look ->
                    val on = look == now
                    Column(Modifier.weight(1f).selectable(on, role = Role.RadioButton) { onPick(look) }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                        val scheme = remember(ctx, look, dark, black, dynamic, seed) { schemeOf(ctx, look, look.dark(dark), black, dynamic, seed) }
                        CompositionLocalProvider(LocalLook provides look) { MaterialTheme(scheme, look.shapes, look.letters) { Sample(Modifier.border(if (on) 3.dp else 1.dp, if (on) chosen.primary else chosen.outlineVariant, RoundedCornerShape(14.dp))) } }
                        Text(look.title, style = MaterialTheme.typography.labelLarge, color = if (on) chosen.primary else chosen.onSurface)
                    }
                }
            }
        }
    }
}

/** A chat in small. */
@Composable
private fun Sample(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(128.dp).clip(RoundedCornerShape(14.dp)).scanlines()) {
        Backdrop(start = true, working = false)
        Column(Modifier.fillMaxSize().padding(8.dp)) {
            Box(Modifier.fillMaxWidth().height(20.dp).clip(corners(10.dp)).background(cs.surfaceContainerHigh).rim(corners(10.dp)))
            Box(Modifier.align(Alignment.End).padding(top = 8.dp).width(54.dp).height(18.dp).clip(corners(9.dp)).background(cs.primaryContainer))
            Text("Hello", Modifier.padding(start = 2.dp, top = 4.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.titleLarge, color = cs.onSurface)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().height(24.dp).clip(corners(12.dp)).background(cs.surfaceContainerHigh).rim(corners(12.dp)).padding(4.dp), Arrangement.End) {
                Box(Modifier.size(16.dp).clip(corners(8.dp)).background(cs.primary))
            }
        }
    }
}

@Composable
fun AgentTheme(settings: Settings, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val mode by settings.themeMode.collectAsState()
    val black by settings.pureBlack.collectAsState()
    val dynamic by settings.dynamicColor.collectAsState()
    val seed by settings.seedColor.collectAsState()
    val look = Skin.of(settings.look.collectAsState().value)
    val dark = look.dark(wantsDark(mode))
    val scheme = remember(ctx, look, dark, black, dynamic, seed) { schemeOf(ctx, look, dark, black, dynamic, seed) }
    // The clock and the battery sign follow the app's own light or dark, also when that changes while it is open.
    val view = LocalView.current
    SideEffect {
        val window = (ctx as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
    CompositionLocalProvider(LocalLook provides look) { MaterialTheme(colorScheme = eased(scheme), shapes = look.shapes, typography = look.letters, content = content) }
}

/** For the number of added lines. The green that suits a dark page is too pale on a light one. */
internal val ColorScheme.added get() = if (surface.luminance() < 0.5f) Color(0xFF2E9E5B) else Color(0xFF17683A)

fun colourName(seed: Int) = APP_COLOURS.firstOrNull { it.second == seed }?.first ?: "Custom"

@Composable
fun ColourPicker(wallpaper: Boolean, seed: Int, swatch: Int = 40, onWallpaper: () -> Unit, onColour: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (Build.VERSION.SDK_INT >= 31) {
            Swatch(selected = wallpaper, fill = cs.surfaceContainerHighest, label = "Wallpaper colours", size = swatch, onClick = onWallpaper) {
                Icon(Lucide.Wallpaper, null, tint = if (wallpaper) cs.onPrimary else cs.onSurfaceVariant)
            }
        }
        APP_COLOURS.forEach { (name, c) ->
            val on = !wallpaper && seed == c
            Swatch(selected = on, fill = Color(c), label = name, size = swatch, onClick = { onColour(c) }) {
                if (on) Icon(Lucide.Check, null, tint = if (Color(c).luminance() > 0.4f) Color.Black else Color.White)
            }
        }
    }
}

@Composable
private fun Swatch(selected: Boolean, fill: Color, label: String, size: Int, onClick: () -> Unit, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(size.dp)
            .clip(CircleShape)
            .background(if (selected && fill == cs.surfaceContainerHighest) cs.primary else fill)
            .then(if (selected) Modifier.border(3.dp, cs.outline, CircleShape) else Modifier.border(1.dp, cs.outlineVariant, CircleShape))
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { content() }
}
