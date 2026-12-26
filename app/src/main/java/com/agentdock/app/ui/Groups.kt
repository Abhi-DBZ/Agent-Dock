package com.agentdock.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// What the pages of the settings are made of: an icon in a circle, a title, and a line that says how things stand.

/** A row, and the words it can be found by. */
class Line(val title: String, private val words: String, val show: @Composable () -> Unit) {
    fun fits(query: String) = query.trim().split(' ').all { "$title $words".contains(it, ignoreCase = true) }
}

/** The rows of a page. `find` holds more words the search knows a row by. */
class GroupScope {
    val rows = ArrayList<Line>()

    /** [value] is what is chosen now; it stands in front of [hint]. */
    fun item(icon: ImageVector, title: String, hint: String?, value: String? = null, enabled: Boolean = true, find: String = "",
             trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
        rows += Line(title, "$hint $value $find") { LineRow(icon, title, listOfNotNull(value, hint).joinToString(". "), enabled, onClick = onClick) { trailing?.invoke(); Chevron() } }
    }

    fun toggle(icon: ImageVector, title: String, hint: String?, checked: Boolean, enabled: Boolean = true, find: String = "", onChange: (Boolean) -> Unit) {
        rows += Line(title, "$hint $find") { LineRow(icon, title, hint.orEmpty(), enabled, checked, onClick = { onChange(!checked) }) { Switch(checked, null, Modifier.scale(0.8f), enabled = enabled) } }
    }

    /** A row to make a number from [range] smaller or larger. [sample] stands under the title. */
    fun number(icon: ImageVector, title: String, value: Int, range: IntRange, find: String = "", sample: @Composable () -> Unit, onChange: (Int) -> Unit) {
        rows += Line(title, find) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircle(icon)
                Column(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge)
                    sample()
                }
                IconButton(onClick = { onChange(value - 1) }, Modifier.size(40.dp), enabled = value > range.first) { Icon(Icons.Outlined.Remove, "$title smaller", Modifier.size(18.dp)) }
                AnimatedContent(value, transitionSpec = {
                    val side = if (targetState > initialState) 1 else -1
                    (fadeIn(tween(140)) + slideInVertically(tween(160)) { it / 2 * side }) togetherWith (fadeOut(tween(100)) + slideOutVertically(tween(160)) { -it / 2 * side })
                }, label = title) { Text("$it", Modifier.widthIn(min = 22.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
                IconButton(onClick = { onChange(value + 1) }, Modifier.size(40.dp), enabled = value < range.last) { Icon(Icons.Outlined.Add, "$title larger", Modifier.size(18.dp)) }
            }
        }
    }
}

@Composable
fun Group(build: GroupScope.() -> Unit) = Column { GroupScope().apply(build).rows.forEach { it.show() } }

@Composable
internal fun SearchBar(query: String, hint: String, onChange: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp).height(48.dp).clip(CircleShape).background(cs.surfaceContainerHigh).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Search, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
        Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            if (query.isEmpty()) Text(hint, style = style, color = cs.onSurfaceVariant)
            BasicTextField(query, onChange, Modifier.fillMaxWidth().semantics { contentDescription = hint }, singleLine = true,
                textStyle = style.copy(color = cs.onSurface), cursorBrush = SolidColor(cs.primary))
        }
        if (query.isNotEmpty()) IconButton(onClick = { onChange("") }, Modifier.size(40.dp)) { Icon(Icons.Outlined.Close, "Clear search", Modifier.size(18.dp), tint = cs.onSurfaceVariant) }
    }
}

/** One line of the settings' first page: leads to a page of its own, and [hint] says how things stand there. */
@Composable
internal fun PageRow(icon: ImageVector, title: String, hint: String, onClick: () -> Unit) = LineRow(icon, title, hint, lines = 1, onClick = onClick) { Chevron() }

/** [state] is what the icon stands for: it hops when that changes. */
@Composable
internal fun IconCircle(icon: ImageVector, state: Any? = null) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.hop(state).size(42.dp).background(cs.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(21.dp), tint = cs.primary)
    }
}

/** [checked] is set for a row that switches something on and off. */
@Composable
private fun LineRow(icon: ImageVector, title: String, hint: String, enabled: Boolean = true, checked: Boolean? = null, lines: Int = 3, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val touch = if (checked == null) Modifier.clickable(source, LocalIndication.current, enabled, onClick = onClick)
        else Modifier.toggleable(checked, source, LocalIndication.current, enabled, Role.Switch) { onClick() }
    Row(Modifier.press(source).fillMaxWidth().clip(RoundedCornerShape(20.dp)).then(touch).padding(horizontal = 8.dp, vertical = 12.dp).alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically) {
        IconCircle(icon, checked)
        Column(Modifier.weight(1f).padding(start = 16.dp, end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = lines, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
fun Chevron() = Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)

@Composable
fun ColourDot(c: Color) = Box(Modifier.padding(end = 4.dp).size(20.dp).background(c, CircleShape))

@Composable
fun ChoiceDialog(title: String, options: List<Pair<Int, String>>, selected: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (v, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = v == selected, onClick = { onPick(v) }).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = v == selected, onClick = { onPick(v) })
                        Text(label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
