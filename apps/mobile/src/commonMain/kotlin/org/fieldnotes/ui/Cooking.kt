@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package org.fieldnotes.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import kotlinx.datetime.*
import kotlinx.serialization.json.*
import org.fieldnotes.domain.*

private fun cookingClock(at:Long,zone:TimeZone)=Instant.fromEpochSeconds(at).toLocalDateTime(zone).let{"${it.date} ${it.time.toString().take(5)}"}
@Composable internal fun ColumnScope.MealsOverview(rows:List<VisibleRecord>,day:String,view:String,zone:TimeZone,selectDay:(String)->Unit,selectView:(String)->Unit,open:(String,Long)->Unit,create:(String)->Unit,header:@Composable ()->Unit,canCreate:Boolean=true,state:WorkspaceState?=null,createAt:(String,String)->Unit={kind,_->create(kind)},openList:(String)->Unit={}){
 val selected=LocalDate.parse(day);val first=when(view){"Week"->selected.minus(selected.dayOfWeek.isoDayNumber%7,DateTimeUnit.DAY);"Month"->LocalDate(selected.year,selected.monthNumber,1);else->selected};val end=when(view){"Week"->first.plus(7,DateTimeUnit.DAY);"Month"->first.plus(1,DateTimeUnit.MONTH);else->first.plus(1,DateTimeUnit.DAY)}
 val meals=rows.map{it.record}.filter{it.isMeal()}.flatMap{eventInstances(it,first,end,zone)}
 val today=Clock.System.now().toLocalDateTime(zone).date
 val shopping=state?.takeIf{it.cache.supportsMealGroceries()}?.let{s->remember(s.cache,first,end){MealShopping.summary(projectRecords(s.cache).map{it.record},first,zone,Clock.System.now().epochSeconds,s.cache.preferences.mealHave,first.daysUntil(end))}}
 VisibleLazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(bottom=24.dp)){
 item{header();Text("Meals",style=MaterialTheme.typography.headlineSmall);Text("Plan breakfast, lunch and dinner. Ready times anchor preparation; missing ingredients reach Groceries only when you choose.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
 item{Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
  ViewSwitcher(listOf("Day","Week","Month"),view){selectView(it)}
  // Same date navigation as Calendar: arrows, then the range they move through.
  val unit=when(view){"Month"->"month";"Week"->"week";else->"day"}
  Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
   IconControl(onClick={selectDay((if(view=="Month")first.minus(1,DateTimeUnit.MONTH)else first.minus(if(view=="Week")7 else 1,DateTimeUnit.DAY)).toString())}){Icon(FieldIcons.ChevronLeft,"Previous $unit")}
   IconControl(onClick={selectDay((if(view=="Month")end else first.plus(if(view=="Week")7 else 1,DateTimeUnit.DAY)).toString())}){Icon(FieldIcons.ChevronRight,"Next $unit")}
   Text(when(view){"Month"->first.month.name.lowercase().replaceFirstChar{it.uppercase()}+" ${first.year}";"Week"->"${shortRange(first,end.minus(1,DateTimeUnit.DAY))}";else->friendlyDate(first)},Modifier.weight(1f).padding(start=4.dp),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
  }
  if(canCreate)Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){PrimaryButton(onClick={create("dinner")},modifier=Modifier.weight(1f)){Text("Plan food")};SecondaryButton(onClick={create("prep")},modifier=Modifier.weight(1f)){Text("Plan prep")}}
 }}
 if(shopping!=null&&state!=null)item("meal-shopping"){MealShoppingCard(state,openList)}
 fun on(date:LocalDate)=meals.filter{r->if(r.flag("all_day"))r.data.text("start_date")<=date.toString()&&r.data.text("end_date")>date.toString()else Instant.fromEpochSeconds(r.data.number("starts_at")).toLocalDateTime(zone).date==date}
 val days=(0 until first.daysUntil(end)).map{first.plus(it,DateTimeUnit.DAY)}
 // Empty days already past fold into one line so today and what is planned lead.
 val quietPast=if(view=="Month")emptyList() else days.filter{it<today&&on(it).isEmpty()}
 if(quietPast.isNotEmpty())item("quiet-past"){Text(if(quietPast.size==1)"${friendlyDate(quietPast.first())} · nothing planned" else "${friendlyDate(quietPast.first())} – ${friendlyDate(quietPast.last())} · nothing planned",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
 items(days.filter{it !in quietPast},key={it.toString()}){date->
  val entries=on(date)
  val compact=view=="Month"||(date<today&&entries.isEmpty())
  Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),color=if(compact&&entries.isEmpty())MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLow,border=if(date==today)BorderStroke(1.5.dp,MaterialTheme.colorScheme.primary)else null){
   Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
    Row(verticalAlignment=Alignment.CenterVertically){Text(friendlyDate(date),style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f));if(date==today)Text("Today",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelLarge)}
    if(compact){if(entries.isEmpty())Text("Nothing planned",color=MaterialTheme.colorScheme.onSurfaceVariant);for(r in entries)MealCard(r,zone,shopping,open)}
    else {
     val bySlot=entries.groupBy{mealSlot(it.data,zone)}
     for((key,name,clock) in MEAL_SLOTS){
      val slot=bySlot[key].orEmpty()
      if(date<today&&slot.isEmpty())continue
      Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.5f)){Column(Modifier.fillMaxWidth().padding(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
       Text(name.uppercase(),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
       for(r in slot)MealCard(r,zone,shopping,open)
       if(slot.isEmpty()&&canCreate)QuietButton(onClick={selectDay(date.toString());createAt("dinner",clock)},modifier=Modifier.semantics{contentDescription="Plan ${name.lowercase()} on ${friendlyDate(date)}"}){Text("+ $name")}
       else if(slot.isEmpty())Text("—",color=MaterialTheme.colorScheme.onSurfaceVariant)
      }}
     }
     bySlot["other"]?.takeIf{it.isNotEmpty()}?.let{other->Text("PREP & OTHER",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);for(r in other)MealCard(r,zone,shopping,open)}
    }
   }
  }
 }
 }
}
@Composable private fun MealCard(r:Record,zone:TimeZone,shopping:MealShopping.Summary?,open:(String,Long)->Unit){
 val start=r.data.number("starts_at")
 val facts=buildList{
  if(r.data.text("recipe_id").isNotEmpty())add("Recipe")
  shopping?.meals?.firstOrNull{it.record.id==r.id&&it.data.number("starts_at")==start}?.entries?.takeIf{it.isNotEmpty()}?.let{e->val missing=e.count{it.status=="needed"};add(if(missing>0)"$missing to buy" else "${e.size} ingredients ready")}
  cookingPlan(r)?.takeIf{it.items.isNotEmpty()}?.let{p->val begin=runCatching{cookingSchedule(p,start).firstOrNull()?.start}.getOrNull();add("${p.items.size} prep items"+(begin?.let{" · begin "+Instant.fromEpochSeconds(it).toLocalDateTime(zone).time.toString().take(5)}?:""))}
 }
 OutlinedCard(onClick={open(r.id,start)},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(10.dp)){
  Row(Modifier.height(IntrinsicSize.Min)){
   Box(Modifier.width(4.dp).fillMaxHeight().background(if(r.data.text("meal_kind")=="prep")MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary))
   Column(Modifier.padding(horizontal=12.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
    Text(r.data.text("title"),style=MaterialTheme.typography.titleSmall)
    Text(if(r.flag("all_day"))"All day" else Instant.fromEpochSeconds(start).toLocalDateTime(zone).time.toString().take(5),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    if(facts.isNotEmpty())Text(facts.joinToString(" · "),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
   }
  }
 }
}
@Composable internal fun CookingMeal(model:Workspace,state:WorkspaceState,record:Record,occurrence:Long,device:DeviceActions,editSchedule:()->Unit,close:()->Unit,openRecord:(String)->Unit={}){
 val zone=TimeZone.currentSystemDefault();val plan=cookingPlan(record)?:CookingPlan();var edit by rememberSaveable{mutableStateOf(false)};var clearHistory by remember{mutableStateOf(false)};var reset by remember{mutableStateOf<CookingTime?>(null)};var warning by remember{mutableStateOf<CookingTime?>(null)};var error by remember{mutableStateOf<String?>(null)}
 val mayEdit=state.cache.snapshot!!.actor.let{it.role!="viewer"&&(it.role in setOf("owner","admin")||it.user_id==record.data.text("author_id"))}
 val writable=mayEdit&&state.cache.compatibility?.features?.contains("meal-workflow-v1")==true
 val times=runCatching{cookingSchedule(plan,occurrence)}.getOrDefault(emptyList())
 fun change(t:CookingTime,status:String){model.launch{try{model.enqueue("event.meal_stage",record.id,obj("occurrence" to occurrence.j(),"stage_id" to t.stage.id.j(),"state" to status.j(),"at" to Clock.System.now().epochSeconds.j()),record.revision,state.cache.snapshot!!.basis);model.requestSync()}catch(e:Exception){error=e.message}}}
 EditorDialog(onDismissRequest=close,title={Text(record.data.text("title"))},text={ScrollableColumn(verticalArrangement=Arrangement.spacedBy(12.dp)){
 if(writable&&plan.progress.any{it.state=="done"&&it.occurrence<Clock.System.now().epochSeconds-86400})SecondaryButton(onClick={clearHistory=true}){Text("Clear completed history")}
 Text("Ready "+cookingClock(occurrence,zone));Text("Times shown in ${zone.id}",style=MaterialTheme.typography.bodySmall);error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
 if(state.cache.supportsMealGroceries())MealIngredientsSection(model,state,record,occurrence,mayEdit,openRecord)
 if(record.flag("all_day"))Text("Set a ready time to calculate preparation.")
 else {times.firstOrNull()?.let{Text("Get started "+cookingClock(it.start,zone),style=MaterialTheme.typography.titleMedium)};val finish=times.maxOfOrNull{it.end}?:occurrence;if(finish>occurrence)Text("Current progress puts the meal ${(finish-occurrence+59)/60} minutes behind ready time.",color=MaterialTheme.colorScheme.error)
 if(times.isEmpty())Text(if(writable)"Add your own item and phase names, durations and dependencies."else if(mayEdit)"Update the server to add preparation phases. Schedule editing remains available."else"No preparation phases added.")
 for(t in times){HorizontalDivider();Text(t.stage.name,style=MaterialTheme.typography.titleMedium);Text("${t.item.name} · ${t.progress?.state?:"planned"}");Text(if(t.progress?.state=="done")"Completed "+cookingClock(t.end,zone)else cookingClock(t.start,zone)+" → "+cookingClock(t.end,zone));if(t.stage.after.isNotEmpty())Text("After "+t.stage.after.mapNotNull{id->times.find{it.stage.id==id}?.stage?.name}.joinToString());if(t.item.notes.isNotBlank())Text(t.item.notes);if(t.stage.notes.isNotBlank())Text(t.stage.notes)
 if(writable)Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){if(t.progress?.state!="done"){SecondaryButton(onClick={if(t.stage.after.any{id->plan.progress.none{it.occurrence==occurrence&&it.stage_id==id&&it.state=="done"}})warning=t else change(t,"running")}){Text(if(t.progress==null)"Start now"else"Restart timer")};SecondaryButton(onClick={change(t,"done")}){Text("Done")}};if(t.progress!=null)SecondaryButton(onClick={reset=t}){Text("Reset")}}}
 }
 }},confirmButton={if(writable&&!record.flag("all_day"))PrimaryButton(shape=ControlShape,onClick={edit=true}){Text("Edit preparation")}},dismissButton={Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){if(mayEdit)SecondaryButton(onClick=editSchedule){Text("Schedule")};SecondaryButton(onClick=close){Text("Close")}}})
 if(clearHistory)EditorDialog(onDismissRequest={clearHistory=false},title={Text("Clear older completed history?")},text={Text("Clear completed phases for meals served more than 24 hours ago. Current and future meals and running timers are kept.")},confirmButton={PrimaryButton(onClick={model.enqueueAsync("event.meal_clear",record.id,obj(),record.revision,state.cache.snapshot!!.basis);clearHistory=false}){Text("Clear history")}},dismissButton={SecondaryButton(onClick={clearHistory=false}){Text("Keep history")}})
 if(reset!=null)EditorDialog(onDismissRequest={reset=null},title={Text("Reset this phase?")},text={Text("Its timer and completion will be cleared for this date.")},confirmButton={PrimaryButton(onClick={reset?.let{change(it,"planned")};reset=null}){Text("Reset phase")}},dismissButton={SecondaryButton(onClick={reset=null}){Text("Keep phase")}})
 if(warning!=null)EditorDialog(onDismissRequest={warning=null},title={Text("Start before prerequisites are complete?")},text={Text("Check that the required work is ready before starting this phase.")},confirmButton={PrimaryButton(onClick={warning?.let{change(it,"running")};warning=null}){Text("Start phase")}},dismissButton={SecondaryButton(onClick={warning=null}){Text("Cancel")}})
 if(edit)CookingEditor(model,state,record,device){edit=false}
}
@Composable internal fun CookingEditor(model:Workspace,state:WorkspaceState,record:Record,device:DeviceActions,close:()->Unit){
 var json by rememberSaveable(record.id){mutableStateOf((state.cache.drafts[record.id]?.data?.get("meal_plan")?:cookingData(cookingPlan(record)?:CookingPlan())).toString())};val plan=remember(json){WireJson.decodeFromString<CookingPlan>(json)};var error by remember{mutableStateOf<String?>(null)};var sound by remember{mutableStateOf(false)};var remove by remember{mutableStateOf<Pair<String,String?>?>(null)}
 fun changed(p:CookingPlan){json=cookingData(p).toString()}
 fun itemChanged(i:CookingItem){changed(plan.copy(items=plan.items.map{if(it.id==i.id)i else it}))}
 fun stageChanged(item:CookingItem,s:CookingStage){itemChanged(item.copy(stages=item.stages.map{if(it.id==s.id)s else it}))}
 val settings=reminderEditorSettings(model,state,ReminderOptions(),device=device){}
 val retained=remember(record.id){state.cache.drafts[record.id]};val base=remember(record.id){JsonObject(record.data+(retained?.data?:emptyMap()))};val revision=remember(record.id){retained?.revision?:record.revision}
 val basis=remember(record.id){retained?.let{Basis(it.epoch,it.generation)}?:state.cache.snapshot!!.basis}
 fun fields():JsonObject {val d=base;return JsonObject(d.filterKeys{it in setOf("title","notes","location","meal_kind","category","all_day","start_date","end_date","starts_at","ends_at","recurrence")}+mapOf("meal_plan" to cookingData(plan),"reminder_options" to reminderOptionsData(reminderOptions(record.copy(data=base))?:ReminderOptions()))+(reminderSet(record.copy(data=base))?.let{mapOf("reminders" to reminderData(it))}?:emptyMap()))}
 LaunchedEffect(json){model.saveDraft(record.id,revision,fields(),basis,"event.update")}
 EditorDialog(onDismissRequest=close,title={Text("Preparation plan")},text={ScrollableColumn(verticalArrangement=Arrangement.spacedBy(16.dp)){
 Text("Ready time sets the deadline. Phases inherit it through their dependencies. Durations and waiting times are elapsed minutes, including overnight work.");error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
 for(item in plan.items){HorizontalDivider();OutlinedTextField(item.name,{itemChanged(item.copy(name=it.take(160)))},label={Text("Item name")},modifier=Modifier.fillMaxWidth());OutlinedTextField(item.notes,{itemChanged(item.copy(notes=it.take(8192)))},label={Text("Item notes")},modifier=Modifier.fillMaxWidth())
 for(s in item.stages){key(s.id){Text("Phase",style=MaterialTheme.typography.titleSmall);OutlinedTextField(s.name,{stageChanged(item,s.copy(name=it.take(160)))},label={Text("Phase name")},modifier=Modifier.fillMaxWidth())
 CookingNumber("Duration (minutes)",s.duration_minutes){stageChanged(item,s.copy(duration_minutes=it))};CookingNumber("Finish early (minutes)",-s.offset_minutes){stageChanged(item,s.copy(offset_minutes=-it))};CookingNumber("Wait after prerequisites (minutes)",s.wait_minutes){stageChanged(item,s.copy(wait_minutes=it))};CookingNumber("Check every (minutes, 0 = off)",s.check_every_minutes){stageChanged(item,s.copy(check_every_minutes=it))}
 var deps by rememberSaveable(s.id){mutableStateOf(false)};SecondaryButton(onClick={deps=!deps}){Text("Depends on… (${s.after.size})")};if(deps)for(other in plan.items.flatMap{i->i.stages.map{i to it}}.filter{it.second.id!=s.id})Row{Checkbox(other.second.id in s.after,{on->stageChanged(item,s.copy(after=s.after.filter{it!=other.second.id}+if(on)listOf(other.second.id)else emptyList()))});Text(other.first.name+" · "+other.second.name)}
 OutlinedTextField(s.notes,{stageChanged(item,s.copy(notes=it.take(8192)))},label={Text("Phase notes")},modifier=Modifier.fillMaxWidth());Row{Checkbox(s.notify_start,{stageChanged(item,s.copy(notify_start=it))});Text("Remind me to begin")};Row{Checkbox(s.notify_end,{stageChanged(item,s.copy(notify_end=it))});Text("Remind me when finished")};SecondaryButton(onClick={remove=item.id to s.id}){Text("Remove phase")}
 }}
 Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){SecondaryButton(onClick={itemChanged(item.copy(stages=item.stages+CookingStage(model.newId(),"",after=item.stages.lastOrNull()?.let{listOf(it.id)}?:emptyList())))},enabled=item.stages.size<12){Text("Add phase")};SecondaryButton(onClick={remove=item.id to null}){Text("Remove item")}}
 }
 SecondaryButton(onClick={changed(plan.copy(items=plan.items+CookingItem(model.newId(),"")))},enabled=plan.items.size<24){Text("Add item")};SecondaryButton(onClick={sound=true}){Text("Cooking reminder sound")}
 }},confirmButton={PrimaryButton(shape=ControlShape,onClick={try{cookingSchedule(plan,record.data.number("starts_at"));model.launch{try{model.saveDraft(record.id,revision,fields(),basis,"event.update");model.submitDraft(record.id);model.requestSync();close()}catch(e:Exception){error=e.message}}}catch(e:Exception){error=e.message}}){Text("Save preparation")}},dismissButton={SecondaryButton(onClick=close){Text("Close")}})
 if(sound)SoundProfileDialog(plan.profile,device.previewSound,settings,{sound=false}){changed(plan.copy(profile=it));sound=false}
 remove?.let{target->EditorDialog(onDismissRequest={remove=null},title={Text("Remove ${if(target.second==null)"item"else"phase"}?")},text={Text("Its phases, reminders and dependency links will be removed when you save.")},confirmButton={PrimaryButton(onClick={val ids=plan.items.filter{it.id==target.first}.flatMap{it.stages}.filter{target.second==null||it.id==target.second}.map{it.id}.toSet();changed(plan.copy(items=plan.items.filterNot{it.id==target.first&&target.second==null}.map{i->i.copy(stages=i.stages.filter{it.id !in ids}.map{s->s.copy(after=s.after.filter{it !in ids})})},progress=plan.progress.filter{it.stage_id !in ids}));remove=null}){Text("Remove")}},dismissButton={SecondaryButton(onClick={remove=null}){Text("Keep")}})}
}
@Composable private fun CookingNumber(label:String,value:Int,changed:(Int)->Unit){var text by rememberSaveable(label){mutableStateOf(value.toString())};OutlinedTextField(text,{next->if(next.isEmpty()||next.all{it.isDigit()}){text=next;changed(next.toIntOrNull()?:-1)}},label={Text(label)},isError=text.toIntOrNull()?.let{it !in 0..20160}?:true,modifier=Modifier.fillMaxWidth())}

/** "Nov 29 – Dec 5, 2026", or "Dec 6 – 12, 2026" within one month. */
internal fun shortRange(from:LocalDate,to:LocalDate):String {
    fun m(d:LocalDate)=d.month.name.take(3).lowercase().replaceFirstChar{it.uppercase()}
    return if(from.month==to.month&&from.year==to.year)"${m(from)} ${from.dayOfMonth} – ${to.dayOfMonth}, ${to.year}"
    else if(from.year==to.year)"${m(from)} ${from.dayOfMonth} – ${m(to)} ${to.dayOfMonth}, ${to.year}"
    else "${m(from)} ${from.dayOfMonth}, ${from.year} – ${m(to)} ${to.dayOfMonth}, ${to.year}"
}
