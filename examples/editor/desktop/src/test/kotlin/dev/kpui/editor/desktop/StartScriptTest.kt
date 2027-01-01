package dev.kpui.editor.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `bin/kpui-editor`, which has Java keep the classes of the first run, with a program in the
 * editor's place that says what it was started with and writes the file Java would write.
 */
class StartScriptTest {
    // A blank in the path, as a home folder may have one.
    private val root = Files.createTempDirectory("kpui editor").toFile()
    private val caches = File(root, "app/aot")
    private val isLinux = System.getProperty("os.name") == "Linux"

    init {
        script("app/bin/kpui-editor", File("src/main/dist/bin/kpui-editor").readText())
        script(
            "app/bin/desktop",
            """
            #!/bin/sh
            eval "set -- ${'$'}DESKTOP_OPTS -- \"\${'$'}@\""
            printf '%s\n' "${'$'}@" > "${root.path}/started"
            for option in "${'$'}@"; do
                case ${'$'}option in -XX:AOTCacheOutput=*) echo classes > "${'$'}{option#*=}"; : > "${'$'}{option#*=}.config" ;; esac
            done
            [ -z "${'$'}SLOW" ] || { trap 'exit 143' TERM; touch "${root.path}/waiting"; while :; do sleep 0.05; done; }
            exit ${'$'}{RESULT:-0}
            """.trimIndent() + "\n",
        )
        java("jdk", "25.0.5.1")
    }

    @AfterTest
    fun clean() {
        root.deleteRecursively()
    }

    private fun script(path: String, text: String) = File(root, path).apply {
        parentFile.mkdirs()
        writeText(text)
        setExecutable(true)
    }

    private fun java(name: String, version: String) = File(root, "$name/release").apply {
        parentFile.mkdirs()
        writeText("IMPLEMENTOR=\"Someone\"\nJAVA_VERSION=\"$version\"\n")
    }

    private fun process(vararg arguments: String, java: String = "jdk", more: Map<String, String> = emptyMap()): Process {
        File(root, "started").delete()
        val builder = ProcessBuilder(File(root, "app/bin/kpui-editor").path, *arguments).inheritIO()
        builder.environment() -= "DESKTOP_OPTS"
        builder.environment() += mapOf("JAVA_HOME" to File(root, java).path) + more
        return builder.start()
    }

    // What the editor's place was started with: Java's options, "--", the arguments.
    private fun start(vararg arguments: String, java: String = "jdk", result: Int = 0): List<String> {
        val process = process(*arguments, java = java, more = mapOf("RESULT" to "$result"))
        assertTrue(process.waitFor(20, TimeUnit.SECONDS))
        assertEquals(result, process.exitValue())
        return File(root, "started").readLines()
    }

    private fun kept(): List<String> = caches.list().orEmpty().sorted()

    @Test
    fun theFirstRunWritesWhatTheNextOnesRead() {
        if (!isLinux) return
        val first = start("/a b/It's.kt")
        assertTrue(first[0].startsWith("-XX:AOTCacheOutput=${caches.canonicalPath}/"), "$first")
        assertEquals(listOf("--", "/a b/It's.kt"), first.drop(1))
        val cache = File(caches, first[0].substringAfterLast('/').substringBeforeLast('.'))
        assertTrue(cache.isFile && cache.name.endsWith(".aot"), "${kept()}")
        assertEquals(listOf("-XX:AOTCache=${cache.canonicalPath}", "--", "/a b/It's.kt"), start("/a b/It's.kt"))
        assertEquals("-XX:AOTCache=${cache.canonicalPath}", start("--startup", "x.kt")[0], "a measurement has it too")

        // Another Java gets its own.
        java("newer", "26.0.1")
        assertTrue(start(java = "newer")[0].startsWith("-XX:AOTCacheOutput="))
        assertEquals("-XX:AOTCache=${cache.canonicalPath}", start()[0])
    }

    @Test
    fun startsPlainlyWhereThereIsNothingToKeep() {
        if (!isLinux) return
        java("old", "22.0.1")
        assertEquals(listOf("--", "x.kt"), start("x.kt", java = "old"))
        assertEquals(listOf("--", "x.kt"), start("x.kt", java = "no such java"))
        assertEquals(listOf("--", "--serve", "/p"), start("--serve", "/p"))
        assertFalse(caches.exists())
    }

    @Test
    fun aRunThatFailedOrWasEndedLeavesNothing() {
        if (!isLinux) return
        start(result = 3)
        assertEquals(emptyList(), kept())

        val process = process(more = mapOf("SLOW" to "yes"))
        val waiting = File(root, "waiting")
        for (i in 0 until 400) if (waiting.exists()) break else Thread.sleep(25)
        // As a logout does; the editor behind the script ends with it.
        process.destroy()
        assertTrue(process.waitFor(20, TimeUnit.SECONDS))
        assertEquals(143, process.exitValue())
        assertEquals(emptyList(), kept())

        // What a run left that could not clean up goes a day later.
        val left = File(caches, "1.aot.99").apply { writeText("half") }
        Files.setLastModifiedTime(left.toPath(), FileTime.from(Instant.now() - Duration.ofDays(3)))
        start()
        assertFalse(left.exists())
        assertEquals(1, kept().size)
    }
}
