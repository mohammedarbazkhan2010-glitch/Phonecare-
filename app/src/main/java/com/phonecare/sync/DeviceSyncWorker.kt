package com.phonecare.sync

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.phonecare.consent.ConsentStore
import com.phonecare.consent.Scope
import org.json.JSONObject

/**
 * Periodic background sync (WorkManager, min 15 min). Only collects scopes the owner
 * has granted to at least one active controller. Payload is encrypted per controller
 * with E2EE before leaving the device (transport wiring is a TODO).
 */
class DeviceSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val consent = ConsentStore(applicationContext)
        val grants = consent.activeAccess()
        if (grants.isEmpty()) return Result.success()   // nobody authorized: collect nothing

        for (pairingId in grants.map { it.pairingId }.distinct()) {
            val payload = JSONObject()
            if (consent.isAllowed(pairingId, Scope.BATTERY)) payload.put("battery", battery())
            if (consent.isAllowed(pairingId, Scope.NETWORK)) payload.put("network", network())
            // LOCATION: only with ACCESS_BACKGROUND_LOCATION granted and the sharing notification shown.
            // TODO: location via FusedLocationProviderClient when Scope.LOCATION is allowed.
            if (payload.length() > 0) {
                // TODO: E2EE.encrypt(sessionKey, payload.toString().toByteArray(), aad) -> relay/FCM
                consent.audit("SYNC sent ${payload.keys().asSequence().toList()} to $pairingId")
            }
        }
        return Result.success()
    }

    private fun battery(): JSONObject {
        val i: Intent? = applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val health = i?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1
        val plugged = i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return JSONObject().put("pct", level * 100 / scale)
            .put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
            .put("plugged", plugged).put("health", health)
            .put("tempC", (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0)
    }

    private fun network(): JSONObject {
        val cm = applicationContext.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        return JSONObject()
            .put("connected", caps != null)
            .put("wifi", caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
            .put("cellular", caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true)
    }
}
