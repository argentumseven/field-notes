package org.fieldnotes.domain

import kotlinx.datetime.*

/** Field Notes only pulls, so a sleeping phone, a dead zone or a restarting
 * router needs no attention. Lost contact is mentioned after this long. */
const val CONTACT_GRACE_SECONDS=3*3600L

/** Failures that the next check normally clears without anyone doing anything. */
fun isMomentary(e:Throwable)=e is UnreachableException||e is ApiError&&(e.status>=500||e.status==429)

fun lastContact(state:WorkspaceState)=maxOf(state.contactAt,state.cache.lastContactAt,state.cache.lastSyncedAt)
fun contactLost(state:WorkspaceState,now:Long)=now-lastContact(state)>CONTACT_GRACE_SECONDS

/** When the saved copy was last known to match the server. A check that found
 * nothing new counts; one that found changes counts only once they are saved. */
fun lastVerified(state:WorkspaceState)=if(state.refreshPending)state.cache.lastSyncedAt else lastContact(state)

/** A clock time stays true however long a widget or notification shows it;
 * "5m ago" is wrong a minute after it is drawn. */
fun clockStamp(at:Long,now:Long,use24Hour:Boolean=false,zone:TimeZone=TimeZone.currentSystemDefault()):String {
    val time=Instant.fromEpochSeconds(at).toLocalDateTime(zone);val today=Instant.fromEpochSeconds(now).toLocalDateTime(zone).date
    return (if(time.date==today)"" else shortDate(time.date,today)+", ")+friendlyTime(time.time,use24Hour)
}

const val BACKGROUND_NOTICE="Keeping your planner and widgets current"
/** Text of the ongoing notification. It holds no server detail and does not
 * change when a check fails, so the notification stays silent and still. */
fun backgroundNotice(state:WorkspaceState,now:Long,use24Hour:Boolean=false,zone:TimeZone=TimeZone.currentSystemDefault()):String {
    val queued=state.cache.outbox.size
    return when {
        state.cache.compatibility?.blocked==true->"Update Field Notes to keep syncing. Saved work is kept."
        state.problem!=null&&!state.outage->"Sync needs a look. Open Field Notes when you have time."
        contactLost(state,now)&&lastContact(state)>0->"Last synced "+clockStamp(lastContact(state),now,use24Hour,zone)+(if(queued>0)" · $queued to send" else "")+". Still trying on its own."
        else->BACKGROUND_NOTICE
    }
}

/** Saved reasons that mean no more than "home did not answer". */
fun isOutageMessage(message:String)=message.startsWith("Private task tunnel ")||message in setOf("no trusted UDP endpoint can be resolved","Private connection stopped","Home did not answer.")

/** Older versions saved these as "needs attention" notices. They clear on their
 * own now, so copies kept from an earlier version are dropped. */
fun isLegacyDeliveryNoise(message:String?)=message!=null&&(message in LEGACY_WIDGET_DELIVERY_MESSAGES||message in setOf(
    "Open Field Notes to restart background updates.",
    "Background refresh could not finish. Open Settings → Connection & background to check refresh mode. Your saved content is kept.",
    "App update preparation needs a retry. Open App updates; saved work is retained.",
    "App update: Background update preparation timed out. Complete chunks and planner data are kept; check updates to resume.",
))||message!=null&&message.startsWith("App update: ")&&isOutageMessage(message.removePrefix("App update: "))
