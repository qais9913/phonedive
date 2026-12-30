package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersistentWakeTest {
    @Test fun onlyExplicitOptInWithSelectedRoleAndAllPermissionsRecovers() {
        assertTrue(PersistentWakeSupport.canRestore(true,true,true,true,true,true,true))
        for (i in 0..6) {
            val enabled = BooleanArray(7) { true }; enabled[i] = false
            assertFalse(PersistentWakeSupport.canRestore(enabled[0], enabled[1], enabled[2],
                enabled[3], enabled[4], enabled[5], enabled[6]))
        }
    }
}
