package dev.kpui

/**
 * A question only the platform can answer, often by asking the user: a runtime permission, a
 * role, a system dialog, an activity started for its result. Ask it with [Window.ask], which
 * suspends until the answer comes:
 *
 * ```
 * launch {
 *     val answer = window.ask(PermissionRequest(listOf("android.permission.READ_CONTACTS")))
 *     contactsAllowed = answer.allGranted
 * }
 * ```
 *
 * The host answers it ([WindowHost.ask]): Android shows the system's dialog, a platform that has
 * no such question answers [fallback] at once, and a test answers what the test says
 * (`HeadlessWindow.answerRequests`). Platforms add requests of their own by subclassing it, as
 * `dev.kpui.android.ActivityResultRequest` does.
 *
 * @param A the type of the answer.
 */
abstract class PlatformRequest<out A> {
    /**
     * The answer of a platform that does not know this request: the desktop, the native hosts,
     * and the tests unless they answer themselves. Chosen so that an app goes on as if nothing
     * stood in its way where that is true (the desktop has no runtime permissions), and as if
     * the user said no where it is not (the desktop has no SMS role).
     */
    abstract val fallback: A
}

/** Where a runtime permission stands, as a [PermissionRequest] found it. */
enum class PermissionState {
    /** The app has the permission. */
    Granted,

    /** The app does not have it, and may ask for it (again). */
    Denied,

    /**
     * The user refused it for good, or the platform does not let the app ask (Android after a
     * second refusal, or a policy): asking again shows nothing. The app explains why it needs
     * it and links to its page in the system's settings instead. Android tells this apart only
     * in the answer to a request that asked; a look without asking says [Denied].
     */
    DeniedForGood,
}

/**
 * Asks for the runtime [permissions], given by their platform names
 * (`android.permission.READ_SMS`), or, with [ask] `false`, only looks where they stand without
 * showing anything: what an app does when it comes back from the system's settings.
 *
 * Permissions the app already has are not asked for again, so asking on every start is cheap.
 * Where the platform has no runtime permissions, all of them are [PermissionState.Granted].
 */
class PermissionRequest(val permissions: List<String>, val ask: Boolean = true) : PlatformRequest<PermissionAnswer>() {
    init {
        require(permissions.isNotEmpty()) { "A PermissionRequest needs at least one permission" }
    }

    override val fallback: PermissionAnswer
        get() = PermissionAnswer(permissions.associateWith { PermissionState.Granted })

    override fun toString(): String = "PermissionRequest($permissions, ask=$ask)"
}

/**
 * What a [PermissionRequest] found, per permission. Several permissions that together allow
 * one thing (Android 14's photos the user selected, next to all photos) are the app's to read:
 * [states] has each.
 */
class PermissionAnswer(val states: Map<String, PermissionState>) {
    /** Where [permission] stands; [PermissionState.Denied] if it was not asked for. */
    operator fun get(permission: String): PermissionState = states[permission] ?: PermissionState.Denied

    /** Whether every permission asked for was granted. */
    val allGranted: Boolean get() = states.values.all { it == PermissionState.Granted }

    /** Whether one of them was refused for good, so that asking again shows nothing. */
    val anyDeniedForGood: Boolean get() = states.values.any { it == PermissionState.DeniedForGood }

    override fun equals(other: Any?): Boolean = other is PermissionAnswer && other.states == states
    override fun hashCode(): Int = states.hashCode()
    override fun toString(): String = "PermissionAnswer($states)"
}

/**
 * Asks to hold a system [role] (Android's `RoleManager`: `android.app.role.SMS`,
 * `android.app.role.DIALER`, `android.app.role.HOME`), which the system grants in a dialog of its
 * own. Answers whether the app holds it afterwards; with [ask] `false`, only whether it holds it
 * now, which an app checks when it comes back to the front, since the user may have chosen
 * another app meanwhile. Where there are no roles the answer is `false`.
 */
class RoleRequest(val role: String, val ask: Boolean = true) : PlatformRequest<Boolean>() {
    override val fallback: Boolean get() = false

    override fun toString(): String = "RoleRequest($role, ask=$ask)"
}

/**
 * Whether a permission that Android's answer calls denied is so for good. Android does not say:
 * a question that was closed (back, a tap beside it) comes back denied like one that was
 * answered with no, and it has no rationale for a permission never refused nor for one refused
 * twice. It had one [before] asking when the user had refused once, and has one [after] it when
 * this was the first time. With neither, the question was closed, or it was not even shown; that
 * is answered in fewer [millis] than a person needs to read it. A phone too busy for that calls
 * it plainly denied, and finds out when the app asks again.
 */
internal fun refusedForGood(before: Boolean, after: Boolean, millis: Long): Boolean = !after && (before || millis < UNSHOWN_MILLIS)

private const val UNSHOWN_MILLIS = 400L
