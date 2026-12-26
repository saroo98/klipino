package app.klipino

import app.klipino.core.*
import org.junit.Assert.*
import org.junit.Test

class RecorderStateTest {
    @Test fun listeningIsNotVerifiedRecording() {
        assertEquals(RecorderState.LISTENING, recorderState(ConnectionStage.CONNECTED, false, true, false, false))
        assertEquals(RecorderState.RECORDING, recorderState(ConnectionStage.CONNECTED, false, true, true, false))
    }
    @Test fun disconnectedNeverDisplaysStaleActiveStatus() {
        assertEquals(RecorderState.STOPPED, recorderState(ConnectionStage.STOPPED, false, true, true, false))
    }
    @Test fun errorsOverridePauseAndActiveFlags() {
        assertEquals(RecorderState.ATTENTION, recorderState(ConnectionStage.CONNECTED, true, true, true, true))
    }
    @Test fun pauseIsNeutralAndNeverActive() {
        assertEquals(RecorderState.PAUSED, recorderState(ConnectionStage.CONNECTED, true, false, true, false))
    }
    @Test fun unavailableListenerDoesNotBecomeRecordingAfterOldTestPass() {
        assertEquals(RecorderState.ATTENTION, recorderState(ConnectionStage.CONNECTED, false, false, true, false))
    }
    @Test fun setupStatesStayDistinct() {
        assertEquals(RecorderState.MISSING, recorderState(ConnectionStage.MISSING))
        assertEquals(RecorderState.PERMISSION, recorderState(ConnectionStage.PERMISSION))
        assertEquals(RecorderState.DENIED, recorderState(ConnectionStage.DENIED))
        assertEquals(RecorderState.CONNECTING, recorderState(ConnectionStage.CONNECTING))
        assertEquals(RecorderState.UNSUPPORTED, recorderState(ConnectionStage.UNSUPPORTED))
    }
    @Test fun setupHelpPointsAtTheNextStep() {
        assertEquals(1, nextSetupStep(ConnectionStage.MISSING, false))
        assertEquals(2, nextSetupStep(ConnectionStage.STOPPED, false))
        assertEquals(3, nextSetupStep(ConnectionStage.STOPPED, true))
        listOf(ConnectionStage.PERMISSION, ConnectionStage.DENIED, ConnectionStage.CONNECTING, ConnectionStage.FAILED)
            .forEach { assertEquals(4, nextSetupStep(it, true)) }
        // Connected: check recording, then the battery, then what to set for after a restart.
        assertEquals(5, nextSetupStep(ConnectionStage.CONNECTED, false))
        assertEquals(5, nextSetupStep(ConnectionStage.CONNECTED, true, verified = false, background = true))
        assertEquals(6, nextSetupStep(ConnectionStage.CONNECTED, true, verified = true, background = false))
        assertEquals(RESTART_STEP, nextSetupStep(ConnectionStage.CONNECTED, true, verified = true, background = true))
        listOf(ConnectionStage.UNSUPPORTED, ConnectionStage.OUTDATED, ConnectionStage.ROOT_MODE)
            .forEach { assertNull(nextSetupStep(it, true)) }
    }
    @Test fun afterARestartIsNeverMarkedDone() {
        // A step is done only while it is before the next one; the next step is never past the restart step.
        for (stage in ConnectionStage.values()) for (wireless in listOf(false, true)) for (verified in listOf(false, true)) for (background in listOf(false, true)) {
            val next = nextSetupStep(stage, wireless, verified, background) ?: continue
            assertTrue("$stage $wireless $verified $background", next <= RESTART_STEP)
        }
        // Battery limits and a passed test never count before the recorder is connected.
        assertEquals(4, nextSetupStep(ConnectionStage.PERMISSION, true, verified = true, background = true))
        assertEquals(2, nextSetupStep(ConnectionStage.STOPPED, false, verified = true, background = true))
    }
    @Test fun theNotificationOffersPauseWhileRecordingAndResumeWhilePaused() {
        assertEquals(listOf(NoticeButton.PAUSE, NoticeButton.QUICK_COPY, NoticeButton.STOP), noticeButtons(Situation.RECORDING))
        // Resume is the paused state's way out, in the place Pause had.
        assertEquals(WayOut.RESUME, Situation.PAUSED.way)
        assertEquals(listOf(NoticeButton.WAY_OUT, NoticeButton.QUICK_COPY, NoticeButton.STOP), noticeButtons(Situation.PAUSED))
        assertEquals(listOf(NoticeButton.STOP), noticeButtons(Situation.CONNECTING))
        // A full history still has everything saved to copy: Try again, Quick copy and Stop.
        assertEquals(WayOut.TRY_AGAIN, Situation.HISTORY_FULL.way)
        assertEquals(listOf(NoticeButton.WAY_OUT, NoticeButton.QUICK_COPY, NoticeButton.STOP), noticeButtons(Situation.HISTORY_FULL))
        for (state in Situation.entries) {
            val buttons = noticeButtons(state)
            // Android shows three actions at most; Stop is always one of them, and Pause only where nothing else is asked first.
            assertTrue(state.name, buttons.size <= 3 && buttons.last() == NoticeButton.STOP)
            assertEquals(state.name, state.working, NoticeButton.PAUSE in buttons)
            assertFalse(state.name, NoticeButton.PAUSE in buttons && state.way == WayOut.RESUME)
        }
    }
    @Test fun notificationActionsCanBeChangedButNeverExceedThree() {
        val selected=updateNoticeActions(DEFAULT_NOTICE_ACTIONS,NoticeButton.COPY_DATE,true)
        assertNull(selected)
        val withoutStop=updateNoticeActions(DEFAULT_NOTICE_ACTIONS,NoticeButton.STOP,false)!!
        val withDate=updateNoticeActions(withoutStop,NoticeButton.COPY_DATE,true)!!
        assertEquals(3,withDate.size)
        assertEquals(listOf(NoticeButton.PAUSE,NoticeButton.QUICK_COPY,NoticeButton.COPY_DATE),noticeButtons(Situation.RECORDING,withDate))
        assertNull(updateNoticeActions(withDate,NoticeButton.WAY_OUT,true))
    }
    @Test fun wayOutAndConfiguredActionsNeverExceedTheNotificationLimit() {
        val selected=setOf(NoticeButton.QUICK_COPY,NoticeButton.STOP,NoticeButton.COPY_DATE)
        val expected=listOf(NoticeButton.WAY_OUT,NoticeButton.STOP,NoticeButton.COPY_DATE)
        assertEquals(expected,noticeButtons(Situation.PAUSED,selected))
        assertEquals(expected,noticeButtons(Situation.HISTORY_FULL,selected))
        for(state in Situation.entries)assertTrue(state.name,noticeButtons(state,selected).size<=MAX_NOTICE_ACTIONS)
    }
    @Test fun completedSetupStepsFoldOnlyForSomeoneWhoSetUpBefore() {
        // A first setup and an unknown progress show every step as the guide always did.
        assertEquals(0, foldedSetupSteps(RESTART_STEP, setUpBefore = false, verifyNote = false))
        assertEquals(0, foldedSetupSteps(null, setUpBefore = true, verifyNote = false))
        // A single confirmed step is not a run worth folding.
        assertEquals(0, foldedSetupSteps(2, setUpBefore = true, verifyNote = false))
        assertEquals(2, foldedSetupSteps(3, setUpBefore = true, verifyNote = false))
        // Only steps before the one to do now fold: an unresolved battery step 6 and the restart step stay out.
        assertEquals(4, foldedSetupSteps(5, setUpBefore = true, verifyNote = false))
        assertEquals(5, foldedSetupSteps(6, setUpBefore = true, verifyNote = false))
        assertEquals(6, foldedSetupSteps(RESTART_STEP, setUpBefore = true, verifyNote = false))
        assertEquals(6, foldedSetupSteps(RESTART_STEP + 3, setUpBefore = true, verifyNote = false))
        // A passed test with no copy yet keeps step 5's line in view, and the run ends before it.
        assertEquals(4, foldedSetupSteps(RESTART_STEP, setUpBefore = true, verifyNote = true))
        // Whatever the progress, the step to do next never folds.
        for (next in 1..RESTART_STEP) for (verify in listOf(false, true))
            assertTrue(foldedSetupSteps(next, setUpBefore = true, verifyNote = verify) < next)
    }
}
