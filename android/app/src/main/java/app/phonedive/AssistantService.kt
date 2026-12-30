package app.phonedive

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Android Default Digital Assistant (`RoleManager.ROLE_ASSISTANT`).
 * Hold Power button or swipe up from screen corner in ANY app to summon PhoneDive immediately!
 */
class PhoneDiveVoiceInteractionService : VoiceInteractionService() {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var registered = false
    private val reconcile = object : Runnable {
        override fun run() {
            if (!ready) return
            if (Prefs(this@PhoneDiveVoiceInteractionService).persistentWake) AgentService.instance?.restorePersistentWake()
            // The OS owns the lifetime of this selected assistant. This is not an alarm
            // or a hidden microphone: the real recorder always has its foreground notification.
            main.postDelayed(this, 5_000)
        }
    }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            main.removeCallbacks(reconcile)
            main.post(reconcile)
        }
    }
    override fun onReady() {
        super.onReady()
        ready = true
        val prefs = Prefs(this)
        // Do not re-arm after the owner used Android's explicit Stop/force-stop control.
        val exit = runCatching { getSystemService(ActivityManager::class.java)
            ?.getHistoricalProcessExitReasons(packageName, 0, 1)?.firstOrNull() }.getOrNull()
        if (exit?.reason == ApplicationExitInfo.REASON_USER_REQUESTED &&
            exit.timestamp > prefs.persistentWakeArmedAt) prefs.persistentWake = false
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(screenReceiver, filter)
            registered = true
        }
        main.removeCallbacks(reconcile); main.post(reconcile)
        L.i("PhoneDive", "Default Assistant service ready")
    }
    private fun finishSupervisor() {
        ready = false
        main.removeCallbacks(reconcile)
        if (registered) { runCatching { unregisterReceiver(screenReceiver) }; registered = false }
    }
    override fun onShutdown() {
        finishSupervisor()
        if (!PersistentWakeSupport.isSelected(this)) AgentService.instance?.disablePersistentWakeForRoleLoss()
        super.onShutdown()
    }
    override fun onDestroy() {
        finishSupervisor()
        super.onDestroy()
    }
}

/** Required recognizer component for legacy assistant metadata. Not selectable for keyboard STT. */
class UnusedRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        listener.error(SpeechRecognizer.ERROR_CLIENT)
    }
    override fun onStopListening(listener: Callback) { listener.error(SpeechRecognizer.ERROR_CLIENT) }
    override fun onCancel(listener: Callback) {}
}

internal object PersistentWakeSupport {
    fun isSelected(context: Context): Boolean = runCatching {
        VoiceInteractionService.isActiveService(context, ComponentName(context, PhoneDiveVoiceInteractionService::class.java))
    }.getOrDefault(false)
    fun permissions(context: Context) =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            (android.os.Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    fun canRestore(enabled: Boolean, selected: Boolean, permissions: Boolean, wakeMode: Boolean,
                   trained: Boolean, credentials: Boolean, accessConnected: Boolean): Boolean =
        enabled && selected && permissions && wakeMode && trained && credentials && accessConnected
}

class PhoneDiveAssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = PhoneDiveAssistSession(this)
}

class PhoneDiveAssistSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val svc = AgentService.instance
        if (svc != null) {
            svc.startSession(listenNow = true)
        } else {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        hide()
    }
}
