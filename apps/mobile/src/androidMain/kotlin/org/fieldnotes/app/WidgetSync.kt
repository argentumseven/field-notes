package org.fieldnotes.app

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.datetime.Clock
import org.fieldnotes.domain.WidgetRefreshStatus

/** Widget refresh progress lives with the widget. It holds timestamps and an
 * outcome code only; content, tokens and server messages never enter it. A
 * transient widget failure is shown on the widget footer, not as an app-wide
 * "needs attention" notification. */
internal object WidgetSync {
    private const val PREFS="widget-sync"
    private fun now()=Clock.System.now().epochSeconds
    fun status(context:Context):WidgetRefreshStatus {
        val p=context.getSharedPreferences(PREFS,0)
        return WidgetRefreshStatus(p.getLong("requested",0),p.getLong("finished",0),p.getString("outcome","").orEmpty())
    }
    /** Record the tap before any work is queued so the next render says Syncing…. */
    fun begin(context:Context) {
        context.getSharedPreferences(PREFS,0).edit().putLong("requested",now()).remove("finished").remove("outcome").commit()
    }
    fun finish(context:Context,outcome:String) {
        context.getSharedPreferences(PREFS,0).edit().putLong("finished",now()).putString("outcome",outcome.take(16)).commit()
    }
    /** Render every hosted widget from the cache. The returned job completes when
     * the month/week grids are published, so short-lived workers can wait for it. */
    fun renderAll(context:Context):Job {
        PlannerWidget.refresh(context);UpcomingWidget.refresh(context)
        return CalendarWidget.refresh(context)
    }
}
