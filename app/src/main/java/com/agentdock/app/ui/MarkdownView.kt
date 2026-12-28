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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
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
import androidx.compose.ui.unit.dp
import com.agentdock.app.chat.Block
import com.agentdock.app.chat.Markdown
import kotlinx.coroutines.delay

@Composable
private fun styled(text: String): AnnotatedString {
    val cs = MaterialTheme.colorScheme
    return remember(text, cs) {
        buildAnnotatedString {
            for (s in Markdown.inline(text)) {
                val style = SpanStyle(
                    fontWeight = if (Markdown.Style.BOLD in s.styles) FontWeight.SemiBold else null,
                    fontStyle = if (Markdown.Style.ITALIC in s.styles) FontStyle.Italic else null,
                    fontFamily = if (Markdown.Style.CODE in s.styles) FontFamily.Monospace else null,
                    background = if (Markdown.Style.CODE in s.styles) cs.surfaceContainerHighest else androidx.compose.ui.graphics.Color.Unspecified,
                    textDecoration = if (Markdown.Style.STRIKE in s.styles) TextDecoration.LineThrough else null,
                )
                val url = s.url
                if (url != null) withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = cs.primary, textDecoration = TextDecoration.Underline)))) {
                    withStyle(style) { append(s.text) }
                } else withStyle(style) { append(s.text) }
            }
        }
    }
}

@Composable
fun MarkdownView(text: String, modifier: Modifier = Modifier, selectable: Boolean = true) {
    if (selectable) SelectionContainer(modifier) { Blocks(text) } else Box(modifier) { Blocks(text) }
}

@Composable
private fun Blocks(text: String) {
    val blocks = remember(text) { Markdown.parse(text) }
    val type = MaterialTheme.typography
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in blocks) when (b) {
            is Block.Heading -> Text(styled(b.text), style = if (b.level <= 1) type.titleLarge else if (b.level == 2) type.titleMedium else type.titleSmall,
                modifier = Modifier.padding(top = 4.dp))
            is Block.Para -> Text(styled(b.text), style = type.bodyLarge)
            is Block.Bullet -> Row(Modifier.padding(start = (b.indent * 16).dp)) {
                // Left out of copied text, where it would stand on a line of its own.
                DisableSelection { Text(b.marker, style = type.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.widthIn(min = 20.dp).padding(end = 6.dp)) }
                Text(styled(b.text), style = type.bodyLarge)
            }
            is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(cs.outlineVariant, RoundedCornerShape(2.dp)))
                Text(styled(b.text), style = type.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp))
            }
            is Block.Code -> CodeBox(b.text, b.lang)
            is Block.Table -> TableView(b)
            Block.Rule -> HorizontalDivider()
            is Block.Image -> {
                // Pictures on the web stay links: loading them would tell a stranger that the chat was read.
                val file = if (b.src.startsWith("http")) null else LocalFile.current(b.src)
                if (file != null) Picture(file, b.alt)
                else Text(styled(if (b.src.startsWith("http")) "[${b.alt.ifEmpty { "Picture" }}](${b.src})" else "${b.alt.ifEmpty { "Picture" }} (`${b.src}`)"), style = type.bodyLarge)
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
    Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.padding(start = 14.dp).height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { DisableSelection { Text(lang.ifEmpty { "Text" }, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant) } }
                IconButton(onClick = { ctx.copy(text); copied = true }) {
                    Icon(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy, if (copied) "Copied" else "Copy", Modifier.size(16.dp), tint = cs.onSurfaceVariant)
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
    Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHigh) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp)) {
            for (c in t.rows[0].indices) Column(Modifier.width(IntrinsicSize.Max).widthIn(max = 260.dp)) {
                // Rows line up only when every cell is one line high, so long cells are cut; the full text is in the copy.
                t.rows.forEachIndexed { r, row ->
                    Text(styled(row[c]), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (r == 0) FontWeight.SemiBold else null),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                }
            }
        }
    }
}
