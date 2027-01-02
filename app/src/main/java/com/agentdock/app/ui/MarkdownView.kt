package com.agentdock.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agentdock.app.chat.Block
import com.agentdock.app.chat.FileNames
import com.agentdock.app.chat.Markdown
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs

@Composable
private fun styled(text: String): AnnotatedString {
    val cs = MaterialTheme.colorScheme
    val open = LocalOpen.current
    val find = LocalFile.current
    return remember(text, cs, open, find) {
        val ink = cs.markInk
        buildAnnotatedString {
            for (s in Markdown.inline(text)) {
                val style = SpanStyle(
                    fontWeight = if (Markdown.Style.BOLD in s.styles) FontWeight.SemiBold else null,
                    fontStyle = if (Markdown.Style.ITALIC in s.styles) FontStyle.Italic else null,
                    fontFamily = if (Markdown.Style.CODE in s.styles) FontFamily.Monospace else null,
                    color = if (Markdown.Style.CODE in s.styles) ink else Color.Unspecified,
                    textDecoration = if (Markdown.Style.STRIKE in s.styles) TextDecoration.LineThrough else null,
                )
                val url = s.url
                val from = length
                if (url != null) withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = cs.primary, textDecoration = TextDecoration.Underline)))) {
                    withStyle(style) { append(s.text) }
                } else {
                    // The name of a file that is there can be tapped, and has a line under it to say so.
                    val file = if (open == null || Markdown.Style.CODE !in s.styles) null else FileNames.only("`${s.text}`")?.let(find)
                    if (file != null) withLink(LinkAnnotation.Clickable(file.path, TextLinkStyles(SpanStyle(color = ink, textDecoration = TextDecoration.Underline))) { open?.invoke(file) }) { withStyle(style) { append(s.text) } }
                    else withStyle(style) { append(s.text) }
                }
                if (Markdown.Style.CODE in s.styles) addStringAnnotation(MARK, "", from, length)
            }
        }
    }
}

private const val MARK = "mark"

/** The box behind highlighted words: easy to see on any page, pitch black too, where a grey box is not. */
private val ColorScheme.markBox get() = primary.copy(alpha = if (surface.luminance() < 0.5f) 0.28f else 0.12f)

/** The words in that box: the main colour, made stronger where it would be too pale to read. */
internal val ColorScheme.markInk: Color get() {
    val back = markBox.compositeOver(surfaceContainerHigh) // Where it is hardest to read.
    return (0..10).map { lerp(primary, onSurface, it / 10f) }.firstOrNull { contrast(it, back) >= 4.5f } ?: onSurface
}

internal fun contrast(a: Color, b: Color): Float {
    val (low, high) = listOf(a.luminance(), b.luminance()).sorted()
    return (high + 0.05f) / (low + 0.05f)
}

/** Text whose highlighted words stand in rounded boxes. Android's own background for text has only sharp corners. */
@Composable
private fun Rich(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified, maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Clip) {
    if (text.getStringAnnotations(MARK, 0, text.length).isEmpty()) { Text(text, modifier, color, style = style, maxLines = maxLines, overflow = overflow); return }
    var drawn by remember { mutableStateOf<TextLayoutResult?>(null) }
    val box = MaterialTheme.colorScheme.markBox
    Text(text, modifier.drawBehind {
        val l = drawn ?: return@drawBehind
        val side = 2.dp.toPx()
        val gap = 1.5.dp.toPx()
        val shown = l.layoutInput.text
        for (m in shown.getStringAnnotations(MARK, 0, shown.length)) for (n in l.getLineForOffset(m.start)..l.getLineForOffset(maxOf(m.start, m.end - 1))) {
            if (n >= l.lineCount) break
            val a = maxOf(m.start, l.getLineStart(n))
            val b = minOf(m.end, l.getLineEnd(n, visibleEnd = true))
            if (a >= b) continue
            val x = l.getHorizontalPosition(a, true)
            val y = if (b == l.getLineEnd(n, visibleEnd = true)) l.getLineRight(n) else l.getHorizontalPosition(b, true)
            val top = l.getLineTop(n) + gap
            drawRoundRect(box, Offset(minOf(x, y) - side, top), Size(abs(y - x) + 2 * side, l.getLineBottom(n) - gap - top), CornerRadius(6.dp.toPx()))
        }
    }, color, style = style, maxLines = maxLines, overflow = overflow, onTextLayout = { drawn = it })
}

/** Plain text in which only the parts in backticks are highlighted. */
@Composable
internal fun Marked(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    val ink = MaterialTheme.colorScheme.markInk
    Rich(remember(text, ink) {
        buildAnnotatedString {
            text.split('`').forEachIndexed { n, part ->
                val from = length
                if (n % 2 == 0) append(part) else { withStyle(SpanStyle(color = ink, fontFamily = FontFamily.Monospace)) { append(part) }; addStringAnnotation(MARK, "", from, length) }
            }
        }
    }, style, modifier, color)
}

