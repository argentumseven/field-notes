@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package org.fieldnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.datetime.*
import org.fieldnotes.domain.*

/** Passive meal → grocery suggestions on the phone. Everything is derived from
 * the cached snapshot; the only writes are ordinary item creates/reopens after a
 * tap. "Have it" stays in this phone's preferences and is never synced. */

private fun now()=Clock.System.now().epochSeconds
private fun today(zone:TimeZone)=Clock.System.now().toLocalDateTime(zone).date

internal fun mealSummary(state:WorkspaceState,zone:TimeZone=TimeZone.currentSystemDefault())=
    MealShopping.summary(projectRecords(state.cache).map{it.record},today(zone),zone,now(),state.cache.preferences.mealHave)

/** One queued command per suggestion: reopen an older checked match on this
 * list, otherwise create a plain grocery item naming the meal. */
internal suspend fun addMealGroceries(model:Workspace,state:WorkspaceState,items:List<MealShopping.Suggestion>,list:Record) {
    val basis=state.cache.snapshot!!.basis;val day=today(TimeZone.currentSystemDefault())
    for(item in items) {
        val reopen=item.reopen
        if(reopen!=null&&reopen.data.text("project_id")==list.id)model.enqueue("task.reopen",reopen.id,obj(),reopen.revision,basis)
        else model.enqueue("task.create",model.newId(),MealShopping.itemData(item,list,day),null,basis)
    }
    model.requestSync()
}

@Composable internal fun StatusChip(status:String) {
    val scheme=MaterialTheme.colorScheme
    val (background,foreground)=when(status){
        "needed"->scheme.tertiaryContainer to scheme.onTertiaryContainer
        "listed"->scheme.primaryContainer to scheme.onPrimaryContainer
        "bought","have"->successColors()
        else->scheme.surfaceVariant to scheme.onSurfaceVariant
    }
    Text(MealShopping.label(status),Modifier.background(background,RoundedCornerShape(50)).padding(horizontal=10.dp,vertical=3.dp),color=foreground,style=MaterialTheme.typography.labelMedium)
}

/** Meals page: a tonal summary of what the next week needs. */
@Composable internal fun MealShoppingCard(state:WorkspaceState,openList:(String)->Unit) {
    val summary=remember(state.cache){mealSummary(state)}
    ElevatedCard(Modifier.fillMaxWidth(),colors=CardDefaults.elevatedCardColors(containerColor=MaterialTheme.colorScheme.secondaryContainer.copy(alpha=0.55f))) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Shopping · next 7 days",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
            if(summary.items.isEmpty())Text("Add ingredients to a meal or link a recipe. Anything missing from your grocery list shows here.",style=MaterialTheme.typography.bodySmall)
            else FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                for(status in listOf("needed","listed","bought","have"))summary.count(status).takeIf{it>0}?.let{n->
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){Text("$n",fontWeight=FontWeight.SemiBold);StatusChip(status)}}
            }
            summary.lists.firstOrNull()?.let{list->SecondaryButton(onClick={openList(list.id)}){Text(if(summary.needed.isNotEmpty())"Review in ${list.data.text("title")}" else "Open ${list.data.text("title")}")}}
                ?:Text("Create a list with the Groceries type to collect missing ingredients.",style=MaterialTheme.typography.bodySmall)
        }
    }
}

/** Grocery list: suggestions for the meals planned in the next 7 days. */
@Composable internal fun MealGroceryPanel(model:Workspace,state:WorkspaceState,list:Record) {
    val zone=TimeZone.currentSystemDefault()
    val summary=remember(state.cache){mealSummary(state,zone)}
    if(summary.items.isEmpty())return
    val shown=summary.items.filter{it.status=="needed"||it.status=="have"}
    var open by rememberSaveable(list.id){mutableStateOf(summary.needed.isNotEmpty())}
    var expanded by rememberSaveable(list.id){mutableStateOf(false)}
    val writable=state.cache.snapshot!!.actor.role!="viewer"
    val day=today(zone)
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.secondaryContainer.copy(alpha=0.45f)) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("For upcoming meals",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                    Text(if(summary.needed.isNotEmpty())"${summary.needed.size} to buy · nothing is added until you choose" else "Everything is on a list or at home",style=MaterialTheme.typography.bodySmall)
                }
                SecondaryButton(onClick={open=!open}){Text(if(open)"Hide" else "Show")}
            }
            if(open) {
                if(writable&&summary.needed.size>1)PrimaryButton(onClick={model.launch{addMealGroceries(model,state,summary.needed,list)}},shape=ControlShape){Text("Add all ${summary.needed.size}")}
                for(item in if(expanded)shown else shown.take(4)) {
                    Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.name+if(item.quantities.isNotEmpty())" · "+item.quantities.joinToString(" + ") else "",style=MaterialTheme.typography.bodyLarge)
                                    Text(MealShopping.reason(item,day),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if(item.status=="have")StatusChip("have")
                            }
                            // Paired actions share one size so neither reads as lesser.
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.End)) {
                                val pair=Modifier.widthIn(min=RowActionWidth)
                                if(item.status=="needed") {
                                    SecondaryButton(onClick={model.launch{model.preferences{p->p.copy(mealHave=MealShopping.withHave(p.mealHave,item.key,true,now()))}}},modifier=pair){Text("Have it")}
                                    if(writable)PrimaryButton(onClick={model.launch{addMealGroceries(model,state,listOf(item),list)}},modifier=pair,colors=ButtonDefaults.filledTonalButtonColors()){Text(if(item.reopen?.data?.text("project_id")==list.id)"Uncheck" else "Add")}
                                } else SecondaryButton(onClick={model.launch{model.preferences{p->p.copy(mealHave=MealShopping.withHave(p.mealHave,item.key,false,now()))}}},modifier=pair){Text("Undo")}
                            }
                        }
                    }
                }
                if(!expanded&&shown.size>4)QuietButton(onClick={expanded=true}){Text("Show ${shown.size-4} more")}
            }
        }
    }
}

