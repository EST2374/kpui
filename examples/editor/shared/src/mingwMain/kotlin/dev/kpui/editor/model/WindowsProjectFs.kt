package dev.kpui.editor.model

import kotlin.concurrent.AtomicReference
import kotlin.concurrent.AtomicInt
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.windows.CancelIoEx
import platform.windows.CloseHandle
import platform.windows.CreateDirectoryW
import platform.windows.CreateFileW
import platform.windows.CreateIoCompletionPort
import platform.windows.DeleteFileW
import platform.windows.ERROR_ALREADY_EXISTS
import platform.windows.ERROR_FILE_EXISTS
import platform.windows.FILE_ACTION_ADDED
import platform.windows.FILE_ACTION_MODIFIED
import platform.windows.FILE_ACTION_REMOVED
import platform.windows.FILE_ACTION_RENAMED_NEW_NAME
import platform.windows.FILE_ACTION_RENAMED_OLD_NAME
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_ATTRIBUTE_READONLY
import platform.windows.FILE_ATTRIBUTE_REPARSE_POINT
import platform.windows.FILE_FLAG_BACKUP_SEMANTICS
import platform.windows.FILE_FLAG_OVERLAPPED
import platform.windows.FILE_LIST_DIRECTORY
import platform.windows.FILE_NOTIFY_CHANGE_DIR_NAME
import platform.windows.FILE_NOTIFY_CHANGE_FILE_NAME
import platform.windows.FILE_NOTIFY_CHANGE_LAST_WRITE
import platform.windows.FILE_NOTIFY_INFORMATION
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FOF_ALLOWUNDO
import platform.windows.FOF_NOCONFIRMATION
import platform.windows.FOF_NOERRORUI
import platform.windows.FOF_SILENT
import platform.windows.FOF_WANTNUKEWARNING
import platform.windows.FO_DELETE
import platform.windows.FindClose
import platform.windows.FindFirstFileW
import platform.windows.FindNextFileW
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetFileAttributesW
import platform.windows.GetLastError
import platform.windows.GetQueuedCompletionStatus
import platform.windows.HANDLE
import platform.windows.INFINITE
import platform.windows.LPOVERLAPPEDVar
import platform.windows.MoveFileExW
import platform.windows.OPEN_ALWAYS
import platform.windows.OPEN_EXISTING
import platform.windows.CREATE_NEW
import platform.windows.OVERLAPPED
import platform.windows.ReadDirectoryChangesW
import platform.windows.ReadFile
import platform.windows.RemoveDirectoryW
import platform.windows.SHFILEOPSTRUCTW
import platform.windows.SHFileOperationW
import platform.windows.SetEndOfFile
import platform.windows.SetFileAttributesW
import kotlinx.cinterop.UShortVar
import platform.windows.WIN32_FIND_DATAW
import platform.windows.WaitForSingleObject
import platform.windows.GetExitCodeProcess
import platform.windows.WriteFile

/**
 * [ProjectFs] on Windows' file system for the native editor (roadmap E4), through Win32 calls.
 * Paths are written with `/`, as [PathText.normalize] gives them (`C:/Users/…`), which Windows
 * takes as well as `\`. Deleting goes to the Recycle Bin. Folders are watched with
 * ReadDirectoryChangesW, all of them through one completion port read on one thread.
 */
@OptIn(ExperimentalForeignApi::class)
object WindowsProjectFs : ProjectFs {
    override suspend fun list(path: String): List<FsEntry> = withContext(Dispatchers.IO) {
        val entries = ArrayList<FsEntry>()
        memScoped {
            val found = alloc<WIN32_FIND_DATAW>()
            val search = FindFirstFileW(PathText.child(path, "*"), found.ptr)
            if (search == null || search.isInvalid()) fail("Cannot list", path)
            try {
                do {
                    val name = found.cFileName.toKStringFromUtf16()
                    if (name == "." || name == "..") continue
                    // A link to a folder is a folder, as on Linux; it carries the folder's mark.
                    val folder = found.dwFileAttributes and FILE_ATTRIBUTE_DIRECTORY.convert() != 0u
                    entries.add(FsEntry(name, PathText.child(path, name), folder))
                } while (FindNextFileW(search, found.ptr) != 0)
            } finally {
                FindClose(search)
            }
        }
        entries.sortedForListing()
    }

