package dev.kpui.examples.apps

import dev.kpui.examples.apps.zip.OkioZips
import dev.kpui.examples.platform.PosixFolder
import kotlin.random.Random
import kotlin.test.assertEquals
import platform.posix.symlink

/** The storage as the program for Linux has it. */
class LinuxDiskFilesTest private constructor(place: String) : DiskFilesTest(
    { PosixFolder(if (it.isEmpty()) place else "$place/$it") },
    { _, disk -> OkioZips(disk) },
    { to, at ->
        PosixFolder(place).makeFolder("")
        PosixFolder(place).makeFolder(at.substringBefore('/'))
        assertEquals(0, symlink("$place/$to", "$place/$at"), at)
    },
) {
    constructor() : this("/tmp/kpui-disk-files-${Random.nextLong().toULong()}")
}
