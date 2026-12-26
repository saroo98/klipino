package app.klipino.core

enum class ConnectionStage { MISSING, STOPPED, PERMISSION, DENIED, CONNECTING, CONNECTED, FAILED, UNSUPPORTED, OUTDATED, ROOT_MODE }
enum class RecorderState { MISSING, STOPPED, PERMISSION, DENIED, CONNECTING, LISTENING, RECORDING, PAUSED, ATTENTION, UNSUPPORTED, OUTDATED, ROOT_MODE }

const val SHELL_UID = 2000
const val ROOT_UID = 0
const val MIN_SERVICE_API = 13

/**
 * Classifies a running, authorized service. Only shell-mode services can record.
 *
 * Android's clipboard service only serves a caller that owns the package it names, and no
 * app package belongs to root. A root-started helper reading as "com.android.shell" makes
 * Android clear the user's clipboard instead (reproduced on API 36, 7 Nov 2026), and
 * Android changes credentials per thread, so the helper cannot switch to shell afterwards.
 * Keep these checks: they protect the user's clipboard.
 */
fun serviceStage(apiVersion: Int, uid: Int): ConnectionStage? = when {
    apiVersion < MIN_SERVICE_API -> ConnectionStage.OUTDATED
    uid == ROOT_UID -> ConnectionStage.ROOT_MODE
    uid != SHELL_UID -> ConnectionStage.UNSUPPORTED
    else -> null
}

/** The recorder records when it holds its lease and listener, history is open, not paused and verified, and no issue stands. */
fun recorderActive(leaseAlive: Boolean, listening: Boolean, connected: Boolean, paused: Boolean, storageVerified: Boolean, issue: String): Boolean =
    leaseAlive && listening && connected && !paused && storageVerified && issue.isEmpty()

/** Connection state wins over stale data from the previous helper process. */
fun recorderState(
    connection: ConnectionStage,
    paused: Boolean = false,
    active: Boolean = false,
    testPassed: Boolean = false,
    hasIssue: Boolean = false
): RecorderState = when (connection) {
    ConnectionStage.MISSING -> RecorderState.MISSING
    ConnectionStage.STOPPED -> RecorderState.STOPPED
    ConnectionStage.PERMISSION -> RecorderState.PERMISSION
    ConnectionStage.DENIED -> RecorderState.DENIED
    ConnectionStage.CONNECTING -> RecorderState.CONNECTING
    ConnectionStage.UNSUPPORTED -> RecorderState.UNSUPPORTED
    ConnectionStage.OUTDATED -> RecorderState.OUTDATED
    ConnectionStage.ROOT_MODE -> RecorderState.ROOT_MODE
    ConnectionStage.FAILED -> RecorderState.ATTENTION
    ConnectionStage.CONNECTED -> when {
        hasIssue -> RecorderState.ATTENTION
        paused -> RecorderState.PAUSED
        !active -> RecorderState.ATTENTION
        testPassed -> RecorderState.RECORDING
        else -> RecorderState.LISTENING
    }
}

/** Setup states that the user fixes in the service app, not in Klipino. */
val RecorderState.needsServiceSetup: Boolean
    get() = this == RecorderState.MISSING || this == RecorderState.UNSUPPORTED ||
        this == RecorderState.OUTDATED || this == RecorderState.ROOT_MODE

/**
 * What to tell the user while setting up. Sui asks "root or Shell" in its own prompt and can
 * serve Klipino as Shell while other apps keep root, so Sui users get Sui steps instead of
 * "start your service with wireless debugging". The root refusal itself stays unchanged.
 */
enum class SetupAdvice { STANDARD, SUI_CHOOSE_SHELL, SUI_SWITCH_TO_SHELL }

fun setupAdvice(state: RecorderState, serviceIsSui: Boolean): SetupAdvice = when {
    !serviceIsSui -> SetupAdvice.STANDARD
    state == RecorderState.PERMISSION -> SetupAdvice.SUI_CHOOSE_SHELL
    state == RecorderState.DENIED || state == RecorderState.ROOT_MODE -> SetupAdvice.SUI_SWITCH_TO_SHELL
    else -> SetupAdvice.STANDARD
}

/** States whose fix is explained under "Rooted phone" in Setup help, which then opens there. */
fun rootedHelpApplies(state: RecorderState, serviceIsSui: Boolean): Boolean =
    state == RecorderState.ROOT_MODE || setupAdvice(state, serviceIsSui) != SetupAdvice.STANDARD

/**
 * The last Setup help step, what to set for after a restart. The phone can't confirm it, so it is never marked done:
 * a step counts as done only while it is before the step to do next.
 */
const val RESTART_STEP = 7

