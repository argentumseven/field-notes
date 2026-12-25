package org.fieldnotes.domain

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.*

/** Quiet failures, the check schedule and stale tunnel sessions. Android's own
 * alarm timing and radio use still need a physical phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundUpdateTest {
    private val outage="Private task tunnel timed out. Check the server's WireGuard UDP port."
    private class Memory(var value:Cache):Vault {
        var saves=0
        override suspend fun load()=value
        override suspend fun save(cache:Cache){value=cache;saves+=1}
        override suspend fun clearImages(){}
    }
    private inner class Home(var snapshot:Snapshot):Transport {
        var fail:(()->Exception)?=null
        var failures=Int.MAX_VALUE
        var gate:CompletableDeferred<Unit>?=null
        var opened=0;var closed=0;var heads=0;var attempts=0
        override suspend fun keys()=error("Existing keys are kept")
        override suspend fun configure(configuration:JsonObject){opened+=1}
        override suspend fun stop(){closed+=1}
        override suspend fun exchange(path:String,token:String?,body:JsonObject?,serverKey:String?):Reply {
            attempts+=1
            gate?.await()
            fail?.let{if(failures>0){failures-=1;throw it()}}
            if(path=="/api/head")heads+=1
            return Reply(200,when(path){
                "/api/head"->obj("epoch" to snapshot.epoch.j(),"generation" to snapshot.generation.j(),"sequence" to snapshot.sequence.j()).toString()
                "/api/snapshot"->WireJson.encodeToJsonElement(snapshot).toString()
                "/api/people"->"""{"people":[],"revision":0}"""
                else->error("Unexpected $path")
            })
        }
    }
    private fun seed(at:Long=1_000,problem:String="")=Cache(keys=obj("private_key" to "synthetic-key".j()),config=obj("server_key" to "synthetic".j()),token="synthetic-token",
        snapshot=Snapshot(1,"epoch",1,1,emptyList(),Actor("owner","Owner","owner","session")),lastSyncedAt=at,lastContactAt=at,lastSyncProblem=problem)
    private class Setup(val clock:LongArray,val vault:Memory,val home:Home,val model:Workspace)
    private suspend fun TestScope.setup(cache:Cache=seed()):Setup {
        val clock=longArrayOf(1_010);val vault=Memory(cache);val home=Home(cache.snapshot!!)
        val model=Workspace(home,vault,{"op"},backgroundScope,{clock[0]});model.initialize()
        return Setup(clock,vault,home,model)
    }

    @Test fun aBriefOutageIsRetriedAtOnceAndNeverBecomesAProblem()=runTest {
        val s=setup();assertContains(syncStatus(s.model.state.value,s.clock[0]),"Connecting")
        s.model.poll();assertTrue(s.model.state.value.online)
        // The first exchange meets a dead peer; the retry on a new one succeeds.
        s.home.fail={IllegalStateException(outage)};s.home.failures=1;s.clock[0]+=60
        s.model.poll()
        assertTrue(s.model.state.value.online);assertNull(s.model.state.value.problem);assertNull(s.model.state.value.error)
        assertEquals(2,s.home.opened)
        // Home stays away for a while. Status changes; nothing asks for attention or is saved.
        s.home.failures=Int.MAX_VALUE;val saves=s.vault.saves
        repeat(5){s.clock[0]+=900;s.model.poll()}
        val state=s.model.state.value
        assertFalse(state.online);assertTrue(state.missed);assertNull(state.problem);assertNull(state.error);assertEquals(saves,s.vault.saves)
        assertEquals(BACKGROUND_NOTICE,backgroundNotice(state,s.clock[0],zone=TimeZone.UTC))
        // Only the first failure is retried immediately; an outage costs one attempt per check.
        val attempts=s.home.attempts;s.model.poll();assertEquals(attempts+1,s.home.attempts)
        s.home.fail=null;s.model.poll();assertTrue(s.model.state.value.online)
    }

    @Test fun aLongOutageIsStatedCalmlyAndClearsByItself()=runTest {
        val s=setup();s.model.poll();s.home.fail={IllegalStateException(outage)}
        s.clock[0]+=CONTACT_GRACE_SECONDS+60;s.model.poll()
        val lost=s.model.state.value
        assertEquals(outage,lost.problem);assertTrue(lost.outage)
        val notice=backgroundNotice(lost,s.clock[0],zone=TimeZone.UTC)
        assertEquals("Last synced 12:16 AM. Still trying on its own.",notice);assertFalse(notice.contains("tunnel"))
        s.home.fail=null;s.model.poll()
        val back=s.model.state.value
        assertNull(back.problem);assertFalse(back.outage);assertEquals("",s.vault.value.lastSyncProblem);assertEquals(BACKGROUND_NOTICE,backgroundNotice(back,s.clock[0]))
    }

    @Test fun aFailedServerIdentityStillNeedsAttentionAtOnce()=runTest {
        val s=setup();s.model.poll();s.home.fail={ConnectionFaultException("TLS authority mismatch.")}
        s.model.poll()
        val state=s.model.state.value
        assertEquals("TLS authority mismatch.",state.problem);assertFalse(state.outage)
        assertEquals("TLS authority mismatch.",s.vault.value.lastSyncProblem)
        val notice=backgroundNotice(state,s.clock[0]+CONTACT_GRACE_SECONDS*2)
        assertContains(notice,"needs a look");assertFalse(notice.contains("TLS"))
        // Verification failures are not retried against the same server at once.
        val attempts=s.home.attempts;s.model.poll();assertEquals(attempts+1,s.home.attempts)
    }

    @Test fun complaintsSavedByAnOlderVersionAreDroppedButRealOnesStay()=runTest {
        assertNull(setup(seed(problem=outage)).model.state.value.problem)
        assertEquals("TLS certificate has expired",setup(seed(problem="TLS certificate has expired")).model.state.value.problem)
        assertTrue(isLegacyDeliveryNoise("App update: $outage"));assertTrue(isLegacyDeliveryNoise("Open Field Notes to restart background updates."))
        assertFalse(isLegacyDeliveryNoise(null));assertFalse(isLegacyDeliveryNoise(SCHEDULING_FAILURE));assertFalse(isLegacyDeliveryNoise("App update: The server requires a newer app"))
    }

    @Test fun aSessionOlderThanTheTunnelAllowsIsReopenedBeforeUse()=runTest {
        val s=setup();s.model.poll();assertEquals(1,s.home.opened)
        s.clock[0]+=PEER_IDLE_SECONDS;s.model.poll();assertEquals(1,s.home.opened,"a fresh session is reused")
        // The phone slept. No request is wasted on the session home already dropped.
        s.clock[0]+=1_800;val attempts=s.home.attempts;s.model.poll()
        assertEquals(2,s.home.opened);assertEquals(attempts+1,s.home.attempts);assertTrue(s.model.state.value.online)
        // A clock moved backwards cannot keep an old session alive.
        s.clock[0]-=500;s.model.poll();assertEquals(3,s.home.opened)
        assertEquals(seed().keys,s.vault.value.keys)
    }

    @Test fun aNetworkChangeOpensANewSessionAndANewOneIsNotRetriedAtOnce()=runTest {
        val s=setup();s.model.poll();s.model.networkChanged(refresh=false)
        assertEquals(1,s.home.opened,"a phone in a pocket sends nothing");assertNull(s.model.state.value.problem)
        s.home.fail={IllegalStateException(outage)};s.home.failures=1;val attempts=s.home.attempts
        s.model.poll();assertEquals(attempts+1,s.home.attempts);assertFalse(s.model.state.value.online);assertNull(s.model.state.value.problem)
        s.model.poll();assertTrue(s.model.state.value.online);assertEquals(3,s.home.opened)
    }

    @Test fun pausingDuringACheckIsNotAFailure()=runTest {
        val s=setup();s.model.poll();val gate=CompletableDeferred<Unit>();s.home.gate=gate
        val check=async{s.model.poll()};runCurrent()
        s.model.pauseConnection();s.home.fail={IllegalStateException("Private connection stopped")};gate.complete(Unit);check.await()
        val state=s.model.state.value
        assertTrue(state.connectionPaused);assertNull(state.problem);assertNull(state.error);assertEquals("",s.vault.value.lastSyncProblem)
    }

    @Test fun contactIsConfirmedEvenWhenNothingChanged()=runTest {
        val s=setup();s.clock[0]=5_000;s.model.poll()
        assertEquals(5_000,s.model.state.value.contactAt);assertEquals(5_000,s.vault.value.lastContactAt)
        assertEquals(1_000,s.vault.value.lastSyncedAt);assertEquals(5_000,lastVerified(s.model.state.value))
        val saves=s.vault.saves
        repeat(10){s.clock[0]+=60;s.model.poll()}
        assertEquals(saves,s.vault.saves,"unchanged checks do not rewrite the encrypted cache")
    }

    /** Runs the schedule like the watchdog does and counts the checks. */
    private fun checks(mode:String,hours:Int,screenOn:Boolean=false,saver:Boolean=false,online:Boolean=true):Int {
        val schedule=UpdateSchedule();var now=0L;var count=0
        while(now<hours*3_600_000L) {
            val contact=if(online&&count>0)now-last else -1L
            if(schedule.dueIn(mode,screenOn,saver,now,contact)<=0){schedule.started(now);if(online)schedule.succeeded(false)else schedule.failed();last=now;count+=1}
            now+=if(mode=="live"&&screenOn)maxOf(1_000,schedule.dueIn(mode,screenOn,saver,now,-1)) else schedule.alarmIn(mode,screenOn,saver,now,-1)
        }
        return count
    }
    private var last=0L

    @Test fun aNightInAPocketCostsFewChecksInEveryMode() {
        assertTrue(checks("live",8) in 16..19,"${checks("live",8)}")
        assertTrue(checks("live",8,online=false) in 16..19)
        assertTrue(checks("live",8,saver=true)<=8)
        assertTrue(checks("periodic",8)<=8)
        // An hour with the screen on stays far below the former 120 to 240 checks.
        assertTrue(checks("live",1,screenOn=true) in 12..16,"${checks("live",1,screenOn=true)}")
        assertTrue(checks("live",1,screenOn=true,saver=true)<=4)
        assertTrue(checks("live",1,screenOn=true,online=false)<=9)
    }

    @Test fun glancesAndReturningNetworksCheckOnlyWhenUseful() {
        val s=UpdateSchedule();val minute=60_000L
        assertTrue(s.promptedCheckDue(true,false,0,-1),"never checked");s.started(0);s.succeeded(false)
        assertFalse(s.promptedCheckDue(true,false,minute,minute));assertTrue(s.promptedCheckDue(true,false,2*minute,2*minute))
        // Pocketed phones roam between networks all day.
        assertFalse(s.promptedCheckDue(false,false,10*minute,10*minute));assertTrue(s.promptedCheckDue(false,false,15*minute,15*minute))
        // Queued edits or a failed check are worth an earlier attempt.
        assertTrue(s.promptedCheckDue(true,true,minute,minute));assertFalse(s.promptedCheckDue(false,true,minute,minute));assertTrue(s.promptedCheckDue(false,true,5*minute,5*minute))
        s.failed();assertTrue(s.promptedCheckDue(true,false,minute,-1))
        // The open app's own checks count, so nothing runs twice.
        assertFalse(s.promptedCheckDue(true,false,60*minute,3_000));assertTrue(s.dueIn("live",true,false,60*minute,3_000)>0)
    }

    @Test fun theWatchdogStaysBehindAWorkingServiceAndCatchesADeadOne() {
        val s=UpdateSchedule();s.started(0);s.succeeded(false)
        assertEquals(LivePollPlan.SCREEN_OFF_ACTIVE_MILLIS,s.alarmIn("live",true,false,0,0))
        assertEquals(UpdateSchedule.MIN_ALARM_MILLIS,s.alarmIn("live",true,false,3_600_000,3_600_000))
        repeat(3){s.succeeded(false)};assertEquals(LivePollPlan.SCREEN_OFF_IDLE_MILLIS,s.alarmIn("live",false,false,0,0))
        s.succeeded(true);assertEquals(LivePollPlan.SCREEN_OFF_ACTIVE_MILLIS,s.alarmIn("live",false,false,0,0))
        // Aeroplane mode waits for the network instead of retrying quickly.
        s.noNetwork();assertEquals(LivePollPlan.OFFLINE_SCREEN_ON_MAX_MILLIS,s.dueIn("live",true,false,0,0));assertEquals(LivePollPlan.SCREEN_OFF_IDLE_MILLIS,s.dueIn("live",false,false,0,0))
        val ready=WorkspaceState(cache=seed(),ready=true)
        assertTrue(backgroundChecksWanted(ready));assertFalse(backgroundChecksWanted(ready.copy(connectionPaused=true)));assertFalse(backgroundChecksWanted(ready.copy(needsLogin=true)))
        assertFalse(backgroundChecksWanted(ready.copy(cache=seed().copy(preferences=Preferences().withBackgroundUpdateMode("manual")))))
    }
}
