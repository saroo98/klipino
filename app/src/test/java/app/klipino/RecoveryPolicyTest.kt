package app.klipino

import app.klipino.core.*
import org.junit.Assert.*
import org.junit.Test

class RecoveryPolicyTest {
    private val ready = RecoveryOptions(setupCompleted = true, activatedBoot = 12)
    @Test fun incompleteSetupNeverAutomaticallyStarts() { assertFalse(mayRecover(RecoveryOptions(), 12)) }
    @Test fun deliberateStopWinsOverEveryBackgroundTrigger() {
        assertFalse(mayRecover(ready.copy(explicitlyStopped = true), 12, true))
    }
    @Test fun recoveryOffDoesNotBindAutomatically() { assertFalse(mayRecover(ready.copy(automatic = false), 12)) }
    @Test fun rebootOffStillAllowsSameBootReconnect() {
        val off = ready.copy(afterBoot = false)
        assertTrue(mayRecover(off, 12)); assertFalse(mayRecover(off, 13))
    }
    @Test fun rebootEnabledAllowsLaterBoot() { assertTrue(mayRecover(ready, 13)) }
    @Test fun unknownBootFailsClosedUntilExplicitSessionActivation() {
        assertFalse(mayRecover(ready, null)); assertTrue(mayRecover(ready, null, true))
    }
    @Test fun explicitStartIsIndependentOfRecoverySwitches() {
        assertTrue(mayConnect(ready.copy(automatic = false, explicitlyStopped = true), null, true, false))
        assertFalse(mayConnect(ready.copy(explicitlyStopped = true), 12, false, false))
    }
    @Test fun onlyNewUserRequestedExitsBlockRecovery() {
        assertTrue(isNewUserStop(30, true, 20, 25))
        assertFalse(isNewUserStop(30, false, 20, 25))
        assertFalse(isNewUserStop(30, true, 30, 0))
        assertFalse(isNewUserStop(30, true, 20, 30))
    }
    @Test fun verifiedRecentsRemovalDoesNotStopTheIndependentRecorder() {
        assertFalse(isNewUserStop(30, true, 20, 0,"[REMOVE TASK] remove task"))
        assertFalse(isNewUserStop(30, true, 20, 0,"remove task"))
        assertTrue(isNewUserStop(30, true, 20, 0,"[stop app] fully stop app by user request"))
        assertTrue(isNewUserStop(30, true, 20, 0,null))
        assertTrue(isNewUserStop(30, true, 20, 0,"unrecognized OEM remove task exit"))
    }
    @Test fun verifiedPackageReplacementDoesNotBecomeAnOwnerStop() {
        for (pkg in listOf("app.klipino","app.klipino.validation")) {
            val replacement="stop $pkg due to installPackageLI"
            assertFalse(isDeliberateUserStop(true,replacement,pkg))
            assertFalse(isNewUserStop(30,true,20,0,replacement,pkg))
            assertTrue(isDeliberateUserStop(true,"stop $pkg due to from pid 1234",pkg))
            assertTrue(isDeliberateUserStop(true,"[stop app] fully stop app by user request",pkg))
            assertTrue(isDeliberateUserStop(true,null,pkg))
            assertTrue(isDeliberateUserStop(true,"stop other.package due to installPackageLI",pkg))
            assertTrue(isDeliberateUserStop(true,replacement+" unknown OEM suffix",pkg))
        }
        assertTrue(isDeliberateUserStop(true,"stop app.klipino due to installPackageLI"))
    }
    // Exits as One UI and HyperOS recorded them on the phones; update = the package's lastUpdateTime.
    private val update = 1_797_453_941_560L
    private val pkg = "app.klipino"
    @Test fun theUpdatesOwnForceStopIsNotTheUsersStop() {
        // One UI ended a process started during the update 462 ms (and in another run 1.1 s) after it.
        assertFalse(isNewUserStop(update + 462, true, 20, 0, "stop $pkg due to pkg removed", pkg, update))
        assertFalse(isNewUserStop(update + 1_100, true, 20, 0, "stop $pkg due to pkg removed", pkg, update))
        // Not tied to the description: an unknown one inside the window is the update's too.
        assertFalse(isNewUserStop(update - 3, true, 20, 0, null, pkg, update))
        assertFalse(isNewUserStop(update + UPDATE_KILL_AFTER_MS, true, 20, 0, "unknown", pkg, update))
        assertFalse(isNewUserStop(update - UPDATE_KILL_BEFORE_MS, true, 20, 0, "unknown", pkg, update))
    }
    @Test fun theUsersForceStopWithoutAnUpdateStillStops() {
        assertTrue(isNewUserStop(update + 60_000, true, 20, 0, "stop $pkg due to from pid 11554", pkg, update))
        assertTrue(isNewUserStop(update + 60_000, true, 20, 0, "stop $pkg due to from process:25732", pkg, update))
        assertTrue(isNewUserStop(update + UPDATE_KILL_AFTER_MS + 1, true, 20, 0, "stop $pkg due to pkg removed", pkg, update))
        assertTrue(isNewUserStop(update - UPDATE_KILL_BEFORE_MS - 1, true, 20, 0, null, pkg, update))
    }
    @Test fun aForceStopThatNamesTheUserStopsEvenRightAfterAnUpdate() {
        assertTrue(isNewUserStop(update + 2_000, true, 20, 0, "stop $pkg due to from pid 11554", pkg, update))
        assertTrue(isNewUserStop(update + 2_000, true, 20, 0, "stop $pkg due to from process:25732", pkg, update))
        assertTrue(isNewUserStop(update + 2_000, true, 20, 0, "[stop app] fully stop app by user request", pkg, update))
    }
    @Test fun anUnknownUpdateTimeNeverExcusesAStop() {
        assertTrue(isNewUserStop(update + 462, true, 20, 0, "stop $pkg due to pkg removed", pkg))
        assertTrue(isNewUserStop(462, true, 20, 0, "stop $pkg due to pkg removed", pkg, 0))
        assertFalse(isUpdateKill(462, 0, null))
    }
    @Test fun theUsersStopInTheAppOutlastsAnUpdate() {
        // Stop recorder in Settings is saved as explicitlyStopped; no exit, update or not, clears it.
        assertFalse(isNewUserStop(update + 462, true, 20, 0, "stop $pkg due to pkg removed", pkg, update))
        assertFalse(mayRecover(ready.copy(explicitlyStopped = true), 12))
    }
    // Sui force-stops Klipino ("stop <pkg> due to from pid <Sui>") to apply "Always (Shell)" or a
    // switch away from root or Deny, while the user's Connect waits for that answer.
    @Test fun serviceRestartWhileConnectWaitsForTheServiceContinuesTheConnect() {
        val start = 1_000_000L
        assertTrue(isRestartDuringConnect(start + 3_000, start, waitingForService = true))
        assertTrue(isRestartDuringConnect(start + CONNECT_IN_PROGRESS_MS, start, waitingForService = true))
    }
    @Test fun forceStopAfterAConnectedOrFailedConnectStillStopsRecording() {
        // Not waiting on the service: the recorder connected, or Connect failed for another reason
        // (for example the helper did not start). The user's force stop must keep it stopped.
        val start = 1_000_000L
        assertFalse(isRestartDuringConnect(start + 3_000, start, waitingForService = false))
    }
    @Test fun oldOrMisorderedConnectsNeverExcuseAStop() {
        val start = 1_000_000L
        assertFalse(isRestartDuringConnect(start + CONNECT_IN_PROGRESS_MS + 1, start, waitingForService = true))
        assertFalse(isRestartDuringConnect(start, start, waitingForService = true))
        assertFalse(isRestartDuringConnect(start - 1, start, waitingForService = true))
        assertFalse(isRestartDuringConnect(5_000, 0, waitingForService = true))
    }
}
