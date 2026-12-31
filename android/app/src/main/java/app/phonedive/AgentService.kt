package app.phonedive

import androidx.annotation.RequiresApi
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Core Accessibility Service owning the session:
 * - Android 13+ onCreateInputMethod() for reliable AccessibilityInputConnection typing
 * - Hardware Volume-Down Walkie-Talkie PTT & double-press Emergency Stop (onKeyEvent)
 * - Instant touch takeover (TYPE_TOUCH_INTERACTION_START)
 * - Teach-by-Showing live Accessibility recorder
 * - Auto-resume after vivo pauses Accessibility in Settings
 */
class AgentService : AccessibilityService(), Voice.Listener {
    lateinit var prefs: Prefs
    lateinit var memory: Memory
    lateinit var screen: Screen
    lateinit var executor: Executor
    lateinit var overlay: Overlay
    lateinit var voice: Voice
    lateinit var wake: WakeWord
    lateinit var agent: Agent
    lateinit var apps: Apps
    lateinit var projectionStream: MediaProjectionStream
    private val uncaught = CoroutineExceptionHandler { _, e -> L.w(TAG, "uncaught service coroutine error: ${e.message ?: e.javaClass.simpleName}") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + uncaught)

    @Volatile var lastEventAt = 0L
    @Volatile var windowSerial = 0
    @Volatile var contentSerial = 0
    @Volatile var ownTouchUntil = 0L
    @Volatile var micHealthy = true
    @Volatile var voiceSessionActive = false
    @Volatile var editorBinding: EditorBinding? = null
    @Volatile var pendingProjectionIntent: Intent? = null
    private var treeRefreshJob: kotlinx.coroutines.Job? = null
    private var screenOffRegistered = false
    // Standby captures only the local keyword. Never keep screen sharing, cloud audio or a task alive on the lock screen.
    private var localStandby = false
    private var wakeDeadline = 0L
    private var wakeMonitor: kotlinx.coroutines.Job? = null
    private var unlockRecovery: kotlinx.coroutines.Job? = null
    private var wakeInvalid = false
    private var restoreAttemptAt = 0L
    private var standbyCpu: android.os.PowerManager.WakeLock? = null
    private var foregroundRequestedAt = 0L
    private var restoreInProgress = false
    val sessionActive: Boolean get() = sessionOn || localStandby
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    wakeDeadline = 0L
                    unlockRecovery?.cancel()
                    if (sessionOn) {
                        if ((prefs.lockedWakeStandby || prefs.persistentWake) && prefs.micMode == "wake") pauseForLocalStandby()
                        else endSession("screen locked")
                    }
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    // SCREEN_ON also covers phones with no secure keyguard. USER_PRESENT follows
                    // the actual unlock on secured phones. Never resume tools before unlock.
                    releaseStandbyCpu()
                    if (!localStandby) { restorePersistentWake(); return }
                    unlockRecovery?.cancel()
                    unlockRecovery = scope.launch {
                        repeat(8) {
                            delay(250)
                            if (!localStandby || resumeUnlockedStandby()) return@launch
                        }
                    }
                }
            }
        }
    }
    private var sessionId = 0L
    var sessionOn = false
        private set

    /** Android's own message when it hides an app from a screen share, in the language of the phone. */
    private val hiddenFromShareText: String?
        get() = runCatching {
            val res = android.content.res.Resources.getSystem()
            res.getString(res.getIdentifier("screen_not_shared_sensitive_content", "string", "android"))
        }.getOrNull()

    /** The app below PhoneDive's own card and pill. */
    fun frontApp(): String? {
        val root = rootInActiveWindow?.packageName?.toString()
        if (root != null && root != packageName) return root
        return runCatching { windows }.getOrDefault(emptyList())
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }?.root?.packageName?.toString() ?: root
    }

    fun isDeviceInteractiveAndUnlocked(): Boolean {
        val km = getSystemService(android.app.KeyguardManager::class.java)
        val pm = getSystemService(android.os.PowerManager::class.java)
        return km?.isKeyguardLocked != true && pm?.isInteractive != false
    }

    fun checkExecutionHealth(voiceRequired: Boolean = voiceSessionActive): ExecutionHealthVerdict {
        if (!isDeviceInteractiveAndUnlocked()) {
            return ExecutionHealthVerdict.Paused("screen is locked or off")
        }
        return ExecutionHealthGate.check(
            screenReady = instance != null && (rootInActiveWindow != null || projectionStream.isActive),
            inputReady = instance != null && sessionOn,
            voiceRequired = voiceRequired,
            micHealthy = micHealthy,
        )
    }

    private fun scheduleBackgroundTreeRefresh() {
        if (!sessionOn || !::screen.isInitialized) return
        treeRefreshJob?.cancel()
        treeRefreshJob = scope.launch(Dispatchers.Default) {
            delay(90)
            screen.refreshCacheInBackground()
        }
    }

    // Volume-Down Walkie-Talkie PTT & Double-Tap Emergency Stop state.
    private var volDownAt = 0L
    private var lastVolPressAt = 0L
    private var volPttActive = false

    override fun onServiceConnected() {
        L.init(filesDir)
        prefs = Prefs(this)
        memory = Memory(this)
        screen = Screen(this)
        executor = Executor(this)
        overlay = Overlay(this)
        apps = Apps(this)
        projectionStream = MediaProjectionStream(this)
        voice = Voice(this, prefs, this)
        wake = WakeWord(this, { prefs.arabicWakeWord }, { onWakeWordDetected() }) {
            wakeInvalid = true
            if (localStandby) endSession("custom wake phrase not enrolled")
            else if (sessionOn) {
                overlay.state(AgentState.IDLE)
                overlay.agentText(Strings.of(this, prefs).getString(R.string.wake_ar_unavailable), 6000)
            }
        }
        agent = Agent(this)
        instance = this
        onStateChanged?.invoke()
        if (BuildConfig.DEBUG) {
            registerReceiver(debug, IntentFilter(DEBUG_ACTION), "android.permission.DUMP", null, Context.RECEIVER_EXPORTED)
        }
        TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
        L.i(TAG, "PhoneDive 10x service connected")
        // The setup sent the user to the Accessibility settings. Bring PhoneDive back for the next step.
        // The switch works, so a later visit to the setup needs only the last step of the guide.
        prefs.restrictedStage = 2
        val sentAt = prefs.accessSetupAt
        if (sentAt != 0L) {
            prefs.accessSetupAt = 0L
            if (System.currentTimeMillis() - sentAt < 10 * 60_000L) {
                runCatching {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    ))
                }.onFailure { L.i(TAG, "return to setup failed: ${it.message}") }
            }
        }
        if (prefs.persistentWake) {
            // The bound assistant invokes recovery too; a restored accessibility service
            // must not launch a cloud session until the user actually calls the keyword.
            scope.launch { delay(300); restorePersistentWake() }
        } else if (prefs.resumeUntil > System.currentTimeMillis()) {
            prefs.resumeUntil = 0
            L.i(TAG, "auto-resuming session after system Settings pause")
            startSession(listenNow = false)
        }
    }

    /** Enables Android 13+ direct AccessibilityInputConnection & tracks EditorBinding for tree-less editors (Joyride pattern). */
    @RequiresApi(33)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            lastEventAt = SystemClock.uptimeMillis()
            val win = runCatching { windows.firstOrNull { it.isFocused && it.isActive } }.getOrNull()
            val pkg = attribute.packageName
            editorBinding = if (win != null && !pkg.isNullOrBlank()) {
                val cues = listOfNotNull(attribute.hintText, attribute.label, attribute.fieldName)
                    .map { it.toString().trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(" ")
                EditorBinding(win.id, pkg, attribute.inputType, cues)
            } else {
                null
            }
            // Moving between two inputs in the same window retires cached screen trees immediately.
            contentSerial++
            if (::screen.isInitialized) screen.invalidateCache()
            if (sessionOn) agent.onScreenMutated()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            editorBinding = null
            contentSerial++
            if (sessionOn) agent.onScreenMutated()
        }
    }

    /** Volume-Down Walkie-Talkie PTT (hold >220ms) & Double-Tap Emergency Stop (<380ms). */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!sessionOn || !prefs.volumePtt || event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyEvent(event)
        val now = SystemClock.uptimeMillis()
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    if (now - lastVolPressAt < 380 && (agent.busy || agent.waiting)) {
                        lastVolPressAt = 0L
                        agent.stopTask(spoken = false)
                        return true
                    }
                    volDownAt = now
                    lastVolPressAt = now
                } else if (!volPttActive && now - volDownAt > 200) {
                    volPttActive = true
                    agent.pttDown()
                    return true
                }
                if (volPttActive) return true
            }
            KeyEvent.ACTION_UP -> {
                if (volPttActive) {
                    volPttActive = false
                    agent.pttUp()
                    return true
                }
            }
        }
        return super.onKeyEvent(event)
    }

    private var lastFocusBlockAt = 0L
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg == packageName) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && isDeviceInteractiveAndUnlocked() &&
            FocusBlock(this).isBlocked(pkg) && rootInActiveWindow?.packageName?.toString() == pkg &&
            SystemClock.uptimeMillis() - lastFocusBlockAt > 800L) {
            lastFocusBlockAt = SystemClock.uptimeMillis()
            // Stop remote work before displaying the local block page.
            if (sessionActive) resetToKeyword("owner focus block")
            performGlobalAction(GLOBAL_ACTION_HOME)
            runCatching { startActivity(Intent(this, FocusBlockActivity::class.java)
                .putExtra("blocked_pkg", pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) }
            return
        }
        if(event.eventType==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && sessionOn && SanaPrivacy.privateApp(this,pkg)
            && rootInActiveWindow?.packageName?.toString()==pkg){
            endSession("private app opened")
            return
        }
        lastEventAt = SystemClock.uptimeMillis()
        when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> agent.userTouched()
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val hidden = hiddenFromShareText
                if (sessionOn && hidden != null && event.className == "android.widget.Toast" && event.text.any { it?.toString() == hidden }) {
                    agent.onHiddenFromShare()
                }
                return
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                windowSerial++
                contentSerial++
                if (::screen.isInitialized) screen.invalidateCache()
                if (sessionOn) {
                    agent.onWindowChanged()
                    scheduleBackgroundTreeRefresh()
                }
                if (memory.isRecording && pkg.isNotEmpty()) {
                    val label = runCatching {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                    }.getOrDefault(pkg)
                    memory.recordAppSwitch(pkg, label)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                contentSerial++
                if (sessionOn) {
                    agent.onScreenMutated()
                    scheduleBackgroundTreeRefresh()
                }
            }
            // Android 13 and later report a new input through onStartInput.
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> if (Build.VERSION.SDK_INT < 33) {
                contentSerial++
                if (::screen.isInitialized) screen.invalidateCache()
                if (sessionOn) agent.onScreenMutated()
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (memory.isRecording) {
                    val src = event.source
                    val label = (src?.text ?: src?.contentDescription ?: event.text.firstOrNull())?.toString()?.trim().orEmpty()
                    val vid = src?.viewIdResourceName.orEmpty()
                    val r = Rect().also { src?.getBoundsInScreen(it) }
                    val (w, h) = screen.size()
                    val gx = if (!r.isEmpty && w > 0) (r.centerX() * 1000 / w) else -1
                    val gy = if (!r.isEmpty && h > 0) (r.centerY() * 1000 / h) else -1
                    memory.recordTap(pkg, label, vid, gx, gy)
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                if (memory.isRecording) {
                    val src = event.source
                    if (src != null && !src.isPassword) {
                        val txt = event.text.firstOrNull()?.toString().orEmpty()
                        val label = (src.hintText ?: src.contentDescription)?.toString().orEmpty()
                        memory.recordText(pkg, label, src.viewIdResourceName.orEmpty(), txt)
                    }
                }
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        onStateChanged?.invoke()
        if (BuildConfig.DEBUG) runCatching { unregisterReceiver(debug) }
        if (::agent.isInitialized) {
            if (sessionActive) {
                prefs.resumeUntil = System.currentTimeMillis() + RESUME_WINDOW_MS
                Toast.makeText(
                    applicationContext,
                    Strings.of(applicationContext, prefs).getString(R.string.toast_paused_in_settings),
                    Toast.LENGTH_SHORT
                ).show()
            }
            endSession("service destroyed"); agent.shutdown(); voice.release(); wake.release()
        }
        releaseStandbyCpu()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Starts a PhoneDive session.
     * In SMART mode (default), mic starts OFF unless [listenNow]=true (e.g. triggered by Assistant/Widget)!
     * When [projectionIntent] is provided, upgrades the foreground service with `mediaProjection` so
     * Skydive gets 30 FPS hardware WebRTC video and all other providers get ~5 ms GPU screenshots.
     */
    fun startSession(listenNow: Boolean = false, projectionIntent: Intent? = null) {
        if (!isDeviceInteractiveAndUnlocked() || SanaHubActivity.visible || SanaPrivacy.privateApp(this,frontApp())) return
        if (!prefs.hasActiveCredentials || (prefs.provider == "skydive" && projectionIntent == null &&
            pendingProjectionIntent == null && !prefs.screenshotConsent)) {
            if (sessionActive) endSession("sharing permission needed")
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(intent)
            return
        }
        if (projectionIntent != null) {
            pendingProjectionIntent = projectionIntent
        }
        val withProjection = pendingProjectionIntent != null || projectionStream.isActive
        if (!sessionActive) wakeInvalid = false
        if (listenNow) { wake.stop(); overlay.hideAnswer() }
        val resumedFromStandby = localStandby
        if (resumedFromStandby) {
            localStandby = false
            wakeDeadline = 0L
            releaseStandbyCpu()
            wake.stop()
        }
        if (!sessionOn) {
            sessionId++
            sessionOn = true
            lastFault = null
            onStateChanged?.invoke()
            overlay.show()
            registerScreenLifecycle()
            val vsIntent = Intent(this, VoiceService::class.java)
                .putExtra(VoiceService.EXTRA_WITH_PROJECTION, withProjection)
            if (!resumedFromStandby || withProjection) {
                foregroundRequestedAt = SystemClock.elapsedRealtime()
                runCatching { startForegroundService(vsIntent) }
                    .onFailure { L.w(TAG, "foreground service failed: ${it.message}"); foregroundRequestedAt = 0L }
            } else {
                VoiceService.updateSessionNotification(this, false, false)
            }
            agent.warm()
            apps.preload()
            TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
            ensureWakeMonitor()
            L.i(TAG, "session started (provider=${prefs.provider}, micMode=${prefs.micMode}, projection=$withProjection)")
        } else if (projectionIntent != null) {
            val vsIntent = Intent(this, VoiceService::class.java)
                .putExtra(VoiceService.EXTRA_WITH_PROJECTION, true)
            runCatching { startForegroundService(vsIntent) }
        }
        // For non-Skydive providers, start the shared 30 FPS MediaProjection ImageReader stream if granted.
        if (prefs.provider != "skydive" && pendingProjectionIntent != null && !projectionStream.isActive) {
            val grant = pendingProjectionIntent
            pendingProjectionIntent = null
            if (grant != null) {
                val (w, h) = screen.size()
                val dpi = resources.displayMetrics.densityDpi
                val id = sessionId
                scope.launch {
                    val ready = VoiceService.awaitProjectionReady()
                    if (!sessionOn || sessionId != id || projectionStream.isActive) return@launch
                    val started = ready && projectionStream.start(grant, w, h, dpi) {
                        scope.launch {
                            if (sessionId == id && sessionOn) {
                                if (prefs.persistentWake && prefs.micMode == "wake") resetToKeyword("screen sharing stopped")
                                else endSession("screen sharing stopped")
                            }
                        }
                    }
                    if (!started) {
                        if (prefs.persistentWake && prefs.micMode == "wake") resetToKeyword("screen sharing failed")
                        else endSession("screen sharing failed")
                    }
                }
            }
        }
        // Local wake standby must not start a provider connection before an actual request.
        if (prefs.micMode == "wake" && !listenNow) {
            agent.stopLive()
            voice.stop()
            armWakeIfEnabled()
            return
        }
        if ((prefs.provider == "skydive" && prefs.skydiveSignedIn) ||
            (prefs.provider == "gemini_live" && !prefs.geminiKey.isNullOrBlank()) ||
            (prefs.provider == "openai_realtime" && !prefs.openaiKey.isNullOrBlank())) {
            if (agent.startLiveIfSelected()) {
                if (listenNow) agent.liveClient?.setMicActive(true)
                else if (prefs.micMode == "wake") armWakeIfEnabled()
                return
            }
        }
        when {
            prefs.micMode == "live" -> {
                wake.stop()
                voice.start(oneShot = false)
                overlay.state(AgentState.LISTENING)
            }
            prefs.micMode == "type" -> {
                wake.stop()
                voice.stop()
                overlay.state(AgentState.IDLE)
                if (listenNow) overlay.showCommandBar()
            }
            listenNow -> {
                wake.stop()
                voice.start(oneShot = true)
                overlay.state(AgentState.LISTENING)
            }
            prefs.micMode == "wake" -> {
                voice.stop()
                armWakeIfEnabled()
            }
            else -> {
                wake.stop()
                voice.stop()
                overlay.state(AgentState.IDLE)
            }
        }
    }

    /** Call after the provider, the Live model, or the microphone mode changes. It restarts the listening setup. */
    fun applySettings() {
        if (localStandby) {
            // Changing settings must explicitly restart the assistant rather than silently change a listening session.
            endSession("settings changed")
            return
        }
        if (!sessionOn) return
        wakeInvalid = false
        if (prefs.provider == "skydive" && projectionStream.isActive) {
            projectionStream.stop()
        }
        agent.stopLive()
        voice.stop()
        wake.stop()
        agent.warm()
        startSession(listenNow = false)
        L.i(TAG, "settings applied (provider=${prefs.provider}, micMode=${prefs.micMode}, live model=${prefs.geminiLiveModel})")
    }

    private fun resumeUnlockedStandby(): Boolean {
        if (!localStandby || !isDeviceInteractiveAndUnlocked() || !VoiceService.microphoneFgsReady) return false
        val askedWhileLocked = wakeDeadline != 0L && SystemClock.elapsedRealtime() <= wakeDeadline
        wakeDeadline = 0L
        releaseStandbyCpu()
        wake.stop()
        // Re-create the recorder even if the old recorder still claims to be running.
        startSession(listenNow = askedWhileLocked)
        return true
    }

    /** Recover only an explicitly armed session, never an opted-out or explicitly stopped one. */
    private fun ensureWakeMonitor() {
        if (wakeMonitor?.isActive == true) return
        wakeMonitor = scope.launch {
            while (sessionActive) {
                delay(2000)
                if (prefs.persistentWake && (!PersistentWakeSupport.isSelected(this@AgentService) || !PersistentWakeSupport.permissions(this@AgentService))) {
                    prefs.persistentWake = false
                    endSession("assistant or microphone permission revoked")
                    return@launch
                }
                if (localStandby && prefs.persistentWake && !isDeviceInteractiveAndUnlocked()) holdStandbyCpu()
                val decision = WakeRecovery.decide(
                    armed = sessionActive && prefs.micMode == "wake",
                    foregroundMic = VoiceService.microphoneFgsReady, trained = !wakeInvalid,
                    localStandby = localStandby, lockedStandbyAllowed = prefs.lockedWakeStandby || prefs.persistentWake,
                    unlocked = isDeviceInteractiveAndUnlocked(), detectorActive = wake.active,
                    idle = !agent.busy && !agent.waiting && !memory.isRecording && !voice.listening &&
                        agent.liveClient?.micStreaming != true,
                    wakePending = wakeDeadline != 0L && SystemClock.elapsedRealtime() <= wakeDeadline
                )
                when (decision) {
                    WakeRecovery.Decision.NONE -> Unit
                    WakeRecovery.Decision.REARM -> if (localStandby) wake.start() else armWakeIfEnabled()
                    WakeRecovery.Decision.RESUME_IDLE, WakeRecovery.Decision.RESUME_LISTENING -> resumeUnlockedStandby()
                }
            }
        }
    }

    /** Arms the offline "Hey Jarvis" detector when micMode == "wake" and the mic is otherwise idle. */
    fun armWakeIfEnabled() {
        if (wakeInvalid || !VoiceService.microphoneFgsReady || !isDeviceInteractiveAndUnlocked() || !sessionOn || prefs.micMode != "wake" || agent.busy || agent.waiting || memory.isRecording || voice.listening) return
        if (agent.liveClient?.micStreaming == true) return
        wake.start()
        overlay.state(AgentState.WAKE)
    }

    private fun onWakeWordDetected() {
        if (!sessionActive || prefs.micMode != "wake" || wakeInvalid) return
        if (localStandby) {
            if ((!prefs.lockedWakeStandby && !prefs.persistentWake) || prefs.micMode != "wake" || !VoiceService.microphoneFgsReady) {
                endSession("standby unavailable")
                return
            }
            if (isDeviceInteractiveAndUnlocked()) {
                startSession(listenNow = true)
            } else {
                // A keyword alone is NOT authorization to unlock or execute. Wait for a real user unlock.
                wakeDeadline = SystemClock.elapsedRealtime() + 15_000L
                VoiceService.updateSessionNotification(this, true, true)
                // Keep keyword-only standby. A fresh capture will be armed by the monitor.
                wake.start()
            }
            return
        }
        if (!isDeviceInteractiveAndUnlocked()) return
        if (!sessionOn || agent.busy || agent.waiting) return
        overlay.hideAnswer()
        if (agent.liveClient != null || agent.startLiveIfSelected()) {
            agent.liveClient?.setMicActive(true)
            overlay.state(AgentState.LISTENING)
        } else {
            voice.start(oneShot = true)
            overlay.state(AgentState.LISTENING)
        }
    }

    fun startRecordingMacro(name: String) {
        if (!sessionOn) startSession(listenNow = false)
        if (!sessionOn || !isDeviceInteractiveAndUnlocked()) return
        wake.stop()
        voice.stop()
        memory.startRecording(name)
        overlay.state(AgentState.RECORDING)
        overlay.detail(name.take(16))
        overlay.agentText(
            Strings.of(this, prefs).getString(R.string.macro_recording_fmt, name),
            3500
        )
    }

    private fun pauseForLocalStandby() {
        sessionOn = false
        localStandby = true
        wakeDeadline = 0L
        sessionId++
        treeRefreshJob?.cancel()
        editorBinding = null
        pendingProjectionIntent = null
        projectionStream.stop()
        memory.stopRecording(save = false)
        agent.stopLive()
        agent.stopTask(spoken = false)
        voice.stop()
        wake.stop()
        overlay.hide()
        onStateChanged?.invoke()
        VoiceService.updateSessionNotification(this, true, false)
        ensureWakeMonitor()
        if (prefs.persistentWake && !isDeviceInteractiveAndUnlocked()) holdStandbyCpu()
        if (VoiceService.microphoneFgsReady) wake.start()
        TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
    }

    fun onForegroundMicStopped() {
        if (sessionActive && prefs.micMode == "wake") {
            // Drop only the interrupted session, not the user's explicit persistent opt-in.
            endSession("foreground microphone stopped")
        }
    }

    fun onForegroundMicReady() {
        foregroundRequestedAt = 0L
        if (!sessionActive) return
        if (localStandby) {
            if (!resumeUnlockedStandby()) {
                VoiceService.updateSessionNotification(this, true, false)
                if (prefs.persistentWake) holdStandbyCpu()
                wake.start()
            }
        } else if (prefs.micMode == "wake") armWakeIfEnabled()
    }

    private fun registerScreenLifecycle() {
        if (screenOffRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(screenOffReceiver, filter)
            screenOffRegistered = true
        }
    }

    private fun holdStandbyCpu() {
        if(prefs.sanaSaver){releaseStandbyCpu();return}
        // Only while the owner opted in, the foreground mic is live, and the phone is locked/off.
        if (!prefs.persistentWake || !PersistentWakeSupport.isSelected(this@AgentService) || !localStandby ||
            !VoiceService.microphoneFgsReady || isDeviceInteractiveAndUnlocked()) return
        if (standbyCpu?.isHeld == true) return
        runCatching {
            val pm = getSystemService(android.os.PowerManager::class.java)
            standbyCpu = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "$packageName:local-wake").apply {
                setReferenceCounted(false)
                acquire(30 * 60_000L)
            }
        }
    }
    private fun releaseStandbyCpu() {
        runCatching { standbyCpu?.takeIf { it.isHeld }?.release() }
        standbyCpu = null
    }

    fun disablePersistentWakeForRoleLoss() {
        if (!prefs.persistentWake) return
        prefs.persistentWake = false
        endSession("assistant role removed")
    }

    fun restorePersistentWake() {
        if (SanaHubActivity.visible || SanaPrivacy.privateApp(this,frontApp()) || !prefs.persistentWake || restoreInProgress || !::wake.isInitialized) return
        val allowed = PersistentWakeSupport.canRestore(
            enabled = prefs.persistentWake, selected = PersistentWakeSupport.isSelected(this@AgentService),
            permissions = PersistentWakeSupport.permissions(this@AgentService), wakeMode = prefs.micMode == "wake",
            trained = !prefs.arabicWakeWord || WakeProfileStore.load(this) != null,
            credentials = prefs.hasActiveCredentials && (prefs.provider != "skydive" || prefs.screenshotConsent),
            accessConnected = instance === this
        )
        if (!allowed) return
        if (sessionActive && VoiceService.microphoneFgsReady) {
            if (localStandby && !resumeUnlockedStandby()) holdStandbyCpu()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - restoreAttemptAt < 5_000 || (foregroundRequestedAt != 0L && now - foregroundRequestedAt < 5_000)) return
        restoreAttemptAt = now
        restoreInProgress = true
        try {
            if (sessionActive && !VoiceService.microphoneFgsReady) endSession("foreground microphone stopped")
            if (isDeviceInteractiveAndUnlocked()) {
                startSession(listenNow = false)
            } else {
                // System-selected assistant and explicit permission allow a local detector
                // on the lock screen. No cloud audio, screen capture or actions here.
                sessionId++
                sessionOn = false
                localStandby = true
                wakeInvalid = false
                wakeDeadline = 0L
                registerScreenLifecycle()
                ensureWakeMonitor()
                foregroundRequestedAt = now
                runCatching {
                    startForegroundService(Intent(this, VoiceService::class.java)
                        .putExtra(VoiceService.EXTRA_WITH_PROJECTION, false))
                }.onFailure { endSession("foreground microphone stopped") }
                onStateChanged?.invoke()
            }
        } finally { restoreInProgress = false }
    }

    fun resetToKeyword(reason: String) {
        if (!prefs.persistentWake || prefs.micMode != "wake") {
            endSession(reason); return
        }
        if (!sessionActive) return
        agent.stopLive(); agent.stopTask(false); voice.stop(); wake.stop()
        pendingProjectionIntent = null
        if (!isDeviceInteractiveAndUnlocked()) pauseForLocalStandby()
        else {
            prefs.wakeStopReason = reason
            armWakeIfEnabled()
        }
    }

    fun endSession(reason: String = "unknown", notice: String? = null) {
        prefs.wakeStopReason = reason
        // Explicit Stop (or permission/training/settings changes) must never be undone by a watchdog.
        val transient = reason in setOf("service destroyed", "foreground microphone stopped", "screen locked",
            "screen sharing stopped", "screen sharing failed", "skydive ended", "private Sana hub", "private Sana workspace", "private app opened")
        if (!transient) prefs.persistentWake = false
        if (reason != "service destroyed") prefs.resumeUntil = 0
        releaseStandbyCpu()
        if (!sessionActive) return
        sessionOn = false
        localStandby = false
        wakeDeadline = 0L
        wakeMonitor?.cancel()
        wakeMonitor = null
        unlockRecovery?.cancel()
        unlockRecovery = null
        onStateChanged?.invoke()
        if (screenOffRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffRegistered = false
        }
        editorBinding = null
        pendingProjectionIntent = null
        projectionStream.stop()
        memory.stopRecording(save = false)
        agent.stopLive()
        agent.stopTask(spoken = false)
        wake.stop()
        voice.stop()
        val showPill = reason == "screen locked" || reason.contains("timed out", ignoreCase = true)
        if (notice != null) {
            overlay.showEndPill(notice, 7_000L)
        } else if (showPill) {
            overlay.showEndPill(reason)
        } else {
            overlay.hide()
        }
        stopService(Intent(this, VoiceService::class.java))
        TileService.requestListeningState(this, ComponentName(this, StartTile::class.java))
        L.i(TAG, "session ended ($reason)")
    }

    suspend fun awaitIdle(quietMs: Long = 220, maxMs: Long = 1500) {
        val start = SystemClock.uptimeMillis()
        delay(60)
        while (SystemClock.uptimeMillis() - start < maxMs) {
            // Count the quiet time from the action, not from an old event: an old event made this
            // return after 60 ms, before the new screen showed.
            if (SystemClock.uptimeMillis() - maxOf(lastEventAt, start) >= quietMs) return
            delay(35)
        }
    }

    // Voice.Listener
    override fun onSpeechStart() = agent.onSpeechStart()
    override fun onSpeech(text: String, final: Boolean, nearField: Boolean) = agent.onSpeech(text, final, nearField)
    override fun onLevel(rms: Float) { overlay.level(rms) }
    override fun onSpeechEnd() { if (overlay.state == AgentState.HEARING) overlay.state(AgentState.FINISHING) }
    override fun onListening(on: Boolean, followUp: Boolean) {
        if (!sessionOn || agent.busy || agent.waiting || memory.isRecording) return
        if (on) {
            overlay.state(if (followUp) AgentState.FOLLOW_UP else AgentState.LISTENING)
        } else if (prefs.micMode == "wake") {
            armWakeIfEnabled()
        } else {
            overlay.state(AgentState.IDLE)
        }
    }
    override fun onVoiceProblem(message: String) { overlay.agentText(message, 7000) }

    private val debug = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val relisten = intent.hasExtra("provider") || intent.hasExtra("mic_mode") || intent.hasExtra("live_model") || intent.hasExtra("openai_realtime_model") || intent.hasExtra("language_mode") || intent.hasExtra("app_language")
            intent.getStringExtra("app_language")?.let { prefs.appLanguage = it }
            intent.getStringExtra("provider")?.let { prefs.provider = it }
            intent.getStringExtra("mic_mode")?.let { prefs.micMode = it }
            intent.getStringExtra("language_mode")?.let { prefs.languageMode = it }
            intent.getStringExtra("live_model")?.let { prefs.geminiLiveModel = it }
            intent.getStringExtra("openai_realtime_model")?.let { prefs.openaiRealtimeModel = it }
            intent.getStringExtra("chatgpt_effort")?.let { prefs.setChatGptEffort(prefs.chatGptModel, it) }
            intent.getStringExtra("while_busy")?.let { prefs.whileBusy = it }
            intent.getStringExtra("live_mic")?.let { prefs.liveMicSource = it }
            intent.getStringExtra("tts_mode")?.let { prefs.ttsMode = it }
            intent.getStringExtra("model")?.let {
                when (prefs.provider) {
                    "deepseek" -> prefs.deepseekModel = it
                    "chatgpt" -> prefs.chatGptModel = it
                    "gemini_flash" -> prefs.geminiFlashModel = it
                    "gemini_live" -> prefs.geminiLiveModel = it
                    "openai_realtime" -> prefs.openaiRealtimeModel = it
                    else -> prefs.claudeModel = it
                }
            }
            intent.getStringExtra("bridge")?.let { prefs.bridgeUrl = it }
            intent.getStringExtra("deepseek_key")?.let { prefs.deepseekKey = it; L.i(TAG, "DeepSeek key saved") }
            intent.getStringExtra("gemini_key")?.let { prefs.geminiKey = it; L.i(TAG, "Gemini key saved") }
            intent.getStringExtra("openai_key")?.let { prefs.openaiKey = it; L.i(TAG, "OpenAI key saved") }
            intent.getStringExtra("languages")?.let { prefs.languages = it }
            intent.getStringExtra("stt")?.let { prefs.sttEngine = it }
            intent.getStringExtra("stt_model")?.let { prefs.sttModel = it }
            intent.getStringExtra("pause_ms")?.toIntOrNull()?.let { prefs.pauseMs = it }
            intent.getStringExtra("effort")?.let { prefs.claudeEffort = it }
            intent.getStringExtra("screenshots")?.let { prefs.screenshots = it }
            if (intent.hasExtra("speak")) prefs.speakReplies = intent.getBooleanExtra("speak", false)
            if (intent.hasExtra("yolo_mode")) prefs.yoloMode = intent.getBooleanExtra("yolo_mode", false)
            if (relisten || intent.hasExtra("yolo_mode")) applySettings()
            when (intent.getStringExtra("session")) {
                "start" -> startSession(listenNow = false)
                "listen" -> startSession(listenNow = true)
                "end" -> endSession("debug", intent.getStringExtra("notice"))
            }
            // Runs one device command, such as: key "backspace". It needs no AI account.
            intent.getStringExtra("cmd")?.let { line ->
                scope.launch {
                    val cmd = Grammar.parse(line)
                    val result = cmd?.let { executor.run(it, screen.tree(forceFresh = true)) }
                    L.i(TAG, "cmd [$line] -> ${result?.let { "${it.ok}: ${it.note}" } ?: "not a command"}")
                }
            }
            // Takes two pictures in a row, because old Android versions limit how often that works.
            if (intent.getBooleanExtra("shots", false)) scope.launch {
                repeat(2) {
                    val t0 = SystemClock.uptimeMillis()
                    val image = screen.captureClean()
                    L.i(TAG, "shot ${it + 1}: ${image?.length ?: 0} chars in ${SystemClock.uptimeMillis() - t0} ms")
                }
            }
            if (intent.getBooleanExtra("dump", false)) scope.launch {
                val t0 = SystemClock.uptimeMillis()
                val obs = screen.tree()
                L.i(TAG, "tree in ${SystemClock.uptimeMillis() - t0} ms, app ${obs.app} (${obs.pkg})\n${obs.describe()}")
            }
            intent.getStringExtra("partial")?.let { agent.onSpeech(it, false, true) }
            intent.getStringExtra("say")?.let { agent.onSpeech(it, true, true) }
            intent.getStringExtra("task")?.let { if (!sessionOn) startSession(listenNow = false); agent.handle(it) }
            if (intent.getBooleanExtra("stop", false)) agent.stopTask(spoken = false)
            // Speech-to-text test without a voice. "stt_pcm" logs the text only. "stt_pcm_run" also runs the request.
            intent.getStringExtra("stt_pcm")?.let { path -> wake.stop(); voice.testPcm(java.io.File(path), dry = true) }
            intent.getStringExtra("stt_pcm_next")?.let { path -> voice.testPcmNext(java.io.File(path)) }
            intent.getStringExtra("stt_pcm_run")?.let { path ->
                if (!sessionOn) startSession(listenNow = false)
                wake.stop()
                voice.testPcm(java.io.File(path), dry = false)
            }
            intent.getStringExtra("wake_pcm")?.let { path ->
                scope.launch(Dispatchers.IO) { L.i(TAG, "WakeWord PCM test: ${wake.testPcmFile(path)}") }
            }
        }
    }

    companion object {
        const val TAG = "PhoneDive"
        const val DEBUG_ACTION = "app.sana.personal.DEBUG"
        const val RESUME_WINDOW_MS = 15 * 60_000L
        @Volatile var instance: AgentService? = null
        @Volatile var onStateChanged: (() -> Unit)? = null
        @Volatile var lastFault: SessionFault? = null

        fun recordFault(provider: String, message: String) {
            lastFault = SessionFault.classify(provider, message)
            onStateChanged?.invoke()
        }

        fun clearFault() {
            if (lastFault != null) {
                lastFault = null
                onStateChanged?.invoke()
            }
        }
    }
}
