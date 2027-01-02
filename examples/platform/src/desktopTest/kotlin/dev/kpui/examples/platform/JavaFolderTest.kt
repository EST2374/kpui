package dev.kpui.examples.platform

import java.io.File
import java.nio.file.Files

class JavaFolderTest private constructor(place: File) :
    FolderTest(JavaFolder(place), { to, at -> Files.createSymbolicLink(File(place, at).toPath(), File(place, to).toPath()) }) {
    constructor() : this(File(Files.createTempDirectory("kpui-folder").toFile().apply { deleteOnExit() }, "files"))
}
