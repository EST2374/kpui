package dev.kpui.examples.platform

import java.io.File
import java.nio.file.Files

class JavaFolderTest : FolderTest(JavaFolder(File(Files.createTempDirectory("kpui-folder").toFile().apply { deleteOnExit() }, "files")))
