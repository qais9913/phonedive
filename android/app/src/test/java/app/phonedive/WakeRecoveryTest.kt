package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeRecoveryTest {
    private fun decide(armed: Boolean = true, mic: Boolean = true, trained: Boolean = true,
                       standby: Boolean = false, allowLocked: Boolean = true,
                       unlocked: Boolean = true, active: Boolean = false,
                       idle: Boolean = true, pending: Boolean = false) =
        WakeRecovery.decide(armed, mic, trained, standby, allowLocked, unlocked, active, idle, pending)

    @Test fun unlockRestartsEvenWhenOldRecorderReportsActive() {
        assertEquals(WakeRecovery.Decision.RESUME_IDLE, decide(standby=true, active=true))
    }
    @Test fun explicitRecentWakeCanResumeListeningOnlyAfterUnlock() {
        assertEquals(WakeRecovery.Decision.RESUME_LISTENING, decide(standby=true, pending=true))
        assertEquals(WakeRecovery.Decision.REARM, decide(standby=true, unlocked=false, pending=true))
    }
    @Test fun noRestartAfterStopOrPermissionLossOrMissingProfile() {
        assertEquals(WakeRecovery.Decision.NONE, decide(armed=false, standby=true))
        assertEquals(WakeRecovery.Decision.NONE, decide(mic=false))
        assertEquals(WakeRecovery.Decision.NONE, decide(trained=false))
        assertEquals(WakeRecovery.Decision.NONE, decide(standby=true, unlocked=false, allowLocked=false))
    }
    @Test fun recoverDeadIdleDetectorButDoNotCompeteWithLiveMic() {
        assertEquals(WakeRecovery.Decision.REARM, decide())
        assertEquals(WakeRecovery.Decision.NONE, decide(idle=false))
        assertEquals(WakeRecovery.Decision.NONE, decide(active=true))
        assertEquals(WakeRecovery.Decision.NONE, decide(unlocked=false))
    }
}
