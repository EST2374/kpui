package dev.kpui.examples.apps

import dev.kpui.examples.apps.files.JavaZips
import dev.kpui.examples.apps.files.Zips
import dev.kpui.examples.apps.zip.OkioZips
import dev.kpui.examples.platform.Disk
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.nio.file.Files

/** The storage as the JVM's app and Android have it: Java's files and Java's zip files. */
class JavaDiskFilesTest : JavaFilesTest({ folder, _ -> JavaZips(folder) })

/** With the zip files of the program for Linux, which has the same to say of them. */
class OkioDiskFilesTest : JavaFilesTest({ _, disk -> OkioZips(disk) })

abstract class JavaFilesTest private constructor(place: File, zips: (File, Disk) -> Zips) : DiskFilesTest(
    { JavaFolder(File(place, it)) },
    { folder, disk -> zips(File(place, folder), disk) },
    { to, at ->
        val link = File(place, at).apply { parentFile.mkdirs() }
        Files.createSymbolicLink(link.toPath(), File(place, to).toPath())
    },
) {
    constructor(zips: (File, Disk) -> Zips) : this(File("build/tmp/disk-files-${System.nanoTime()}").absoluteFile, zips)
}
