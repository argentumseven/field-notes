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

/** User-visible, Google-free notification transport. This is not a VPN service. */
class PrivateUpdatesService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var work:Job?=null
    private var wake:PowerManager.WakeLock?=null
    override fun onBind(intent:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        // Meet Android's foreground deadline before other channel/binder setup
        // or coroutine work. The full controls replace this minimal status below.
        Alerts.connectionChannel(this)
        startForeground(90,Notification.Builder(this,Alerts.CONNECTION)
            .setSmallIcon(R.drawable.ic_field_notes).setContentTitle("Field Notes background updates")
            .setContentText("Starting private updates…").setOngoing(true)
            .setVisibility(Notification.VISIBILITY_SECRET).setCategory(Notification.CATEGORY_SERVICE).build())
        // Protected system broadcasts; registered only while the service runs.
        ContextCompat.registerReceiver(this,screen,IntentFilter().apply{addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_USER_PRESENT)},ContextCompat.RECEIVER_EXPORTED)
        screenRegistered=true
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val open=PendingIntent.getActivity(this,91,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,92,Intent(this,PrivateUpdatesService::class.java).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification=NotificationCompat.Builder(this,Alerts.CONNECTION).setSmallIcon(R.drawable.ic_field_notes)
            .setContentTitle("Field Notes background updates").setContentText("Private connection enabled · no Google services")
            .setContentIntent(open).setOngoing(true).setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .addAction(0,"Stop background mode",stop).build()
        startForeground(90,notification)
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
        if(work?.isActive!=true)work=scope.launch {
            app.initialized.await()
            val power=getSystemService(PowerManager::class.java)
            var unchanged=0;var failures=0;var lastStatus:String?=null;var reconciledAt=0L;var polledAt=0L
            while(isActive){
                val before=app.model.state.value
                if(!before.ready||before.connectionPaused||before.needsLogin||before.cache.token==null||!before.cache.preferences.liveUpdates){stopSelf();break}
                // Hold the CPU only for the exchange itself. Between checks the
                // phone may sleep; Field Notes only pulls, so nothing is missed
                // that the next check cannot fetch.
                if(wake==null)wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"fieldnotes:private-updates").also { it.setReferenceCounted(false) }
                wake?.acquire(60_000)
                val after=try {
                    val changed=app.model.poll()
                    polledAt=android.os.SystemClock.elapsedRealtime()
                    val current=app.model.state.value
                    // The cache observer reconciles alarms after real changes; the
                    // loop only refreshes the rolling horizon every 15 minutes.
                    if(changed||polledAt-reconciledAt>=15*60_000L){LocalAlarms.reconcileSafely(this@PrivateUpdatesService);reconciledAt=polledAt}
                    if(current.online||current.cache.compatibility?.blocked==true)app.updates.checkForUpdate(automatic=true)
                    if(current.online){failures=0;unchanged=if(changed)0 else unchanged+1}else{failures+=1;unchanged=0}
                    current
                } finally { wake?.takeIf { it.isHeld }?.release() }
                val status=when {after.cache.compatibility?.blocked==true->"App update required · saved work retained";after.problem!=null->"Needs attention · ${after.problem}";after.online->"Connected · ${after.cache.outbox.size} queued · private sync active";else->"Server unavailable · cached reminders continue · automatic retry"}
                // Re-post the ongoing notification only when its text changes.
                if(status!=lastStatus){
                    getSystemService(NotificationManager::class.java).notify(90,NotificationCompat.Builder(this@PrivateUpdatesService,Alerts.CONNECTION).setSmallIcon(R.drawable.ic_field_notes).setContentTitle("Field Notes background updates").setContentText(status).setStyle(NotificationCompat.BigTextStyle().bigText(status)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setVisibility(NotificationCompat.VISIBILITY_SECRET).addAction(0,"Stop background mode",stop).build())
                    lastStatus=status
                }
                val wait=LivePollPlan.nextDelayMillis(power.isInteractive,after.online,unchanged,failures)
                // Turning the screen on checks promptly (at most every 20 s), so a
                // widget or notification glance sees current data without
                // keeping the radio busy while the phone is in a pocket.
                withTimeoutOrNull(wait){
                    while(true){
                        nudges.receive()
                        if(android.os.SystemClock.elapsedRealtime()-polledAt>=20_000L)break
                    }
                }
            }
        }
        return START_STICKY
    }
    private val nudges=kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val screen=object:BroadcastReceiver(){ override fun onReceive(context:Context,intent:Intent){ nudges.trySend(Unit) } }
    private var screenRegistered=false
    override fun onDestroy(){if(screenRegistered)runCatching{unregisterReceiver(screen)};work?.cancel();scope.cancel();wake?.takeIf { it.isHeld }?.release();super.onDestroy()}
    companion object {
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
                val cache=app.vault.load()
                if(cache.token!=null&&!cache.preferences.connectionPaused&&cache.preferences.liveUpdates&&!PrivateUpdatesService.start(context))app.deliveryError.value="Open Field Notes to restart background updates."
                CatchUpWorker.schedule(context,cache.preferences)
                LocalAlarms.reconcileSafely(context,true);CalendarWidget.refresh(context)
            }catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;app.deliveryError.value="Background refresh could not finish. Open Settings → Connection & background to check refresh mode. Your saved content is kept."}
            finally{pending.finish()}
        }
    }
}
