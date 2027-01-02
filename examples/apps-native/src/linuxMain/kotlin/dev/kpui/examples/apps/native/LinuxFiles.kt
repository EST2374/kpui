package dev.kpui.examples.apps.native

import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.zip.OkioZips
import dev.kpui.examples.platform.Disk
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CoroutineDispatcher

/**
 * The files app's storage on the folder [root] of a Linux system without a JVM, which the JVM's app
 * can show too: [DiskFiles] over the C library's files, with zip files written in Kotlin.
 */
fun linuxFiles(
    root: String,
    name: String = "Files",
    madeUp: Boolean = false,
    /** Where the disk is read and written; a test's `settle()` waits for it. */
    io: CoroutineDispatcher = waitingDispatcher,
    /** Where pictures are decoded for their rows. */
    pictures: CoroutineDispatcher = decoding,
    disk: Disk = PosixFolder(root),
): DiskFiles = DiskFiles(
    disk,
    OkioZips(disk),
    name,
    madeUp,
    io,
    // A Linux system has no folder that downloads must go to; the usual one is named where it exists.
    downloadsAre = listOf("Downloads", "Download"),
    // The made-up files have nothing in them but their size.
    pictures = { item -> if (madeUp || !StoredImage.reads(item.name)) null else StoredImage(disk, item.path, item.modified, pictures) },
)
