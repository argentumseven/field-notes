package org.fieldnotes.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** One height for every control that can sit beside another one: filled,
 * outlined and quiet buttons, icon buttons and choice chips. 48dp is also the
 * Android touch-target minimum, so nothing gains invisible padding that would
 * shift alignment. Compact variants change padding, never height
 * (docs/DESIGN-SYSTEM.md, "Control sizing"). */
val ControlHeight = 48.dp
private val ControlPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

/** The main action of a screen, dialog or card. */
@Composable internal fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ControlShape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick, modifier = modifier.heightIn(min = ControlHeight), enabled = enabled,
        shape = shape, colors = colors, contentPadding = ControlPadding, content = content,
    )
}

/** Secondary actions have a visible surface and boundary in both themes. */
@Composable internal fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    dangerous: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val color = if (dangerous) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
    OutlinedButton(
        onClick = onClick, modifier = modifier.heightIn(min = ControlHeight), enabled = enabled,
        shape = ControlShape,
        border = BorderStroke(1.dp, color.copy(alpha = if (enabled) 1f else 0.38f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = if (dangerous) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        ),
        contentPadding = ControlPadding, content = content,
    )
}

/** Low-emphasis text actions ("Open recipe", "Show more"): same box, no fill. */
@Composable internal fun QuietButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick, modifier = modifier.heightIn(min = ControlHeight), enabled = enabled,
        shape = ControlShape, contentPadding = ControlPadding, content = content,
    )
}

/** Square icon action with the same height as the buttons beside it. */
@Composable internal fun IconControl(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ControlShape,
    content: @Composable () -> Unit,
) {
    OutlinedIconButton(onClick = onClick, modifier = modifier.size(ControlHeight), enabled = enabled, shape = shape, content = content)
}

/** A selectable option (view, priority, weekday…). Chips that sit in a row of
 * buttons would otherwise be 32dp; here they share the control height. */
@Composable internal fun ChoiceChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ControlShape,
) {
    val scheme = MaterialTheme.colorScheme
    FilterChip(selected = selected, onClick = onClick, label = label, modifier = modifier.heightIn(min = ControlHeight), enabled = enabled, shape = shape,
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = scheme.primaryContainer, selectedLabelColor = scheme.primary, selectedLeadingIconColor = scheme.primary))
}