/** Meal detail: the ingredient list with shopping status and Add missing. */
@Composable internal fun MealIngredientsSection(model:Workspace,state:WorkspaceState,record:Record,occurrence:Long,mayEdit:Boolean,openRecipe:(String)->Unit) {
    val zone=TimeZone.currentSystemDefault()
    val records=remember(state.cache){projectRecords(state.cache).map{it.record}}
    val index=remember(records){records.associateBy{it.id}}
    val (source,lines)=MealShopping.ingredientsFor(record){index[it]}
    val entries=remember(state.cache,record){MealShopping.statuses(lines,records,now(),state.cache.preferences.mealHave)}
    val recipe=record.data.text("recipe_id").takeIf{it.isNotEmpty()}?.let{index[it]}
    val lists=MealShopping.groceryLists(records)
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.6f)) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Ingredients",style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                if(recipe!=null)QuietButton(onClick={openRecipe(recipe.id)}){Text("Open recipe")}
            }
            if(recipe!=null)Text("From recipe · ${recipe.data.text("title")}",style=MaterialTheme.typography.bodySmall)
            else if(record.data.text("recipe_id").isNotEmpty())Text("The linked recipe is no longer available. This meal keeps its own ingredient list.",style=MaterialTheme.typography.bodySmall)
            if(entries.isEmpty()){Text(if(mayEdit)"No ingredients yet. Use Schedule → Details to list them or link a recipe." else "No ingredients listed.",style=MaterialTheme.typography.bodySmall);return@Column}
            if(source=="recipe")Text("Using the recipe's current list. Edit the meal to keep its own copy.",style=MaterialTheme.typography.bodySmall)
            for(e in entries)Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,RoundedCornerShape(10.dp)).padding(horizontal=10.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(e.parsed.name+if(e.parsed.quantity.isNotEmpty())" · "+e.parsed.quantity else "",Modifier.weight(1f))
                StatusChip(e.status)
            }
            val missing=entries.filter{it.status=="needed"}
            val writable=state.cache.snapshot!!.actor.role!="viewer"
            if(missing.isNotEmpty()&&writable) {
                val target=lists.firstOrNull()
                if(target==null)Text("Create a list with the Groceries type to collect missing ingredients.",style=MaterialTheme.typography.bodySmall)
                else {
                    val day=if(record.data["all_day"]?.toString()=="true")LocalDate.parse(record.data.text("start_date"))else Instant.fromEpochSeconds(occurrence).toLocalDateTime(zone).date
                    PrimaryButton(onClick={model.launch{addMealGroceries(model,state,MealShopping.suggestions(missing,MealShopping.MealRef(record.id,record.data.text("title"),day,occurrence)),target)}},shape=ControlShape){Text("Add ${missing.size} missing to ${target.data.text("title")}")}
                }
            }
        }
    }
}

/** Week planner slots, matching the web planner. */
internal fun mealSlot(data:kotlinx.serialization.json.JsonObject,zone:TimeZone):String {
    if(data.text("meal_kind")=="prep"||data["all_day"]?.toString()=="true")return "other"
    val t=Instant.fromEpochSeconds(data.number("starts_at")).toLocalDateTime(zone).time
    val minute=t.hour*60+t.minute
    return when{minute<630->"breakfast";minute<900->"lunch";minute<1320->"dinner";else->"other"}
}
private val RowActionWidth=104.dp
internal val MEAL_SLOTS=listOf(Triple("breakfast","Breakfast","08:00"),Triple("lunch","Lunch","12:30"),Triple("dinner","Dinner","18:30"))

