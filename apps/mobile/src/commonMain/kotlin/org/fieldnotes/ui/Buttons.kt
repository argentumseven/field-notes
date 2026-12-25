package org.fieldnotes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** One height for every control that can sit beside another one: filled,
 * outlined and quiet buttons, icon buttons and choice chips. 48dp is also the
 * Android touch-target minimum, so nothing gains invisible padding that would
 * shift alignment. Compact variants change padding, never height
 * (docs/DESIGN-SYSTEM.md, "Control sizing"). */
val ControlHeight = 48.dp
private val ControlPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

/** The fill of every unselected control. It is a tint rather than a fixed tone,
 * so a button stays visible on the page, on a card and in a dialog without a
 * frame around it. */
@Composable internal fun controlTone(enabled: Boolean = true): Color = MaterialTheme.colorScheme.let {
    // The same share of ink reads heavier on a light page.
    val tone = if (it.background.luminance() > 0.5f) 0.10f else 0.14f
    it.onSurfaceVariant.copy(alpha = if (enabled) tone else tone / 2)
}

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

/** Secondary actions have a visible tonal surface in both themes, never a frame. */
@Composable internal fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    dangerous: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick, modifier = modifier.heightIn(min = ControlHeight), enabled = enabled,
        shape = ControlShape,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (dangerous) scheme.error.copy(alpha = 0.13f) else controlTone(),
            contentColor = if (dangerous) scheme.error else scheme.onSurface,
            disabledContainerColor = controlTone(false),
        ),
        // A lifted tonal button would grow a shadow edge under a mouse pointer.
        elevation = null, contentPadding = ControlPadding, content = content,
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

/** Square icon action with the same height as the buttons beside it. [quiet]
 * drops the fill where an icon stands alone, such as in a top bar or a row. */
@Composable internal fun IconControl(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ControlShape,
    quiet: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    FilledIconButton(
        onClick = onClick, modifier = modifier.size(ControlHeight), enabled = enabled, shape = shape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (quiet) Color.Transparent else controlTone(), contentColor = scheme.onSurface,
            disabledContainerColor = if (quiet) Color.Transparent else controlTone(false),
        ),
        content = content,
    )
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
    FilterChip(selected = selected, onClick = onClick, label = label, modifier = modifier.heightIn(min = ControlHeight), enabled = enabled, shape = shape, border = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = controlTone(), labelColor = scheme.onSurface, disabledContainerColor = controlTone(false),
            disabledSelectedContainerColor = scheme.primaryContainer.copy(alpha = 0.5f),
            selectedContainerColor = scheme.primaryContainer, selectedLabelColor = scheme.primary, selectedLeadingIconColor = scheme.primary))
}
