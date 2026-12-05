package org.fieldnotes.domain

import kotlin.test.*
import kotlinx.datetime.*
import kotlinx.serialization.json.*

/** Same golden cases as tests/meal-shopping.test.mjs so web and phone agree. */
class MealShoppingTest {
    private val zone=TimeZone.UTC
    private val today=LocalDate.parse("2026-12-07")
    private fun noon(day:String)=LocalDateTime.parse(day+"T12:00").toInstant(zone).epochSeconds
    private val now=noon("2026-12-07")

    @Test fun ingredientLinesParseLikeTheWebClient() {
        val cases=listOf(
            listOf("2 cloves garlic, minced","Garlic","2 cloves","garlic"),
            listOf("200g spaghetti","Spaghetti","200g","spaghetti"),
            listOf("1 1/2 cups chicken stock","Chicken stock","1 1/2 cups","chicken stock"),
            listOf("½ tsp salt","Salt","½ tsp","salt"),
            listOf("3 large onions","Onions","3 large","onion"),
            listOf("a pinch of salt","Salt","a pinch","salt"),
            listOf("a lime","Lime","1","lime"),
            listOf("- 400 g tin chopped tomatoes","Chopped tomatoes","400 g tin","chopped tomato"),
            listOf("1 bunch coriander (cilantro)","Coriander","1 bunch","coriander"),
            listOf("2-3 potatoes","Potatoes","2-3","potato"),
            listOf("Eggs","Eggs","","egg"),
            listOf("Corn tortillas","Corn tortillas","","corn tortilla"))
        for((line,name,quantity,key) in cases) {
            val p=MealShopping.parse(line)
            assertEquals(listOf(name,quantity,key),listOf(p.name,p.quantity,p.key),line)
        }
        assertEquals(listOf("2 eggs","flour","milk"),MealShopping.lines("For the sauce:\n- 2 eggs\n1. flour\n\n• milk"))
    }

    @Test fun matchingAcceptsPluralAndSubsetNamesOnly() {
        fun m(a:String,b:String)=MealShopping.matches(MealShopping.keyOf(a),MealShopping.keyOf(b))
        assertTrue(m("Red onions","onion"));assertTrue(m("Oats and coffee","Oats"));assertTrue(m("Berries","berry"))
        assertFalse(m("Salted butter","salt"));assertFalse(m("Lemons","Limes"));assertFalse(m("","Limes"))
    }

    private fun workspace():List<Record> {
        fun event(id:String,data:JsonObject)=Record(id,"event",1,data)
        return listOf(
            Record("r1","note",1,obj("title" to "Fish tacos".j(),"note_type" to "recipe".j(),"ingredients" to "White fish\n8 corn tortillas\n2 limes".j())),
            Record("g1","list",1,obj("title" to "Groceries".j(),"template" to "groceries".j())),
            Record("l2","list",1,obj("title" to "Hardware".j(),"template" to "general".j())),
            Record("t1","task",1,obj("title" to "Limes".j(),"project_id" to "g1".j(),"status" to "active".j())),
            Record("t2","task",1,obj("title" to "Onions".j(),"project_id" to "g1".j(),"status" to "done".j(),"completed_at" to (now-86_400).j())),
            Record("t3","task",1,obj("title" to "Tortillas".j(),"project_id" to "g1".j(),"status" to "done".j(),"completed_at" to (now-20*86_400).j())),
            Record("t4","task",1,obj("title" to "White fish".j(),"project_id" to "l2".j(),"status" to "active".j())),
            event("e1",obj("title" to "Fish tacos".j(),"meal_kind" to "dinner".j(),"recipe_id" to "r1".j(),"starts_at" to (noon("2026-12-08")+6*3600).j())),
            event("e2",obj("title" to "Soup".j(),"meal_kind" to "dinner".j(),"meal_ingredients" to JsonArray(listOf("1 onion".j(),"2 limes".j(),"Stock".j())),"starts_at" to noon("2026-12-09").j())),
            event("e3",obj("title" to "Later".j(),"meal_kind" to "dinner".j(),"meal_ingredients" to JsonArray(listOf("Saffron".j())),"starts_at" to noon("2026-12-20").j())),
            event("e4",obj("title" to "Before".j(),"meal_kind" to "dinner".j(),"meal_ingredients" to JsonArray(listOf("Truffle".j())),"starts_at" to noon("2026-12-01").j())),
            event("e5",obj("title" to "Dentist".j(),"meal_kind" to "".j(),"meal_ingredients" to JsonArray(listOf("Floss".j())),"starts_at" to noon("2026-12-08").j())))
    }

