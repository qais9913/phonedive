package app.phonedive

/** Pure state decisions; screen lock never authorizes actions or cloud audio. */
internal object WakeRecovery {
    enum class Decision { NONE, REARM, RESUME_IDLE, RESUME_LISTENING }
    fun decide(armed: Boolean, foregroundMic: Boolean, trained: Boolean,
               localStandby: Boolean, lockedStandbyAllowed: Boolean,
               unlocked: Boolean, detectorActive: Boolean, idle: Boolean, wakePending: Boolean): Decision {
        if (!armed || !foregroundMic || !trained) return Decision.NONE
        if (localStandby && unlocked)
            return if (wakePending) Decision.RESUME_LISTENING else Decision.RESUME_IDLE
        if (detectorActive) return Decision.NONE
        if (localStandby && lockedStandbyAllowed && !unlocked) return Decision.REARM
        if (!localStandby && unlocked && idle) return Decision.REARM
        return Decision.NONE
    }
}
