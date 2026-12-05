package org.fieldnotes.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The side drawer: brand header, then grouped destinations with icons and one
 * selected pill, like the web sidebar. */
@Composable internal fun WorkspaceDrawer(subtitle:String,selected:String,navigate:(String)->Unit) {
    ModalDrawerSheet(Modifier.widthIn(max=320.dp),drawerShape=RoundedCornerShape(topEnd=24.dp,bottomEnd=24.dp),drawerContainerColor=MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxHeight().plannerScroll().padding(horizontal=12.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Row(Modifier.padding(start=12.dp,end=12.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Image(LauncherMark,contentDescription=null,modifier=Modifier.size(36.dp))
                Column {
                    Text("Field Notes",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,color=MaterialTheme.colorScheme.onSurface)
                    if(subtitle.isNotBlank())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            DrawerGroup("Plan",listOf("Calendar","Meals","Tasks","Focus","Later & reminders"),selected,navigate=navigate)
            DrawerGroup("Library",listOf("Lists","Projects","Notes","Recipes","History"),selected,navigate=navigate)
            DrawerGroup("Task views",listOf("Inbox","My tasks","Assignments","Unassigned","Unscheduled","Waiting","Completed"),selected,initiallyOpen=false,navigate=navigate)
        }
    }
}

@Composable internal fun DrawerGroup(title:String,views:List<String>,selected:String,initiallyOpen:Boolean=true,navigate:(String)->Unit) {
    var expanded by rememberSaveable(title){mutableStateOf(initiallyOpen)}
    val turn by animateFloatAsState(if(expanded)0f else -90f)
    val scheme=MaterialTheme.colorScheme
    // Group headers are quiet section labels; the selected destination carries the emphasis.
    TextButton(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth().heightIn(min=40.dp).testTag("group-"+title.lowercase()).semantics{stateDescription=if(expanded)"Expanded" else "Collapsed"},shape=ControlShape,
        contentPadding=PaddingValues(horizontal=16.dp),colors=ButtonDefaults.textButtonColors(contentColor=scheme.onSurfaceVariant)) {
        Text(title.uppercase(),Modifier.weight(1f),style=MaterialTheme.typography.labelSmall)
        Icon(FieldIcons.ChevronDown,null,Modifier.size(18.dp).rotate(turn))
    }
    if(expanded) for(view in views) {
        val on=selected==view
        NavigationDrawerItem(
            label={Text(view,fontWeight=if(on)FontWeight.SemiBold else FontWeight.Normal)},
            icon={Icon(FieldIcons.forView(view),null,Modifier.size(22.dp))},
            selected=on,onClick={navigate(view)},shape=ControlShape,
            modifier=Modifier.height(ControlHeight).testTag("drawer-"+view.lowercase().replace(" ","-")),
            colors=NavigationDrawerItemDefaults.colors(
                selectedContainerColor=scheme.primaryContainer,selectedIconColor=scheme.primary,selectedTextColor=scheme.primary,
                unselectedContainerColor=scheme.surfaceContainerLow,unselectedIconColor=scheme.onSurfaceVariant,unselectedTextColor=scheme.onSurface,
            ),
        )
    }
    Spacer(Modifier.height(10.dp))
}
