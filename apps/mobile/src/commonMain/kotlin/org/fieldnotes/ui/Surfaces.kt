package org.fieldnotes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** How many panels or dialogs surround the content. Each step gets its own tone,
 * so a card on a card stays visible without a frame. */
private val LocalPanelDepth = staticCompositionLocalOf { 0 }

@Composable internal fun panelColor(depth: Int): Color {
    val scheme = MaterialTheme.colorScheme
    val light = scheme.background.luminance() > 0.5f
    return when (depth) {
        0 -> if (light) scheme.surface else scheme.surfaceContainer
        1 -> if (light) scheme.surfaceContainerLow else scheme.surfaceContainerHigh
        else -> if (light) scheme.surfaceContainerHigh else scheme.surfaceContainerHighest
    }
}

/** Content of a dialog, which is itself a panel. */
@Composable internal fun InPanel(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalPanelDepth provides LocalPanelDepth.current + 1, content = content)

/** Bottom sheets match the page, so the panels inside them stand out. */
@Composable internal fun sheetColor(): Color = MaterialTheme.colorScheme.background

/** A borderless tonal card. */
@Composable internal fun Panel(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    content: @Composable ColumnScope.() -> Unit,
) {
    val depth = LocalPanelDepth.current
    Surface(modifier, shape = shape, color = panelColor(depth), contentColor = MaterialTheme.colorScheme.onSurface) {
        CompositionLocalProvider(LocalPanelDepth provides depth + 1) { Column(content = content) }
    }
}

/** A tonal card that opens something. */
@Composable internal fun Panel(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = MaterialTheme.shapes.medium,
    content: @Composable ColumnScope.() -> Unit,
) {
    val depth = LocalPanelDepth.current
    Surface(onClick, modifier, enabled = enabled, shape = shape, color = panelColor(depth), contentColor = MaterialTheme.colorScheme.onSurface) {
        CompositionLocalProvider(LocalPanelDepth provides depth + 1) { Column(content = content) }
    }
}

/** The one outlined control: a hairline marks where a person types. Free text
 * starts sentences with a capital; names, passwords, searches, addresses and
 * numbers pass their own [keyboardOptions]. */
@Composable internal fun InputField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedTextField(
        value, onValueChange, modifier, enabled = enabled, textStyle = MaterialTheme.typography.bodyLarge, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
        trailingIcon = trailingIcon, supportingText = supportingText, isError = isError, visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, singleLine = singleLine, maxLines = maxLines, minLines = minLines,
        shape = ControlShape,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = scheme.outline.copy(alpha = 0.55f), disabledBorderColor = scheme.outline.copy(alpha = 0.25f),
            unfocusedPlaceholderColor = scheme.onSurfaceVariant, unfocusedLeadingIconColor = scheme.onSurfaceVariant,
        ),
    )
}

/** A password entry that can be revealed. It is concealed again whenever the
 * field is emptied, which the forms do after every attempt. */
@Composable internal fun PasswordField(value: String, onValueChange: (String) -> Unit, label: String, enabled: Boolean = true, last: Boolean = true, done: () -> Unit = {}) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(value.isEmpty()) { if (value.isEmpty()) shown = false }
    InputField(
        value, onValueChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, enabled = enabled,
        trailingIcon = { IconControl({ shown = !shown }, quiet = true, enabled = enabled) { Icon(if (shown) FieldIcons.EyeOff else FieldIcons.Eye, if (shown) "Hide entry" else "Show entry") } },
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = if (last) KeyboardActions(onDone = { done() }) else KeyboardActions.Default,
    )
}

/** An empty view: what belongs here and how to add it. */
@Composable internal fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Surface(shape = CircleShape, color = controlTone(), contentColor = MaterialTheme.colorScheme.onSurfaceVariant) { Icon(icon, null, Modifier.padding(14.dp).size(26.dp)) }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** A problem that needs reading, announced by screen readers when it appears. */
@Composable internal fun ErrorText(text: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, shape = ControlShape, color = scheme.errorContainer, contentColor = scheme.onErrorContainer) {
        Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Top bars share the page colour, so they read as part of the page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun pageBarColors() = MaterialTheme.colorScheme.background.let {
    TopAppBarDefaults.topAppBarColors(containerColor = it, scrolledContainerColor = it)
}

/** Stays in reach while an editor holds edits that were not submitted. */
@Composable internal fun UnsavedBar(visible: Boolean, enabled: Boolean, save: () -> Unit) {
    if (!visible) return
    Surface(color = panelColor(0)) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Draft kept on this phone", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PrimaryButton(onClick = save, enabled = enabled) { Text("Save") }
        }
    }
}
