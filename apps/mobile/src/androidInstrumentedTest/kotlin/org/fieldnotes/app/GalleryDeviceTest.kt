package org.fieldnotes.app

import android.graphics.Bitmap
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inspector.WindowInspector
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.window.DialogWindowProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import android.view.WindowManager
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.json.jsonObject
import org.fieldnotes.domain.*
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Documentation capture only, using an isolated AVD and explicit UI fixtures.
 * This class is in the test APK. It never changes production screenshot policy. */
class GalleryDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun dismissEmulatorSystemDialog() {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return
        val titles = root.findAccessibilityNodeInfosByText("isn't responding")
        if (titles.isEmpty()) return
        // Unaccelerated AOSP can time out System UI/Quickstep during rendering.
        // Close only those fixture-system dialogs, never an application ANR.
        check(titles.all { it.text.toString().let { s -> s.contains("System UI") || s.contains("Quickstep") } }) {
            "Unexpected application ANR; capture aborted."
        }
        val close = root.findAccessibilityNodeInfosByText("Close app").firstOrNull()
            ?: error("Emulator system dialog could not be dismissed.")
        check(close.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        compose.waitUntil(30_000) {
            instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText("isn't responding").isNullOrEmpty()
        }
    }
    private fun focus() { compose.onNodeWithContentDescription("Browse workspace").performClick();compose.onNodeWithTag("drawer-focus").performScrollTo().performClick() }
    private fun text(value: String): SemanticsNodeInteraction {
        dismissEmulatorSystemDialog()
        return compose.onNodeWithText(value, useUnmergedTree = true)
    }
    private fun field(value: String): SemanticsNodeInteraction {
        dismissEmulatorSystemDialog()
        return compose.onNode(hasSetTextAction() and hasText(value))
    }
    private fun search(): SemanticsNodeInteraction {
        dismissEmulatorSystemDialog()
        return compose.onNode(hasSetTextAction())
    }
    private fun scrollTo(value: String): SemanticsNodeInteraction {
        dismissEmulatorSystemDialog()
        return compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(value))
    }
    private fun awaitText(value: String) = compose.waitUntil(90_000) {
        compose.onAllNodesWithText(value, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }
    private fun requireVisibleApp() {
        // Accessibility roots can be absent while Compose testing owns the
        // hierarchy. Check the focused system window, including dialog windows.
        var focus = ""
        compose.waitUntil(30_000) {
            dismissEmulatorSystemDialog()
            focus = android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("dumpsys window")
            ).use { it.bufferedReader().readText() }.lineSequence()
                .firstOrNull { it.contains("mCurrentFocus=") }.orEmpty()
            focus.contains("org.fieldnotes.app/")
        }
        check(focus.contains("org.fieldnotes.app/")) { "Planner capture requires the visible app: $focus" }
    }

    @Test fun captureSyntheticHouseholdWalkthrough() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Use the dedicated documentation fixture.", args.getString("fieldNotesGallery") == "synthetic-only")
        val app = instrumentation.targetContext.applicationContext as FieldNotesApplication
        runBlocking { app.initialized.await() }
        val original = app.model
        val fixtureFile = File(app.filesDir, "gallery-fixture.json")
        check(fixtureFile.length() in 1..8*1024*1024)
        val fixture = WireJson.parseToJsonElement(fixtureFile.readText()).jsonObject
        val seed = WireJson.decodeFromJsonElement<Snapshot>(fixture.getValue("snapshot"))
        val transport = GalleryTransport(seed, original.state.value.cache.keys!!, fixture.getValue("stale_error").jsonObject,WireJson.decodeFromJsonElement<List<HouseholdPerson>>(fixture.getValue("people")),fixture.getValue("apk_update").jsonObject)
        val model = Workspace(transport, app.vault, { UUID.randomUUID().toString() }, app.scope)
        runBlocking { model.initialize();model.preferences(model.state.value.cache.preferences.copy(backgroundSync=false,reminders=false,liveUpdates=false)) }
        model.state.value.cache.snapshot?.let { transport.snapshot = it }
        app.model = model
        val output = File(app.filesDir, "gallery").apply { mkdirs() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                // The user requested screenshots. Only this test instance, containing
                // synthetic demo content, permits screen capture; the shipped app does not.
                it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            fun shot(name: String) {
                dismissEmulatorSystemDialog()
                requireVisibleApp()
                compose.waitForIdle()
                instrumentation.waitForIdleSync()
                // Copy the actual focused window, including Compose dialogs.
                // Copying only the Activity would show the background behind
                // an open dialog instead of the controls being documented.
                Thread.sleep(1500)
                requireVisibleApp()
                val copied=CountDownLatch(1)
                var result=-1
                lateinit var image:Bitmap
                scenario.onActivity { activity ->
                    fun dialogWindow(view:View):Window? {
                        if(view is DialogWindowProvider)return view.window
                        if(view is ViewGroup)for(i in 0 until view.childCount)dialogWindow(view.getChildAt(i))?.let{return it}
                        return null
                    }
                    val focused=WindowInspector.getGlobalWindowViews().singleOrNull{it.hasWindowFocus()}
                        ?:error("No unique focused application window for $name")
                    val window=dialogWindow(focused)?:activity.window.also{
                        check(focused===it.decorView){"Unknown focused application window for $name"}
                    }
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    val view=window.decorView
                    image=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
                    PixelCopy.request(window,image,{status->result=status;copied.countDown()},Handler(Looper.getMainLooper()))
                }
                check(copied.await(30,TimeUnit.SECONDS)&&result==PixelCopy.SUCCESS){"The focused app window could not be captured: $result"}
                File(output, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle()
                println("Captured android/$name")
            }
            fun widgetPreview() {
                scenario.onActivity { activity -> activity.setContent { androidx.compose.material3.MaterialTheme { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xff171b1b)).padding(start=24.dp,end=24.dp,top=56.dp,bottom=24.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp)) {
                    androidx.compose.material3.Text("Home widget · titles hidden", color=androidx.compose.ui.graphics.Color.White)
                    androidx.compose.ui.viewinterop.AndroidView(factory = { context -> PlannerWidget.views(context, model.state.value.cache.copy(preferences=Preferences(widgetTitles=false)), true).apply(context, android.widget.FrameLayout(context)) }, modifier=androidx.compose.ui.Modifier.fillMaxWidth().height(250.dp))
                    androidx.compose.material3.Text("Home widget · titles enabled", color=androidx.compose.ui.graphics.Color.White)
                    androidx.compose.ui.viewinterop.AndroidView(factory = { context -> PlannerWidget.views(context, model.state.value.cache.copy(preferences=Preferences(widgetTitles=true)), true).apply(context, android.widget.FrameLayout(context)) }, modifier=androidx.compose.ui.Modifier.fillMaxWidth().height(280.dp))
                } } } }
                shot("11-widget")
            }
            try {
                val config = WireJson.parseToJsonElement(Base64.decode(checkNotNull(args.getString("fieldNotesConfig")), Base64.NO_WRAP).decodeToString()).jsonObject
                fun widgetSettings() {
                    compose.onNodeWithContentDescription("Workspace menu").performClick(); text("Settings & widgets").performClick(); awaitText("Settings")
                    fun section(name:String){compose.onNodeWithTag("settings-categories").performScrollToNode(hasTestTag("settings-$name"));compose.onNodeWithTag("settings-$name").performClick();compose.onNodeWithTag("settings-section").assertIsDisplayed()}
                    fun categories(){text("‹ Settings").performClick();compose.onNodeWithTag("settings-categories").assertIsDisplayed()}
                    section("connection"); text("Background battery settings").performScrollTo(); shot("24-background-settings"); categories()
                    section("notifications"); text("Detailed reminder notifications").performScrollTo(); shot("45-independent-visibility"); categories()
                    section("reminders"); text("Alerts in other GrapheneOS profiles").performScrollTo().performClick(); shot("25-profile-help"); compose.onNode(hasText("Close") and hasAnyAncestor(hasAnyDescendant(hasText("GrapheneOS profile alerts"))),useUnmergedTree=true).performClick(); categories()
                    section("widgets"); text("Show schedules in home-screen widgets").performScrollTo()
                    shot("09-settings-widgets"); text("Close").assertIsDisplayed().performClick(); compose.waitUntil(30_000){compose.onAllNodesWithTag("settings-section").fetchSemanticsNodes().isEmpty()}
                }
                fun updatePreview(){
                    for(ready in listOf(false,true)){
                        scenario.onActivity { activity->activity.setContent { org.fieldnotes.ui.FieldNotesTheme {
                            androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) {
                                Column(androidx.compose.ui.Modifier.padding(28.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
                                    androidx.compose.material3.Text("Settings",style=androidx.compose.material3.MaterialTheme.typography.headlineMedium)
                                    org.fieldnotes.ui.AppUpdatesCard(org.fieldnotes.ui.DeviceActions(update=AppUpdateUi(installed="0.5.0",offered="0.6.0",available=true,ready=ready,message=if(ready)"Verified update 0.6.0. Android will ask before installing; your keys and edits are preserved." else "Update 0.6.0 is available from your paired server. Pairing and queued edits stay in place.")))
                                }
                            }
                        } } }
                        text(if(ready)"Install update" else "Download update").assertIsDisplayed()
                        shot(if(ready)"28-update-ready" else "27-update-available")
                    }
                }
                fun libraryWalkthrough() {
                    compose.onNodeWithContentDescription("Browse workspace").performClick(); compose.onNodeWithTag("drawer-lists").performScrollTo().performClick(); awaitText("Groceries"); shot("16-collections")
                    // Names can equal preset labels. Select the clickable card;
                    // the price checkbox is distinct from the rolling switch.
                    compose.onNode(hasClickAction() and hasText("Groceries")).performClick()
                    compose.onNodeWithTag("checklist-items").performScrollToIndex(1)
                    text("List options").performScrollTo().performClick()
                    text("List settings").performScrollTo().performClick()
                    text("Online shopping").performScrollTo().performClick()
                    field("List name").performScrollTo().performTextReplacement("Home purchases")
                    compose.onNode(isToggleable() and hasAnySibling(hasText("Include a price field")) and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role,androidx.compose.ui.semantics.Role.Checkbox)).performScrollTo().performClick()
                    shot("34-list-fields"); text("Cancel").performClick(); shot("35-grocery-list")
                    compose.onNodeWithContentDescription("Add").performClick(); awaitText("New item"); shot("36-list-item"); text("Close").performClick()
                    compose.onNodeWithContentDescription("Browse workspace").performClick()
                    if(compose.onAllNodesWithTag("drawer-assignments").fetchSemanticsNodes().isEmpty())compose.onNodeWithTag("group-task views").performScrollTo().performClick()
                    compose.onNodeWithTag("drawer-assignments").performScrollTo().performClick(); awaitText("Find assigned work"); shot("18-assignments")
                    compose.onNodeWithContentDescription("Browse workspace").performClick(); compose.onNodeWithTag("drawer-my-tasks").performScrollTo().performClick(); shot("19-my-tasks")
                    compose.onNodeWithContentDescription("Browse workspace").performClick(); compose.onNodeWithTag("drawer-unassigned").performScrollTo().performClick(); shot("20-unassigned")
                    compose.onNodeWithContentDescription("Add").performClick(); awaitText("Task title · dates optional"); shot("21-new-task"); text("Cancel").performClick()
                    focus(); updatePreview(); widgetPreview()
                }
                if(args.getString("galleryMode")=="library") {
                    transport.snapshot=seed
                    runBlocking { model.pair(config.toString());model.login("owner","household-test-password-only");model.sync() }
                    awaitText("Calendar"); libraryWalkthrough(); return
                }
                if (args.getString("galleryMode") == "widget-preview") { runBlocking { model.pair(config.toString());model.login("owner","household-test-password-only");model.sync() }; widgetPreview(); return }
                if (args.getString("galleryMode") == "details") { runBlocking { model.pair(config.toString());model.login("owner","household-test-password-only");model.sync() }; awaitText("Calendar"); focus(); compose.onNodeWithTag("nav-calendar").assertExists(); widgetSettings(); widgetPreview(); return }
                if (args.getString("galleryMode") == "light") { focus(); runBlocking { model.sync() }; shot("10-focus-paper"); return }
                if(args.getString("galleryMode")!="workspace") {
                awaitText("Enroll this phone"); shot("01-enroll")
                runBlocking { model.beginEnrollment(Invitation(1,"https://192.168.1.10:9443/api/enrollment",config.text("ca_pem"),"a".repeat(64),"owner","owner",kotlinx.datetime.Clock.System.now().epochSeconds+600), "My GrapheneOS phone"); model.advanceEnrollment() }
                awaitText("1234 ABCD"); shot("02-phone-confirmation")
                val pairingKeys=model.state.value.cache.keys;val pairingNonce=model.state.value.cache.enrollment!!.claimSecret
                text("Pause pairing").performScrollTo().performClick()
                awaitText("Pairing paused on this phone. Saved credentials are kept; the server invitation can still expire.");shot("26-pairing-paused")
                check(model.state.value.cache.preferences.connectionPaused)
                text("Retry saved pairing").performScrollTo().performClick();awaitText("Ask your administrator to enter this phone's code.")
                check(model.state.value.cache.keys==pairingKeys && model.state.value.cache.enrollment!!.claimSecret==pairingNonce)
                runBlocking { model.cancelEnrollment() }
                }
                runBlocking { model.pair(config.toString()); model.login("owner", "household-test-password-only"); model.sync() }
                val image = seed.records.single { it.kind == "image" }
                val imageScope = MessageDigest.getInstance("SHA-256").digest("${config.text("server_key")}:${seed.actor.user_id}".toByteArray()).joinToString("") { "%02x".format(it) }
                runBlocking { app.vault.saveImage(imageScope, image.id, Base64.decode(fixture.text("image"), Base64.NO_WRAP)) }
                focus(); shot("03-focus")
                compose.onNodeWithTag("nav-tasks").performClick(); shot("04-tasks")
                compose.onNodeWithTag("nav-calendar").performClick(); shot("05-calendar")
                compose.onNodeWithTag("calendar-new-event").performClick(); awaitText("New calendar event"); shot("06-new-event"); text("Close").performClick()
                compose.onNodeWithTag("nav-tasks").performClick(); search().performTextInput("shelves"); search().performImeAction()
                scrollTo("Plan the kitchen shelves")
                compose.onNode(hasClickAction() and hasText("Plan the kitchen shelves")).performClick(); awaitText("Task details"); shot("07-task-planning")
                scrollTo("Post comment"); shot("08-comments-attachments")
                compose.onNodeWithContentDescription("Back").performClick(); widgetSettings()
                compose.onNodeWithContentDescription("Browse workspace").performClick(); shot("12-workspace-navigation")
                compose.onNodeWithTag("drawer-notes").performScrollTo().performClick(); awaitText("Household reference"); shot("13-notes")
                text("Household reference").performClick(); awaitText("Shared note"); shot("14-shared-note"); compose.onNodeWithContentDescription("Back").performClick()
                compose.onNodeWithContentDescription("Browse workspace").performClick(); compose.onNodeWithTag("group-task views").performScrollTo().performClick();compose.onNodeWithTag("drawer-inbox").performScrollTo().performClick(); awaitText("Check parcel delivery"); shot("15-inbox")
                libraryWalkthrough()
            } finally {
                scenario.onActivity {
                    it.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    it.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                app.model = original
            }
        }
    }
}

