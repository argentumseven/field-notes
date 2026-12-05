package org.fieldnotes.domain

import kotlinx.datetime.*
import kotlinx.serialization.json.*

/** Passive meal → grocery suggestions, mirroring apps/admin/meals.js. Derived
 * on the phone from the cached snapshot; nothing is written until a person taps
 * Add, and the matched grocery item is always shown so a wrong guess is visible. */
object MealShopping {
    const val HORIZON_DAYS=7
    const val BOUGHT_SECONDS=4*86_400L
    const val HAVE_SECONDS=7*86_400L
    const val MAX_INGREDIENTS=80
    const val MAX_INGREDIENT_BYTES=200

    private val units=("cup cups c tbsp tbs tbsps tablespoon tablespoons tsp tsps teaspoon teaspoons "+
        "g gram grams kg kilogram kilograms mg ml millilitre millilitres milliliter milliliters "+
        "l litre litres liter liters dl cl oz ounce ounces lb lbs pound pounds "+
        "tin tins can cans clove cloves bunch bunches pinch pinches handful handfuls "+
        "pack packs packet packets jar jars slice slices piece pieces stick sticks "+
        "sprig sprigs head heads bag bags bottle bottles box boxes dash dashes "+
        "fillet fillets sheet sheets knob knobs").split(" ").toSet()
    private val sizes=setOf("large","medium","small","big","heaped","level")
    private val number=Regex("^(?:\\d+(?:[.,]\\d+)?(?:/\\d+)?|[¼½¾⅓⅔⅛⅜⅝⅞]|\\d+[¼½¾⅓⅔⅛⅜⅝⅞]|\\d+(?:[.,]\\d+)?[-–]\\d+(?:[.,]\\d+)?|a|an|one|two|three|four|five|six|x\\d+|\\d+x)$",RegexOption.IGNORE_CASE)
    private val joined=Regex("^(\\d+(?:[.,]\\d+)?)(g|kg|mg|ml|l|dl|cl|oz|lb|lbs|tsp|tbsp|cups?)$",RegexOption.IGNORE_CASE)
    private val bullet=Regex("^\\s*(?:[-*•·▪◦]+|\\d+[.)]|\\[[ xX]?])\\s*")
    private val space=Regex("\\s+")
    private val paren=Regex("\\([^)]*\\)")
    private val punctuation=Regex("[^\\p{L}\\p{N}\\s]")

    data class Parsed(val line:String,val name:String,val quantity:String,val key:String)
    data class Entry(val parsed:Parsed,val status:String,val match:Record?,val reopen:Record?)
    data class MealRef(val id:String,val title:String,val day:LocalDate,val at:Long)
    data class Suggestion(val key:String,val name:String,val quantities:List<String>,val meals:List<MealRef>,val status:String,val match:Record?,val reopen:Record?)
    data class Occurrence(val record:Record,val data:JsonObject,val day:LocalDate,val at:Long,val source:String,val entries:List<Entry>)
    data class Summary(val lists:List<Record>,val meals:List<Occurrence>,val items:List<Suggestion>) {
        val needed get()=items.filter{it.status=="needed"}
        fun count(status:String)=items.count{it.status==status}
    }

    fun label(status:String)=when(status){"needed"->"To buy";"listed"->"On list";"bought"->"Bought";"have"->"Have it";else->status}

    fun clean(line:String)=line.replace(bullet,"").replace(space," ").trim()
    /** Free-form recipe text → one ingredient per line. Short headings such as
     * "For the sauce:" are skipped. */
    fun lines(text:String)=text.split('\n').map{clean(it.trimEnd('\r'))}.filter{it.isNotEmpty()&&!(it.endsWith(":")&&it.length<=40)}

    private fun singular(word:String):String = when {
        word.length<=3->word
        word.endsWith("ies")->word.dropLast(3)+"y"
        listOf("oes","ches","shes","sses","xes","zes").any(word::endsWith)->word.dropLast(2)
        listOf("ss","us","is").any(word::endsWith)->word
        word.endsWith("s")->word.dropLast(1)
        else->word
    }
    fun keyOf(name:String)=name.lowercase().replace(paren," ").replace(punctuation," ").split(space).filter{it.isNotEmpty()}.joinToString(" "){singular(it)}

    fun parse(raw:String):Parsed {
        val text=clean(raw)
        val base=text.replace(paren," ").substringBefore(",").replace(space," ").trim()
        val tokens=base.split(" ").filter{it.isNotEmpty()}.toMutableList()
        val amount=mutableListOf<String>()
        var unitCount=0
        if(tokens.size>1&&tokens[0].lowercase() in setOf("a","an")&&tokens[1].lowercase() !in units){tokens.removeAt(0);amount+="1"}
        while(tokens.size>1) {
            val bare=tokens[0].removeSuffix(".").lowercase()
            when {
                unitCount==0&&number.matches(bare)->amount+=tokens.removeAt(0)
                unitCount==0&&joined.matches(bare)->{amount+=tokens.removeAt(0);unitCount++}
                unitCount<2&&amount.isNotEmpty()&&bare in units->{amount+=tokens.removeAt(0);unitCount++}
                amount.isNotEmpty()&&bare=="of"->tokens.removeAt(0)
                bare in sizes->amount+=tokens.removeAt(0)
                else->break
            }
        }
        val name=(tokens.joinToString(" ").trim().ifEmpty{base.ifEmpty{text}}).replaceFirstChar{it.uppercaseChar()}
        return Parsed(text,name,amount.joinToString(" "),keyOf(name))
    }

