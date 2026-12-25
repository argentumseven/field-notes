package org.fieldnotes.domain

import kotlinx.datetime.TimeZone

fun widgetMayShowTitles(cache: Cache, deviceUnlocked: Boolean, authenticated: Boolean = true): Boolean = authenticated && (deviceUnlocked||cache.preferences.widgetOnLockScreen) && cache.preferences.widgetTitles && cache.token != null && cache.snapshot != null

fun backgroundUpdateMode(preferences:Preferences)=when { preferences.liveUpdates->"live";preferences.backgroundSync->"periodic";else->"manual" }
fun widgetNeedsBackgroundSync(state:WorkspaceState,now:Long)=state.ready&&!state.needsLogin&&!state.connectionPaused&&state.cache.token!=null&&backgroundUpdateMode(state.cache.preferences)!="manual"&&(state.cache.lastSyncedAt==0L||now-state.cache.lastSyncedAt>=300)
fun Preferences.withBackgroundUpdateMode(mode:String):Preferences=when(mode) {
    "live"->copy(liveUpdates=true,backgroundSync=true)
    "periodic"->copy(liveUpdates=false,backgroundSync=true)
    "manual"->copy(liveUpdates=false,backgroundSync=false)
    else->error("Choose a background update mode.")
}
/** Widgets are drawn once and may stay on screen for hours, so the footer names
 * the clock time of the last check instead of an age that silently goes stale. */
fun widgetSyncLabel(state:WorkspaceState,now:Long,use24Hour:Boolean=false,zone:TimeZone=TimeZone.currentSystemDefault()):String {
    val cache=state.cache
    if(cache.recoveryPending!=null||cache.recoveryNotice.isNotBlank())return "Recovery needs review · open app"
    if(state.connectionPaused)return "Paused · open app"
    if(state.syncing)return "Syncing…"
    val checked=lastVerified(state)
    if(checked==0L)return "Not synced yet · tap to sync"
    val stamp=clockStamp(checked,now,use24Hour,zone)
    return when {
        cache.outbox.isNotEmpty()->"${cache.outbox.size} to send · checked $stamp"
        backgroundUpdateMode(cache.preferences)!="manual"&&now-checked>WIDGET_STALE_SECONDS->"Last checked $stamp · tap to retry"
        else->"Checked $stamp · tap to sync"
    }
}
/** Longer than the slowest scheduled check, so normal rest is never "late". */
const val WIDGET_STALE_SECONDS=2*3600L

/** Non-sensitive status of the most recent widget refresh request. It holds
 * timestamps and an outcome code only, never titles, tokens or server text. */
data class WidgetRefreshStatus(val requestedAt:Long=0,val finishedAt:Long=0,val outcome:String="")
const val WIDGET_REFRESH_RUNNING_SECONDS=60L
const val WIDGET_REFRESH_RESULT_SECONDS=120L
fun WidgetRefreshStatus.running(now:Long)=requestedAt>0&&finishedAt<requestedAt&&now-requestedAt in 0..WIDGET_REFRESH_RUNNING_SECONDS

/** The tapped footer must visibly react: Syncing… first, then the actual result. */
fun widgetSyncLabel(state:WorkspaceState,now:Long,refresh:WidgetRefreshStatus,use24Hour:Boolean=false,zone:TimeZone=TimeZone.currentSystemDefault()):String {
    val cache=state.cache
    if(cache.recoveryPending!=null||cache.recoveryNotice.isNotBlank())return "Recovery needs review · open app"
    if(state.connectionPaused)return "Paused · open app"
    if(state.syncing||refresh.running(now))return "Syncing with home…"
    val recent=refresh.finishedAt>=refresh.requestedAt&&refresh.finishedAt>0&&now-refresh.finishedAt in 0..WIDGET_REFRESH_RESULT_SECONDS
    if(recent) {
        val checked=lastVerified(state)
        val saved=if(checked==0L)"no saved copy yet" else "showing ${clockStamp(checked,now,use24Hour,zone)} copy"
        when(refresh.outcome) {
            "ok"->return if(cache.outbox.isEmpty())"Synced ${clockStamp(refresh.finishedAt,now,use24Hour,zone)} · tap to sync again" else "Synced · ${cache.outbox.size} still queued"
            "offline"->return "Couldn’t reach home · $saved · tap to retry"
            "busy"->return "Another sync is running · tap again shortly"
            "login"->return "Sign in to sync · open app"
            "blocked"->return "App update required · open app"
            "timeout"->return "Home took too long · $saved · tap to retry"
        }
    }
    return widgetSyncLabel(state,now,use24Hour,zone)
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
 * older than 15 minutes. Automatic mode has its own screen-on check; manual stays manual. */
const val UNLOCK_CATCH_UP_SECONDS=900L
fun unlockCatchUpDue(state:WorkspaceState,now:Long,lastAttempt:Long):Boolean =
    state.ready&&!state.needsLogin&&!state.connectionPaused&&state.cache.token!=null&&
        backgroundUpdateMode(state.cache.preferences)=="periodic"&&
        now-maxOf(state.contactAt,state.cache.lastContactAt,state.cache.lastSyncedAt,lastAttempt)>=UNLOCK_CATCH_UP_SECONDS
