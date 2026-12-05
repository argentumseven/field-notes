package org.fieldnotes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable internal fun DrawerGroup(title:String,views:List<String>,selected:String,initiallyOpen:Boolean=true,navigate:(String)->Unit) {
    var expanded by rememberSaveable(title){mutableStateOf(initiallyOpen)}
    // Group headers are quiet section labels; the selected destination carries the emphasis.
    TextButton(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("group-"+title.lowercase()),shape=ControlShape,
        colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onSurfaceVariant)) {
        Text(title.uppercase(),Modifier.weight(1f),style=MaterialTheme.typography.labelSmall);Text(if(expanded)"▴" else "▾",style=MaterialTheme.typography.labelLarge)
    }
    if(expanded) for(view in views)NavigationDrawerItem(shape=ControlShape,modifier=Modifier.testTag("drawer-"+view.lowercase().replace(" ","-")),label={Text(view)},selected=selected==view,onClick={navigate(view)})
    Spacer(Modifier.height(8.dp))
}
