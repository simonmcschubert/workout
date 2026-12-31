package io.github.simonmcschubert.workout

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager

/** Keeps a workout going with the screen off or another app in front. */
class WorkoutService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private val runner get() = (application as WorkoutApp).runner

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(this, over = !runner.active), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (!runner.listening) stopSelf()
        if (wakeLock == null) {
            // Without it the phone may sleep between packets and deliver them late.
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "workout:running")
                .apply { acquire(MAX_MS) }
        }
        // After a crash the workout is over; what was saved shows up in the app.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    companion object {
        private const val CHANNEL = "workout"
        private const val MAX_MS = 6 * 60 * 60 * 1000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, WorkoutService::class.java))
        }

        /** The workout is over, and the heart rate goes on for a minute. */
        fun update(context: Context) = context.getSystemService(NotificationManager::class.java).run {
            if (activeNotifications.isNotEmpty()) notify(1, notification(context, over = true))
        }

        private fun notification(context: Context, over: Boolean): Notification {
            val channel = NotificationChannel(CHANNEL, "Workout", NotificationManager.IMPORTANCE_LOW)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (over) "Measuring your recovery" else "Workout running")
                .setContentText(if (over) "Keep the strap on for one more minute" else "Tap to open")
                .setContentIntent(open)
                .setOngoing(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WorkoutService::class.java))
        }
    }
}