    override suspend fun read(path: String): String = withContext(Dispatchers.IO) {
        val file = open(path, GENERIC_READ, OPEN_EXISTING) ?: fail("Cannot read", path)
        try {
            var bytes = ByteArray(64 * 1024)
            var size = 0
            memScoped {
                val count = alloc<UIntVar>()
                while (true) {
                    if (size == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
                    val ok = bytes.usePinned { ReadFile(file, it.addressOf(size), (bytes.size - size).convert(), count.ptr, null) }
                    if (ok == 0) fail("Cannot read", path)
                    if (count.value == 0u) break
                    size += count.value.toInt()
                }
            }
            bytes.decodeToString(0, size)
        } finally {
            CloseHandle(file)
        }
    }

    override suspend fun write(path: String, text: String) {
        withContext(Dispatchers.IO) {
            // Opened as it is and cut after the text, so that what Windows keeps about the file
            // (its rights, a hidden mark) stays, which making it anew would lose.
            val file = open(path, GENERIC_WRITE.convert(), OPEN_ALWAYS) ?: fail("Cannot write", path)
            try {
                if (!WindowsPrograms.writeAll(file, text.encodeToByteArray()) || SetEndOfFile(file) == 0) fail("Cannot write", path)
            } finally {
                CloseHandle(file)
            }
        }
    }

    override val managesFiles: Boolean get() = true

    // Tests set it to false, so that nothing of theirs lands in someone's Recycle Bin.
    internal var recycle: Boolean = true

    override val deletesToTrash: Boolean get() = recycle

    override suspend fun createFile(path: String) {
        withContext(Dispatchers.IO) {
            makeParents(path)
            val file = open(path, GENERIC_WRITE.convert(), CREATE_NEW) ?: fail("Cannot make", path)
            CloseHandle(file)
        }
    }

    override suspend fun createFolder(path: String) {
        withContext(Dispatchers.IO) {
            makeParents(path)
            if (CreateDirectoryW(path, null) == 0) fail("Cannot make", path)
        }
    }

    // The missing folders above path, from the top; one that is there already is no failure.
    private fun makeParents(path: String) {
        val parent = PathText.parent(path) ?: return
        if (attributesOf(parent)?.let { it and FILE_ATTRIBUTE_DIRECTORY.convert() != 0u } == true) return
        makeParents(parent)
        if (CreateDirectoryW(parent, null) == 0 && GetLastError() != ERROR_ALREADY_EXISTS.convert<UInt>()) fail("Cannot make", parent)
    }

    override suspend fun rename(from: String, to: String) {
        withContext(Dispatchers.IO) {
            if (attributesOf(from) == null) fail("Cannot rename", from)
            // Without MOVEFILE_REPLACE_EXISTING nothing is replaced, and the same name in other
            // letters is the same file to Windows, which it renames.
            if (MoveFileExW(from, to, 0u) == 0) {
                val error = GetLastError()
                if (error == ERROR_ALREADY_EXISTS.convert<UInt>() || error == ERROR_FILE_EXISTS.convert<UInt>()) {
                    throw IllegalStateException("Cannot rename $from: $to is already there")
                }
                fail("Cannot rename", from, error)
            }
        }
    }

    override suspend fun delete(path: String) {
        withContext(Dispatchers.IO) {
            if (attributesOf(path) == null) fail("Cannot delete", path)
            if (recycle) moveToRecycleBin(path) else remove(path)
        }
    }

    // A link is removed, not what it points to; a file Git keeps read-only goes too.
    private fun remove(path: String) {
        val attributes = attributesOf(path) ?: fail("Cannot delete", path)
        val folder = attributes and FILE_ATTRIBUTE_DIRECTORY.convert() != 0u
        val link = attributes and FILE_ATTRIBUTE_REPARSE_POINT.convert() != 0u
        if (attributes and FILE_ATTRIBUTE_READONLY.convert() != 0u) SetFileAttributesW(path, FILE_ATTRIBUTE_NORMAL.convert())
        if (!folder) {
            if (DeleteFileW(path) == 0) fail("Cannot delete", path)
            return
        }
        if (!link) {
            val names = memScoped {
                val found = alloc<WIN32_FIND_DATAW>()
                val search = FindFirstFileW(PathText.child(path, "*"), found.ptr)
                if (search == null || search.isInvalid()) fail("Cannot delete", path)
                val names = ArrayList<String>()
                try {
                    do {
                        val name = found.cFileName.toKStringFromUtf16()
                        if (name != "." && name != "..") names.add(name)
                    } while (FindNextFileW(search, found.ptr) != 0)
                } finally {
                    FindClose(search)
                }
                names
            }
            for (name in names) remove(PathText.child(path, name))
        }
        if (RemoveDirectoryW(path) == 0) fail("Cannot delete", path)
    }

    // The shell's own deleting, which puts things into the Recycle Bin. Where a disk has none, it
    // asks before deleting for good rather than doing so quietly.
    private fun moveToRecycleBin(path: String) = memScoped {
        // The shell wants the path with backslashes, and a list of paths: one more 0 at its end.
        val from = with(WindowsPrograms) { wide(path.replace('/', '\\') + "\u0000") }
        val operation = alloc<SHFILEOPSTRUCTW>()
        operation.hwnd = null
        operation.wFunc = FO_DELETE.convert()
        operation.pFrom = from
        operation.pTo = null
        operation.fFlags = (FOF_ALLOWUNDO or FOF_NOCONFIRMATION or FOF_NOERRORUI or FOF_SILENT or FOF_WANTNUKEWARNING).convert()
        val result = SHFileOperationW(operation.ptr)
        if (result != 0 || operation.fAnyOperationsAborted != 0) throw IllegalStateException("Cannot move $path to the Recycle Bin (error $result)")
    }

    override suspend fun isFolder(path: String): Boolean? = withContext(Dispatchers.IO) {
        attributesOf(path)?.let { it and FILE_ATTRIBUTE_DIRECTORY.convert() != 0u }
    }

    private fun attributesOf(path: String): UInt? = GetFileAttributesW(path).takeIf { it != WindowsPrograms.INVALID_ATTRIBUTES }

    private fun open(path: String, access: UInt, disposition: Int): HANDLE? =
        CreateFileW(path, access, (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).convert(), null, disposition.convert(), FILE_ATTRIBUTE_NORMAL.convert(), null)
            ?.takeIf { !it.isInvalid() }

    // Watched folders by their completion key; replaced as a whole, so the reading thread and the
    // UI thread never see one half changed.
    private class Watch(val folder: String, val handle: HANDLE, val buffer: CPointer<ByteVar>, val overlapped: CPointer<OVERLAPPED>, val listeners: List<(String) -> Unit>)
    private val watches = AtomicReference<Map<ULong, Watch>>(emptyMap())
    private val keys = AtomicInt(0)
    private val port: HANDLE? by lazy {
        val made = CreateIoCompletionPort(INVALID_HANDLE, null, 0u, 1u)
        if (made != null) CoroutineScope(Dispatchers.IO).launch { deliver(made) }
        made
    }

    override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable? {
        val port = port ?: return null
        // The same folder gives the same watch; its watchers share it, as NioProjectFs's share a key.
        val existing = watches.value.entries.firstOrNull { it.value.folder == folder }
        val key: ULong
        if (existing != null) {
            key = existing.key
            update { all -> all[key]?.let { all + (key to Watch(it.folder, it.handle, it.buffer, it.overlapped, it.listeners + changed)) } ?: all }
        } else {
            val handle = CreateFileW(
                folder, FILE_LIST_DIRECTORY.convert(), (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).convert(), null,
                OPEN_EXISTING.convert(), (FILE_FLAG_BACKUP_SEMANTICS or FILE_FLAG_OVERLAPPED).convert(), null,
            )?.takeIf { !it.isInvalid() } ?: return null
            key = keys.addAndGet(1).toULong()
            if (CreateIoCompletionPort(handle, port, key, 0u) == null) {
                CloseHandle(handle)
                return null
            }
            val buffer = nativeHeap.allocArray<ByteVar>(WATCH_BUFFER)
            val overlapped = nativeHeap.alloc<OVERLAPPED>().ptr
            update { it + (key to Watch(folder, handle, buffer, overlapped, listOf(changed))) }
            if (!ask(handle, buffer, overlapped)) {
                update { it - key }
                CloseHandle(handle)
                nativeHeap.free(buffer)
                nativeHeap.free(overlapped)
                return null
            }
        }
        return AutoCloseable {
            var last: Watch? = null
            update { all ->
                val watch = all[key] ?: return@update all
                val left = watch.listeners - changed
                last = if (left.isEmpty()) watch else null
                if (left.isEmpty()) all - key else all + (key to Watch(watch.folder, watch.handle, watch.buffer, watch.overlapped, left))
            }
            // Its pending read comes back aborted to the reading thread, which frees its memory.
            last?.let {
                while (true) {
                    val old = closing.value
                    if (closing.compareAndSet(old, old + (it.buffer to it.overlapped))) break
                }
                CancelIoEx(it.handle, it.overlapped)
                CloseHandle(it.handle)
            }
        }
    }

    private fun ask(handle: HANDLE, buffer: CPointer<ByteVar>, overlapped: CPointer<OVERLAPPED>): Boolean =
        ReadDirectoryChangesW(
            handle, buffer, WATCH_BUFFER.convert(), 0,
            (FILE_NOTIFY_CHANGE_FILE_NAME or FILE_NOTIFY_CHANGE_DIR_NAME or FILE_NOTIFY_CHANGE_LAST_WRITE).convert(), null, overlapped, null,
        ) != 0

    /** Through the `git` on the `PATH`. */
    override val git: Git = GitProgram(remove = { path -> withContext(Dispatchers.IO) { DeleteFileW(path) } }) { call ->
        withContext(Dispatchers.IO) { WindowsPrograms.find("git")?.let { answerOf(it, call) } }
    }

    // How the program ends and what it prints, or null when it does not start.
    private suspend fun answerOf(program: String, call: GitCall): GitAnswer? {
        val (fromChild, toParent) = WindowsPrograms.pipe()
        val nothing = WindowsPrograms.nothing()
        var input: Pair<HANDLE, HANDLE>? = null
        val process = try {
            input = call.input?.let { WindowsPrograms.pipe() }
            WindowsPrograms.start(
                listOf(program) + call.arguments, null, call.environment,
                input?.first ?: nothing, toParent, if (call.complaints) toParent else nothing,
            )
        } catch (failure: IllegalStateException) {
            CloseHandle(fromChild)
            input?.let { CloseHandle(it.first); CloseHandle(it.second) }
            null
        } finally {
            CloseHandle(toParent)
            CloseHandle(nothing)
            input?.let { CloseHandle(it.first) }
        }
        if (process == null) return null
        // What it reads goes from another thread, so that neither side waits for the other.
        val writer = input?.let { (_, toChild) ->
            CoroutineScope(Dispatchers.IO).launch {
                WindowsPrograms.writeAll(toChild, call.input!!.encodeToByteArray())
                CloseHandle(toChild)
            }
        }
        var bytes = ByteArray(64 * 1024)
        var size = 0
        WindowsPrograms.readAll(fromChild) { piece, count ->
            while (size + count > bytes.size) bytes = bytes.copyOf(bytes.size * 2)
            piece.copyInto(bytes, size, 0, count)
            size += count
        }
        WaitForSingleObject(process, INFINITE)
        val code = memScoped {
            val exit = alloc<UIntVar>()
            GetExitCodeProcess(process, exit.ptr)
            exit.value
        }
        CloseHandle(process)
        writer?.join()
        return GitAnswer(code == 0u, bytes.decodeToString(0, size))
    }

    private inline fun update(change: (Map<ULong, Watch>) -> Map<ULong, Watch>) {
        while (true) {
            val old = watches.value
            if (watches.compareAndSet(old, change(old))) return
        }
    }

    // Takes the completed reads for good: each is a list of FILE_NOTIFY_INFORMATION, one per name.
    private fun deliver(port: HANDLE) = memScoped {
        val count = alloc<UIntVar>()
        val key = alloc<ULongVar>()
        val done = alloc<LPOVERLAPPEDVar>()
        while (true) {
            val ok = GetQueuedCompletionStatus(port, count.ptr, key.ptr, done.ptr, INFINITE)
            val finished = done.value ?: continue
            val watch = watches.value[key.value]
            if (watch == null || watch.overlapped != finished) {
                // A watch that was closed: its read came back cancelled, and its memory is free to go.
                freeClosed(finished)
                continue
            }
            if (ok != 0 && count.value > 0u) {
                var at = watch.buffer
                while (true) {
                    val info = at.reinterpret<FILE_NOTIFY_INFORMATION>().pointed
                    val name = CharArray((info.FileNameLength / 2u).toInt()) { i ->
                        (info.FileName.reinterpret<UShortVar>() + i)!!.pointed.value.toInt().toChar()
                    }.concatToString()
                    val action = info.Action.toInt()
                    if (action == FILE_ACTION_ADDED || action == FILE_ACTION_REMOVED || action == FILE_ACTION_MODIFIED ||
                        action == FILE_ACTION_RENAMED_OLD_NAME || action == FILE_ACTION_RENAMED_NEW_NAME
                    ) {
                        val path = PathText.child(watch.folder, name.replace('\\', '/'))
                        for (listener in watch.listeners) listener(path)
                    }
                    if (info.NextEntryOffset == 0u) break
                    at = (at + info.NextEntryOffset.toInt())!!
                }
            }
            // A full buffer loses what came in between; the next read starts afresh either way.
            if (!ask(watch.handle, watch.buffer, watch.overlapped)) update { it - key.value }
        }
    }

    // The memory of watches that were closed, freed once their last read came back.
    private val closing = AtomicReference<List<Pair<CPointer<ByteVar>, CPointer<OVERLAPPED>>>>(emptyList())

    private fun freeClosed(overlapped: CPointer<OVERLAPPED>) {
        // Closed watches are rare: their buffers are found by the overlapped they were read with.
        val gone = closing.value.firstOrNull { it.second == overlapped } ?: return
        while (!closing.compareAndSet(closing.value, closing.value - gone)) Unit
        nativeHeap.free(gone.first)
        nativeHeap.free(gone.second)
    }

    private fun fail(what: String, path: String, error: UInt = GetLastError()): Nothing =
        throw IllegalStateException("$what $path: ${systemMessage(error)}")

    private val INVALID_HANDLE: HANDLE = kotlinx.cinterop.interpretCPointer<kotlinx.cinterop.CPointed>(kotlinx.cinterop.NativePtr.NULL + (-1L))!!
    private const val WATCH_BUFFER = 64 * 1024
}
