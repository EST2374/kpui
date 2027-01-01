package dev.kpui.shell

import dev.kpui.*
import dev.kpui.native.application
import dev.kpui.shell.pam.*
import kotlin.experimental.ExperimentalNativeApi
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.linux.*
import platform.posix.*

/**
 * `kpui-shell lock`: locks the session and shows a lock screen until the password was given. It is
 * a program of its own, apart from the shell's: a shell that crashes or is started anew leaves the
 * session locked, one that does not run can still be locked, and what was typed is gone with the
 * process. It prints "locked" once nothing of the desktop shows any more.
 *
 * It is two processes. This one only waits for the other, which draws, and starts it again should
 * it crash: the compositor keeps the session locked meanwhile, and lets the new one take over if
 * it is told to (`misc.allow_session_lock_restore` in Hyprland). `SIGUSR1` to the other opens the
 * session, as with swaylock and hyprlock.
 *
 * Returns 0 once unlocked, [NOT_LOCKED] if the session is as open as before.
 */
internal fun lockSession(args: List<String>): Int {
    // What this prints goes to whoever started it, which may be a shell that is gone by now: the
    // line about a crash must not end the one program that starts the lock screen again.
    signal(SIGPIPE, SIG_IGN)
    val service = pamService()
    if (service == null || kpui_pam_load() == 0) {
        println("There is nothing to check a password with: libpam and a service in /etc/pam.d are needed")
        return NOT_LOCKED
    }
    val self = memScoped {
        val path = allocArray<ByteVar>(PATH_MAX)
        val length = readlink("/proc/self/exe", path, (PATH_MAX - 1).convert()).toInt()
        if (length <= 0) return NOT_LOCKED
        path.readBytes(length).decodeToString()
    }
    // Meant for the other, see showLockScreen; "pkill -USR1" finds both.
    signal(SIGUSR1, SIG_IGN)
    blockOpeningSignal()
    var again = 0
    while (true) {
        val began = time(null)
        val status = runAndWait(listOf(self, LOCK_SCREEN) + args + (if (again > 0) listOf("--again") else emptyList())) ?: return NOT_LOCKED
        // It ended by itself, not by a signal.
        if (status and 0x7f == 0 && status shr 8 and 0xff in setOf(0, NOT_LOCKED)) return status shr 8 and 0xff
        again = if (time(null) - began > 60) 1 else again + 1
        println("kpui-shell: the lock screen crashed, starting it again")
        sleep(minOf(again, 10).toUInt())
    }
}

private fun blockOpeningSignal(): sigset_t {
    val signals = nativeHeap.alloc<sigset_t>()
    sigemptyset(signals.ptr)
    sigaddset(signals.ptr, SIGUSR1)
    pthread_sigmask(SIG_BLOCK, signals.ptr, null)
    return signals
}

/** Starts a program and waits for its end, which it tells as `waitpid` does; null if it cannot be started. */
private fun runAndWait(command: List<String>): Int? = memScoped {
    val words = allocArray<CPointerVar<ByteVar>>(command.size + 1)
    for ((index, word) in command.withIndex()) words[index] = word.cstr.ptr
    words[command.size] = null
    val child = alloc<pid_tVar>()
    if (posix_spawn(child.ptr, command.first(), null, null, words, __environ) != 0) return null
    val status = alloc<IntVar>()
    while (waitpid(child.value, status.ptr, 0) < 0) if (errno != EINTR) return null
    status.value
}

/** The process that draws the lock screen and asks for the password. */
internal fun showLockScreen(args: List<String>): Int {
    // Whoever read what this prints may be gone.
    signal(SIGPIPE, SIG_IGN)
    // Every thread has it blocked, even those that were there before this function: a program
    // starts with the signals blocked that were so in the one that started it.
    signal(SIGUSR1, SIG_DFL)
    val opening = blockOpeningSignal()

    val service = pamService() ?: return NOT_LOCKED
    val user = getpwuid(getuid())?.pointed?.pw_name?.toKString() ?: return NOT_LOCKED
    val look = shellThemes()
    val system = LinuxShell()
    val model = ShellModel(system)
    Kpui.images.maxBytes = 160L * 1024 * 1024
    system.restore(model, look)
    model.weather = args.getOrNull(args.indexOf("--weather") + 1)?.takeIf { "--weather" in args }?.split(',')?.mapNotNull { it.toIntOrNull() }
        ?.takeIf { it.size == 3 }?.let { Weather("", it[0], it[1] == 1, it[2], 0, 0, 0, 0f, 0, "", "", emptyList(), emptyList()) }

    var code = NOT_LOCKED
    application(quitWithLastWindow = false) {
        // Before anything is typed, but not earlier: the portal does not tell a program it cannot
        // look into whether the desktop is dark.
        kpui_hide_memory()
        var unlock = {}
        val lock = LockModel(user, check = { password -> Threads.aside { checkPassword(service, user, password) } }, open = { unlock() })
        val session = lockSession(shellBackground(look)) { screen -> LockView(model, lock, look, screen.name) }
            ?: run { println("The compositor has no ext-session-lock"); return@application quit() }
        unlock = { session.unlock() }
        // From here on an end that did not unlock leaves the session shut without a lock screen,
        // so it must not look like "could not lock", which nobody starts again.
        session.onLocked = { code = LOCK_LOST; println("locked"); fflush(stdout) }
        session.onEnded = { unlocked ->
            if (unlocked) code = 0 else { code = NOT_LOCKED; println("The compositor refused: something else has it locked") }
            quit()
        }
        system.startLock()
        Threads.forever("kpui-shell-lock-signal") {
            memScoped { val got = alloc<IntVar>(); while (sigwait(opening.ptr, got.ptr) != 0) Unit }
            CoroutineScope(Kpui.uiDispatcher + faults.handler).launch { session.unlock() }
        }
    }
    return code
}

private fun shellBackground(look: Themes): Color = look.current.palette.window

internal fun checkPassword(service: String, user: String, password: String): Verdict = memScoped {
    val said = allocArray<ByteVar>(1024)
    val result = kpui_pam_check(service, pamDirectory(), user, password, said, 1024)
    val text = said.toKString().trim()
    if (result != 0) println("kpui-shell: PAM said no ($result)")
    Verdict(result == 0, text)
}

/**
 * Only for trying the lock screen out, and only in a debug build: a folder with a PAM service of
 * one's own, so that wrong passwords do not count against the account.
 */
@OptIn(ExperimentalNativeApi::class)
private fun pamDirectory(): String? = if (Platform.isDebugBinary) environment("KPUI_SHELL_PAM_DIR") else null

/** The service whose rules apply: one for this shell if the system has it, else the system's for whoever is there. */
internal fun pamService(): String? {
    val directories = pamDirectory()?.let(::listOf) ?: listOf("/etc/pam.d", "/usr/lib/pam.d")
    return listOf("kpui-shell", "system-auth", "common-auth", "login").firstOrNull { name -> directories.any { exists("$it/$name") } }
}

/** The argument with which the program is the lock screen itself. */
internal const val LOCK_SCREEN = "lock-screen"

internal const val NOT_LOCKED = 3

/** The lock screen ended while the session was locked, as by a signal that asked it to end: it is started again. */
internal const val LOCK_LOST = 4