/**
 * The numbered Setup help step to do next, or null when the guide can't tell.
 * Wireless debugging can read as off on Android 17 even when it is on, so a stopped
 * service points at step 2 unless the setting reads on. Once connected, recording is
 * [verified] by a passed connection test or a saved copy, and [background] is true while
 * Android reports no battery limit on Klipino and its Shizuku app.
 */
fun nextSetupStep(stage: ConnectionStage, wirelessDebuggingOn: Boolean, verified: Boolean = false, background: Boolean = false): Int? = when (stage) {
    ConnectionStage.MISSING -> 1
    ConnectionStage.STOPPED -> if (wirelessDebuggingOn) 3 else 2
    ConnectionStage.PERMISSION, ConnectionStage.DENIED, ConnectionStage.CONNECTING, ConnectionStage.FAILED -> 4
    ConnectionStage.CONNECTED -> if (!verified) 5 else if (!background) 6 else RESTART_STEP
    ConnectionStage.UNSUPPORTED, ConnectionStage.OUTDATED, ConnectionStage.ROOT_MODE -> null
}

/**
 * How many Setup help steps, from step 1 on, fold into one "Completed steps" row: none for someone setting Klipino up for the
 * first time or while the guide can't tell the [next] step, and never fewer than two. Only steps before [next] are confirmed,
 * so the step to do now, an unresolved battery step and the restart step are never folded. A confirmed step 5 that still has
 * a line to read ([verifyNote]) ends the run.
 */
fun foldedSetupSteps(next: Int?, setUpBefore: Boolean, verifyNote: Boolean): Int {
    if (!setUpBefore || next == null) return 0
    val run = (1 until minOf(next, RESTART_STEP)).takeWhile { !(it == 5 && verifyNote) }.count()
    return if (run >= 2) run else 0
}

/** The single thing that gets the person out of a [Situation], or [NONE] when nothing is asked of them. */
enum class WayOut { NONE, RESUME, START, ALLOW, OPEN_SERVICE_APP, SETUP_GUIDE, TRY_AGAIN, DIAGNOSTICS }

/**
 * The recorder as the person is told about it. Every surface (main page, Settings, the Recorder sheet, Diagnostics,
 * the notifications, the tile, the widget, Quick copy and the picker) shows the name of one of these and offers its
 * one way out, so a state never has two names or two different fixes. [fault] states were not chosen by the person.
 */
enum class Situation(val way: WayOut, val fault: Boolean = false) {
    RECORDING(WayOut.NONE),
    PAUSED(WayOut.RESUME),
    STOPPED_BY_YOU(WayOut.START),
    /** Automatic recovery is off, so the recorder waits for a tap after the app starts. */
    NOT_STARTED(WayOut.START),
    CONNECTING(WayOut.NONE),
    SERVICE_MISSING(WayOut.SETUP_GUIDE, true),
    SERVICE_STOPPED(WayOut.OPEN_SERVICE_APP, true),
    ACCESS_NEEDED(WayOut.ALLOW),
    ACCESS_NEEDED_SUI(WayOut.ALLOW),
    /** The service app refuses to ask again: only its own list of authorised apps can allow Klipino. */
    ACCESS_OFF(WayOut.OPEN_SERVICE_APP, true),
    SHELL_NEEDED_SUI(WayOut.SETUP_GUIDE, true),
    SERVICE_UNSUPPORTED(WayOut.SETUP_GUIDE, true),
    SERVICE_OUTDATED(WayOut.SETUP_GUIDE, true),
    SERVICE_ROOT(WayOut.SETUP_GUIDE, true),
    /** The service app runs but did not start the recorder. */
    RECORDER_NOT_STARTED(WayOut.OPEN_SERVICE_APP, true),
    WRONG_PROFILE(WayOut.SETUP_GUIDE, true),
    ANDROID_UNSUPPORTED(WayOut.DIAGNOSTICS, true),
    /** Pinned and filed text fills the room history may take, so new copies are refused until the person makes room and tries again. */
    HISTORY_FULL(WayOut.TRY_AGAIN, true),
    FAILED(WayOut.TRY_AGAIN, true);

    /** New copies are being saved. */
    val working get() = this == RECORDING
    /** Nothing is saved until the person does something. */
    val needsPerson get() = this != RECORDING && this != CONNECTING
}

/** A button of the ongoing recorder notification. */
enum class NoticeButton { WAY_OUT, PAUSE, QUICK_COPY, STOP, COPY_DATE }

val CONFIGURABLE_NOTICE_ACTIONS = listOf(NoticeButton.PAUSE, NoticeButton.QUICK_COPY, NoticeButton.STOP, NoticeButton.COPY_DATE)
val DEFAULT_NOTICE_ACTIONS = CONFIGURABLE_NOTICE_ACTIONS.take(3).toSet()
const val MAX_NOTICE_ACTIONS = 3

