package com.phonecare.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.phonecare.consent.ConsentStore
import com.phonecare.consent.Scope

class MediaSessionService : Service() {

    private val handler = Handler(Looper.getMainLooper())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSession()
            return START_NOT_STICKY
        }

        val scopeName = intent?.getStringExtra(EXTRA_SCOPE) ?: return stopAndExit()
        val scope = runCatching { Scope.valueOf(scopeName) }.getOrNull() ?: return stopAndExit()
        val endAt = intent.getLongExtra(EXTRA_END_AT, 0L)
        val who = intent.getStringExtra(EXTRA_WHO) ?: "owner"
        val remaining = endAt - System.currentTimeMillis()
        if (remaining <= 0) return stopAndExit()

        val type = if (scope == Scope.CAMERA_LIVE)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification(scope, who), type)
        } else {
            startForeground(NOTIF_ID, notification(scope, who))
        }

        if (scope == Scope.CAMERA_LIVE) {
            val lifecycleOwner = this as? androidx.lifecycle.LifecycleOwner
            if (lifecycleOwner != null) {
                MediaSessionManager.startCamera(this, lifecycleOwner)
            }
        } else {
            MediaSessionManager.startMic()
        }

        ConsentStore(this).audit("MEDIA SESSION START ${scope.name} for $who")
        handler.postDelayed({ stopSession() }, remaining)
        return START_NOT_STICKY
    }

    private fun stopSession() {
        MediaSessionManager.stopMic()
        MediaSessionManager.stopCamera()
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
        val what = if (scope == Scope.CAMERA_LIVE) "camera" else "microphone"
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Your $what is being shared")
            .setContentText("With $who. Tap Stop to end now.")
            .setOngoing(true)
            .addAction(0, "Stop", stop)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.phonecare.STOP_MEDIA"
        const val EXTRA_SCOPE = "scope"
        const val EXTRA_END_AT = "endAt"
        const val EXTRA_WHO = "who"
        private const val CH = "media_session"
        private const val NOTIF_ID = 42

        fun start(ctx: Context, scope: Scope, endAt: Long, who: String) {
            ctx.startForegroundService(
                Intent(ctx, MediaSessionService::class.java)
                    .putExtra(EXTRA_SCOPE, scope.name)
                    .putExtra(EXTRA_END_AT, endAt)
                    .putExtra(EXTRA_WHO, who)
            )
        }

        fun stop(ctx: Context) {
            ctx.startService(
                Intent(ctx, MediaSessionService::class.java).setAction(ACTION_STOP)
            )
        }
    }
}
