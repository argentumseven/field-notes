package org.fieldnotes.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/** Selected state, everywhere (drawer, menus, view switcher, chips, bottom bar):
 * the accent-tinted container with accent text, like the web's active pill.
 *
 * Menus, pickers and expanders in the design-system style: a rounded tonal
 * sheet with a hairline edge, 48dp rows with an inset highlight, a check on the
 * current choice and a drawn chevron instead of typed ▾/▴ characters. */

private val MenuShape = RoundedCornerShape(16.dp)
private val MenuItemShape = RoundedCornerShape(10.dp)

@Composable internal fun FieldMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 4.dp),
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded, onDismissRequest, modifier = modifier.widthIn(min = 220.dp), offset = offset, scrollState = scrollState,
        shape = MenuShape, containerColor = menuSurface(),
        tonalElevation = 0.dp, shadowElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), content = content,
    )
}

@Composable internal fun FieldMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.SemiBold else null, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        onClick = onClick, enabled = enabled,
        leadingIcon = icon?.let { { Icon(it, null, Modifier.size(20.dp)) } },
        trailingIcon = if (selected) ({ Icon(FieldIcons.Check, null, Modifier.size(20.dp)) }) else null,
        modifier = Modifier.padding(horizontal = 6.dp).clip(MenuItemShape)
            .then(if (selected) Modifier.background(scheme.primaryContainer) else Modifier)
            .heightIn(min = ControlHeight).semantics { this.selected = selected },
        colors = MenuDefaults.itemColors(
            textColor = if (selected) scheme.primary else scheme.onSurface,
            leadingIconColor = if (selected) scheme.primary else scheme.onSurfaceVariant,
            trailingIconColor = scheme.primary,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp),
    )
}

/** Menus sit above the page: white in the light theme, a lighter tone in dark. */
@Composable internal fun menuSurface() =
    if (MaterialTheme.colorScheme.background.luminance() > 0.5f) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHigh

/** Small uppercase heading for a group of menu items. */
@Composable internal fun FieldMenuLabel(text: String) {
    Text(text.uppercase(), Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable internal fun FieldMenuDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable private fun Chevron(expanded: Boolean) {
    val turn by animateFloatAsState(if (expanded) 180f else 0f)
    Icon(FieldIcons.ChevronDown, null, Modifier.size(18.dp).rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Opens a menu of choices. The label and value stay one text node
 * ("Store: All stores") so screen readers and tests read it as before. */
@Composable internal fun PickerButton(
    label: String,
    value: String,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SecondaryButton(onClick = onClick, modifier = modifier.semantics { stateDescription = if (expanded) "Open" else "Closed" }, enabled = enabled) {
        Text(buildAnnotatedString { withStyle(SpanStyle(color = muted, fontWeight = FontWeight.Normal)) { append("$label: ") }; append(value) },
            Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp)); Chevron(expanded)
    }
}

/** Shows or hides a section below it. */
@Composable internal fun ExpandButton(
    text: String,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    SecondaryButton(onClick = onClick, modifier = modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }, enabled = enabled) {
        Text(text, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(6.dp)); Chevron(expanded)
    }
}

/** Segmented view choice (Day / Week / Month…): one 48dp control with equal
 * segments, matching the web's segmented control. */
@Composable internal fun ViewSwitcher(options: List<String>, selected: String, modifier: Modifier = Modifier, onSelect: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().height(ControlHeight).border(1.dp, scheme.outlineVariant, ControlShape)
            .background(scheme.surface, ControlShape).padding(3.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (option in options) {
            val on = option == selected
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                    .background(if (on) scheme.primaryContainer else scheme.surface)
                    .selectable(on, role = Role.Tab) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(option, style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) scheme.primary else scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
