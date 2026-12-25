package org.fieldnotes.app

import android.content.Context
import androidx.work.*
import java.util.concurrent.TimeUnit
import org.fieldnotes.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Scheduled catch-up. It does the checking in periodic mode; in live mode it is
 * a second watchdog that notices a lost alarm or a stopped service. */
class CatchUpWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    override suspend fun doWork():Result {
        val app=applicationContext as FieldNotesApplication
        app.initialized.await()
        val state=app.model.state.value
        if(!state.ready)return Result.retry()
        UpdateWatch.tend(app,scheduledWork=true)
        if(!LocalAlarms.reconcileSafely(applicationContext,true))return Result.retry()
        if(app.model.state.value.online||app.model.state.value.cache.compatibility?.blocked==true)try{app.updates.prepareBackground()}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){/* The next run retries; App updates shows its own state. */}
        // Wait for the launcher publication; a cached process can be frozen as soon as work returns.
        kotlinx.coroutines.withTimeoutOrNull(10_000){WidgetSync.renderAll(applicationContext).join()}
        return Result.success()
    }
    companion object {
        private val scheduling=Mutex()
        suspend fun schedule(context:Context,preferences:Preferences)=scheduling.withLock {withContext(Dispatchers.IO){
            val work=WorkManager.getInstance(context)
            if(!preferences.backgroundSync&&!preferences.reminders&&!preferences.liveUpdates)work.cancelUniqueWork("field-notes-catch-up")
            else work.enqueueUniquePeriodicWork("field-notes-catch-up",ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<CatchUpWorker>(15,TimeUnit.MINUTES).setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build())
            Unit
        }}
    }
}
