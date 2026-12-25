# Live updates while shopping

With Field Notes 0.9.1 or newer open on the phone, the app immediately checks its
paired server and repeats a small authenticated head check every **three seconds**
while something is happening. After two quiet minutes with no remote change,
local edit or return to the app, the open app checks every **ten seconds**; the
next change or edit goes back to three seconds. It downloads content when the
server sequence changes or local work is queued.
The currently open list updates without tapping Sync, including additions and
amendments made through the web manager. Expected delay on a healthy connection
is the polling interval plus the request time; minutes of unnoticed lag are not
normal foreground behavior. This uses the existing private tunnel, without
Google services or a public push relay.

Returning to the app starts a new check immediately. A default-network change
reopens only its userspace transport using the same phone key, PSK, pinned server
and session. Android's current VPN and lockdown policy still governs the traffic.
No routes, VPN slots or pairing material are replaced. If both background modes
are off while the app is closed, the transport is invalidated without sending
traffic; the next foreground check reconnects it.

Foreground updates are automatic even if an older release saved Auto refresh as
off. **Pause connection** remains the explicit way to work offline. Background
updates and scheduled catch-up keep their separate preferences, their slower
schedule below and Android's scheduling limits.

Read the status above the list or in its editor:

| Status | Meaning |
| --- | --- |
| Up to date; checked just now | The latest server head matches the cached content |
| New changes found; downloading | A newer server state is known and is being retrieved |
| Synchronizing / queued | Local operations still need confirmation |
| Local drafts; not uploaded | Text was kept on the phone but has not been submitted |
| Changes need review | A rejected/conflicting operation is retained locally |
| Connecting / Reconnecting | The first check is running, or one was missed within the last seconds |
| Updates delayed / Offline | Freshness cannot be confirmed; cached content remains usable |

Successful head checks update an in-memory timestamp. They do not rewrite the
encrypted workspace or regenerate every widget each time. A stale connection
cannot continue to show Up to date after twenty seconds without confirmation.
The status cannot guarantee connectivity during a request in flight, but it
distinguishes that work from a confirmed current list.

On the web, visible pages also check every three seconds and on return to the tab.
A focused grocery search no longer pauses updates: its text, cursor and page
position survive. An open editor keeps your input and shows **New changes waiting**
until you finish editing. It does not replace a form while you type.

Automatic and manual refresh keep the current page position. The sidebar,
calendar timeline and open detail panel keep their separate scroll positions.
Management builds replacement content before swapping it in, including its APK
metadata, so background checks do not briefly collapse the page. If content has
become shorter, the browser can only retain a position within the remaining page.

If an expected item is missing, check **Store**, **Show**, and the search text;
**Clear filters** removes those view restrictions. If the phone is offline, check
its private connection and Android's network policy. An older 0.5/0.6 app can still
perform core sync, but keeps its older refresh behavior and editor-close bug.
Upgrade that phone in place; upgrading the server alone cannot change its app code.

## Background updates and widgets

Field Notes only pulls from your server; nothing is pushed to the phone. Closed,
it follows **Settings → Connection & background → Background updates**:

| Mode | What runs |
| --- | --- |
| Live · widgets stay current | A silent ongoing notification keeps the app ready. Screen on: a check when the screen turns on (unless the last one is under two minutes old), then every minute, and every five minutes after three checks without changes. Screen off: after about 15 minutes, then about every 30 minutes while nothing changes. Battery Saver: 15 minutes screen on, 60 minutes screen off. |
| Periodic · no ongoing notification | Android schedules catch-up work at 15-minute minimum intervals and may delay it. One extra check runs on unlock when the saved copy is over 15 minutes old and the app is not open. An hourly alarm covers work that Android held back. |
| Manual | Nothing runs in the background. Open the app or tap a widget's update status. |

These are targets, not guarantees. Android groups inexact alarms to save power, so
a 30-minute alarm can arrive up to about 20 minutes later, and Android decides
when scheduled work runs. A change made by someone else while your phone is in a
pocket therefore reaches it at the next check, or when you turn the screen on.
Reminders already on the phone do not depend on any of this.

### The watchdog

`UpdateWatch.kt` owns every background check. The service, the screen, a returning
network, scheduled work and an alarm all ask it, and it skips a check that another
reason has just done, including checks by the open app.

- Ordinary timers stop while a phone sleeps. Each check therefore sets an Android
  alarm that also fires during Doze. The alarm checks, redraws the widgets,
  restarts the service if it has stopped, and sets the next alarm.
- Android can refuse to restart a service from the background. The alarm then
  keeps checking on its own until you open the app. No notice is raised.
- The catch-up work does the same every 15 minutes or later, in case the alarm was
  lost. Restarting the phone and updating the app set the alarm again.
- **Force stop** in Android settings cancels all of it until you open Field Notes.
- The CPU is held only for the exchange. With no network at all nothing is sent;
  the check runs when a network returns.

### Brief outages stay quiet

Field Notes only pulls, so home does not need to be reachable all the time.

- A tunnel session is valid for three minutes, but its clock stops while the phone
  sleeps. After more than two minutes without traffic, the app opens a new session
  with the same keys before it sends anything. Earlier versions reused the old
  one, so the first check after sleep often timed out and was reported.
- A session that worked a moment ago and then fails is replaced and tried once more
  at once. Further attempts wait for the schedule: 30 seconds, doubling to 15
  minutes with the screen on, and the normal alarm with the screen off.
- A failed check is not saved as a problem, raises no alert and does not change the
  ongoing notification or the widgets. After three hours without contact the
  notification states the time of the last sync, silently, and the open app
  explains what to check. Both clear by themselves.
- The same applies to checks for app updates. An update that was already verified
  stays ready.
- Things that waiting cannot fix are still reported at once: a server certificate
  that fails verification, a required app update, sign-in, and storage or
  reminder-scheduling faults.

Tapping a widget's update status records the request first, so every widget
shows **Syncing with home…** and then the actual result:
- synced;
- couldn't reach home, with the time of the saved copy;
- home took too long;
- sign-in needed;
- paused;
- app update required.

Otherwise the footer shows the clock time of the last check, such as **Checked
2:05 PM**, also when that check found nothing new. A clock time stays correct for
as long as the launcher shows it. After two hours without a check it reads **Last
checked …**.

Widget timeouts and drawing failures appear on the widget only. They no longer
raise app-wide "needs attention" notifications, and widget messages saved by
older versions are dropped. Additional Android profiles on the same phone start
in Periodic mode
([ENROLLMENT.md](ENROLLMENT.md#additional-android-profiles-on-one-phone)).

Physical GrapheneOS roaming, profile forwarding and background delivery still
need device checks. [Offline/reconnection](OFFLINE.md) ·
[Updates without re-pairing](UPDATES.md) · [Android delivery](ANDROID-DELIVERY.md)
