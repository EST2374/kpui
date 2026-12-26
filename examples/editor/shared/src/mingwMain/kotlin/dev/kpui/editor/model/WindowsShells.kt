package dev.kpui.editor.model

import dev.kpui.editor.winproc.kpui_console_close
import dev.kpui.editor.winproc.kpui_console_open
import dev.kpui.editor.winproc.kpui_console_resize
import dev.kpui.editor.winproc.kpui_has_pseudo_console
import dev.kpui.editor.winproc.kpui_spawn
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.windows.CancelIoEx
import platform.windows.CloseHandle
import platform.windows.CreateEventW
import platform.windows.ERROR_IO_INCOMPLETE
import platform.windows.ERROR_IO_PENDING
import platform.windows.GetExitCodeProcess
import platform.windows.GetLastError
import platform.windows.GetOverlappedResult
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.INFINITE
import platform.windows.OVERLAPPED
import platform.windows.ReadFile
import platform.windows.ResetEvent
import platform.windows.STILL_ACTIVE
import platform.windows.SetEvent
import platform.windows.WAIT_OBJECT_0
import platform.windows.WAIT_TIMEOUT
import platform.windows.WaitForMultipleObjects
import platform.windows.WaitForSingleObject
import platform.windows.WriteFile

/**
 * The user's shell at a pseudo-console (ConPTY, Windows 10 1809 on), for the native editor, as
 * `PosixShells` is on Linux: PowerShell 7 where it is installed, else Windows PowerShell. A
 * command runs in PowerShell, whose words are near enough to `sh`'s for what the editor runs
 * (`./gradlew build`, `git status`).
 */
@OptIn(ExperimentalForeignApi::class)
object WindowsShells : Shells {
    private val shell: String = WindowsPrograms.find("pwsh") ?: WindowsPrograms.find("powershell") ?: "powershell.exe"

    override val name: String = PathText.name(shell).substringBeforeLast('.')

    /** Whether this Windows has pseudo-consoles; the editor offers no terminal where it has not. */
    val available: Boolean get() = kpui_has_pseudo_console() != 0

    override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell =
        withContext(Dispatchers.IO) { PtyShell(WindowsPty(command(shell, command), folder, columns, rows)) }

    /** How [shell] starts: as it is at a terminal, or running [run] and ending with it. */
    internal fun command(shell: String, run: String?): List<String> =
        if (run == null) listOf(shell, "-NoLogo") else listOf(shell, "-NoLogo", "-NoProfile", "-Command", run)
}

/**
 * [command] started in [folder] at a new pseudo-console. One thread waits for all of it: the
 * console's output is read overlapped, the editor's input written overlapped, and an event
 * ends a wait; the program's end closes the console, after which its output ends.
 */
@OptIn(ExperimentalForeignApi::class)
internal class WindowsPty(command: List<String>, folder: String?, columns: Int, rows: Int) : PtyCalls {
    override val dispatcher: CoroutineDispatcher get() = Dispatchers.IO

    private val console: COpaquePointer
    private val input: HANDLE
    private val output: HANDLE
    private val process: HANDLE
    private val woken: HANDLE = CreateEventW(null, 0, 0, null)!!

    // What is read: into [readBuffer] with [reading], of which [ready] bytes from [taken] on are the editor's to take.
    private val reading: CPointer<OVERLAPPED> = nativeHeap.alloc<OVERLAPPED>().ptr
    private val readBuffer: CPointer<ByteVar> = nativeHeap.allocArray(BUFFER)
    private var readPending = false
    private var ready = 0
    private var taken = 0
    private var ended = false

    // What is written: a copy of the editor's bytes while Windows takes them.
    private val writing: CPointer<OVERLAPPED> = nativeHeap.alloc<OVERLAPPED>().ptr
    private val writeBuffer: CPointer<ByteVar> = nativeHeap.allocArray(BUFFER)
    private var writePending = false

    private var consoleOpen = true
    private var programGone = false
    private var status: Int? = null

    init {
        reading.pointed.hEvent = CreateEventW(null, 1, 0, null)
        writing.pointed.hEvent = CreateEventW(null, 1, 0, null)
        val opened = memScoped {
            val made = alloc<COpaquePointerVar>()
            val inputVar = alloc<HANDLEVar>()
            val outputVar = alloc<HANDLEVar>()
            val error = kpui_console_open(columns, rows, made.ptr, inputVar.ptr, outputVar.ptr)
            if (error != 0u) null else Triple(made.value!!, inputVar.value!!, outputVar.value!!)
        }
        if (opened == null) {
            release()
            error("Could not open a pseudo-console")
        }
        console = opened.first
        input = opened.second
        output = opened.third
        val started = memScoped {
            with(WindowsPrograms) { kpui_spawn(wide(commandLine(command)), folder?.let { wide(it.replace('/', '\\')) }, null, null, null, null, console) }
        }
        if (started == null) {
            kpui_console_close(console)
            CloseHandle(input)
            CloseHandle(output)
            release()
            error("Could not start ${command.first()}")
        }
        process = started
    }

    // Starts the next read, unless one is on or there is something to take; notes what came at once.
    private fun read() {
        if (readPending || ended || taken < ready) return
        ResetEvent(reading.pointed.hEvent)
        taken = 0
        ready = 0
        memScoped {
            val count = alloc<UIntVar>()
            if (ReadFile(output, readBuffer, BUFFER.convert(), count.ptr, reading) != 0) {
                ready = count.value.toInt()
                if (ready == 0) ended = true
            } else if (GetLastError() == ERROR_IO_PENDING.convert<UInt>()) {
                readPending = true
            } else {
                ended = true
            }
        }
    }

