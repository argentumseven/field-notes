package org.fieldnotes.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.work.Configuration
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.fieldnotes.domain.backgroundChecksWanted
import org.fieldnotes.domain.backgroundUpdateMode
import org.fieldnotes.domain.isLegacyDeliveryNoise
import org.fieldnotes.domain.resolvedVolumeWarning
import org.fieldnotes.domain.Workspace
import org.fieldnotes.platform.AndroidTransport
import org.fieldnotes.platform.AndroidVault
import java.util.UUID

class FieldNotesApplication : Application(), Configuration.Provider {
    // WorkManager's automatic ContentProvider initializer blocks application
    // startup. Keep its existing database/jobs, initializing on demand on IO.
    override val workManagerConfiguration:Configuration
        get()=Configuration.Builder().build()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var transport: AndroidTransport
    lateinit var vault: AndroidVault
    lateinit var model: Workspace
    val updates by lazy { ApkUpdates(this) }
    val files by lazy { PortableFiles(this) }
    @Volatile var uiVisible=false
    val deliveryError=MutableStateFlow<String?>(null)
    val deliveryPersistenceError=MutableStateFlow<String?>(null)
    val initialized = CompletableDeferred<Unit>()
    private val deliveryHealthLock=Mutex()
    internal suspend fun dismissDeliveryIssue(expectedDigest:String)=withContext(Dispatchers.IO) {
        val current=deliveryError.value
        if(current!=null&&Alerts.digest(current)==expectedDigest)deliveryError.compareAndSet(current,null)
        persistDeliveryHealth()
    }
    private suspend fun persistDeliveryHealth()=deliveryHealthLock.withLock {
        var message=deliveryError.value
        if(isLegacyDeliveryNoise(message)||resolvedVolumeWarning(message,model.state.value.cache.preferences)) {
            deliveryError.compareAndSet(message,null);message=deliveryError.value
        }
        val bytes=message.orEmpty().take(800).encodeToByteArray()
        try{vault.writeEffect("delivery-health",bytes);deliveryPersistenceError.value=null}
        catch(_:Exception){deliveryPersistenceError.value="Delivery status could not be saved. Free local storage; cached work is retained."}
        finally{bytes.fill(0)}
        try {
            if(message!=null)Alerts.post(this,Alerts.ISSUES,"delivery-health","Field Notes needs attention",message)
            else getSystemService(android.app.NotificationManager::class.java).cancel("field-notes:"+Alerts.digest("delivery-health"),0)
            CalendarWidget.refresh(this);UpcomingWidget.refresh(this);PlannerWidget.refresh(this)
        }catch(_:Exception){/* The saved issue stays visible even when Android blocks posting. */}
    }
    override fun onCreate() {
        super.onCreate()
        transport = AndroidTransport(); vault = AndroidVault(this)
        model = Workspace(transport, vault, { UUID.randomUUID().toString() }, scope)
        scope.launch { try { model.initialize() } finally { initialized.complete(Unit) } }
        DefaultNetworkMonitor(this).start()
        scope.launch(Dispatchers.IO) {
            initialized.await()
            try { AlarmAudio.restore(this@FieldNotesApplication);NotificationAudio.restore(this@FieldNotesApplication) }catch(_:Exception){deliveryError.value="Previous alarm volume needs review. Open Android sound settings."}
            try {
                val previous=vault.readEffect("delivery-health")
                if(previous!=null){try{if(deliveryError.value==null)deliveryError.value=previous.decodeToString().takeIf {it.isNotBlank()&&!isLegacyDeliveryNoise(it)}}finally{previous.fill(0)}}
            }catch(_:Exception){deliveryPersistenceError.value="Delivery status could not be read. Check local storage."}
            LocalAlarms.reconcileSafely(this@FieldNotesApplication)
            deliveryError.collect { persistDeliveryHealth() }
        }
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!::model.isInitialized) return
                WidgetVisibility.transition(context,intent.action)
                if (intent.action==Intent.ACTION_USER_PRESENT||intent.action==Intent.ACTION_SCREEN_ON) UpdateWatch.glance(this@FieldNotesApplication,unlocked=intent.action==Intent.ACTION_USER_PRESENT)
            }
        // These are protected system actions. Exporting also admits privileged
        // system senders outside UID 1000; ordinary apps cannot forge them.
        }, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_USER_PRESENT);addAction(Intent.ACTION_USER_UNLOCKED);addAction(Intent.ACTION_USER_FOREGROUND) }, ContextCompat.RECEIVER_EXPORTED)
        // Every process start re-arms the watchdog; pausing, signing out or
        // choosing Manual cancels it.
        scope.launch { initialized.await(); model.state.map{backgroundChecksWanted(it) to backgroundUpdateMode(it.cache.preferences)}.distinctUntilChanged().collect { runCatching{UpdateWatch.arm(this@FieldNotesApplication)};UpdateWatch.nudge() } }
        // StateFlow conflates new states while this work completes. Do not cancel
        // reconciliation between saving its intent and installing the OS alarms.
        scope.launch { initialized.await(); model.state.map{it.cache}.distinctUntilChanged().collect { cache ->
            if(resolvedVolumeWarning(deliveryError.value,cache.preferences))withContext(Dispatchers.IO){persistDeliveryHealth()}
            delay(600); withContext(Dispatchers.IO){PlannerWidget.refresh(this@FieldNotesApplication);UpcomingWidget.refresh(this@FieldNotesApplication);CalendarWidget.refresh(this@FieldNotesApplication)};try{SharedAdditions.reconcile(this@FieldNotesApplication)}catch(_:Exception){deliveryPersistenceError.value="Shared-addition notification delivery needs attention. Saved content is kept."};LocalAlarms.reconcileSafely(this@FieldNotesApplication) } }
    }
}
