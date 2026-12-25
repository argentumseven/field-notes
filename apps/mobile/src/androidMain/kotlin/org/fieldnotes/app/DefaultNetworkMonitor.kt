package org.fieldnotes.app

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Observe Android's permitted default network. Never bind around VPN/lockdown,
 * create a VPN service, alter routes, or replace the enrolled phone identity. */
internal class DefaultNetworkMonitor(private val app:FieldNotesApplication):ConnectivityManager.NetworkCallback() {
    @Volatile private var current:Network?=null
    override fun onAvailable(network:Network) {
        if(current==network)return
        current=network
        app.scope.launch {
            app.initialized.await()
            // A handover reports several networks, each briefly without a route.
            // Wait until one has settled instead of failing on every step.
            delay(if(app.uiVisible)800 else 4_000)
            if(current==network)app.model.launch{UpdateWatch.networkChanged(app)}
        }
    }
    override fun onLost(network:Network){if(current==network)current=null}
    fun start() {
        try{app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(this)}
        catch(_:Exception){app.deliveryError.value="Network-change monitoring is unavailable. Open-app refresh and manual sync remain available."}
    }
}
