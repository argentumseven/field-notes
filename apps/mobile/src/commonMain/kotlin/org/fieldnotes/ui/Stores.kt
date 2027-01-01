@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package org.fieldnotes.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.fieldnotes.domain.*

/** One tap per store, on one line that scrolls sideways. Counts are what is
 * still unchecked there. "*" is every store and "" is items without one. */
@Composable internal fun StoreFilter(items:List<Pair<List<String>,Boolean>>,selected:String,choose:(String)->Unit) {
    // An item sold at several stores counts at each, and once in the total.
    val shops=items.flatMap{(names,done)->names.ifEmpty{listOf("")}.map{it to done}}
    val open=shops.filterNot{it.second}.groupingBy{it.first}.eachCount()
    val names=(shops.map{it.first}+listOfNotNull(selected.takeUnless{it=="*"})).filter{it.isNotEmpty()}.distinct().sortedBy{it.lowercase()}
    if(names.isEmpty())return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("store-filter"),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        @Composable fun chip(value:String,label:String,count:Int)=ChoiceChip(selected==value,{choose(value)},{
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(label,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=200.dp))
                if(count>0)Text(count.toString(),Modifier.semantics{contentDescription="$count unchecked"},style=MaterialTheme.typography.labelMedium,color=if(selected==value)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },Modifier.testTag("store-filter-"+value))
        chip("*","All stores",items.count{!it.second})
        for(name in names)chip(name,name,open[name] ?: 0)
        if(shops.any{it.first.isEmpty()}||selected.isEmpty())chip("","No store",open[""] ?: 0)
    }
}

/** Tap every store that sells the item. Typing is only for a shop nobody has
 * added yet. A server without the feature keeps one store per item. */
@Composable internal fun StoreField(stores:List<HouseholdStore>,values:List<String>,enabled:Boolean,several:Boolean,changed:(List<String>)->Unit) {
    var adding by rememberSaveable{mutableStateOf(false)}
    val known=StoreNames(stores);val chosen=values.map(known::shown).filter{it.isNotEmpty()}.distinct()
    val names=(stores.map{it.name}+chosen).distinct().sortedBy{it.lowercase()}
    fun add(name:String)=changed(if(several)(chosen+name).distinct().take(MAX_ITEM_STORES) else listOf(name))
    Column(Modifier.fillMaxWidth().testTag("item-stores"),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(if(several)"Stores" else "Store",style=MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
            for(name in names) {
                val on=name in chosen
                ChoiceChip(on,{if(on)changed(chosen-name) else add(name)},{Text(if(on)"✓ $name" else name,maxLines=1,overflow=TextOverflow.Ellipsis)},Modifier.testTag("item-store-$name"),enabled=enabled)
            }
            if(enabled)QuietButton(onClick={adding=true}){Text("Add a store…")}
        }
        Text(if(several)"Choose every store that sells it, or none." else "Update the server to choose more than one store.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if(adding)StoreNameDialog("Add a store","Add store",stores,"",{"Use ${it.name}"},{adding=false},{add(it.name);adding=false},{add(it);adding=false})
}

/** One labelled detail on a list row, so nothing relies on order or color.
 * Several values, or [chips], are shown separately instead of run together. */
@Composable internal fun RowFact(label:String,values:List<String>,chips:Boolean=false) {
    FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(3.dp),itemVerticalAlignment=Alignment.CenterVertically) {
        Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        for(value in values) {
            if(chips)Surface(color=controlTone(),shape=MaterialTheme.shapes.extraSmall){Text(value,Modifier.padding(horizontal=7.dp,vertical=2.dp),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)}
            else Text(value,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurface,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
    }
}

/** Names a store. A name that already exists is reused and a likely misspelling
 * is pointed out before it becomes a second store. */
@Composable private fun StoreNameDialog(title:String,confirm:String,others:List<HouseholdStore>,initial:String,instead:(HouseholdStore)->String,close:()->Unit,use:(HouseholdStore)->Unit,save:(String)->Unit) {
    var name by rememberSaveable{mutableStateOf(initial)}
    val tidy=tidyStoreName(name);val same=findStore(others,name);val match=same ?: similarStore(others,name)
    val ready=tidy.isNotEmpty()&&same==null&&tidy!=initial
    val focus=remember{FocusRequester()}
    EditorDialog(onDismissRequest=close,title={Text(title)},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        InputField(name,{name=it.take(MAX_STORE_NAME)},label={Text("Store name")},singleLine=true,modifier=Modifier.fillMaxWidth().focusRequester(focus),
            keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Words,imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={if(ready)save(tidy)}))
        LaunchedEffect(Unit){focus.requestFocus()}
        if(match!=null) {
            Text(if(same!=null)"${match.name} is already in the list." else "Did you mean ${match.name}?",style=MaterialTheme.typography.bodyMedium)
            SecondaryButton(onClick={use(match)}){Text(instead(match))}
        }
    }},confirmButton={PrimaryButton(enabled=ready,onClick={save(tidy)}){Text(confirm)}},dismissButton={SecondaryButton(onClick=close){Text("Cancel")}})
}

