package com.agentdock.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Settings building blocks from DESIGN-GUIDE.md §3 (made lower and quieter, to match the side menu).

/** Collects a section's rows so each can get its place-dependent rounded corners. */
class GroupScope {
    val rows = ArrayList<@Composable (RoundedCornerShape) -> Unit>()

    fun item(icon: ImageVector, title: String, hint: String?, value: String? = null, enabled: Boolean = true,
             trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
        rows += { shape ->
            SettingRow(icon, title, hint, shape, enabled, onClick) {
                when {
                    trailing != null -> trailing()
                    value != null -> {
                        Value(value)
                        Chevron()
                    }
                    else -> Chevron()
                }
            }
        }
    }

    fun toggle(icon: ImageVector, title: String, hint: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
        rows += { shape -> SettingRow(icon, title, hint, shape, enabled, { onChange(!checked) }, checked) { Switch(checked, null, Modifier.scale(0.8f), enabled = enabled) } }
    }

    /** A row to make a number from [range] smaller or larger. [sample] stands under the title. */
    fun number(icon: ImageVector, title: String, value: Int, range: IntRange, sample: (@Composable () -> Unit)? = null, onChange: (Int) -> Unit) {
        rows += { shape ->
            val cs = MaterialTheme.colorScheme
            Surface(shape = shape, color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.heightIn(min = 50.dp).padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    RowIcon(icon)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                        sample?.invoke()
                    }
                    IconButton(onClick = { onChange(value - 1) }, Modifier.size(40.dp), enabled = value > range.first) { Icon(Icons.Outlined.Remove, "$title smaller", Modifier.size(18.dp)) }
                    Text("$value", Modifier.widthIn(min = 22.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    IconButton(onClick = { onChange(value + 1) }, Modifier.size(40.dp), enabled = value < range.last) { Icon(Icons.Outlined.Add, "$title larger", Modifier.size(18.dp)) }
                }
            }
        }
    }
}

@Composable
fun Group(title: String? = null, build: GroupScope.() -> Unit) {
    val g = GroupScope().apply(build)
    if (title != null) Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 6.dp))
    Column {
        val big = 20.dp; val small = 0.dp
        g.rows.forEachIndexed { i, row ->
            val first = i == 0; val last = i == g.rows.lastIndex
            row(RoundedCornerShape(
                topStart = if (first) big else small, topEnd = if (first) big else small,
                bottomStart = if (last) big else small, bottomEnd = if (last) big else small,
            ))
        }
    }
}

/** One line of the settings' first page: leads to a page of its own, and [hint] says how things stand there. */
@Composable
internal fun PageRow(icon: ImageVector, title: String, hint: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).background(cs.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(21.dp), tint = cs.primary)
        }
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Chevron()
    }
}

@Composable
internal fun RowIcon(icon: ImageVector) = Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))

@Composable
private fun SettingRow(
    icon: ImageVector, title: String, hint: String?, shape: RoundedCornerShape, enabled: Boolean, onClick: () -> Unit,
    checked: Boolean? = null, trailing: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = shape, color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            (if (checked == null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier.toggleable(checked, enabled, Role.Switch) { onClick() })
                .heightIn(min = 50.dp).padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
                .alpha(if (enabled) 1f else 0.45f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(icon)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) { trailing() }
        }
    }
}

@Composable
internal fun Value(text: String) = Text(text, Modifier.padding(end = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1, overflow = TextOverflow.Ellipsis)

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
