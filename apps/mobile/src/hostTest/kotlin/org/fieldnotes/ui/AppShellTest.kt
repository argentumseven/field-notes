@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
package org.fieldnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.datetime.*
import kotlinx.serialization.json.*
import org.fieldnotes.domain.*
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.*

/** The whole app on synthetic cached data: navigation, sign-in, confirmations
 * and the borderless controls. No server or phone is contacted. */
class AppShellTest {
    @Test fun oneSlimBarNamesThePageAndBackClosesTheDrawerThenReturnsToCalendar()=shell {app->
        onNodeWithTag("workspace-heading").assertTextEquals("Calendar")
        assertNull(app.back,"Android leaves the app from the start page")
        // The first control starts right under the bar instead of below a second heading.
        val bar=onNodeWithTag("workspace-heading").fetchSemanticsNode().boundsInRoot
        val first=onNodeWithTag("calendar-content").fetchSemanticsNode().boundsInRoot
        assertTrue(first.top-bar.top<56*DENSITY,"${first.top-bar.top}px above the calendar")
        onNodeWithContentDescription("Browse workspace").performClick()
        onNodeWithTag("drawer-tasks").assertIsDisplayed()
        runOnIdle {assertNotNull(app.back).invoke()};waitForIdle()
        onNodeWithTag("drawer-tasks").assertIsNotDisplayed()
        onNodeWithTag("workspace-heading").assertTextEquals("Calendar")
        onNodeWithTag("nav-lists").performClick()
        onNodeWithTag("workspace-heading").assertTextEquals("Lists")
        onNodeWithText("Groceries").performClick()
        onNodeWithTag("workspace-heading").assertTextEquals("Groceries")
        runOnIdle {assertNotNull(app.back).invoke()}
        onNodeWithTag("workspace-heading").assertTextEquals("Lists")
        runOnIdle {assertNotNull(app.back).invoke()}
        onNodeWithTag("workspace-heading").assertTextEquals("Calendar")
    }
    @Test fun theBarSlidesAwayWhileReadingAndReturnsOnScrollUpOrNavigation()=shell {app->
        onNodeWithTag("nav-lists").performClick();onNodeWithText("Groceries").performClick()
        onNodeWithTag("workspace-heading").assertIsDisplayed()
        onNodeWithTag("checklist-items").performTouchInput {swipeUp()};waitForIdle()
        onNodeWithTag("workspace-heading").assertIsNotDisplayed()
        onNodeWithTag("checklist-items").performTouchInput {swipeDown(startY=centerY,endY=centerY+240f)};waitForIdle()
        onNodeWithTag("workspace-heading").assertIsDisplayed()
        onNodeWithTag("checklist-items").performTouchInput {swipeUp()};waitForIdle()
        onNodeWithTag("nav-calendar").performClick();waitForIdle()
        onNodeWithTag("workspace-heading").assertIsDisplayed().assertTextEquals("Calendar")
    }
    @Test fun groceriesFilterByStoreInOneTapAndNewItemsPickFromTheList()=shell {app->
        onNodeWithTag("nav-lists").performClick();onNodeWithText("Groceries").performClick()
        onNodeWithTag("store-filter-Costco").assertIsNotSelected().performClick()
        onNodeWithTag("store-filter-Costco").assertIsSelected()
        onNodeWithText("Bread").assertIsDisplayed();onNodeWithText("Milk").assertDoesNotExist()
        // A new item starts in the store being shown.
        onNodeWithText("Add item",useUnmergedTree=true).performClick()
        onNodeWithTag("item-store-Costco").assertIsSelected()
        onNodeWithText("Add a store…").performScrollTo().performClick()
        val name=onNode(hasText("Store name") and hasSetTextAction())
        name.performTextInput("COSTCO");onNodeWithText("Costco is already in the list.").assertIsDisplayed()
        onAllNodesWithText("Add store").filterToOne(hasClickAction()).assertIsNotEnabled()
        name.performTextReplacement("Aldii");onNodeWithText("Did you mean Aldi?").assertIsDisplayed()
        onNodeWithText("Use Aldi").performClick()
        // Both stores stay chosen, and the item shows under each.
        onNodeWithTag("item-store-Aldi").assertIsSelected();onNodeWithTag("item-store-Costco").assertIsSelected()
        app.shot("item-stores")
        onNode(hasText("Item name") and hasSetTextAction()).performTextInput("Oats")
        onNodeWithText("Add item").performClick();waitForIdle()
        runOnIdle {assertEquals(listOf("Costco","Aldi"),itemStores(app.vault.value.outbox.single().command.data))}
        onNodeWithTag("store-filter-Aldi").performScrollTo().performClick()
        onNodeWithText("Oats").assertIsDisplayed();onNodeWithText("Bread").assertDoesNotExist()
        onNodeWithText("Also at").assertIsDisplayed()
        app.shot("item-stores-row")
        onNodeWithText("Clear filters").assertDoesNotExist()
        onNodeWithTag("store-filter-*").performScrollTo().performClick();onNodeWithText("Apples").assertIsDisplayed()
    }
    @Test fun everyStoreCanBeRenamedCombinedAndDeletedEvenOffline()=shell {app->
        onNodeWithTag("nav-lists").performClick();onNodeWithText("Edit stores").performClick()
        onNodeWithText("Not used").assertIsDisplayed()
        onNodeWithContentDescription("Rename Costco").performClick()
        val name=onNode(hasText("Store name") and hasSetTextAction())
        name.performTextReplacement("aldi");onNodeWithText("Aldi is already in the list.").assertIsDisplayed()
        onNodeWithText("Combine with Aldi").performClick();waitForIdle()
        onNodeWithContentDescription("Rename Costco").assertDoesNotExist();onNodeWithText("4 items").assertIsDisplayed()
        // A store with items can always go; the items stay.
        onNodeWithContentDescription("Delete Corner shop").performClick()
        onNodeWithText("8 items stay on your lists without this store.").assertIsDisplayed()
        onNodeWithText("Delete store").performClick();waitForIdle()
        onNodeWithContentDescription("Delete Corner shop").assertDoesNotExist()
        runOnIdle {assertEquals(listOf("store.merge" to "s1","store.delete" to "s2"),app.vault.value.outbox.map{it.command.action to it.command.target})}
        onNodeWithText("Close").performClick();onNodeWithText("Groceries").performClick()
        onNodeWithTag("store-filter-Corner shop").assertDoesNotExist()
        onNodeWithTag("store-filter-").performClick();onNodeWithText("Apples").assertIsDisplayed()
        onNodeWithTag("store-filter-Aldi").performClick();onNodeWithText("Bread").assertIsDisplayed()
    }
    @Test fun aGroceryListWithoutStoresOffersThemOnce()=shell(demo().let{c->val s=c.snapshot!!
        c.copy(snapshot=s.copy(records=s.records.map{if(it.id=="groceries")it.copy(data=JsonObject(it.data+("fields" to JsonArray(listOf("quantity".j(),"notes".j())))))else it}))}) {app->
        onNodeWithTag("nav-lists").performClick();onNodeWithText("Groceries").performClick()
        onNodeWithTag("store-filter").assertDoesNotExist()
        onNodeWithText("Use stores on this list").performClick();waitForIdle()
        onNodeWithTag("store-filter-Costco").assertIsDisplayed();onNodeWithText("Use stores on this list").assertDoesNotExist()
        runOnIdle {assertEquals("""{"fields":["quantity","store","notes"]}""",app.vault.value.outbox.single().command.data.toString())}
    }
    @Test fun signOutAsksFirstAndKeepsTheSessionWhenDeclined()=shell {app->
        onNodeWithContentDescription("Workspace menu").performClick()
        onNodeWithText("Sync now").assertIsDisplayed()
        onNodeWithText("Sign out").performScrollTo().performClick()
        onNodeWithText("Sign out of Field Notes?").assertIsDisplayed()
        onNodeWithText("Stay signed in").performClick()
        onNodeWithText("Sign out of Field Notes?").assertDoesNotExist()
        runOnIdle {assertEquals("token",app.vault.value.token);assertTrue(app.requests.none{it.endsWith("/logout")})}
        onNodeWithContentDescription("Workspace menu").performClick()
        onNodeWithText("Sign out").performScrollTo().performClick()
        onAllNodesWithText("Sign out").filterToOne(hasClickAction()).performClick()
        waitUntil {app.requests.any{it.endsWith("/logout")}}
    }
    @Test fun signInSubmitsFromTheKeyboardAndConcealsARevealedPassword()=shell(demo().copy(token=null)) {app->
        onNodeWithText("Review retained changes").assertDoesNotExist()
        onNodeWithText("User name").assertTextContains("Sophia")
        val secret=onNode(hasText("Password") and hasSetTextAction())
        secret.performTextInput("correct horse")
        onNodeWithContentDescription("Show entry").performClick()
        onNodeWithText("correct horse").assertExists()
        secret.performImeAction()
        waitUntil {app.requests.any{it.endsWith("/login")}}
        onNodeWithText("correct horse").assertDoesNotExist()
        onNodeWithContentDescription("Show entry").assertExists()
    }
    @Test fun retainedChangesReadAsWordsAndADraftIsNotDiscardedByOneTap()=shell(demo().copy(drafts=mapOf("t1" to Draft("t1",EPOCH,1,1,
        obj("title" to "Order seedlings".j(),"priority" to 2.j(),"pinned" to JsonPrimitive(true),"project_id" to "p1".j()))))) {app->
        onNodeWithContentDescription("Workspace menu").performClick()
        onNodeWithText("Retained changes (1)").performClick()
        onNodeWithText("Title: Order seedlings\nPriority: High\nPinned: Yes").assertIsDisplayed()
        onNodeWithText("Discard local draft").performClick()
        runOnIdle {assertEquals(setOf("t1"),app.vault.value.drafts.keys)}
        onNodeWithText("Keep it").performClick()
        runOnIdle {assertEquals(setOf("t1"),app.vault.value.drafts.keys)}
        onNodeWithText("Discard local draft").performClick();onNodeWithText("Discard").performClick();waitForIdle()
        runOnIdle {assertTrue(app.vault.value.drafts.isEmpty())}
        onNodeWithText("Nothing is waiting.",substring=true).assertIsDisplayed()
    }
    @Test fun anUnsavedTaskKeepsSaveInReach()=shell {app->
        onNodeWithTag("nav-tasks").performClick()
        onNodeWithText("Overdue · ",substring=true,useUnmergedTree=true).assertIsDisplayed()
        onNodeWithText("Test the household backup").performClick()
        onNodeWithText("Save").assertDoesNotExist()
        onNodeWithText("Task title").performTextReplacement("Test the backup")
        onNodeWithText("Draft kept on this phone").assertIsDisplayed();app.shot("task-unsaved")
        onNodeWithText("Save").performClick();waitForIdle()
        runOnIdle {assertEquals("Test the backup",app.vault.value.outbox.single().command.data.text("title"))}
        onNodeWithText("Draft kept on this phone").assertDoesNotExist()
    }
    /** A frame shows up as an edge pixel that differs from the fill behind it. */
    @Test fun buttonsChipsAndCardsHaveNoFrame() {for(theme in listOf("dark","light"))runSkikoComposeUiTest(size=Size(400f,900f)) {
        setContent {FieldNotesTheme(theme) {Column(Modifier.background(MaterialTheme.colorScheme.background).padding(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            val wide=Modifier.width(200.dp)
            SecondaryButton({},wide.testTag("secondary")){Text("·")}
            SecondaryButton({},wide.testTag("danger"),dangerous=true){Text("·")}
            SecondaryButton({},wide.testTag("disabled"),enabled=false){Text("·")}
            IconControl({},Modifier.testTag("icon")){Icon(FieldIcons.Check,null,Modifier.size(4.dp))}
            IconControl({},Modifier.testTag("quiet"),quiet=true){Icon(FieldIcons.Check,null,Modifier.size(4.dp))}
            ChoiceChip(false,{},{Text("·")},wide.testTag("chip"))
            ChoiceChip(true,{},{Text("·")},wide.testTag("chosen"))
            Panel(wide.height(40.dp).testTag("panel")){}
        }}}
        for(tag in listOf("secondary","danger","disabled","icon","quiet","chip","chosen","panel")) {
            val pixels=onNodeWithTag(tag).captureToImage().toPixelMap();val row=pixels.height/2
            // Chips keep a few transparent pixels above and below for the touch target only.
            assertEquals(pixels[6,row],pixels[0,row],"$theme $tag left edge")
            assertEquals(pixels[6,row],pixels[pixels.width-1,row],"$theme $tag right edge")
        }
    }}
    @Test fun gallery() {
        if(System.getenv("FIELD_NOTES_UI_CAPTURE")!="synthetic-only")return
        for(theme in listOf("dark","light")) {
            shell(demo(theme)) {app->
                app.shot("$theme-calendar")
                onNodeWithContentDescription("Browse workspace").performClick();waitForIdle();app.shot("$theme-drawer")
                for(page in listOf("Meals","Tasks","Focus","Lists","Projects","Notes","History","Assignments")) {
                    if(page=="Assignments")onNodeWithTag("group-task views").performScrollTo().performClick()
                    onNodeWithTag("drawer-"+page.lowercase()).performScrollTo().performClick();waitForIdle();app.shot("$theme-${page.lowercase()}")
                    onNodeWithContentDescription("Browse workspace").performClick();waitForIdle()
                }
                onNodeWithTag("drawer-lists").performScrollTo().performClick();onNodeWithText("Groceries").performClick();waitForIdle();app.shot("$theme-checklist")
                onNodeWithText("Milk").performClick();waitForIdle();app.shot("$theme-item-dialog");onNodeWithText("Close").performClick()
                onNodeWithText("Edit stores").performClick();waitForIdle();app.shot("$theme-stores");onNodeWithText("Close").performClick()
                onNodeWithTag("store-filter-Costco").performClick();waitForIdle();app.shot("$theme-checklist-store")
                onNodeWithTag("nav-tasks").performClick();onNodeWithText("Test the household backup").performClick();waitForIdle();app.shot("$theme-task")
                runOnIdle {app.back!!.invoke()}
                onNodeWithContentDescription("Workspace menu").performClick();waitForIdle();app.shot("$theme-menu")
                onNodeWithText("Settings & widgets").performClick();waitForIdle();app.shot("$theme-settings")
            }
            shell(demo(theme).copy(token=null)){app->app.shot("$theme-login")}
            shell(Cache(keys=obj("public_key" to "c3ludGhldGljLXB1YmxpYy1rZXktZm9yLXRlc3Rz".j()),preferences=Preferences(theme=theme))){app->app.shot("$theme-enroll")}
        }
    }

    private class Shell(private val ui:SkikoComposeUiTest,cache:Cache) {
        var back:(()->Unit)?=null
        val requests=mutableListOf<String>()
        val vault=Saved(cache)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        private var sequence=0
        val model=Workspace(object:Transport {
            override suspend fun keys()=error("Existing identity must be retained")
            override suspend fun configure(configuration:JsonObject){}
            override suspend fun stop(){}
            override suspend fun exchange(path:String,token:String?,body:JsonObject?,serverKey:String?):Reply {requests+=path;error("Offline test")}
        },object:Vault {
            override suspend fun load()=vault.value
            override suspend fun save(cache:Cache){vault.value=WireJson.decodeFromString(WireJson.encodeToString(Cache.serializer(),cache))}
            override suspend fun clearImages(){}
        },{"operation-${sequence++}"},scope).also{runBlocking{it.initialize()}}
        fun shot(name:String) {
            if(System.getenv("FIELD_NOTES_UI_CAPTURE")!="synthetic-only")return
            ui.waitForIdle()
            val file=File("build/ui-captures/shell-$name.png");file.parentFile.mkdirs()
            file.writeBytes(checkNotNull(Image.makeFromBitmap(ui.captureToImage().asSkiaBitmap()).encodeToData()).bytes)
        }
    }
    private class Saved(var value:Cache)
    private fun shell(cache:Cache=demo(),block:SkikoComposeUiTest.(Shell)->Unit)=runSkikoComposeUiTest(size=Size(412*DENSITY,915*DENSITY),density=Density(DENSITY)) {
        val shell=Shell(this,cache)
        try {
            setContent {App(shell)};waitForIdle();block(shell)
        }finally{shell.scope.cancel()}
    }
    @Composable private fun App(shell:Shell)=FieldNotesApp(shell.model,{},{},{},{shell.back=it},{})

    private companion object {
        const val DENSITY=2f
        const val EPOCH="epoch"
        fun demo(theme:String="dark"):Cache {
            val zone=TimeZone.currentSystemDefault();val now=Clock.System.now();val today=now.toLocalDateTime(zone).date
            fun day(offset:Int)=today.plus(offset,DateTimeUnit.DAY).toString()
            fun at(hour:Int)=today.atTime(hour,0).toInstant(zone).epochSeconds
            val audit=obj("created_by_name" to "Sophia".j(),"last_activity_by_name" to "Alex".j(),"created_at" to (now.epochSeconds-7200).j(),"last_activity_at" to (now.epochSeconds-600).j())
            fun row(id:String,kind:String,vararg data:Pair<String,JsonElement>)=Record(id,kind,1,JsonObject(audit+obj(*data)))
            val yes=JsonPrimitive(true)
            val records=listOf(
                row("p1","project","title" to "Home & garden".j(),"notes" to "Repairs and plants for the season.".j(),"status" to "active".j(),"category" to "household".j()),
                row("groceries","list","title" to "Groceries".j(),"template" to "groceries".j(),"notes" to "Shared shopping, without a project or deadline.".j(),"perpetual" to yes),
                row("routines","list","title" to "Household routines".j(),"template" to "general".j()),
                row("t1","task","title" to "Test the household backup".j(),"status" to "todo".j(),"priority" to 1.j(),"project_id" to "p1".j(),"due" to day(-2).j(),"estimate_minutes" to 15.j(),"pinned" to yes,"assignee" to "owner".j()),
                row("t2","task","title" to "Plan the kitchen shelves".j(),"status" to "todo".j(),"priority" to 2.j(),"project_id" to "p1".j(),"planned_for" to day(0).j(),"estimate_minutes" to 30.j(),"assignee" to "alex".j()),
                row("t3","task","title" to "Check parcel delivery".j(),"status" to "todo".j(),"priority" to 3.j()),
                row("n1","note","title" to "Household reference".j(),"body" to "Air filter: 20 × 25 × 1 · Paint finish: warm white, matte".j(),"pinned" to yes),
                row("e1","event","title" to "Household check-in".j(),"starts_at" to at(9).j(),"ends_at" to at(10).j()),
                row("e2","event","title" to "Lentil soup".j(),"meal_kind" to "dinner".j(),"starts_at" to at(18).j(),"ends_at" to at(19).j()),
            )+listOf("Bread","Milk","Apples","Tomatoes","Rice","Olive oil","Yoghurt","Coffee","Onions","Pasta","Eggs","Butter").mapIndexed{i,name->
                row("g$i","task","title" to name.j(),"project_id" to "groceries".j(),"status" to "todo".j(),"store" to (if(i%3==0)"Costco" else "Corner shop").j(),"quantity" to "${i%4+1}".j())}
            return Cache(keys=obj("private_key" to "synthetic".j()),config=obj("server_key" to "synthetic".j()),token="token",
                snapshot=Snapshot(1,EPOCH,1,1,records,Actor("owner","Sophia","owner","session"),stores=listOf(HouseholdStore("s1","Costco",revision=3),HouseholdStore("s2","Corner shop",revision=1),HouseholdStore("s3","Aldi",revision=1))),
                people=listOf(HouseholdPerson("owner","Sophia",true),HouseholdPerson("alex","Alex",true)),
                preferences=Preferences(theme=theme,visibilityChoiceSeen=true,calendarMeals=true),
                compatibility=ServerCompatibility(version="fixture",minimumClient=1,recommendedClient=1,features=setOf(STORES_FEATURE,ITEM_STORES_FEATURE,"household-planner-v3","project-workspaces-v1","history-v1","item-context-v1","planner-details-v1","meal-planning-v1","meal-groceries-v1")))
        }
    }
}