/** Only in the instrumentation APK. Stable rendering data is intentionally
 * separate from the real JNI/WireGuard integration tests. */
private class GalleryTransport(var snapshot: Snapshot, private val deviceKeys: JsonObject, private val stale: JsonObject,private val people:List<HouseholdPerson>,private val apkUpdate:JsonObject) : Transport {
    private var connected = true
    override suspend fun keys() = deviceKeys
    override suspend fun configure(configuration: JsonObject) { connected = true }
    override suspend fun stop() { connected = false }
    override suspend fun bootstrap(url: String, ca: String, path: String, body: JsonObject): Reply = when(path) {
        "/claim" -> Reply(200, """{"id":"11111111-1111-1111-1111-111111111111","state":"pending_approval","verification":"1234ABCD"}""")
        "/status" -> Reply(200, """{"id":"11111111-1111-1111-1111-111111111111","state":"pending_approval","verification":"1234ABCD","user":"owner","role":"owner"}""")
        else -> Reply(200, "{}")
    }
    override suspend fun exchange(path: String, token: String?, body: JsonObject?, serverKey: String?): Reply {
        check(connected) { "The private connection is unavailable. Your changes stay on this phone." }
        return when (path) {
            "/api/login" -> Reply(200, obj("token" to "documentation-only".j(), "actor" to WireJson.encodeToJsonElement(snapshot.actor)).toString())
            "/api/head" -> Reply(200,obj("epoch" to snapshot.epoch.j(),"generation" to snapshot.generation.j(),"sequence" to snapshot.sequence.j(),"compatibility" to obj("server_version" to "0.6.0".j(),"protocol_min" to 1.j(),"protocol_max" to 1.j(),"minimum_client_code" to 10.j(),"recommended_client_code" to 12.j(),"features" to JsonArray(listOf(REMINDER_OPTIONS_FEATURE.j(),PLANNER_FEATURE.j())))).toString())
            "/api/people" -> Reply(200,obj("people" to WireJson.encodeToJsonElement(people)).toString())
            "/api/snapshot" -> Reply(200, WireJson.encodeToJsonElement(snapshot).toString())
            "/api/device/update" -> Reply(200,apkUpdate.toString())
            "/api/commands" -> {
                val command = WireJson.decodeFromJsonElement<Command>(checkNotNull(body))
                if (command.expected_revision == 0L) Reply(409, stale.toString())
                else {
                    check(command.action == "task.create") { "Unsupported documentation action." }
                    val data = JsonObject(mapOf("notes" to "".j(), "quadrant" to "do".j(), "due" to "".j(), "status" to "todo".j(), "claimant" to JsonNull) + command.data)
                    val record = Record(command.target, "task", 1, data)
                    snapshot = snapshot.copy(sequence = snapshot.sequence + 1, records = snapshot.records + record)
                    Reply(200, obj("record" to WireJson.encodeToJsonElement(record)).toString())
                }
            }
            else -> error("Unsupported documentation request: $path")
        }
    }
}