    @Test fun summaryGroupsUpcomingIngredientsAndReportsStatus() {
        val s=MealShopping.summary(workspace(),today,zone,now,emptyMap())
        assertEquals(mapOf("white fish" to "needed","corn tortilla" to "needed","lime" to "listed","onion" to "bought","stock" to "needed"),s.items.associate{it.key to it.status})
        assertEquals(listOf(3,1,1,0),listOf("needed","listed","bought","have").map(s::count))
        val limes=s.items.first{it.key=="lime"}
        assertEquals(listOf("Fish tacos","Soup"),limes.meals.map{it.title});assertEquals(listOf("2"),limes.quantities)
        assertEquals("t3",s.items.first{it.key=="corn tortilla"}.reopen?.id)
        assertEquals(2,s.meals.size)
        val text=s.items.joinToString{it.name}
        for(absent in listOf("Saffron","Floss","Truffle"))assertFalse(text.contains(absent),absent)
    }

    @Test fun haveItIsLocalAndExpiresAfterAWeek() {
        val records=workspace()
        val have=MealShopping.withHave(emptyMap(),"stock",true,now)
        assertEquals("have",MealShopping.summary(records,today,zone,now,have).items.first{it.key=="stock"}.status)
        assertEquals("needed",MealShopping.summary(records,today,zone,now+8*86_400,have).items.firstOrNull{it.key=="stock"}?.status?:"needed")
        assertEquals(emptyMap(),MealShopping.withHave(have,"stock",false,now))
    }

    @Test fun ownCopyWinsOverRecipeAndMissingRecipeIsEmpty() {
        val records=workspace().associateBy{it.id}
        val meal=Record("m","event",1,obj("meal_kind" to "dinner".j(),"recipe_id" to "r1".j(),"meal_ingredients" to JsonArray(listOf("Prawns".j()))))
        assertEquals("meal" to listOf("Prawns"),MealShopping.ingredientsFor(meal){records[it]})
        assertEquals("recipe",MealShopping.ingredientsFor(meal.copy(data=JsonObject(meal.data-"meal_ingredients"))){records[it]}.first)
        assertEquals("none" to emptyList<String>(),MealShopping.ingredientsFor(Record("m","event",1,obj("meal_kind" to "dinner".j(),"recipe_id" to "gone".j()))){records[it]})
    }

    @Test fun addedItemsCarryNameQuantityAndReason() {
        val item=MealShopping.Suggestion("lime","Limes",listOf("2","1"),listOf(MealShopping.MealRef("a","Fish tacos",today,0),MealShopping.MealRef("b","Soup",today.plus(1,DateTimeUnit.DAY),0)),"needed",null,null)
        val list=Record("g1","list",1,obj("title" to "Groceries".j(),"template" to "groceries".j()))
        assertEquals(obj("title" to "Limes".j(),"quantity" to "2 + 1".j(),"notes" to "For Fish tacos (today), Soup (tomorrow)".j(),"project_id" to "g1".j()),MealShopping.itemData(item,list,today))
        val bare=Record("g2","list",1,obj("title" to "Quick".j(),"template" to "groceries".j(),"fields" to JsonArray(listOf("store".j()))))
        assertEquals(obj("title" to "Limes".j(),"project_id" to "g2".j()),MealShopping.itemData(item,bare,today))
    }

    @Test fun editorFieldsValidateAndClearWhenAMealBecomesAnEvent() {
        assertEquals(mapOf("meal_ingredients" to JsonArray(listOf("Limes".j(),"Rice".j())),"recipe_id" to "r1".j()),MealShopping.eventFields("dinner","- Limes\n\nRice","r1",null))
        assertEquals(emptyMap(),MealShopping.eventFields("dinner","","",null))
        val previous=obj("meal_ingredients" to JsonArray(listOf("Limes".j())),"recipe_id" to "r1".j())
        assertEquals(mapOf("meal_ingredients" to JsonArray(emptyList()),"recipe_id" to "".j()),MealShopping.eventFields("",  "Limes","r1",previous))
        assertFailsWith<IllegalArgumentException>{MealShopping.eventFields("dinner",(1..81).joinToString("\n"){"Item $it"},"",null)}
        assertFailsWith<IllegalArgumentException>{MealShopping.eventFields("dinner","x".repeat(201),"",null)}
    }

    @Test fun oldServersKeepMealIngredientEditsQueued() {
        val command=Command("op","epoch",1,"event.update","e1",1,obj("meal_ingredients" to JsonArray(listOf("Limes".j()))))
        assertTrue(command.needsMealGroceries())
        assertFalse(command.copy(data=obj("title" to "Soup".j())).needsMealGroceries())
    }
}
