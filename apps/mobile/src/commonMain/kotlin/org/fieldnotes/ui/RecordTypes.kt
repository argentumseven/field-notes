@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package org.fieldnotes.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.fieldnotes.domain.*

/** [short] leaves the label out while the first choice is active, for filters
 * whose default already names the subject ("All categories"). */
@Composable internal fun ViewChoice(label:String,value:String,choices:List<Pair<String,String>>,enabled:Boolean=true,short:Boolean=false,changed:(String)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    val scroll=rememberScrollState()
    Box {
        PickerButton(label,choices.firstOrNull { it.first==value }?.second ?: value,expanded,{expanded=true},enabled=enabled,short=short&&value==choices.first().first)
        FieldMenu(expanded,{expanded=false},scrollState=scroll,modifier=Modifier.visibleScrollbar(scroll)) { for((key,title) in choices)FieldMenuItem(title,{expanded=false;changed(key)},selected=key==value) }
    }
}
@Composable internal fun CategoryPicker(value:String,enabled:Boolean=true,cache:Cache?=null,changed:(String)->Unit)=ViewChoice("Category",value,if(cache!=null)categoryChoices(cache,value)else categoryChoices(value),enabled,changed=changed)
@Composable internal fun RecordBadges(record:Record,parent:Record?=null,cache:Cache?=null) {
    val scoped=record.kind=="task"&&parent?.kind=="list"&&itemContext(record.data,parent).scoped
    val category=if(scoped)null else (if(cache!=null)categoryLabel(cache,record)else categoryLabel(record)).takeUnless { it=="General" } ?: parent?.let {if(cache!=null)categoryLabel(cache,it)else categoryLabel(it)}
    val kind=if(parent?.kind=="list"&&!parent.flag("items_are_tasks"))when(parent.data.text("template")){"groceries"->"Grocery item";"shopping"->"Shopping item";else->"List item"} else recordTypeLabel(record)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        for(label in listOfNotNull(kind,category?.takeUnless { it=="General" },itemCategory(record).takeIf{record.kind=="task"&&it.isNotBlank()}))Surface(color=MaterialTheme.colorScheme.primary.copy(alpha=0.12f),shape=MaterialTheme.shapes.extraSmall){Text(label,Modifier.padding(horizontal=7.dp,vertical=3.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)}
    }
}
