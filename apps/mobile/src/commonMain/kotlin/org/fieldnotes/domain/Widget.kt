package org.fieldnotes.domain

fun widgetMayShowTitles(cache: Cache, deviceUnlocked: Boolean, authenticated: Boolean = true): Boolean = authenticated && (deviceUnlocked||cache.preferences.widgetOnLockScreen) && cache.preferences.widgetTitles && cache.token != null && cache.snapshot != null

fun backgroundUpdateMode(preferences:Preferences)=when { preferences.liveUpdates->"live";preferences.backgroundSync->"periodic";else->"manual" }
fun widgetNeedsBackgroundSync(state:WorkspaceState,now:Long)=state.ready&&!state.needsLogin&&!state.connectionPaused&&state.cache.token!=null&&backgroundUpdateMode(state.cache.preferences)!="manual"&&(state.cache.lastSyncedAt==0L||now-state.cache.lastSyncedAt>=300)
fun Preferences.withBackgroundUpdateMode(mode:String):Preferences=when(mode) {
    "live"->copy(liveUpdates=true,backgroundSync=true)
    "periodic"->copy(liveUpdates=false,backgroundSync=true)
    "manual"->copy(liveUpdates=false,backgroundSync=false)
    else->error("Choose a background update mode.")
}
fun widgetSyncLabel(state:WorkspaceState,now:Long):String {
    val cache=state.cache
    if(cache.recoveryPending!=null||cache.recoveryNotice.isNotBlank())return "Recovery needs review · open app"
    if(state.connectionPaused)return "Paused · open app"
    if(state.syncing)return "Syncing…"
    val age=(now-cache.lastSyncedAt).coerceAtLeast(0)
    val stamp=when {cache.lastSyncedAt==0L->"Not synced yet";age<60->"Updated just now";age<3600->"Updated ${age/60}m ago";age<86400->"Updated ${age/3600}h ago";else->"Updated ${age/86400}d ago"}
    val mode=when(backgroundUpdateMode(cache.preferences)){"live"->"auto";"periodic"->"periodic";else->"manual"}
    return when {cache.outbox.isNotEmpty()->"Sync ${cache.outbox.size} queued · $stamp";!state.online->"Retry sync · offline · $stamp";else->"Sync now · $stamp · $mode"}
}

/** Non-sensitive status of the most recent widget refresh request. It holds
 * timestamps and an outcome code only, never titles, tokens or server text. */
data class WidgetRefreshStatus(val requestedAt:Long=0,val finishedAt:Long=0,val outcome:String="")
const val WIDGET_REFRESH_RUNNING_SECONDS=60L
const val WIDGET_REFRESH_RESULT_SECONDS=120L
fun WidgetRefreshStatus.running(now:Long)=requestedAt>0&&finishedAt<requestedAt&&now-requestedAt in 0..WIDGET_REFRESH_RUNNING_SECONDS

/** The tapped footer must visibly react: Syncing… first, then the actual result. */
fun widgetSyncLabel(state:WorkspaceState,now:Long,refresh:WidgetRefreshStatus):String {
    val cache=state.cache
    if(cache.recoveryPending!=null||cache.recoveryNotice.isNotBlank())return "Recovery needs review · open app"
    if(state.connectionPaused)return "Paused · open app"
    if(state.syncing||refresh.running(now))return "Syncing with home…"
    val recent=refresh.finishedAt>=refresh.requestedAt&&refresh.finishedAt>0&&now-refresh.finishedAt in 0..WIDGET_REFRESH_RESULT_SECONDS
    if(recent) {
        val age=(now-cache.lastSyncedAt).coerceAtLeast(0)
        val saved=when {cache.lastSyncedAt==0L->"no saved copy yet";age<60->"saved copy is current";age<3600->"showing copy from ${age/60}m ago";age<86400->"showing copy from ${age/3600}h ago";else->"showing copy from ${age/86400}d ago"}
        when(refresh.outcome) {
            "ok"->return if(cache.outbox.isEmpty())"Synced just now · tap to sync again" else "Synced · ${cache.outbox.size} still queued"
            "offline"->return "Couldn’t reach home · $saved · tap to retry"
            "busy"->return "Another sync is running · tap again shortly"
            "login"->return "Sign in to sync · open app"
            "blocked"->return "App update required · open app"
            "timeout"->return "Home took too long · $saved · tap to retry"
        }
    }
    return widgetSyncLabel(state,now)
}

/** Background polling cadence. Field Notes only pulls, so an idle, screen-off
 * phone has no reason to keep its radio and CPU awake every few seconds. */
object LivePollPlan {
    const val SCREEN_ON_ACTIVE_MILLIS=15_000L
    const val SCREEN_ON_IDLE_MILLIS=30_000L
    const val SCREEN_OFF_ACTIVE_MILLIS=60_000L
    const val SCREEN_OFF_IDLE_MILLIS=300_000L
    const val OFFLINE_FIRST_MILLIS=15_000L
    const val OFFLINE_SCREEN_ON_MAX_MILLIS=300_000L
    const val OFFLINE_SCREEN_OFF_MAX_MILLIS=900_000L
    /** [unchangedPolls] counts consecutive healthy polls without remote or local changes. */
    fun nextDelayMillis(screenOn:Boolean,online:Boolean,unchangedPolls:Int,failures:Int):Long {
        if(!online) {
            val cap=if(screenOn)OFFLINE_SCREEN_ON_MAX_MILLIS else OFFLINE_SCREEN_OFF_MAX_MILLIS
            var delay=OFFLINE_FIRST_MILLIS
            repeat(failures.coerceIn(0,10)){delay=(delay*2).coerceAtMost(cap)}
            return delay.coerceAtMost(cap)
        }
        return if(screenOn) { if(unchangedPolls<8)SCREEN_ON_ACTIVE_MILLIS else SCREEN_ON_IDLE_MILLIS }
            else { if(unchangedPolls<4)SCREEN_OFF_ACTIVE_MILLIS else SCREEN_OFF_IDLE_MILLIS }
    }
}

/** Widget work used to raise app-wide delivery notifications. Those messages are
 * now shown only on the widget itself; drop copies saved by older versions. */
val LEGACY_WIDGET_DELIVERY_MESSAGES=setOf(
    "The calendar widget could not update. Open Field Notes; cached work is kept.",
    "Calendar widget needs a refresh. Open Field Notes.",
    "Widget sync is waiting for app storage. Open Field Notes; saved work is kept.",
    "Widget sync timed out. Tap to retry; saved work and pending edits are kept.",
    "The widget refresh could not be scheduled. Open Field Notes; cached work is kept.",
)

/** Periodic mode checks once when the phone is unlocked if the saved copy is
 * older than 15 minutes. Live mode has its own screen-on check; manual stays manual. */
const val UNLOCK_CATCH_UP_SECONDS=900L
fun unlockCatchUpDue(state:WorkspaceState,now:Long,lastAttempt:Long):Boolean =
    state.ready&&!state.needsLogin&&!state.connectionPaused&&state.cache.token!=null&&
        backgroundUpdateMode(state.cache.preferences)=="periodic"&&
        now-maxOf(state.contactAt,state.cache.lastContactAt,state.cache.lastSyncedAt,lastAttempt)>=UNLOCK_CATCH_UP_SECONDS
