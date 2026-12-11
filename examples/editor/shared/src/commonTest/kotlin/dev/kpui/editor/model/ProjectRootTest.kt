package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectRootTest {
    private fun rootOf(folder: String, vararg files: String): String = projectRoot(folder) { it in files }

    @Test
    fun aSourceFolderOpensItsGradleBuild() {
        val root = rootOf("/work/app/src/main/kotlin", "/work/app/settings.gradle.kts", "/work/app/build.gradle.kts")
        assertEquals("/work/app", root)
    }

    @Test
    fun aModuleOpensTheBuildItBelongsTo() {
        // The module's own build file is nearer, but the server imports from the settings file.
        val root = rootOf(
            "/work/app/core/src/main/kotlin",
            "/work/app/settings.gradle",
            "/work/app/core/build.gradle.kts",
        )
        assertEquals("/work/app", root)
    }

    @Test
    fun withoutSettingsTheNearestBuildFileWins() {
        assertEquals("/work/tool", rootOf("/work/tool/src", "/work/tool/CMakeLists.txt", "/work/.git"))
        assertEquals("/work/lib", rootOf("/work/lib/src/main/java", "/work/lib/pom.xml"))
    }

    @Test
    fun withoutABuildTheRepositoryIsTheProject() {
        assertEquals("/work/notes", rootOf("/work/notes/drafts", "/work/notes/.git"))
    }

    @Test
    fun withNothingToGoByTheFolderStays() {
        assertEquals("/tmp/scratch", rootOf("/tmp/scratch"))
        assertEquals("/", rootOf("/"))
    }

    @Test
    fun theTopOfTheFileSystemIsLookedAtToo() {
        assertEquals("/", rootOf("/src", "/settings.gradle.kts"))
    }

    @Test
    fun windowsPathsKeepTheirSeparators() {
        val root = rootOf("C:\\work\\app\\src", "C:\\work\\app\\settings.gradle.kts")
        assertEquals("C:\\work\\app", root)
        assertEquals("C:\\", rootOf("C:\\src", "C:\\.git"))
    }
}
