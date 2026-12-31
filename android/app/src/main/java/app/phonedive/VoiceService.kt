package app.phonedive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A foreground service of type microphone / mediaProjection so Android lets PhoneDive listen and capture while another app is in front. */
class VoiceService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        projectionFgsReady.value = false
        microphoneFgsReady = false
        AgentService.instance?.onForegroundMicStopped()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            Prefs(this).persistentWake = false
            AgentService.instance?.endSession("notification")
            stopSelf()
            return START_NOT_STICKY
        }
        val prefs = Prefs(this)
        if (intent == null && (!prefs.persistentWake || !PersistentWakeSupport.isSelected(this) ||
                !PersistentWakeSupport.permissions(this) || AgentService.instance == null)) {
            stopSelf(); return START_NOT_STICKY
        }
        val notification = sessionNotification(this, false, false)
        val wantProjection = intent?.getBooleanExtra(EXTRA_WITH_PROJECTION, false) == true
        val hasMic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        var fgType = 0
        if (hasMic) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (wantProjection) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (fgType == 0) {
            L.i("PhoneDive", "voice service not started: neither microphone permission nor screen projection active")
            stopSelf()
            return START_NOT_STICKY
        }
        runCatching { startForeground(1, notification, fgType) }
            .onSuccess {
                projectionFgsReady.value = wantProjection
                microphoneFgsReady = hasMic
            }
            .onFailure {
                projectionFgsReady.value = false
                microphoneFgsReady = false
                L.i("PhoneDive", "voice service failed with type=$fgType (${it.message}); retrying mic-only")
                if (hasMic && wantProjection) {
                    runCatching { startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
                        .onSuccess { microphoneFgsReady = true }
                        .onFailure { stopSelf() }
                } else {
                    stopSelf()
                }
            }
        if (microphoneFgsReady) AgentService.instance?.onForegroundMicReady()
        return if (microphoneFgsReady && prefs.persistentWake && PersistentWakeSupport.isSelected(this))
            START_STICKY else START_NOT_STICKY
    }

    companion object {
        @Volatile var microphoneFgsReady = false
            private set
        fun updateSessionNotification(context: Context, standby: Boolean, unlock: Boolean) {
            if (!microphoneFgsReady) return
            val notification = sessionNotification(context, standby, unlock)
            runCatching { context.getSystemService(NotificationManager::class.java).notify(1, notification) }
        }
        private fun sessionNotification(context: Context, standby: Boolean, unlock: Boolean): Notification {
            val res = Strings.of(context, Prefs(context))
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, res.getString(R.string.notif_channel_session), NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val end = PendingIntent.getService(context, 1, Intent(context, VoiceService::class.java).setAction(ACTION_END), PendingIntent.FLAG_IMMUTABLE)
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_malak_notification)
                .setContentTitle(res.getString(if (standby) R.string.notif_standby_title else R.string.notif_listening_title))
                .setContentText(res.getString(when {
                    standby && unlock -> R.string.notif_standby_unlock
                    standby -> R.string.notif_standby_text
                    else -> R.string.notif_listening_text
                }))
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, res.getString(R.string.notif_action_end), end).build())
                .setOngoing(true)
                .build()
        }
        const val CHANNEL = "session"
        const val ACTION_END = "app.sana.personal.END"
        const val EXTRA_WITH_PROJECTION = "with_projection"
        val projectionFgsReady = MutableStateFlow(false)

        suspend fun awaitProjectionReady(timeoutMs: Long = 2_500L): Boolean {
            if (projectionFgsReady.value) return true
            return withTimeoutOrNull(timeoutMs) { projectionFgsReady.first { it } } == true
        }
    }
}