    // Collects a read that has come in, without waiting.
    private fun collect() {
        if (!readPending) return
        memScoped {
            val count = alloc<UIntVar>()
            if (GetOverlappedResult(output, reading, count.ptr, 0) != 0) {
                readPending = false
                ready = count.value.toInt()
                taken = 0
                if (ready == 0) ended = true
            } else if (GetLastError() != ERROR_IO_INCOMPLETE.convert<UInt>()) {
                readPending = false
                ended = true
            }
        }
    }

    private fun collectWrite() {
        if (!writePending) return
        memScoped {
            val count = alloc<UIntVar>()
            if (GetOverlappedResult(input, writing, count.ptr, 0) != 0 || GetLastError() != ERROR_IO_INCOMPLETE.convert<UInt>()) writePending = false
        }
    }

    // The program ended and its last output has been read: closing the console ends the output.
    // ClosePseudoConsole waits for a reader on older Windows, so it goes on a thread of its own.
    private fun closeConsole() {
        if (!consoleOpen) return
        consoleOpen = false
        val gone = console
        CoroutineScope(Dispatchers.IO).launch { kpui_console_close(gone) }
    }

    override fun wait(writing: Boolean): Int {
        while (true) {
            read()
            collect()
            collectWrite()
            var answer = 0
            if (taken < ready || ended) answer = answer or PtyCalls.READ
            if (writing && !writePending) answer = answer or PtyCalls.WRITE
            if (answer != 0) return answer
            val handles = ArrayList<HANDLE>()
            handles += woken
            if (readPending) handles += reading.pointed.hEvent!!
            if (writePending) handles += this.writing.pointed.hEvent!!
            if (consoleOpen && !programGone) handles += process
            // The console passes on what a program wrote a moment after; once the program has
            // ended, its output is read until it has been quiet a while, and then the console closes.
            val which = memScoped {
                val array = allocArrayOf(handles)
                WaitForMultipleObjects(handles.size.convert(), array, 0, if (programGone && consoleOpen) QUIET_MS else INFINITE)
            }
            if (which == WAIT_TIMEOUT.convert<UInt>()) {
                closeConsole()
                continue
            }
            val index = (which - WAIT_OBJECT_0.convert<UInt>()).toInt()
            if (index == 0) return 0
            if (index in handles.indices && handles[index] == process) programGone = true
        }
    }

    override fun read(buffer: ByteArray, offset: Int): Int {
        if (taken == ready) {
            read()
            collect()
        }
        if (taken < ready) {
            val count = minOf(ready - taken, buffer.size - offset)
            for (i in 0 until count) buffer[offset + i] = readBuffer[taken + i]
            taken += count
            return count
        }
        return if (ended) -1 else 0
    }

    override fun write(bytes: ByteArray, offset: Int): Int {
        collectWrite()
        if (writePending) return 0
        val count = minOf(bytes.size - offset, BUFFER)
        for (i in 0 until count) writeBuffer[i] = bytes[offset + i]
        ResetEvent(writing.pointed.hEvent)
        memScoped {
            val written = alloc<UIntVar>()
            if (WriteFile(input, writeBuffer, count.convert(), written.ptr, writing) == 0) {
                if (GetLastError() != ERROR_IO_PENDING.convert<UInt>()) return 0
                writePending = true
            }
        }
        // Taken: Windows has the copy, and the next write waits for it.
        return count
    }

    override fun resize(columns: Int, rows: Int) {
        if (consoleOpen) kpui_console_resize(console, columns, rows)
    }

    override fun wake() {
        SetEvent(woken)
    }

    override fun close() {
        // The editor's end of the output goes first, so that the console never waits for a
        // reader while it closes.
        if (readPending) CancelIoEx(output, reading)
        if (writePending) CancelIoEx(input, writing)
        CloseHandle(output)
        CloseHandle(input)
        if (consoleOpen) {
            consoleOpen = false
            kpui_console_close(console)
        }
        // A program that stays without its console is ended.
        if (WaitForSingleObject(process, 2000u) != WAIT_OBJECT_0.convert<UInt>()) platform.windows.TerminateProcess(process, HUNG_UP.toUInt())
        exitCode()
        CloseHandle(process)
        release()
    }

    private fun release() {
        reading.pointed.hEvent?.let { CloseHandle(it) }
        writing.pointed.hEvent?.let { CloseHandle(it) }
        CloseHandle(woken)
        nativeHeap.free(reading)
        nativeHeap.free(writing)
        nativeHeap.free(readBuffer)
        nativeHeap.free(writeBuffer)
    }

    override fun exitCode(): Int? {
        status?.let { return it }
        return memScoped {
            val code = alloc<UIntVar>()
            if (GetExitCodeProcess(process, code.ptr) == 0 || code.value == STILL_ACTIVE.convert<UInt>()) null
            else code.value.toInt().also { status = it }
        }
    }

    private companion object {
        const val BUFFER = 64 * 1024
        const val QUIET_MS = 100u

        // What a program ended for want of its console says, as a shell's 128 + SIGHUP does on Linux.
        const val HUNG_UP = 129
    }
}
