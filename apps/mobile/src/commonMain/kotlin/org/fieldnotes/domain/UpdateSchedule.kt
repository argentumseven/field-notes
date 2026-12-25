package org.fieldnotes.domain

/** When background checks run. Someone looking at the phone wants current data;
 * a phone in a pocket does not, and every check wakes the radio. While the
 * screen is off the wait is an alarm, because ordinary timers stop during sleep. */
object LivePollPlan {
    const val SCREEN_ON_ACTIVE_MILLIS=60_000L
    const val SCREEN_ON_IDLE_MILLIS=300_000L
    const val SCREEN_OFF_ACTIVE_MILLIS=900_000L
    const val SCREEN_OFF_IDLE_MILLIS=1_800_000L
    const val SAVER_SCREEN_ON_MILLIS=900_000L
    const val SAVER_SCREEN_OFF_MILLIS=3_600_000L
    const val OFFLINE_FIRST_MILLIS=30_000L
    const val OFFLINE_SCREEN_ON_MAX_MILLIS=900_000L
    /** Turning the screen on or regaining a network checks at once, unless the
     * last good check is this recent. */
    const val GLANCE_MILLIS=120_000L
    /** [unchangedPolls] counts consecutive healthy checks without remote or local changes. */
    fun nextDelayMillis(screenOn:Boolean,online:Boolean,unchangedPolls:Int,failures:Int,batterySaver:Boolean=false):Long {
        if(!screenOn)return when {
            batterySaver->SAVER_SCREEN_OFF_MILLIS
            online&&unchangedPolls<2||!online&&failures<=2->SCREEN_OFF_ACTIVE_MILLIS
            else->SCREEN_OFF_IDLE_MILLIS
        }
        if(!online) {
            var delay=OFFLINE_FIRST_MILLIS
            repeat((failures-1).coerceIn(0,10)){delay=(delay*2).coerceAtMost(OFFLINE_SCREEN_ON_MAX_MILLIS)}
            return if(batterySaver)delay.coerceAtLeast(SCREEN_ON_IDLE_MILLIS) else delay
        }
        return if(batterySaver)SAVER_SCREEN_ON_MILLIS else if(unchangedPolls<3)SCREEN_ON_ACTIVE_MILLIS else SCREEN_ON_IDLE_MILLIS
    }
}

/** Bookkeeping shared by everything that can trigger a background check, so the
 * service, the screen, a returning network and the watchdog never check twice
 * for the same reason. Times are elapsed milliseconds that include sleep.
 * [sinceContact] is the age of the last confirmed contact with home, which
 * survives a process restart and also counts checks made by the open app. */
class UpdateSchedule {
    private var attemptedAt:Long?=null
    var unchanged=0
        private set
    var failures=0
        private set
    fun started(now:Long){attemptedAt=now}
    fun succeeded(changed:Boolean){failures=0;unchanged=if(changed)0 else unchanged+1}
    fun failed(){failures+=1;unchanged=0}
    /** No usable network at all. Wait for its return instead of retrying. */
    fun noNetwork(){failures=maxOf(failures+1,NO_NETWORK_FAILURES);unchanged=0}
    fun sinceAttempt(now:Long,sinceContact:Long)=minOf(attemptedAt?.let{now-it} ?: Long.MAX_VALUE,sinceContact.takeIf{it>=0} ?: Long.MAX_VALUE)
    /** Time until the next check; zero or less means now. */
    fun dueIn(mode:String,screenOn:Boolean,batterySaver:Boolean,now:Long,sinceContact:Long):Long =
        (if(mode=="live")LivePollPlan.nextDelayMillis(screenOn,failures==0,unchanged,failures,batterySaver) else PERIODIC_WATCH_MILLIS)-sinceAttempt(now,sinceContact)
    /** The watchdog alarm. With the screen on, the service's own timer does the
     * work and the alarm only catches a service that has died. */
    fun alarmIn(mode:String,screenOn:Boolean,batterySaver:Boolean,now:Long,sinceContact:Long):Long =
        maxOf(MIN_ALARM_MILLIS,if(mode=="live"&&screenOn)LivePollPlan.SCREEN_OFF_ACTIVE_MILLIS-sinceAttempt(now,sinceContact) else dueIn(mode,screenOn,batterySaver,now,sinceContact))
    /** Whether a glance at the phone or a returning network is worth a check now.
     * [waiting] means edits are queued on this phone. */
    fun promptedCheckDue(screenOn:Boolean,waiting:Boolean,now:Long,sinceContact:Long):Boolean {
        val since=sinceAttempt(now,sinceContact)
        return since>=when {
            failures>0||waiting->if(screenOn)LivePollPlan.OFFLINE_FIRST_MILLIS else PROMPTED_POCKET_RETRY_MILLIS
            screenOn->LivePollPlan.GLANCE_MILLIS
            else->LivePollPlan.SCREEN_OFF_ACTIVE_MILLIS
        }
    }
    companion object {
        /** Periodic mode leaves the work to Android's job scheduler; the alarm only covers jobs held back for long. */
        const val PERIODIC_WATCH_MILLIS=3_600_000L
        const val MIN_ALARM_MILLIS=60_000L
        const val PROMPTED_POCKET_RETRY_MILLIS=300_000L
        const val NO_NETWORK_FAILURES=6
    }
}

/** A tunnel session is agreed for three minutes. Its clock stops while the phone
 * sleeps, so after a long gap it still looks valid here although home has already
 * dropped it. Opening a new one first avoids a request that can only time out. */
const val PEER_IDLE_SECONDS=120L

fun backgroundChecksWanted(state:WorkspaceState)=state.ready&&!state.connectionPaused&&!state.needsLogin&&state.cache.token!=null&&backgroundUpdateMode(state.cache.preferences)!="manual"
