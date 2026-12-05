package org.fieldnotes.app

import android.app.KeyguardManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.content.res.Configuration
import android.os.Bundle
import android.os.UserManager
import android.widget.RemoteViews
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.datetime.*
import org.fieldnotes.domain.*

/** A real launcher provider. The agenda and the ranked Focus widget are separate. */
class UpcomingWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) { updateAsync(context) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) { updateAsync(context) }
    private fun updateAsync(context:Context) {
        val pending=goAsync();val app=context.applicationContext as FieldNotesApplication
        app.scope.launch(Dispatchers.IO){
            try{
                // Launcher updates render from the encrypted cache only; they never start network work.
                if(withTimeoutOrNull(8_000){app.initialized.await();true}==true){WidgetVisibility.transition(context);refresh(context)}
                else app.initialized.invokeOnCompletion{app.scope.launch(Dispatchers.IO){runCatching{refresh(context)}}}
            }finally{pending.finish()}
        }
    }
    companion object {
        fun refresh(context: Context) {
            val manager=context.getSystemService(AppWidgetManager::class.java)
            val ids=manager.getAppWidgetIds(ComponentName(context,UpcomingWidget::class.java))
            if(ids.isEmpty())return
            val state=(context.applicationContext as FieldNotesApplication).model.state.value
            val unlocked=WidgetVisibility.unlocked(context)
            for(id in ids){
                val options=manager.getAppWidgetOptions(id)
                // Launcher options describe both orientations. Portrait uses
                // the taller bound; the landscape minimum can hide half the
                // agenda even when the visible widget has plenty of space.
                val height=if(context.resources.configuration.orientation==Configuration.ORIENTATION_PORTRAIT)
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,240)
                    else options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,240)
                val rows=if(height<220)2 else 4
                val view=views(context,state.cache,unlocked,!state.needsLogin,rows)
                if(unlocked!=WidgetVisibility.unlocked(context)){WidgetVisibility.transition(context);return}
                manager.updateAppWidget(id,view)
            }
        }
        fun views(context:Context,cache:Cache,unlocked:Boolean,authenticated:Boolean=true,rows:Int=4):RemoteViews {
            val view=RemoteViews(context.packageName,R.layout.upcoming_widget)
            val now=Clock.System.now();val zone=TimeZone.currentSystemDefault();val today=now.toLocalDateTime(zone).date
            val open=PendingIntent.getActivity(context,42,Intent(context,MainActivity::class.java).putExtra("open_page","Calendar"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            for(id in listOf(R.id.widget_brand,R.id.widget_title,R.id.widget_tasks))view.setOnClickPendingIntent(id,open)
            val refresh=PendingIntent.getBroadcast(context,43,Intent(context,WidgetRefreshReceiver::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            view.setOnClickPendingIntent(R.id.widget_footer,refresh)
            val all=upcomingAgenda(cache,now,zone)
            val agenda=all.take(rows)
            view.setTextViewText(R.id.widget_title,"Upcoming · ${today.monthNumber}/${today.dayOfMonth}")
            val show=widgetMayShowTitles(cache,unlocked,authenticated)
            if(show){
                val content=agenda.joinToString("\n\n") { item->
                    val time=Instant.fromEpochSeconds(item.at).toLocalDateTime(zone)
                    val day=if(time.date==today)"Today" else "${time.monthNumber}/${time.dayOfMonth}"
                    val label=if(item.label=="Event"||item.label=="Now")"$day ${time.hour.toString().padStart(2,'0')}:${time.minute.toString().padStart(2,'0')}" else "$day · ${item.label}"
                    "$label  ${item.title.take(100)}"
                }.ifBlank {
                    focusTasks(cache,today,now.epochSeconds).filter { it.first.record.data.text("due").isBlank() && it.first.record.data.text("planned_for").isBlank() }.take(rows).joinToString("\n\n") { "No date · ${it.first.record.data.text("title").take(100)}" }.ifBlank { "Nothing coming up in the next 7 days" }
                }
                view.setTextViewText(R.id.widget_tasks,content)
                view.setInt(R.id.widget_tasks,"setMaxLines",rows*3)
            } else view.setTextViewText(R.id.widget_tasks,widgetHiddenLabel(cache,unlocked,authenticated)+"\nWidget visibility is independent of the optional app lock.")
            view.setTextViewText(R.id.widget_footer,widgetFooterLabel(context,show,cache,unlocked,authenticated))
            view.setOnClickPendingIntent(R.id.widget_footer,widgetRefreshIntent(context,cache,authenticated))
            return view
        }
        fun pin(context:Context):Boolean {
            val manager=context.getSystemService(AppWidgetManager::class.java)
            return manager.isRequestPinAppWidgetSupported&&manager.requestPinAppWidget(ComponentName(context,UpcomingWidget::class.java),null,null)
        }
    }
}

class WidgetRefreshReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        val pending=goAsync();val app=context.applicationContext as FieldNotesApplication
        app.scope.launch(Dispatchers.IO){
            try{
                // Record the tap and redraw from the cache first, so the footer
                // says Syncing… before any network work starts.
                WidgetSync.begin(context)
                if(withTimeoutOrNull(4_000){app.initialized.await();true}==true)WidgetSync.renderAll(context)
                WidgetRefreshWorker.enqueue(context)
            }
            catch(e:CancellationException){throw e}
            catch(_:Exception){WidgetSync.finish(context,"offline");runCatching{WidgetSync.renderAll(context)}}
            finally{pending.finish()}
        }
    }
}
/** One user-requested refresh. Its result is shown on the widget; it never
 * raises an app-wide delivery notification and never retries on its own. */
class WidgetRefreshWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun getForegroundInfo():ForegroundInfo {
        // Used only when Android runs expedited work as a short foreground job (API < 31).
        Alerts.connectionChannel(applicationContext)
        return ForegroundInfo(93,androidx.core.app.NotificationCompat.Builder(applicationContext,Alerts.CONNECTION).setSmallIcon(R.drawable.ic_field_notes)
            .setContentTitle("Field Notes").setContentText("Syncing widget with home…").setOngoing(true).setSilent(true)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_SECRET).build())
    }
    override suspend fun doWork():Result {
        val app=applicationContext as FieldNotesApplication
        val outcome=try {
            if(withTimeoutOrNull(20_000){app.initialized.await();true}!=true||!app.model.state.value.ready)"timeout"
            else {
                val state=app.model.state.value
                when {
                    state.connectionPaused->"paused"
                    state.needsLogin||state.cache.token==null->"login"
                    else->withTimeoutOrNull(45_000){app.model.syncAndReport()} ?: "timeout"
                }
            }
        } catch(e:CancellationException){throw e} catch(_:Exception){"offline"}
        WidgetSync.finish(applicationContext,outcome)
        withTimeoutOrNull(10_000){WidgetSync.renderAll(applicationContext).join()}
        return Result.success()
    }
    companion object {
        /** [automatic] is retained for source compatibility; widgets no longer
         * start network work on their own. Background mode keeps them current. */
        @Suppress("UNUSED_PARAMETER")
        fun enqueue(context:Context,automatic:Boolean=false) {
            WorkManager.getInstance(context).enqueueUniqueWork("field-notes-widget-refresh",ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<WidgetRefreshWorker>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build())
        }
    }
}
