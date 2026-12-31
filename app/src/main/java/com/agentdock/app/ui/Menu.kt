package com.agentdock.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The thin line around what floats over a page. On pitch black there is no shadow to set it apart. */
private val edge: Color @Composable get() = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)

/** The menu behind a button: lighter than any bar under it. */
@Composable
internal fun Menu(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(open, onClose, Modifier.width(216.dp), shape = RoundedCornerShape(24.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, border = BorderStroke(1.dp, edge), content = content)

@Composable
internal fun MenuRow(icon: ImageVector?, text: String, enabled: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurface, height: Dp = 46.dp, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().height(height).clickable(enabled = enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else 0.4f).padding(horizontal = 18.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

/** A question or a note in the middle of the screen. */
@Composable
internal fun PopUp(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(onDismissRequest, confirmButton, Modifier.border(1.dp, edge, AlertDialogDefaults.shape), dismissButton, title = title, text = text,
        containerColor = lerp(cs.surfaceContainerHigh, cs.surfaceContainerHighest, 0.5f))
}
