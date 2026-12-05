package org.fieldnotes.domain

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalCoroutinesApi::class)
class WidgetRefreshTest {
    private val actor=Actor("owner","Owner","owner","session")
    private fun seed()=Cache(keys=obj("private_key" to "synthetic-key".j()),config=obj("server_key" to "synthetic".j()),token="synthetic-token",
        snapshot=Snapshot(1,"epoch",1,1,emptyList(),actor),lastSyncedAt=1_000)
    private class Memory(var value:Cache):Vault {
        override suspend fun load()=value
        override suspend fun save(cache:Cache){value=cache}
        override suspend fun clearImages(){}
    }
    private class Network(var snapshot:Snapshot):Transport {
        var offline=false;var configurations=0;var heads=0
        override suspend fun keys()=error("Existing keys are kept")
        override suspend fun configure(configuration:JsonObject){configurations++}
        override suspend fun stop(){}
        override suspend fun exchange(path:String,token:String?,body:JsonObject?,serverKey:String?):Reply {
            if(offline)error("Home unreachable")
            if(path=="/api/head")heads++
            return Reply(200,when(path){
                "/api/head"->obj("epoch" to snapshot.epoch.j(),"generation" to snapshot.generation.j(),"sequence" to snapshot.sequence.j()).toString()
                "/api/snapshot"->WireJson.encodeToJsonElement(snapshot).toString()
                "/api/people"->"""{"people":[],"revision":0}"""
                else->error("Unexpected $path")
            })
        }
    }

    @Test fun tappedWidgetShowsSyncingThenTheActualResult() {
        val state=WorkspaceState(cache=seed(),ready=true,online=true)
        val running=WidgetRefreshStatus(requestedAt=2_000)
        assertEquals("Syncing with home…",widgetSyncLabel(state,2_005,running))
        // A request that never finished stops claiming progress after a minute.
        assertFalse(running.running(2_000+WIDGET_REFRESH_RUNNING_SECONDS+1))
        val ok=WidgetRefreshStatus(requestedAt=2_000,finishedAt=2_004,outcome="ok")
        assertContains(widgetSyncLabel(state.copy(cache=state.cache.copy(lastSyncedAt=2_004)),2_010,ok),"Synced just now")
        val offline=WidgetRefreshStatus(requestedAt=2_000,finishedAt=2_030,outcome="offline")
        val label=widgetSyncLabel(state.copy(online=false),2_040,offline)
        assertContains(label,"Couldn’t reach home");assertContains(label,"17m ago");assertContains(label,"tap to retry")
        // Results fade back to the ordinary freshness label.
        assertEquals(widgetSyncLabel(state,9_000),widgetSyncLabel(state,9_000,ok))
        // Pause and recovery always win over a stale refresh result.
        assertEquals("Paused · open app",widgetSyncLabel(state.copy(connectionPaused=true),2_010,ok))
    }

    @Test fun widgetLabelsCarryNoServerTextOrContent() {
        val state=WorkspaceState(cache=seed().copy(lastSyncProblem="secret server detail"),ready=true,online=false,problem="secret server detail")
        for(outcome in listOf("ok","offline","busy","login","blocked","timeout","unknown")) {
            val label=widgetSyncLabel(state,2_010,WidgetRefreshStatus(2_000,2_005,outcome))
            assertFalse(label.contains("secret"),label)
        }
    }

    @Test fun backgroundPollingSlowsDownWhileIdleOrScreenOffAndBacksOffOffline() {
        assertEquals(LivePollPlan.SCREEN_ON_ACTIVE_MILLIS,LivePollPlan.nextDelayMillis(true,true,0,0))
        assertEquals(LivePollPlan.SCREEN_ON_IDLE_MILLIS,LivePollPlan.nextDelayMillis(true,true,8,0))
        assertEquals(LivePollPlan.SCREEN_OFF_ACTIVE_MILLIS,LivePollPlan.nextDelayMillis(false,true,0,0))
        assertEquals(LivePollPlan.SCREEN_OFF_IDLE_MILLIS,LivePollPlan.nextDelayMillis(false,true,4,0))
        assertEquals(30_000,LivePollPlan.nextDelayMillis(true,false,0,1))
        assertEquals(LivePollPlan.OFFLINE_SCREEN_ON_MAX_MILLIS,LivePollPlan.nextDelayMillis(true,false,0,50))
        assertEquals(LivePollPlan.OFFLINE_SCREEN_OFF_MAX_MILLIS,LivePollPlan.nextDelayMillis(false,false,0,50))
        // Screen-off idle polling is at most twelve checks an hour instead of 240.
        assertTrue(3_600_000/LivePollPlan.nextDelayMillis(false,true,100,0)<=12)
    }

