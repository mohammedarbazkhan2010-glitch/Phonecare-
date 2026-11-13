package com.phonecare.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.phonecare.consent.ConsentStore
import com.phonecare.consent.Scope

/**
 * Camera/mic session. Two ways to start, both from the owner tapping a button while the
 * app is visible (Android 11+/14 requirement):
 *  - One-time Approve: one short session.
 *  - "Turn on Live access": owner approves once; the service stays on until the grant's
 *    expiry (max 30 days, set by owner) so the controller needs no new approval each time.
 * Always: persistent notification with Stop, system camera/mic indicator, a notice each
 * time capture starts, and an audit entry. Revoking the grant stops it immediately.
 * Never started silently from a push message, alarm or background worker.
 */
class MediaSessionService : Service() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSession(); return START_NOT_STICKY }

        val scope = Scope.valueOf(intent?.getStringExtra(EXTRA_SCOPE) ?: return stopAndExit())
        val endAt = intent.getLongExtra(EXTRA_END_AT, 0L)
        val who = intent.getStringExtra(EXTRA_WHO) ?: "a controller"
        val remaining = endAt - System.currentTimeMillis()
        if (remaining <= 0) return stopAndExit()   // no valid approval -> refuse

        val type = if (scope == Scope.CAMERA_LIVE) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                   else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        startForeground(NOTIF_ID, notification(scope, who), type)
        ConsentStore(this).audit("MEDIA SESSION START $scope for $who")

        // TODO: start capture + WebRTC (DTLS-SRTP) here.
        handler.postDelayed({ stopSession() }, remaining)
        return START_NOT_STICKY
    }

    private fun stopAndExit(): Int { stopSession(); return START_NOT_STICKY }

    private fun stopSession() {
        handler.removeCallbacksAndMessages(null)
        ConsentStore(this).audit("MEDIA SESSION END")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(scope: Scope, who: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Live camera/mic", NotificationManager.IMPORTANCE_HIGH))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, MediaSessionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val what = if (scope == Scope.CAMERA_LIVE) "camera" else "microphone"
        return Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Your $what is being shared")
            .setContentText("With $who. Tap Stop to end now.")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.phonecare.STOP_MEDIA"
        const val EXTRA_SCOPE = "scope"; const val EXTRA_END_AT = "endAt"; const val EXTRA_WHO = "who"
        private const val CH = "media_session"; private const val NOTIF_ID = 42

        /** Call only from the Approve button's click handler. */
        fun start(ctx: Context, scope: Scope, endAt: Long, who: String) =
            ctx.startForegroundService(Intent(ctx, MediaSessionService::class.java)
                .putExtra(EXTRA_SCOPE, scope.name).putExtra(EXTRA_END_AT, endAt).putExtra(EXTRA_WHO, who))
    }
}
