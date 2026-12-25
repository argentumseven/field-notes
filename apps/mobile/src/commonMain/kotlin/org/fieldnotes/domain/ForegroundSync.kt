package org.fieldnotes.domain

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

const val FOREGROUND_REFRESH_MILLIS=3_000L
const val FOREGROUND_IDLE_REFRESH_MILLIS=10_000L
const val FOREGROUND_ACTIVE_WINDOW_MILLIS=120_000L
const val FOREGROUND_STALE_SECONDS=20L

/** Three-second checks while something is happening; ten seconds once the open
 * app has been quiet for two minutes. Any change, local edit or return resets it. */
fun foregroundRefreshDelay(sinceActivityMillis:Long)=if(sinceActivityMillis<FOREGROUND_ACTIVE_WINDOW_MILLIS)FOREGROUND_REFRESH_MILLIS else FOREGROUND_IDLE_REFRESH_MILLIS

/** Owned by the visible activity's lifecycle, independently of background
 * delivery preferences. Every return to the foreground checks immediately. */
suspend fun Workspace.followForegroundUpdates(clock:()->Long={kotlinx.datetime.Clock.System.now().toEpochMilliseconds()}) {
    var activity=clock()
    var queued=state.value.cache.outbox.size
    while(currentCoroutineContext().isActive) {
        if(refreshWhileVisible())activity=clock()
        val now=state.value.cache.outbox.size
        if(now!=queued){queued=now;activity=clock()}
        delay(foregroundRefreshDelay(clock()-activity))
    }
}

fun syncStatus(state:WorkspaceState,now:Long):String {
    val queued=state.cache.outbox.size
    val review=state.cache.conflicts.size
    val drafts=state.cache.drafts.size
    val waiting=if(queued>0)" · $queued queued" else ""
    val ago=(now-state.contactAt).coerceAtLeast(0)
    val checked=if(state.contactAt==0L)"not checked yet" else if(ago<5)"checked just now" else if(ago<60)"checked ${ago}s ago" else if(ago<3600)"checked ${ago/60}m ago" else if(ago<86400)"checked ${ago/3600}h ago" else "checked ${ago/86400}d ago"
    return when {
        state.connectionPaused->"Connection paused$waiting"
        state.needsLogin->"Sign in to sync$waiting"
        state.cache.compatibility?.blocked==true->"App update required · saved work retained"
        state.syncing->"Synchronizing$waiting"
        // Opening the app or changing networks is not an outage, and a dropped
        // check usually succeeds seconds later; do not flash Offline for either.
        !state.online&&!state.missed->"Connecting…$waiting"
        !state.online&&state.contactAt>0&&ago<=FOREGROUND_STALE_SECONDS->"Reconnecting…$waiting"
        !state.online->"Offline$waiting · $checked"
        state.refreshPending->"New changes found · downloading…"
        state.contactAt==0L||ago>FOREGROUND_STALE_SECONDS->"Updates delayed$waiting · $checked"
        review>0->"$review ${if(review==1)"change needs" else "changes need"} review · $queued queued · $checked"
        queued>0->"$queued queued · $checked"
        drafts>0->"$drafts local draft${if(drafts==1)"" else "s"} · not uploaded · $checked"
        else->"Up to date · $checked"
    }
}
