package com.phonecare.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import com.google.firebase.auth.FirebaseAuth
import com.phonecare.consent.ConsentStore
import com.phonecare.consent.Scope

class MediaSessionService : LifecycleService() {

    private val handler = Handler(Looper.getMainLooper())
    private var webRtcSession: WebRtcSession? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            stopSession()
            return START_NOT_STICKY
        }

        val scopeName = intent?.getStringExtra(EXTRA_SCOPE) ?: return stopAndExit()
        val scope = runCatching { Scope.valueOf(scopeName) }.getOrNull() ?: return stopAndExit()
        val endAt = intent.getLongExtra(EXTRA_END_AT, 0L)
        val who = intent.getStringExtra(EXTRA_WHO) ?: "owner"
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID) ?: return stopAndExit()
        val remaining = endAt - System.currentTimeMillis()
        if (remaining <= 0) return stopAndExit()

        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                   ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification(scope, who), type)
        } else {
            startForeground(NOTIF_ID, notification(scope, who))
        }

        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid != null) {
            try {
                webRtcSession?.stop()
                webRtcSession = WebRtcSession(
                    context = this,
                    uid = uid,
                    deviceId = deviceId,
                    isCamera = true,
                    onEnded = { stopSession() }
                ).also { it.start() }
            } catch (e: Exception) {
                ConsentStore(this).audit("WEBRTC START FAILED: ${e.message}")
                stopSession()
                return START_NOT_STICKY
            }
        }

        ConsentStore(this).audit("MEDIA SESSION START ${scope.name} for $who")
        handler.postDelayed({ stopSession() }, remaining)
        return START_NOT_STICKY
    }

    private fun stopSession() {
        try { webRtcSession?.stop() } catch (_: Exception) {}
        webRtcSession = null
        ConsentStore(this).audit("MEDIA SESSION END")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopAndExit(): Int {
        stopSession()
        return START_NOT_STICKY
    }

    private fun notification(scope: Scope, who: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CH, "Live camera/mic", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, MediaSessionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val what = if (scope == Scope.CAMERA_LIVE) "camera & microphone" else "microphone & camera"
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Your $what is being shared")
            .setContentText("With $who. Tap Stop to end now.")
            .setOngoing(true)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.phonecare.STOP_MEDIA"
        const val EXTRA_SCOPE = "scope"
        const val EXTRA_END_AT = "endAt"
        const val EXTRA_WHO = "who"
        const val EXTRA_DEVICE_ID = "deviceId"
        private const val CH = "media_session"
        private const val NOTIF_ID = 42

        fun start(ctx: Context, scope: Scope, endAt: Long, who: String, deviceId: String) {
            ctx.startForegroundService(
                Intent(ctx, MediaSessionService::class.java)
                    .putExtra(EXTRA_SCOPE, scope.name)
                    .putExtra(EXTRA_END_AT, endAt)
                    .putExtra(EXTRA_WHO, who)
                    .putExtra(EXTRA_DEVICE_ID, deviceId)
            )
        }

        fun stop(ctx: Context) {
            ctx.startService(
                Intent(ctx, MediaSessionService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