/** The household list: add, rename and delete. Edits queue offline. */
@Composable internal fun StoresDialog(model:Workspace,state:WorkspaceState,close:()->Unit) {
    val stores=householdStores(state.cache);val names=StoreNames(stores)
    val used=projectRecords(state.cache).filter{it.record.kind=="task"}.flatMap{names.of(it.record)}.groupingBy{it}.eachCount()
    val supported=state.cache.supportsStores();val writable=supported&&state.cache.snapshot!!.actor.role!="viewer"
    val scope=rememberCoroutineScope();var error by remember{mutableStateOf<String?>(null)}
    var adding by rememberSaveable{mutableStateOf(false)};var renaming by rememberSaveable{mutableStateOf("")};var deleting by rememberSaveable{mutableStateOf("")}
    val basis=remember{state.cache.snapshot!!.basis}
    fun send(action:String,store:HouseholdStore?,vararg data:Pair<String,kotlinx.serialization.json.JsonElement>) {
        error=null;scope.launch {try {model.enqueue("store.$action",store?.id ?: model.newId(),obj(*data),store?.revision,basis);model.requestSync()}
            catch(e:Exception){if(e is CancellationException)throw e;error=e.message ?: "The store could not be saved."}}
    }
    fun items(count:Int)=if(count==1)"1 item" else "$count items"
    EditorDialog(onDismissRequest=close,title={Text("Stores")},text={ScrollableColumn(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(if(supported)"Shared by the whole household. Items pick from this list." else "Update the server to rename or delete stores. The stores on your items are kept.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let{ErrorText(it)}
        if(stores.isEmpty())Text("No stores yet. Add the ones you shop at.",Modifier.padding(vertical=12.dp),style=MaterialTheme.typography.bodyMedium)
        for(store in stores)Panel(Modifier.fillMaxWidth()) {Row(Modifier.padding(start=16.dp,end=4.dp,top=4.dp,bottom=4.dp).heightIn(min=ControlHeight),verticalAlignment=Alignment.CenterVertically) {
            val count=used[store.name] ?: 0
            Column(Modifier.weight(1f)) {
                Text(store.name,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text((if(count==0)"Not used" else items(count))+if(store.id.isEmpty()&&supported)" · Waiting to sync" else "",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(writable&&store.id.isNotEmpty()) {
                IconControl({renaming=store.id},quiet=true){Icon(FieldIcons.Pencil,"Rename "+store.name)}
                IconControl({if(count==0)send("delete",store) else deleting=store.id},quiet=true){Icon(Icons.Outlined.Delete,"Delete "+store.name,tint=MaterialTheme.colorScheme.error)}
            }
        } }
    }},confirmButton={if(writable)PrimaryButton(onClick={adding=true}){Text("Add store")}},dismissButton={SecondaryButton(onClick=close){Text("Close")}})
    if(adding)StoreNameDialog("Add a store","Add store",stores,"",{"Keep ${it.name}"},{adding=false},{adding=false},{adding=false;send("create",null,"name" to it.j())})
    stores.firstOrNull{it.id==renaming&&it.id.isNotEmpty()}?.let{store->
        val others=stores.filter{it.id!=store.id&&it.id.isNotEmpty()}
        StoreNameDialog("Rename ${store.name}","Save name",others,store.name,{"Combine with ${it.name}"},{renaming=""},{renaming="";send("merge",store,"into" to it.id.j())},{renaming="";send("rename",store,"name" to it.j())})
    }
    stores.firstOrNull{it.id==deleting&&it.id.isNotEmpty()}?.let{store->
        val count=used[store.name] ?: 0
        EditorDialog(onDismissRequest={deleting=""},title={Text("Delete ${store.name}?")},text={Text((if(count==1)"1 item stays" else "$count items stay")+" on your lists without this store.")},
            confirmButton={PrimaryButton(colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error,contentColor=MaterialTheme.colorScheme.onError),onClick={deleting="";send("delete",store)}){Text("Delete store")}},dismissButton={SecondaryButton(onClick={deleting=""}){Text("Keep it")}})
    }
}

/** A queued or refused store edit in words, for the review sheet. */
internal fun storeChange(command:Command,stores:List<HouseholdStore>):String? {
    fun name(id:String)=stores.firstOrNull{it.id==id}?.name ?: "a store"
    return when(command.action) {
        "store.create"->"Add ${command.data.text("name")} to the stores"
        "store.rename"->"Rename ${name(command.target)} to ${command.data.text("name")}"
        "store.merge"->"Combine ${name(command.target)} with ${name(command.data.text("into"))}"
        "store.delete"->"Delete ${name(command.target)} from the stores"
        else->null
    }
}
