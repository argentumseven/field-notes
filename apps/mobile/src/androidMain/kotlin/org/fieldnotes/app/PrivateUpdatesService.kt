package org.fieldnotes.app

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import org.fieldnotes.domain.*

/** User-visible, Google-free notification transport. This is not a VPN service.
 * It keeps the process ready and runs timely checks while the screen is on; with
 * the screen off it sleeps until [UpdateWatch]'s alarm. */
class PrivateUpdatesService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var work:Job?=null
    private var shown=BACKGROUND_NOTICE
    override fun onBind(intent:Intent?)=null
    private fun notice(text:String):Notification {
        val open=PendingIntent.getActivity(this,91,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,92,Intent(this,PrivateUpdatesService::class.java).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this,Alerts.CONNECTION).setSmallIcon(R.drawable.ic_field_notes)
            .setContentTitle("Field Notes").setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE).setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .addAction(0,"Stop background updates",stop).build()
    }
    override fun onCreate(){
        super.onCreate()
        running=true
        // Meet Android's foreground deadline before other channel/binder setup
        // or coroutine work.
        Alerts.connectionChannel(this)
        startForeground(NOTICE,notice(shown))
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        startForeground(NOTICE,notice(shown))
        val app=application as FieldNotesApplication
        if(intent?.action=="stop"){
            work?.cancel()
            scope.launch {
                try {
                    app.initialized.await()
                    app.model.preferences(app.model.state.value.cache.preferences.copy(liveUpdates=false))
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) {
                    app.deliveryError.value="Background mode stopped, but its preference could not be saved. Free storage and review settings before restarting."
                } finally { stopSelf() }
            }
            return START_NOT_STICKY
        }
        if(work?.isActive==true)UpdateWatch.nudge()
        else work=scope.launch {
            app.initialized.await()
            while(isActive){
                val state=app.model.state.value
                if(!backgroundChecksWanted(state)||!state.cache.preferences.liveUpdates){stopSelf();break}
                if(UpdateWatch.dueIn(app)<=0)UpdateWatch.check(app)
                val text=backgroundNotice(app.model.state.value,kotlinx.datetime.Clock.System.now().epochSeconds,android.text.format.DateFormat.is24HourFormat(app))
                // Re-post the ongoing notification only when its text changes.
                if(text!=shown){shown=text;getSystemService(NotificationManager::class.java).notify(NOTICE,notice(text))}
                // Timers stop while the phone sleeps, so they serve a lit screen
                // only. Otherwise the watchdog alarm or the screen ends the wait.
                UpdateWatch.awaitChange(if(UpdateWatch.interactive(app))UpdateWatch.dueIn(app).coerceAtLeast(1_000) else null)
            }
        }
        return START_STICKY
    }
    override fun onDestroy(){running=false;work?.cancel();scope.cancel();super.onDestroy()}
    companion object {
        private const val NOTICE=90
        @Volatile var running=false
            private set
        fun start(context:Context):Boolean {
            if(Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return false
            return try { ContextCompat.startForegroundService(context,Intent(context,PrivateUpdatesService::class.java));true }
            catch(_:IllegalStateException){false}catch(_:SecurityException){false}
        }
        fun stop(context:Context){
            // Android matches service intents by component, not object identity.
            val serviceIntent=Intent(context,PrivateUpdatesService::class.java)
            context.stopService(serviceIntent)
        }
    }
}

class StartupReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action!=Intent.ACTION_BOOT_COMPLETED&&intent.action!=Intent.ACTION_MY_PACKAGE_REPLACED)return
        val pending=goAsync();val app=context.applicationContext as FieldNotesApplication
        app.scope.launch {
            try {
                app.initialized.await()
                CatchUpWorker.schedule(context,app.model.state.value.cache.preferences)
                LocalAlarms.reconcileSafely(context,true);CalendarWidget.refresh(context)
                // Android clears alarms on reboot. A refused service start needs
                // no notice: the watchdog keeps checking without it.
                withTimeoutOrNull(30_000){UpdateWatch.tend(app)}
            }catch(e:CancellationException){throw e}
            catch(_:Exception){runCatching{UpdateWatch.arm(app)}}
            finally{pending.finish()}
        }
    }
}
