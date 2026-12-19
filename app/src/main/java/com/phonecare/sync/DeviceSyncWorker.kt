package com.phonecare.sync

import android.content.Context
import android.provider.Settings
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.phonecare.DeviceInfo
import kotlinx.coroutines.tasks.await

class DeviceSyncWorker(
    ctx: Context,
    params: WorkerParameters
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val user = FirebaseAuth.getInstance().currentUser ?: return Result.success()

        return try {
            val snapshot = DeviceInfo.getSnapshot(applicationContext)
            val deviceId = Settings.Secure.getString(
                applicationContext.contentResolver,
                Settings.Secure.ANDROID_ID
            ) ?: "unknown_device"

            val doc = mapOf(
                "deviceId" to deviceId,
                "ownerUid" to user.uid,
                "model" to snapshot.model,
                "androidVersion" to snapshot.androidVersion,
                "batteryPercent" to snapshot.batteryPercent,
                "charging" to snapshot.charging,
                "ramUsedMb" to snapshot.ramUsedMb,
                "ramTotalMb" to snapshot.ramTotalMb,
                "storageUsedGb" to snapshot.storageUsedGb,
                "storageTotalGb" to snapshot.storageTotalGb,
                "networkConnected" to snapshot.networkConnected,
                "lastSync" to System.currentTimeMillis()
            )

            val db = FirebaseFirestore.getInstance()
            // Write to subcollection: devices/{uid}/phones/{deviceId}
            db.collection("devices")
                .document(user.uid)
                .collection("phones")
                .document(deviceId)
                .set(doc)
                .await()

            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