    @Test fun unlockCatchUpOnlyRunsInPeriodicModeWhenTheCopyIsOld() {
        val periodic=WorkspaceState(cache=seed().copy(preferences=Preferences().withBackgroundUpdateMode("periodic")),ready=true)
        assertTrue(unlockCatchUpDue(periodic,1_000+UNLOCK_CATCH_UP_SECONDS,0))
        assertFalse(unlockCatchUpDue(periodic,1_000+UNLOCK_CATCH_UP_SECONDS-1,0))
        assertFalse(unlockCatchUpDue(periodic,5_000,4_500))
        assertFalse(unlockCatchUpDue(periodic.copy(connectionPaused=true),9_000,0))
        assertFalse(unlockCatchUpDue(periodic.copy(needsLogin=true),9_000,0))
        assertFalse(unlockCatchUpDue(periodic.copy(cache=periodic.cache.copy(preferences=Preferences().withBackgroundUpdateMode("manual"))),9_000,0))
        assertFalse(unlockCatchUpDue(periodic.copy(cache=periodic.cache.copy(preferences=Preferences().withBackgroundUpdateMode("live"))),9_000,0))
    }

    @Test fun foregroundChecksSlowDownAfterTwoQuietMinutes() {
        assertEquals(FOREGROUND_REFRESH_MILLIS,foregroundRefreshDelay(0))
        assertEquals(FOREGROUND_REFRESH_MILLIS,foregroundRefreshDelay(FOREGROUND_ACTIVE_WINDOW_MILLIS-1))
        assertEquals(FOREGROUND_IDLE_REFRESH_MILLIS,foregroundRefreshDelay(FOREGROUND_ACTIVE_WINDOW_MILLIS))
        assertTrue(FOREGROUND_IDLE_REFRESH_MILLIS/1000<FOREGROUND_STALE_SECONDS)
    }

    @Test fun quietForegroundLoopBacksOffAndAnyChangeRestoresTheFastCadence()=runTest {
        val vault=Memory(seed());val network=Network(seed().snapshot!!)
        val model=Workspace(network,vault,{"op"},backgroundScope);model.initialize()
        val follow=backgroundScope.launch{model.followForegroundUpdates{currentTime}}
        runCurrent();assertEquals(1,network.heads)
        // Active window: every three seconds.
        advanceTimeBy(30_000);runCurrent();assertEquals(11,network.heads)
        // After two quiet minutes: every ten seconds.
        advanceTimeBy(FOREGROUND_ACTIVE_WINDOW_MILLIS);runCurrent()
        val quiet=network.heads
        advanceTimeBy(60_000);runCurrent()
        assertTrue(network.heads-quiet in 5..6,"${network.heads-quiet} quiet checks")
        // A remote change is fetched and restores the three-second cadence.
        network.snapshot=network.snapshot.copy(sequence=2)
        advanceTimeBy(FOREGROUND_IDLE_REFRESH_MILLIS);runCurrent()
        assertEquals(2,vault.value.snapshot!!.sequence)
        val active=network.heads
        advanceTimeBy(30_000);runCurrent()
        assertTrue(network.heads-active>=9,"${network.heads-active} checks after a change")
        follow.cancel()
    }

    @Test fun startupDoesNotOpenTheNetworkAndManualSyncReportsTheOutcome()=runTest {
        val vault=Memory(seed());val network=Network(seed().snapshot!!)
        val model=Workspace(network,vault,{"op"},backgroundScope);model.initialize()
        assertTrue(model.state.value.ready);assertEquals(0,network.configurations)
        network.offline=true
        assertEquals("offline",model.syncAndReport())
        assertEquals(seed().keys,vault.value.keys);assertEquals(seed().snapshot,vault.value.snapshot)
        network.offline=false
        assertEquals("ok",model.syncAndReport());assertTrue(model.state.value.online)
        model.pauseConnection()
        assertEquals("paused",model.syncAndReport())
    }
}
