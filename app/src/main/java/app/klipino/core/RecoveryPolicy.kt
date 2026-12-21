package app.klipino.core

data class RecoveryOptions(
    val setupCompleted: Boolean = false,
    val automatic: Boolean = true,
    val afterBoot: Boolean = true,
    val explicitlyStopped: Boolean = false,
    val activatedBoot: Int = -1
)

/** Unknown boot identity is never interpreted as permission to resume after reboot. */
fun mayRecover(options: RecoveryOptions, boot: Int?, explicitlyActivatedThisSession: Boolean = false): Boolean =
    options.setupCompleted && options.automatic && !options.explicitlyStopped &&
        (explicitlyActivatedThisSession || (boot != null &&
            (options.afterBoot || options.activatedBoot == boot)))

fun mayConnect(options: RecoveryOptions, boot: Int?, explicit: Boolean, explicitlyActivatedThisSession: Boolean): Boolean =
    explicit || mayRecover(options, boot, explicitlyActivatedThisSession)

/** Pre-Android 14 package replacement also uses USER_REQUESTED. Recognize only
 * verified AOSP descriptions, with replacement tied to this exact package.
 * An unknown user-requested exit still fails closed. */
fun isDeliberateUserStop(userRequested: Boolean, description: String?, packageName: String? = null): Boolean =
    userRequested && description != "[REMOVE TASK] remove task" && description != "remove task" &&
        (packageName == null || description != "stop $packageName due to installPackageLI")

/** How far a user-requested exit may lie before and after the package's last update and still be the update's own. */
const val UPDATE_KILL_BEFORE_MS = 5_000L
const val UPDATE_KILL_AFTER_MS = 10_000L

/**
 * Installing an update ends the app, and when a process of it was started again meanwhile (Shizuku hands
 * over its Binder, a widget refreshes) One UI ends that one too, recorded as USER_REQUESTED exactly like the
 * person's Force stop, about half a second to a second after the update. The rule: a user-requested exit
 * within 5 s before to 10 s after the installed package's lastUpdateTime (both wall time stamped by Android)
 * is the update's, unless its description names a caller or the user, as the system's own Force stop
 * ("from pid", "from process") and a stop by user request do. To be read as an update the person's own stop
 * would have to land within those seconds of the install and also carry neither mark. An unknown update
 * time (0) never excuses an exit.
 */
fun isUpdateKill(exitTime: Long, lastUpdateTime: Long, description: String?): Boolean =
    lastUpdateTime > 0 && exitTime >= lastUpdateTime - UPDATE_KILL_BEFORE_MS && exitTime <= lastUpdateTime + UPDATE_KILL_AFTER_MS &&
        description?.let { it.contains(" due to from ") || it.contains("user request", ignoreCase = true) } != true

/** Only a deliberate owner stop after the last explicit activation blocks recovery. */
fun isNewUserStop(exitTime: Long, userRequested: Boolean, explicitStartTime: Long, acknowledgedExit: Long,
    description: String? = null, packageName: String? = null, lastUpdateTime: Long = 0): Boolean =
    isDeliberateUserStop(userRequested, description, packageName) && exitTime > explicitStartTime && exitTime > acknowledgedExit &&
        !isUpdateKill(exitTime, lastUpdateTime, description)

/** How long after an explicit Connect a connection waiting on the service app still counts as in progress. */
const val CONNECT_IN_PROGRESS_MS = 10 * 60_000L

/**
 * A force stop that lands while an explicit Connect is waiting for the user's answer in the
 * service app (its permission prompt, or a switch away from root or Deny) is that service app
 * restarting Klipino to apply the answer. Sui does this after "Always (Shell)" and after
 * Klipino is switched to Shell. No recorder was running, so it is not the user's stop: the
 * Connect continues. Any other force stop, including one after a failed or finished Connect,
 * still counts as the user's stop.
 */
fun isRestartDuringConnect(exitTime: Long, explicitStartTime: Long, waitingForService: Boolean): Boolean =
    waitingForService && explicitStartTime > 0 && exitTime > explicitStartTime &&
        exitTime - explicitStartTime <= CONNECT_IN_PROGRESS_MS