    /** Equal keys, or every word of the shorter name is in the longer one:
     * "onion" matches "Red onions"; "salt" does not match "Salted butter". */
    fun matches(a:String,b:String):Boolean {
        if(a.isEmpty()||b.isEmpty())return false
        if(a==b)return true
        val x=a.split(" ").filter{it.isNotEmpty()}.toSet();val y=b.split(" ").filter{it.isNotEmpty()}.toSet()
        val (small,large)=if(x.size<=y.size)x to y else y to x
        return small.isNotEmpty()&&large.containsAll(small)
    }

    /** The meal's own copy wins; otherwise the linked recipe's current list. */
    fun ingredientsFor(meal:Record,byId:(String)->Record?):Pair<String,List<String>> {
        val own=(meal.data["meal_ingredients"] as? JsonArray)?.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}?.map(::clean).orEmpty()
        if(own.isNotEmpty())return "meal" to own
        val recipe=meal.data.text("recipe_id").takeIf{it.isNotEmpty()}?.let(byId)
        if(recipe!=null&&recipe.kind=="note")return "recipe" to lines(recipe.data.text("ingredients"))
        return "none" to emptyList()
    }

    fun groceryLists(records:List<Record>)=records.filter{it.kind=="list"&&it.data.text("template")=="groceries"}.sortedBy{it.data.text("title").lowercase()}

    private class Stock(val lists:List<Record>,val items:List<Pair<Record,String>>)
    private fun stock(records:List<Record>):Stock {
        val lists=groceryLists(records);val ids=lists.map{it.id}.toSet()
        return Stock(lists,records.filter{it.kind=="task"&&it.data.text("project_id") in ids}.map{it to keyOf(it.data.text("title"))})
    }
    private fun classify(p:Parsed,stock:Stock,have:Map<String,Long>,now:Long):Entry {
        val hits=stock.items.filter{matches(it.second,p.key)}.map{it.first}
        val open=hits.firstOrNull{it.data.text("status")!="done"}
        val bought=hits.firstOrNull{it.data.text("status")=="done"&&it.data.number("completed_at")>=now-BOUGHT_SECONDS}
        val checked=hits.firstOrNull{it.data.text("status")=="done"}
        val status=when{open!=null->"listed";bought!=null->"bought";(have[p.key]?:0)>now->"have";else->"needed"}
        return Entry(p,status,open?:bought,if(open==null&&bought==null)checked else null)
    }
    fun statuses(lines:List<String>,records:List<Record>,now:Long,have:Map<String,Long> = emptyMap()):List<Entry> {
        val s=stock(records)
        return lines.map(::parse).filter{it.key.isNotEmpty()}.map{classify(it,s,have,now)}
    }

    /** Meal occurrences from [from] for [days] days, expanded through repeats. */
    fun upcoming(records:List<Record>,from:LocalDate,zone:TimeZone,days:Int=HORIZON_DAYS):List<Triple<Record,JsonObject,LocalDate>> {
        val until=from.plus(days,DateTimeUnit.DAY)
        val start=from.atStartOfDayIn(zone).epochSeconds;val end=until.atStartOfDayIn(zone).epochSeconds
        return records.filter{it.isMeal()}.flatMap{meal->eventInstances(meal,from,until,zone).map{meal to it.data}}.filter{(_,d)->
            if(d["all_day"]==JsonPrimitive(true)){val first=LocalDate.parse(d.text("start_date"));val last=LocalDate.parse(d.text("end_date"));first<until&&last>from}
            else d.number("starts_at") in start until end
        }.map{(meal,d)->
            val day=if(d["all_day"]==JsonPrimitive(true))LocalDate.parse(d.text("start_date"))else Instant.fromEpochSeconds(d.number("starts_at")).toLocalDateTime(zone).date
            Triple(meal,d,day)
        }.sortedWith(compareBy({it.third},{it.second.number("starts_at")},{it.second.text("title")}))
    }

    fun summary(records:List<Record>,today:LocalDate,zone:TimeZone,now:Long,have:Map<String,Long>,days:Int=HORIZON_DAYS):Summary {
        val s=stock(records);val index=records.associateBy{it.id}
        val meals=mutableListOf<Occurrence>();val grouped=LinkedHashMap<String,Suggestion>()
        for((meal,d,day) in upcoming(records,today,zone,days)) {
            val (source,lines)=ingredientsFor(meal){index[it]}
            val entries=lines.map(::parse).filter{it.key.isNotEmpty()}.map{classify(it,s,have,now)}
            val at=if(d["all_day"]==JsonPrimitive(true))day.atStartOfDayIn(zone).epochSeconds else d.number("starts_at")
            val ref=MealRef(meal.id,d.text("title"),day,at)
            for(e in entries) {
                val g=grouped[e.parsed.key]?:Suggestion(e.parsed.key,e.parsed.name,emptyList(),emptyList(),e.status,e.match,e.reopen)
                grouped[e.parsed.key]=g.copy(
                    quantities=if(e.parsed.quantity.isNotEmpty()&&e.parsed.quantity !in g.quantities)g.quantities+e.parsed.quantity else g.quantities,
                    meals=if(g.meals.any{it.id==ref.id&&it.day==ref.day})g.meals else g.meals+ref)
            }
            meals+=Occurrence(meal,d,day,at,source,entries)
        }
        return Summary(s.lists,meals,grouped.values.sortedWith(compareBy({it.meals.first().at},{it.name.lowercase()})))
    }

    /** One meal's missing ingredients in the grouped shape Add uses. */
    fun suggestions(entries:List<Entry>,meal:MealRef)=entries.groupBy{it.parsed.key}.map{(key,group)->
        val e=group.first()
        Suggestion(key,e.parsed.name,group.map{it.parsed.quantity}.filter{it.isNotEmpty()}.distinct(),listOf(meal),e.status,e.match,e.reopen)
    }

    fun shortDay(day:LocalDate,today:LocalDate)=when(day) {
        today->"today"
        today.plus(1,DateTimeUnit.DAY)->"tomorrow"
        else->day.dayOfWeek.name.lowercase().replaceFirstChar{it.uppercaseChar()}.take(3)
    }
    fun reason(item:Suggestion,today:LocalDate):String {
        val names=item.meals.take(2).joinToString(", "){"${it.title} (${shortDay(it.day,today)})"}
        return "For $names"+if(item.meals.size>2)" +${item.meals.size-2} more" else ""
    }
    /** The grocery item Add creates: plain name, merged quantity and a note
     * naming the meal, limited to the fields the list shows. */
    fun itemData(item:Suggestion,list:Record,today:LocalDate):JsonObject {
        val fields=(list.data["fields"] as? JsonArray)?.mapNotNull{(it as? JsonPrimitive)?.contentOrNull}?.toSet()?:setOf("quantity","store","notes")
        val data=linkedMapOf<String,JsonElement>("title" to item.name.take(240).j())
        if("quantity" in fields&&item.quantities.isNotEmpty())data["quantity"]=item.quantities.joinToString(" + ").take(80).j()
        if("notes" in fields)data["notes"]=reason(item,today).j()
        data["project_id"]=list.id.j()
        return JsonObject(data)
    }

    /** Editor text → the list the server accepts, or a person-readable error. */
    fun editorIngredients(text:String):List<String> {
        val result=lines(text)
        require(result.size<=MAX_INGREDIENTS){"List up to $MAX_INGREDIENTS ingredients for one meal."}
        result.firstOrNull{it.encodeToByteArray().size>MAX_INGREDIENT_BYTES}?.let{throw IllegalArgumentException("Shorten this ingredient to $MAX_INGREDIENT_BYTES characters: ${it.take(40)}…")}
        return result
    }
    /** Fields for event.create/update. Clearing sends [] / "" so the server
     * removes them; a regular event never carries them. */
    fun eventFields(mealKind:String,text:String,recipeId:String,previous:JsonObject?):Map<String,JsonElement> {
        val had=previous!=null&&(((previous["meal_ingredients"] as? JsonArray)?.isNotEmpty()==true)||previous.text("recipe_id").isNotEmpty())
        if(mealKind.isEmpty())return if(had)mapOf("meal_ingredients" to JsonArray(emptyList()),"recipe_id" to "".j()) else emptyMap()
        val list=editorIngredients(text)
        val out=linkedMapOf<String,JsonElement>()
        if(list.isNotEmpty()||had)out["meal_ingredients"]=JsonArray(list.map{it.j()})
        if(recipeId.isNotEmpty()||had)out["recipe_id"]=recipeId.j()
        return out
    }

    fun withHave(have:Map<String,Long>,key:String,on:Boolean,now:Long)=have.filterValues{it>now}.let{if(on)it+(key to now+HAVE_SECONDS) else it-key}
}

fun Cache.supportsMealGroceries()=compatibility?.features?.contains("meal-groceries-v1")==true

/** Servers before meal-groceries-v1 reject the new fields; keep such commands
 * queued (never dropped) until the paired server advertises support. */
fun Command.needsMealGroceries()=data.containsKey("meal_ingredients")||data.containsKey("recipe_id")
