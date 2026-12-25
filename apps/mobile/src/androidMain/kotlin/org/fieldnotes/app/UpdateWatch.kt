package org.fieldnotes.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import org.fieldnotes.domain.*

/** One place for every background check. The ongoing service, the screen turning
 * on, a returning network, scheduled work and the watchdog alarm all come through
 * here, so overlapping reasons cost one exchange. The alarm survives a killed
 * process, wakes a sleeping phone sparingly, checks, redraws the widgets and
 * restarts the service when Android allows it. */
internal object UpdateWatch {
    private const val CHECK_LIMIT_MILLIS=60_000L
    private const val REDRAW_MILLIS=120_000L
    private const val RECONCILE_MILLIS=15*60_000L
    private val running=Mutex()
    private val schedule=UpdateSchedule()
    private val signal=Channel<Unit>(Channel.CONFLATED)
    @Volatile private var finishedAt=-1L
    private var drawnAt=-1L
    private var reconciledAt=-1L
    @Volatile private var unlockAttemptAt=0L

    private fun elapsed()=SystemClock.elapsedRealtime()
    private fun power(context:Context)=context.getSystemService(PowerManager::class.java)
    fun interactive(context:Context)=power(context).isInteractive
    private fun mode(app:FieldNotesApplication)=backgroundUpdateMode(app.model.state.value.cache.preferences)
    private fun sinceContact(app:FieldNotesApplication):Long {
        val at=lastContact(app.model.state.value)
        return if(at==0L)-1 else Clock.System.now().toEpochMilliseconds()-at*1000
    }
    fun dueIn(app:FieldNotesApplication)=synchronized(schedule){schedule.dueIn(mode(app),interactive(app),power(app).isPowerSaveMode,elapsed(),sinceContact(app))}
    /** Let the service loop read the schedule again. */
    fun nudge(){signal.trySend(Unit)}
    suspend fun awaitChange(limitMillis:Long?) { if(limitMillis==null)signal.receive() else withTimeoutOrNull(limitMillis){signal.receive()} }

    /** The CPU is held for the exchange only. Field Notes pulls, so nothing is
     * missed between checks that the next one cannot fetch. */
    suspend fun check(app:FieldNotesApplication) {
        val wake=power(app).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"fieldnotes:update-check").apply{setReferenceCounted(false)}
        running.withLock {
            // Another reason may have finished the same check while this one waited.
            if(finishedAt>=0&&elapsed()-finishedAt<5_000)return
            if(!backgroundChecksWanted(app.model.state.value))return
            wake.acquire(CHECK_LIMIT_MILLIS)
            try {
                synchronized(schedule){schedule.started(elapsed())}
                if(app.getSystemService(ConnectivityManager::class.java).activeNetwork==null)synchronized(schedule){schedule.noNetwork()}
                else {
                    val changed=app.model.poll()
                    val after=app.model.state.value
                    synchronized(schedule){if(after.online)schedule.succeeded(changed) else schedule.failed()}
                    if(after.online||after.cache.compatibility?.blocked==true)app.updates.checkForUpdate(automatic=true)
                }
                // Cache changes reconcile alarms themselves; this only keeps the
                // rolling reminder horizon filled.
                if(reconciledAt<0||elapsed()-reconciledAt>=RECONCILE_MILLIS){LocalAlarms.reconcileSafely(app);reconciledAt=elapsed()}
                if(drawnAt<0||elapsed()-drawnAt>=REDRAW_MILLIS) {
                    drawnAt=elapsed()
                    withTimeoutOrNull(10_000){withContext(Dispatchers.IO){WidgetSync.renderAll(app)}.join()}
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception) {
                // One failed step must not end the schedule; the next check repeats it.
            } finally {
                finishedAt=elapsed()
                runCatching{arm(app)}
                if(wake.isHeld)wake.release()
                nudge()
            }
        }
    }

    /** Someone is looking at the phone, so widgets should catch up right away. */
    fun glance(app:FieldNotesApplication,unlocked:Boolean) {
        if(!app.initialized.isCompleted)return
        // The open app checks by itself; the service only needs its timer back.
        if(app.uiVisible){nudge();return}
        val state=app.model.state.value
        if(!backgroundChecksWanted(state))return
        val now=Clock.System.now().epochSeconds
        val due=if(mode(app)=="live")prompted(app) else unlocked&&unlockCatchUpDue(state,now,unlockAttemptAt).also{if(it)unlockAttemptAt=now}
        if(due)launchCheck(app) else nudge()
        revive(app)
    }
    private fun prompted(app:FieldNotesApplication)=synchronized(schedule){schedule.promptedCheckDue(interactive(app),app.model.state.value.cache.outbox.isNotEmpty(),elapsed(),sinceContact(app))}
    private fun launchCheck(app:FieldNotesApplication){app.scope.launch{check(app)}}

    /** The peer was bound to the previous network. Check now only when that is
     * useful; a pocketed phone changes networks far too often to check each time. */
    suspend fun networkChanged(app:FieldNotesApplication) {
        app.model.networkChanged(refresh=app.uiVisible)
        if(!app.uiVisible&&backgroundChecksWanted(app.model.state.value)&&prompted(app))check(app)
    }

    /** The watchdog: bring back a stopped service, then check if one is overdue. */
    suspend fun tend(app:FieldNotesApplication,scheduledWork:Boolean=false) {
        if(backgroundChecksWanted(app.model.state.value)) {
            revive(app)
            val due=if(scheduledWork&&mode(app)=="periodic")synchronized(schedule){schedule.sinceAttempt(elapsed(),sinceContact(app))}>=10*60_000L else dueIn(app)<=0
            if(due)check(app)
        }
        arm(app)
    }
    private fun revive(app:FieldNotesApplication) {
        // Android may refuse a start from the background. The alarm keeps the
        // saved copy and the widgets current until the next allowed start.
        if(mode(app)=="live"&&!PrivateUpdatesService.running)PrivateUpdatesService.start(app)
    }

    /** Inexact on purpose: Android may group it with other wake-ups. It still
     * fires during Doze, where ordinary timers and scheduled work wait. */
    fun arm(app:FieldNotesApplication) {
        val state=app.model.state.value
        if(!state.ready)return
        if(!backgroundChecksWanted(state)){cancel(app);return}
        val wait=synchronized(schedule){schedule.alarmIn(mode(app),interactive(app),power(app).isPowerSaveMode,elapsed(),sinceContact(app))}
        app.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,elapsed()+wait,alarm(app))
    }
    fun cancel(context:Context)=context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
    private fun alarm(context:Context)=PendingIntent.getBroadcast(context,94,Intent(context,UpdateWatchReceiver::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

class UpdateWatchReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val pending=goAsync();val app=context.applicationContext as FieldNotesApplication
        app.scope.launch {
            // Broadcasts have a hard limit. An unfinished check is repeated later.
            try{withTimeoutOrNull(45_000){app.initialized.await();UpdateWatch.tend(app)}}
            catch(e:CancellationException){throw e}
            catch(_:Exception){}
            finally{runCatching{UpdateWatch.arm(app)};pending.finish()}
        }
    }
}
