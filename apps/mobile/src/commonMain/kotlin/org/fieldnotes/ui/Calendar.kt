@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package org.fieldnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.*
import kotlinx.serialization.json.*
import org.fieldnotes.domain.*

@Composable internal fun DateField(label: String, value: String, enabled: Boolean = true, clearable: Boolean = true, changed: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label, style = MaterialTheme.typography.labelMedium); Text(if(value.isBlank()) "No date" else friendlyDate(LocalDate.parse(value)), style = MaterialTheme.typography.bodyLarge) }
        SecondaryButton(onClick = { show = true }, enabled = enabled) { Text("Choose") }
        if (clearable && value.isNotEmpty()) SecondaryButton(onClick = { changed("") }, enabled = enabled) { Text("Clear") }
    }
    if (show) {
        val selected = runCatching { LocalDate.parse(value).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() }.getOrNull()
        val state = rememberDatePickerState(initialSelectedDateMillis = selected)
        DatePickerDialog(onDismissRequest = { show = false }, confirmButton = { PrimaryButton(shape=ControlShape,onClick = { state.selectedDateMillis?.let { changed(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date.toString()) }; show = false }) { Text("Set date") } }, dismissButton = { SecondaryButton(onClick = { show = false }) { Text("Cancel") } }) { DatePicker(state) }
    }
}
@Composable internal fun ColumnScope.PlannerCalendar(rows: List<VisibleRecord>, today: LocalDate, zone: TimeZone, selectedDate: String, selectDate: (String) -> Unit, createAt:(String)->Unit, open: (String) -> Unit,view:String,selectView:(String)->Unit,federalHolidays:Boolean=false,holidayChange:(Boolean)->Unit={},header:@Composable ()->Unit={},newEvent:(()->Unit)?=null,mealsOnly:Boolean=false,showMeals:Boolean=true,mealChange:((Boolean)->Unit)?=null) {
    val selected=LocalDate.parse(selectedDate);val records=rows.map { it.record }.filter{if(mealsOnly)it.isMeal()else showMeals||!it.isMeal()}
    val month=LocalDate(selected.year,selected.monthNumber,1);val weekStart=selected.minus(selected.dayOfWeek.isoDayNumber%7,DateTimeUnit.DAY)
    val entries=calendarEntries(records,selected,zone)
    var calendarOptions by rememberSaveable{mutableStateOf(false)}
    val scroll=rememberLazyListState();val scope=rememberCoroutineScope();val density=LocalDensity.current
    // Alerts, navigation, the month grid and entries share one scroll viewport.
    // No floating control can cover a day cell or a timeline entry.
    VisibleLazyColumn(Modifier.fillMaxSize().testTag("calendar-content"),contentPadding=PaddingValues(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(8.dp),state=scroll) {
        item("workspace-header"){header()}
        item("calendar-controls"){Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f)){Text(if(view=="Month")selected.month.name.lowercase().replaceFirstChar { it.uppercase() }+" ${selected.year}" else selected.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() },style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary);Text(friendlyDate(selected),style=MaterialTheme.typography.titleLarge)}
        IconControl(shape=ControlShape,onClick={selectDate(if(view=="Month")month.minus(1,DateTimeUnit.MONTH).toString() else selected.minus(if(view=="Week")7 else 1,DateTimeUnit.DAY).toString())}){Icon(FieldIcons.ChevronLeft,"Previous ${if(view=="Month")"month" else if(view=="Week")"week" else "day"}")}
        IconControl(shape=ControlShape,onClick={selectDate(if(view=="Month")month.plus(1,DateTimeUnit.MONTH).toString() else selected.plus(if(view=="Week")7 else 1,DateTimeUnit.DAY).toString())}){Icon(FieldIcons.ChevronRight,"Next ${if(view=="Month")"month" else if(view=="Week")"week" else "day"}")}
    }
    ViewSwitcher(listOf("Day","Week","Month","Agenda"),view,Modifier.padding(bottom=8.dp)){selectView(it)}
    // One row; Today joins it only on another day, after the controls that never move.
    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        ExpandButton("Calendar options",calendarOptions,{calendarOptions=!calendarOptions});
        newEvent?.let {create->PrimaryButton(onClick=create,modifier=Modifier.testTag("calendar-new-event")){Text(if(mealsOnly)"Plan food"else"New event")}}
        if(selected!=today)SecondaryButton(onClick={selectDate(today.toString())}){Text("Today")}
    }
    if(calendarOptions&&!mealsOnly&&mealChange!=null)Row(verticalAlignment=Alignment.CenterVertically){Switch(showMeals,mealChange,modifier=Modifier.semantics{contentDescription="Show meals in calendar"});Text("Show meals",Modifier.padding(start=8.dp))}
    if(calendarOptions)Row(verticalAlignment=Alignment.CenterVertically){Switch(federalHolidays,holidayChange,modifier=Modifier.semantics{contentDescription="Show US federal holidays"});Text("US federal holidays")}
        }}
        item("calendar-days"){Column {
    if(view=="Month") {
        val first=month.minus(month.dayOfWeek.isoDayNumber%7,DateTimeUnit.DAY);val border=MaterialTheme.colorScheme.outlineVariant
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
            Row { listOf("Sun","Mon","Tue","Wed","Thu","Fri","Sat").forEach { Box(Modifier.weight(1f).height(28.dp),contentAlignment=Alignment.Center){Text(it,style=MaterialTheme.typography.labelSmall)} } }
            for(week in 0 until ((month.daysUntil(month.plus(1,DateTimeUnit.MONTH))+month.dayOfWeek.isoDayNumber%7+6)/7))Row {for(column in 0..6){
                val day=first.plus(week*7+column,DateTimeUnit.DAY);val count=calendarEntries(records,day,zone).size
                val active=day==selected;val outside=day.month!=month.month
                Column(Modifier.weight(1f).height(54.dp).testTag("calendar-day-$day").background(if(active)MaterialTheme.colorScheme.primaryContainer else if(outside)MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface).drawBehind{drawLine(border,androidx.compose.ui.geometry.Offset(size.width,0f),androidx.compose.ui.geometry.Offset(size.width,size.height),1.dp.toPx());drawLine(border,androidx.compose.ui.geometry.Offset(0f,size.height),androidx.compose.ui.geometry.Offset(size.width,size.height),1.dp.toPx())}.then(if(!outside)Modifier.clickable{selectDate(day.toString())}else Modifier).padding(4.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Text(if(outside)""else day.dayOfMonth.toString(),fontWeight=if(day==today||active)FontWeight.Bold else FontWeight.Normal,color=if(outside)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    if(!outside&&holidaysOn(day,federalHolidays).isNotEmpty())Text("◆",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelSmall)
                    if(!outside&&count>0)Text(if(count==1)"1 item" else "$count items",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary,maxLines=1)
                }
            }}
        }
    } else if(view!="Week") {
        Row(Modifier.padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {for(i in 0..6){
            val date=weekStart.plus(i,DateTimeUnit.DAY)
            FilledTonalButton(shape=ControlShape,onClick={selectDate(date.toString())},modifier=Modifier.weight(1f).testTag("calendar-day-$date"),contentPadding=PaddingValues(horizontal=0.dp,vertical=8.dp),colors=ButtonDefaults.filledTonalButtonColors(containerColor=if(date==selected)MaterialTheme.colorScheme.primaryContainer else controlTone(),contentColor=if(date==selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)){
                Column(horizontalAlignment=Alignment.CenterHorizontally){Text(date.dayOfWeek.name.take(2),style=MaterialTheme.typography.labelSmall);Text(date.dayOfMonth.toString())}
            }
        }}
    }
    for(holiday in holidaysOn(selected,federalHolidays))Text(holiday,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelLarge)
        }}
        if(view=="Day") {
            item("floating-items") {
                val floating=entries.filter { it.startsAt==null||it.windowLabel!=null }
                if(floating.isNotEmpty())Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){floating.forEach {entry->AssistChip(modifier=Modifier.heightIn(min=ControlHeight),shape=ControlShape,border=null,colors=AssistChipDefaults.assistChipColors(containerColor=controlTone()),onClick={open(entry.record.id)},label={Text(entry.record.data.text("title")+" · "+(entry.windowLabel ?: entry.labels.joinToString(" · ")))})}}
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){Text("Tap a time to add an event",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                QuietButton(onClick={
                    val now=Clock.System.now();val minute=if(selected==now.toLocalDateTime(zone).date)((now-selected.atStartOfDayIn(zone)).inWholeMinutes-30).coerceAtLeast(0)else 7*60L
                    scope.launch{scroll.scrollToItem(4,with(density){(minute/60f*56).dp.roundToPx()})}
                }){Text(if(selected==today)"Jump to current time"else"Jump to morning")}}
            }
            item("day-timeline"){DayTimeline(records,selected,zone,createAt,open)}
        } else if(view=="Week") {
        for(i in 0..6){val day=weekStart.plus(i,DateTimeUnit.DAY);val items=calendarEntries(records,day,zone);val start=day.atStartOfDayIn(zone).epochSeconds;val end=day.plus(1,DateTimeUnit.DAY).atStartOfDayIn(zone).epochSeconds
            item(day.toString()){Panel(onClick={selectDate(day.toString());selectView("Day")},modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                Row(Modifier.fillMaxWidth()){Text(day.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }+" · ${day.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${day.dayOfMonth}",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall);Text("Open day ›",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)}
                LinearProgressIndicator(progress={occupiedFraction(records,start,end,zone).toFloat()},modifier=Modifier.fillMaxWidth())
                if(items.isEmpty())Text("No scheduled items",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                for(entry in items.take(4))Text(calendarEntryLabel(entry,zone)+" · "+entry.record.data.text("title"),style=MaterialTheme.typography.bodySmall)
                if(items.size>4)Text("${items.size-4} more · open day",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
            }}}
        }
        } else {
        if(entries.isEmpty())item{EmptyState(FieldIcons.Calendar,"No scheduled items. Add an event here, or leave tasks undated in Tasks.")}
        items(entries,key={it.record.id+":"+it.record.data.text("occurrence_date")}){entry->Panel(onClick={open(entry.record.id)},modifier=Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){RecordBadges(entry.record);Text(calendarEntryLabel(entry,zone),color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.labelLarge);Text(entry.record.data.text("title"),style=MaterialTheme.typography.titleMedium)}}}
        }
    }
}
@Composable private fun DayTimeline(records:List<Record>,day:LocalDate,zone:TimeZone,createAt:(String)->Unit,open:(String)->Unit) {
    val start=day.atStartOfDayIn(zone);val length=dayLengthMinutes(day,zone);val blocks=dayBlocks(records,day,zone)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(end=8.dp)) {
        val gutter=56.dp;val available=maxWidth-gutter;val totalHeight=(length/60f*56).dp
        Box(Modifier.fillMaxWidth().height(totalHeight+90.dp).padding(bottom=4.dp)) {
            for(minute in 0 until length step 60) {
                val time=(start+minute.minutes).toLocalDateTime(zone).time
                Row(Modifier.offset(y=(minute/60f*56).dp).fillMaxWidth().height(56.dp).testTag("calendar-time-$minute").clickable { createAt(time.toString().take(5)) }) {
                    Text(friendlyTime(time,LocalUse24Hour.current).let{if(LocalUse24Hour.current)it else it.replace(":00","")},Modifier.width(gutter).padding(top=4.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider(Modifier.padding(top=8.dp),color=MaterialTheme.colorScheme.outlineVariant)
                }
            }
            for(block in blocks) {
                val width=(available-8.dp)/block.columns
                val point=block.until==null;val height=if(point)30.dp else ((block.until!!-block.from).toFloat()/60*56).dp.coerceAtLeast(22.dp)
                Surface(onClick={open(block.record.id)},modifier=Modifier.offset(x=gutter+width*block.column,y=(block.from/60*56).dp).width(width-4.dp).height(height),shape=androidx.compose.foundation.shape.RoundedCornerShape(8.dp),color=if(point)MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer,border=if(point)androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.primary)else null) {
                    Column(Modifier.padding(horizontal=7.dp,vertical=3.dp)) { Text((if(point)"◦ " else "")+block.record.data.text("title"),style=MaterialTheme.typography.labelLarge,maxLines=1);if(height>=42.dp)Text(calendarEntryLabel(CalendarEntry(block.record,emptyList(),block.record.data.number("starts_at")),zone),style=MaterialTheme.typography.labelSmall,maxLines=1) }
                }
            }
            val now=Clock.System.now()
            if(now.toLocalDateTime(zone).date==day) {
                val minute=(now-start).inWholeSeconds/60.0
                HorizontalDivider(Modifier.offset(x=gutter,y=(minute/60*56).dp).width(available),thickness=2.dp,color=MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}
@Composable internal fun EventEditor(model: Workspace, state: WorkspaceState, record: Record?, day: LocalDate, use24Hour: Boolean = false, preview:(AlertProfile)->Unit={}, initialTime:String?=null,copyLocation:(String)->Unit={},device:DeviceActions=DeviceActions(),initialMealKind:String="", close: () -> Unit) {
    val draft = record?.let { state.cache.drafts[it.id] }; val data = draft?.data ?: record?.data ?: obj()
    var title by rememberSaveable(record?.id) { mutableStateOf(data.text("title")) }; var notes by rememberSaveable(record?.id) { mutableStateOf(data.text("notes")) }
    var mealKind by rememberSaveable(record?.id){mutableStateOf(data.text("meal_kind",initialMealKind))}
    var clone by remember{mutableStateOf<JsonObject?>(null)}
    var recipe by rememberSaveable(record?.id){mutableStateOf(data.text("recipe_id"))}
    var ingredients by rememberSaveable(record?.id){mutableStateOf((data["meal_ingredients"] as? JsonArray)?.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}?.joinToString("\n").orEmpty())}
    var location by rememberSaveable(record?.id){mutableStateOf(data.text("location"))}
    var section by rememberSaveable(record?.id){mutableStateOf("Schedule")}
    var timingTouched by rememberSaveable(record?.id){mutableStateOf(false)}
    val zone = remember(record?.id) {data["recurrence"]?.let {runCatching {WireJson.decodeFromJsonElement<EventRepeat>(it).zone}.getOrNull()}?.let {runCatching {TimeZone.of(it)}.getOrNull()} ?: TimeZone.currentSystemDefault()}
    val originalStart = data.number("starts_at"); val originalEnd = data.number("ends_at")
    val initialStart = if(originalStart > 0) Instant.fromEpochSeconds(originalStart).toLocalDateTime(zone) else LocalDateTime(day, LocalTime.parse(initialTime ?: if(mealKind=="dinner")"18:00"else if(mealKind=="prep")"16:30"else"09:00"))
    val initialEnd = if(originalEnd > 0) Instant.fromEpochSeconds(originalEnd).toLocalDateTime(zone) else (initialStart.toInstant(zone)+60.minutes).toLocalDateTime(zone)
    var hasEnd by rememberSaveable(record?.id) { mutableStateOf(record!=null && data.number("ends_at")>0) }
    var remindersJson by rememberSaveable(record?.id) { mutableStateOf(reminderData(reminderSet(Record(record?.id ?: "", "event",record?.revision ?: 0,data)) ?: ReminderSet(listOf(ReminderAlert(record?.id ?: model.newId(),volume=if(record==null)100 else 75)))).toString()) }
    var remindersDirty by rememberSaveable(record?.id) { mutableStateOf(record==null || data.containsKey("reminders")) }
    val reminders=WireJson.decodeFromString<ReminderSet>(remindersJson)
    var optionsJson by rememberSaveable(record?.id){mutableStateOf(reminderOptionsData(reminderOptions(Record(record?.id ?: "","event",record?.revision ?: 0,data)) ?: ReminderOptions()).toString())}
    val reminderOptions=SyncJson.decodeFromString<ReminderOptions>(optionsJson)
    var repeatJson by rememberSaveable(record?.id){mutableStateOf(data["recurrence"]?.toString() ?: "null")}
    val recurrence=WireJson.decodeFromString<EventRepeat?>(repeatJson)
    var category by rememberSaveable(record?.id){mutableStateOf(data.text("category","general"))}
    var allDay by rememberSaveable(record?.id) { mutableStateOf(data["all_day"] == JsonPrimitive(true)) }
    var startDate by rememberSaveable(record?.id) { mutableStateOf(data.text("start_date").ifBlank { initialStart.date.toString() }) }
    var endDate by rememberSaveable(record?.id) { mutableStateOf(if(data.text("end_date").isNotBlank()) LocalDate.parse(data.text("end_date")).minus(1, DateTimeUnit.DAY).toString() else initialEnd.date.toString()) }
    var startTime by rememberSaveable(record?.id) { mutableStateOf(initialStart.time.toString().take(5)) }
    var endTime by rememberSaveable(record?.id) { mutableStateOf(initialEnd.time.toString().take(5)) }
    var revision by rememberSaveable(record?.id) { mutableStateOf(draft?.revision ?: record?.revision ?: 0) }
    val basis = remember(record?.id) { draft?.let { Basis(it.epoch, it.generation) } ?: state.cache.snapshot!!.basis }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; val scope = rememberCoroutineScope()
    val actor = state.cache.snapshot!!.actor; val writable = actor.role != "viewer" && (record == null || actor.role in setOf("owner", "admin") || record.data.text("author_id") == actor.user_id)
    fun fields(): JsonObject {
        val start = if (allDay) 0L else scheduledInstant(startDate, startTime, zone, originalStart); val end = if (allDay || !hasEnd) 0L else scheduledInstant(endDate, endTime, zone, originalEnd)
        if (allDay) require(LocalDate.parse(endDate) >= LocalDate.parse(startDate)) { "The last day cannot be before the first day." } else if(hasEnd) require(end > start) { "Choose an end time after the start. For an overnight event, change the end date too." }
        require(title.isNotBlank()) { "Enter a title." }
        validateReminders(reminders)
        val baseFields=obj("title" to title.j(), "notes" to notes.j(), "all_day" to JsonPrimitive(allDay), "start_date" to (if (allDay) startDate else "").j(), "end_date" to (if (allDay) LocalDate.parse(endDate).plus(1, DateTimeUnit.DAY).toString() else "").j(), "starts_at" to start.j(), "ends_at" to end.j())
        val fields=if(state.cache.supportsPlannerDetails())JsonObject(baseFields+("location" to location.j()))else baseFields
        val planFields=(draft?.data?.get("meal_plan") ?: record?.data?.get("meal_plan"))?.let{JsonObject(fields+("meal_plan" to it))}?:fields
        val mealFields=if(state.cache.supportsMeals())JsonObject(planFields+("meal_kind" to mealKind.j()))else planFields
        val groceryFields=if(state.cache.supportsMealGroceries())JsonObject(mealFields+MealShopping.eventFields(mealKind,ingredients,recipe,record?.data))else mealFields
        val result=if(remindersDirty)JsonObject(groceryFields+("reminders" to reminderData(reminders))) else groceryFields
        recurrence?.let(::validateRepeat)
        val modern=if(state.cache.supportsPlannerV3())JsonObject(result+mapOf("recurrence" to repeatData(recurrence),"category" to category.j())+(if(record?.data?.text("category")?.startsWith("custom:")==true&&category!=record?.data?.text("category"))mapOf("category_override" to JsonPrimitive(true))else emptyMap())) else result
        val prepared=if(state.cache.supportsRemindersV2()) {
            val extra=prunedReminderOptions(reminderOptions,reminders);validateReminderOptions(extra)
            JsonObject(modern+("reminder_options" to reminderOptionsData(extra)))
        } else modern
        return keepCookingProgress(data,prepared,zone)
    }
    EditorDialog(onDismissRequest = close, title = { Text(if(record == null) "New calendar event" else "Calendar event") }, text = { ScrollableColumn( verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InputField(title, { title = it.take(240) }, Modifier.fillMaxWidth(), label = { Text("Title") }, enabled = writable)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){for(name in listOf("Schedule","Reminders","Details"))ChoiceChip(section==name,{section=name},{Text(name)})}
        if(section=="Schedule"){
        if(state.cache.supportsMeals())ViewChoice("Plan as",mealKind,listOf("" to "Calendar event","dinner" to "Food or occasion","prep" to "Prep session")){mealKind=it}
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(allDay, { allDay = it; }, enabled = writable); Text("All day") }
        DateField(if(allDay) "First day" else if(mealKind.isNotBlank())"Ready date"else "Starts", startDate, writable, clearable=false) { next ->
            val distance = LocalDate.parse(startDate).daysUntil(LocalDate.parse(endDate)).coerceAtLeast(0)
            startDate = next; endDate = LocalDate.parse(next).plus(distance, DateTimeUnit.DAY).toString()
        }
        if (!allDay) TimeField(if(mealKind.isNotBlank())"Ready time"else"Start time", startTime, use24Hour, writable) { next ->
            val duration = runCatching { LocalTime.parse(endTime).toSecondOfDay() - LocalTime.parse(startTime).toSecondOfDay() }.getOrDefault(3600).coerceAtLeast(60)
            startTime = next
            if (startDate == endDate) {
                val seconds = LocalTime.parse(next).toSecondOfDay() + duration
                endDate = LocalDate.parse(startDate).plus(seconds / 86400, DateTimeUnit.DAY).toString()
                endTime = LocalTime.fromSecondOfDay(seconds % 86400).toString().take(5)
            }
        }
        if(!allDay)Row(verticalAlignment=Alignment.CenterVertically) { Switch(hasEnd,{hasEnd=it},enabled=writable);Text("Set an end time",Modifier.padding(start=8.dp)) }
        if(allDay || hasEnd)DateField(if(allDay) "Last day · included" else "Ends", endDate, writable, clearable=false) { endDate = it }
        if (!allDay) {
            if(hasEnd)TimeField("End time", endTime, use24Hour, writable) { endTime = it }
            else Text("Start only · shown as a calendar marker, without reserving a block of time.",style=MaterialTheme.typography.bodySmall)
            Text("Times shown in · ${zone.id.replace('_',' ')}", style = MaterialTheme.typography.bodySmall)
        }
        if(state.cache.supportsPlannerV3())RecurrenceEditor(recurrence,LocalDate.parse(startDate),writable){repeatJson=repeatData(it).toString()}
        if(record!=null&&recurrence!=null)Text("Editing the entire series. Use Skip dates to remove individual occurrences.",style=MaterialTheme.typography.bodySmall)
        }
        if(section=="Reminders"){
            if(mealKind.isNotBlank())Text("Add a named reminder for each prep step, then choose how long before or after the meal it should fire.",style=MaterialTheme.typography.bodySmall)
            if(allDay)Text("All-day reminders use 9 AM as the start. Choose Before start or After start.",style=MaterialTheme.typography.bodySmall)
            if(writable)ReminderEditor(reminders,LocalDate.parse(startDate),model::newId,use24Hour,preview,reminderEditorSettings(model,state,reminderOptions,device=device){optionsJson=reminderOptionsData(it).toString()}.copy(flat=true)){remindersJson=reminderData(it).toString();remindersDirty=true;timingTouched=true}
            else reminders.alerts.forEach{Text(reminderTimeLabel(it,use24Hour))}
        }
        if(section=="Details"){
            if(mealKind.isNotBlank()){
                val recipes=projectRecords(state.cache).map{it.record}.filter{it.isRecipe()}
                if(state.cache.supportsMealGroceries()){
                    // Linking copies the recipe's ingredients into this meal; later recipe edits never rewrite it.
                    val options=listOf("" to "No linked recipe")+recipes.map{it.id to it.data.text("title")}+(if(recipe.isNotEmpty()&&recipes.none{it.id==recipe})listOf(recipe to "Unavailable recipe")else emptyList())
                    if(recipes.isNotEmpty()||recipe.isNotEmpty())ViewChoice("Recipe",recipe,options){id->if(writable){recipe=id;recipes.find{it.id==id}?.let{r->
                        if(title.isBlank())title=r.data.text("title")
                        MealShopping.lines(r.data.text("ingredients")).takeIf{it.isNotEmpty()}?.let{ingredients=it.take(MealShopping.MAX_INGREDIENTS).joinToString("\n")}
                        if(notes.isBlank())notes=listOf(r.data.text("body"),r.data.text("instructions")).filter{it.isNotBlank()}.joinToString("\n\n").take(16384)}}}
                    InputField(ingredients,{ingredients=it.take(17_000)},label={Text("Ingredients · one per line")},minLines=3,enabled=writable,modifier=Modifier.fillMaxWidth())
                    Text("Missing ingredients appear in Groceries for the next 7 days. Nothing is added until you tap Add.",style=MaterialTheme.typography.bodySmall)
                } else {
                    if(recipes.isNotEmpty())ViewChoice("Use recipe",recipe,listOf("" to "Choose a recipe")+recipes.map{it.id to it.data.text("title")}){id->recipe=id;recipes.find{it.id==id}?.let{r->if(title.isBlank())title=r.data.text("title");notes=listOf(r.data.text("body"),r.data.text("ingredients"),r.data.text("instructions")).filter{it.isNotBlank()}.joinToString("\n\n").take(16384)}}
                    Text("Recipe instructions are copied here. Use named reminders such as Start the rice at 30 minutes before dinner; After start can remind you to pack leftovers.",style=MaterialTheme.typography.bodySmall)
                }
            }
            if(state.cache.supportsPlannerDetails()||location.isNotBlank())InputField(location,{location=it.take(2048)},label={Text("Location")},enabled=writable&&state.cache.supportsPlannerDetails(),modifier=Modifier.fillMaxWidth())
            if(location.isNotBlank())SecondaryButton(onClick={copyLocation(location)}){Text("Copy location")}
            InputField(notes,{notes=it.take(16384)},label={Text("Notes")},minLines=3,enabled=writable,modifier=Modifier.fillMaxWidth())
            if(state.cache.supportsPlannerV3())CategoryPicker(category,writable,cache=state.cache){category=it}
        }
        if(record!=null)Text(recordHistory(state.cache,record,zone),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if (record != null && revision != record.revision) { Text("Changed on another device. Your edits are kept. Close and reopen to load the latest event, or keep your edits for a new save.", color = MaterialTheme.colorScheme.error); SecondaryButton(onClick = { revision = record.revision }) { Text("Keep my edits") } }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    } }, confirmButton = { if(writable) PrimaryButton(shape=ControlShape,onClick = { busy = true; scope.launch { try { val fields = fields(); if (record == null) model.enqueue("event.create", model.newId(), fields, null, basis) else { model.saveDraft(record.id, revision, fields, basis, "event.update"); model.submitDraft(record.id) }; model.requestSync(); close() } catch(e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; error = e.message } finally { busy = false } } }, enabled = !busy) { Text("Save event") } }, dismissButton = { Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { if(record!=null&&writable)SecondaryButton(onClick={try{clone=fields()}catch(e:Exception){error=e.message}}){Text("Clone")} ; if(writable && record != null) SecondaryButton(dangerous=true,onClick = { confirmDelete=true }) { Text("Delete") }; SecondaryButton(onClick = close) { Text("Close") } } })
    clone?.let{payload->CloneEventDialog(model,payload,basis,zone,{clone=null},{clone=null;close()},use24Hour=use24Hour)}
    if(confirmDelete && record!=null) EditorDialog(onDismissRequest={confirmDelete=false},title={Text("Delete this event?")},text={Text("${record.data.text("title")} will be removed from the shared calendar when this device syncs.")},confirmButton={PrimaryButton(shape=ControlShape,onClick={model.enqueueAsync("event.delete",record.id,obj(),record.revision,basis);confirmDelete=false;close()}){Text("Delete event")}},dismissButton={SecondaryButton(onClick={confirmDelete=false}){Text("Keep event")}})
}

@Composable internal fun TimeField(label: String, value: String, use24Hour: Boolean, enabled: Boolean = true, changed: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(8.dp), verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label, style=MaterialTheme.typography.labelMedium); Text(friendlyTime(LocalTime.parse(value), use24Hour), style=MaterialTheme.typography.bodyLarge) }
        SecondaryButton(onClick={show=true}, enabled=enabled) { Text("Choose time") }
    }
    if(show) {
        val local=LocalTime.parse(value)
        val picker=rememberTimePickerState(local.hour,local.minute,is24Hour=use24Hour)
        var keyboard by remember { mutableStateOf(false) }
        EditorDialog(onDismissRequest={show=false}, title={Text(label)}, text={Column(horizontalAlignment=Alignment.CenterHorizontally) {
            if(keyboard) TimeInput(picker,modifier=Modifier.testTag("time-input")) else TimePicker(picker,modifier=Modifier.testTag("clock-picker"))
            SecondaryButton(onClick={keyboard=!keyboard}) { Text(if(keyboard) "Use clock" else "Type a time") }
        }}, confirmButton={PrimaryButton(shape=ControlShape,onClick={changed(LocalTime(picker.hour,picker.minute).toString().take(5));show=false}){Text("Set time")}}, dismissButton={SecondaryButton(onClick={show=false}){Text("Cancel")}})
    }
}