/** [card] says which of the files named in the text get a card; null for none. */
@Composable
fun MarkdownView(text: String, modifier: Modifier = Modifier, selectable: Boolean = true, card: ((File) -> Boolean)? = null) {
    if (selectable) SelectionContainer(modifier) { Blocks(text, card) } else Box(modifier) { Blocks(text, card) }
}

@Composable
private fun Blocks(text: String, card: ((File) -> Boolean)?) {
    val blocks = remember(text) { Markdown.parse(text) }
    val find = LocalFile.current
    // A line that is nothing but a file becomes its card; files named in between get theirs at the end.
    val own = remember(text, card, find) {
        if (card == null) emptyMap() else blocks.withIndex().mapNotNull { (i, b) ->
            val line = (b as? Block.Para)?.text ?: (b as? Block.Bullet)?.text ?: return@mapNotNull null
            FileNames.only(line)?.let(find)?.takeIf(card)?.let { i to it }
        }.distinctBy { it.second.path }.toMap()
    }
    val more = remember(text, card, find) {
        if (card == null) emptyList() else {
            val shown = own.values.map { it.path } + blocks.mapNotNull { b -> (b as? Block.Image)?.takeIf { !it.src.startsWith("http") }?.let { find(it.src)?.path } }
            FileNames.lines(blocks).flatMap(FileNames::all).distinct().mapNotNull(find).filter { card(it) && it.path !in shown }.distinctBy { it.path }
        }
    }
    val type = MaterialTheme.typography
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((i, b) in blocks.withIndex()) if (i in own) FileCard(own.getValue(i)) else when (b) {
            is Block.Heading -> Rich(styled(b.text), style = if (b.level <= 1) type.titleLarge else if (b.level == 2) type.titleMedium else type.titleSmall,
                modifier = Modifier.padding(top = 4.dp))
            is Block.Para -> Rich(styled(b.text), type.bodyLarge)
            is Block.Bullet -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
                // Left out of copied text, where it would stand on a line of its own.
                DisableSelection { Text(b.marker, style = type.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.widthIn(min = 20.dp).padding(end = 6.dp)) }
                Rich(styled(b.text), type.bodyLarge)
            }
            is Block.Quote -> Note(b.text)
            is Block.Code -> CodeBox(b.text, b.lang)
            is Block.Table -> TableView(b)
            Block.Rule -> HorizontalDivider()
            is Block.Image -> {
                // Pictures on the web stay links: loading them would tell a stranger that the chat was read.
                val file = if (b.src.startsWith("http")) null else LocalFile.current(b.src)
                if (file != null) Picture(file, b.alt)
                else Rich(styled(if (b.src.startsWith("http")) "[${b.alt.ifEmpty { "Picture" }}](${b.src})" else "${b.alt.ifEmpty { "Picture" }} (`${b.src}`)"), style = type.bodyLarge)
            }
        }
        if (more.isNotEmpty()) FileCards(more)
    }
}

/** Something to pass on, such as a message to send, or just a quote: a card that can be copied by itself. */
@Composable
private fun Note(text: String) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(2_000); copied = false } }
    Surface(shape = corners(18.dp), border = rim(), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row {
            Rich(styled(text), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, modifier = Modifier.weight(1f).padding(start = 14.dp, top = 12.dp, bottom = 12.dp))
            IconButton(onClick = { ctx.copy(Markdown.plain(text)); copied = true }, Modifier.size(44.dp)) {
                Icon(if (copied) Lucide.Check else Lucide.ContentCopy, if (copied) "Note copied" else "Copy this note", Modifier.size(16.dp), tint = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun CodeBox(text: String, lang: String = "") {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(1500); copied = false } }
    Surface(shape = corners(14.dp), border = rim(), color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.padding(start = 14.dp).height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { DisableSelection { Text(lang.ifEmpty { "Text" }, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) } }
                IconButton(onClick = { ctx.copy(text); copied = true }) {
                    Icon(if (copied) Lucide.Check else Lucide.ContentCopy, if (copied) "Copied" else "Copy", Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                }
            }
            Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
        }
    }
}

@Composable
private fun TableView(t: Block.Table) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = corners(14.dp), border = rim(), color = cs.surfaceContainerHigh) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp)) {
            for (c in t.rows[0].indices) Column(Modifier.width(IntrinsicSize.Max).widthIn(max = 260.dp)) {
                // Rows line up only when every cell is one line high, so long cells are cut; the full text is in the copy.
                t.rows.forEachIndexed { r, row ->
                    Rich(styled(row[c]), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (r == 0) FontWeight.SemiBold else null),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                }
            }
        }
    }
}
