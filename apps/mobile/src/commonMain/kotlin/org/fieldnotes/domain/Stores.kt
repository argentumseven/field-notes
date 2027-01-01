package org.fieldnotes.domain

import kotlinx.serialization.json.*

const val STORES_FEATURE="household-stores-v1"
/** Older servers keep whatever an item says; only newer ones hold the list. */
fun Cache.supportsStores()=compatibility?.let {!it.blocked&&STORES_FEATURE in it.features}==true
/** Without it a server keeps one store per item. */
const val ITEM_STORES_FEATURE="item-stores-v1"
fun Cache.supportsItemStores()=compatibility?.let {!it.blocked&&ITEM_STORES_FEATURE in it.features}==true
const val MAX_STORE_NAME=80
const val MAX_ITEM_STORES=20

/** Every store an item can be bought at. `store` repeats the first one, which is
 * all an older app or server knows. */
fun itemStores(data:JsonObject):List<String> =
    ((data["stores"] as? JsonArray)?.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}?.ifEmpty{null} ?: listOf(data.text("store"))).filter{it.isNotBlank()}
fun withItemStores(data:JsonObject,names:List<String>,several:Boolean=true):JsonObject =
    JsonObject(data+("store" to names.firstOrNull().orEmpty().j())+(if(several)mapOf("stores" to JsonArray(names.map{it.j()})) else emptyMap()))

fun tidyStoreName(name:String)=name.split(Regex("[\\s\\p{Cc}]+")).filter{it.isNotEmpty()}.joinToString(" ")
/** Same rule as the server: case, spacing and punctuation never make a
 * different store. */
fun storeKey(name:String):String {
    val tidy=tidyStoreName(name).lowercase()
    return tidy.filter(Char::isLetterOrDigit).ifEmpty{tidy}
}
fun findStore(stores:List<HouseholdStore>,name:String):HouseholdStore? {
    val wanted=storeKey(name);if(wanted.isEmpty())return null
    return stores.firstOrNull{storeKey(it.name)==wanted} ?: stores.firstOrNull{s->s.aliases.any{storeKey(it)==wanted}}
}
/** The likely intended store behind a misspelling, or null when a guess would
 * be as wrong as the typing: short names, and numbered branches like "Aldi 2". */
fun similarStore(stores:List<HouseholdStore>,name:String):HouseholdStore? {
    val typed=storeKey(name)
    if(typed.length<4||typed.any(Char::isDigit)||findStore(stores,name)!=null)return null
    return stores.mapNotNull {store->
        val other=storeKey(store.name)
        val allowed=if(minOf(typed.length,other.length)>=7)2 else 1
        if(other.length<4||other.any(Char::isDigit)||typed.length-other.length !in -allowed..allowed)null
        else slips(typed,other).takeIf{it<=allowed}?.let{store to it}
    }.minByOrNull{it.second}?.first
}
/** Letters that differ, counting two swapped neighbours as one slip. */
private fun slips(a:String,b:String):Int {
    val rows=Array(a.length+1){i->IntArray(b.length+1){j->if(i==0)j else i}}
    for(i in 1..a.length)for(j in 1..b.length) {
        rows[i][j]=minOf(rows[i-1][j]+1,rows[i][j-1]+1,rows[i-1][j-1]+if(a[i-1]==b[j-1])0 else 1)
        if(i>1&&j>1&&a[i-1]==b[j-2]&&a[i-2]==b[j-1])rows[i][j]=minOf(rows[i][j],rows[i-2][j-2]+1)
    }
    return rows[a.length][b.length]
}

/** One store edit applied to a list, the way the server will apply it. Edits it
 * would refuse change nothing here; the server's answer explains them. */
fun applyStoreCommand(stores:List<HouseholdStore>,command:Command):List<HouseholdStore> {
    val before=stores.firstOrNull{it.id==command.target}
    fun names(first:List<String>,current:String)=first.filter{storeKey(it)!=storeKey(current)}.distinctBy(::storeKey)
    return when(command.action) {
        "store.create"->tidyStoreName(command.data.text("name")).let{name->if(name.isEmpty()||before!=null||findStore(stores,name)!=null)stores else stores+HouseholdStore(command.target,name)}
        "store.rename"->tidyStoreName(command.data.text("name")).let{name->if(before==null||name.isEmpty()||findStore(stores,name).let{it!=null&&it.id!=before.id})stores
            else stores.map{if(it.id==before.id)it.copy(name=name,aliases=names(it.aliases+it.name,name))else it}}
        "store.merge"->{val into=command.data.text("into");if(before==null||into==before.id||stores.none{it.id==into})stores
            else stores.filter{it.id!=before.id}.map{if(it.id==into)it.copy(aliases=names(it.aliases+before.name+before.aliases,it.name))else it}}
        "store.delete"->stores.filter{it.id!=command.target}
        else->stores
    }
}
/** The item without [store] when it is one of its stores, otherwise null. */
fun withoutStore(record:Record,store:HouseholdStore):Record? {
    if(record.kind!="task")return null
    val names=itemStores(record.data);val left=names.filter{findStore(listOf(store),it)==null}
    return if(left.size==names.size)null else record.copy(data=withItemStores(record.data,left))
}
/** The household list including edits still queued on this phone. Names that so
 * far exist only on items, queued offline or kept by an older server, are listed
 * with an empty id: they can be picked, and the server defines them on sync. */
fun householdStores(cache:Cache,rows:List<VisibleRecord> = projectRecords(cache)):List<HouseholdStore> {
    val defined=cache.outbox.fold(cache.snapshot?.stores.orEmpty()){list,item->applyStoreCommand(list,item.command)}
    val names=StoreNames(defined)
    val loose=rows.filter{it.record.kind=="task"}.flatMap{itemStores(it.record.data)}.map(::tidyStoreName)
        .filter{it.isNotEmpty()&&!names.knows(it)}.groupBy(::storeKey).values
        .map{same->val counts=same.groupingBy{it}.eachCount();HouseholdStore("",counts.keys.maxWith(compareBy({counts.getValue(it)},{name->if(name.any(Char::isUpperCase))1 else 0})))}
    return (defined+loose).sortedBy{it.name.lowercase()}
}
/** Finds the current name for whatever an item says, without searching the
 * list again for every row. */
class StoreNames(stores:List<HouseholdStore>) {
    private val byKey=buildMap {
        for(store in stores)for(alias in store.aliases)getOrPut(storeKey(alias)){store.name}
        for(store in stores)put(storeKey(store.name),store.name)
    }
    fun knows(name:String)=storeKey(name) in byKey
    fun shown(name:String)=byKey[storeKey(name)] ?: tidyStoreName(name)
    /** Two names on one item can since have become the same store. */
    fun of(record:Record)=itemStores(record.data).map(::shown).distinct()
}