fun updateNoticeActions(current:Set<NoticeButton>,button:NoticeButton,enabled:Boolean):Set<NoticeButton>? {
    if(button !in CONFIGURABLE_NOTICE_ACTIONS)return null
    val next=if(enabled)current+button else current-button
    return next.takeIf { it.size<=MAX_NOTICE_ACTIONS && it.all(CONFIGURABLE_NOTICE_ACTIONS::contains) }
}

/**
 * The buttons of the ongoing recorder notification, in order: Pause, Quick copy and Stop while recording by default; Resume (the
 * state's way out), Quick copy and Stop while paused; Try again, Quick copy and Stop while the history is full, since
 * what is saved can still be copied; the way out, if there is one, and Stop otherwise. At most three buttons are returned,
 * and Pause and Resume are never shown together. A required way out uses one of the notification's three slots; when Copy date
 * is enabled it takes precedence over Quick copy for the remaining space, while Stop stays visible.
 */
fun noticeButtons(state:Situation,enabledActions:Set<NoticeButton> = DEFAULT_NOTICE_ACTIONS):List<NoticeButton> {
    val selected=CONFIGURABLE_NOTICE_ACTIONS.filter { it in enabledActions }.take(MAX_NOTICE_ACTIONS).toSet()
    val hasWayOut=state.way!=WayOut.NONE
    val order=if(hasWayOut && NoticeButton.COPY_DATE in selected)
        listOf(NoticeButton.STOP,NoticeButton.COPY_DATE,NoticeButton.QUICK_COPY)
    else listOf(NoticeButton.PAUSE,NoticeButton.QUICK_COPY,NoticeButton.STOP,NoticeButton.COPY_DATE)
    return buildList {
        if(hasWayOut)add(NoticeButton.WAY_OUT)
        order.forEach { button ->
            val applicable=when(button) {
                NoticeButton.PAUSE->state.working
                NoticeButton.QUICK_COPY->state.working || state==Situation.PAUSED || state==Situation.HISTORY_FULL
                else->true
            }
            if(button in selected && applicable)add(button)
        }
    }.take(MAX_NOTICE_ACTIONS)
}

/**
 * Names the state. Access that was taken away in the service app comes first: that app force-stops Klipino to
 * apply it, which looks like the person's own stop, and "Start recorder" would only lead to the real cause.
 * A force stop before the first connection must not hide how to install or start the service.
 */
fun situation(
    state: RecorderState,
    stoppedByUser: Boolean = false,
    issue: IssueKind = IssueKind.NONE,
    waitingForTap: Boolean = false,
    serviceIsSui: Boolean = false,
    firstSetup: Boolean = false
): Situation = when {
    state == RecorderState.PERMISSION -> if (serviceIsSui) Situation.ACCESS_NEEDED_SUI else Situation.ACCESS_NEEDED
    state == RecorderState.DENIED -> if (serviceIsSui) Situation.SHELL_NEEDED_SUI else Situation.ACCESS_OFF
    stoppedByUser && !(firstSetup && (state == RecorderState.MISSING || state == RecorderState.STOPPED)) -> Situation.STOPPED_BY_YOU
    // The service app did not start the recorder: say so while the quiet retries go on.
    issue == IssueKind.HELPER_NOT_STARTED && (state == RecorderState.CONNECTING || state == RecorderState.ATTENTION) -> Situation.RECORDER_NOT_STARTED
    else -> when (state) {
        RecorderState.MISSING -> Situation.SERVICE_MISSING
        RecorderState.STOPPED -> Situation.SERVICE_STOPPED
        RecorderState.CONNECTING -> Situation.CONNECTING
        RecorderState.UNSUPPORTED -> Situation.SERVICE_UNSUPPORTED
        RecorderState.OUTDATED -> Situation.SERVICE_OUTDATED
        RecorderState.ROOT_MODE -> if (serviceIsSui) Situation.SHELL_NEEDED_SUI else Situation.SERVICE_ROOT
        // Connected and listening is recording, whether or not something was copied since.
        RecorderState.LISTENING, RecorderState.RECORDING -> Situation.RECORDING
        RecorderState.PAUSED -> Situation.PAUSED
        else -> when (issue) {
            IssueKind.MAIN_PROFILE_REQUIRED -> Situation.WRONG_PROFILE
            IssueKind.CLIPBOARD_NOT_SUPPORTED -> Situation.ANDROID_UNSUPPORTED
            IssueKind.SHELL_MODE_REQUIRED -> Situation.SERVICE_UNSUPPORTED
            IssueKind.HISTORY_FULL -> Situation.HISTORY_FULL
            // With automatic recovery off the app waits for a tap: that is the owner's choice, not a fault.
            IssueKind.NONE -> if (waitingForTap) Situation.NOT_STARTED else Situation.FAILED
            else -> Situation.FAILED
        }
    }
}
