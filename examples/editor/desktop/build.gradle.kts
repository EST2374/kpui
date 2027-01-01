import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

apply(from = rootProject.file("gradle/skiko-runtime.gradle.kts"))
val skikoRuntime: String by extra

// The editor on the desktop (roadmap track E). On Java 22 or later like the desktop gallery, so
// it can draw with WebGPU (KPUI_RENDERER=gpu) through kpui-wgpu.
kotlin {
    jvmToolchain(25)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_22) }
}

java {
    targetCompatibility = JavaVersion.VERSION_22
}

// What the editor asks of a real shell, shared with the native program's tests.
kotlin.sourceSets.test { kotlin.srcDir("../shared/src/shellTest/kotlin") }

dependencies {
    implementation(project(":examples:editor:shared"))
    runtimeOnly(skikoRuntime)
    runtimeOnly(project(":kpui-wgpu"))
    testImplementation(kotlin("test"))
}

tasks.test {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    // StartScriptTest runs what is in it.
    inputs.dir("src/main/dist").withPathSensitivity(PathSensitivity.RELATIVE)
}

application {
    mainClass.set("dev.kpui.editor.desktop.MainKt")
    // The WebGPU renderer's options (see examples/desktop); only this OS's AWT package is exported.
    val awtPeers = if (System.getProperty("os.name").lowercase().startsWith("windows")) "sun.awt.windows" else "sun.awt.X11"
    applicationDefaultJvmArgs = listOf(
        "--enable-native-access=ALL-UNNAMED",
        "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
        "--add-exports=java.desktop/$awtPeers=ALL-UNNAMED",
    )
}

// `bin/kpui-editor` hands the start script Java's options in DESKTOP_OPTS. They are for this one
// program, not for what is started in the editor's terminal.
tasks.startScripts {
    doLast {
        val start = "exec \"\$JAVACMD\" \"\$@\""
        val text = unixScript.readText()
        check(start in text) { "The start script of this Gradle ends in another way" }
        unixScript.writeText(text.replace(start, "unset DESKTOP_OPTS\n$start"))
    }
}

// `./gradlew :examples:editor:desktop:run --args=path/to/folder` opens a project (or a file in its folder); a relative path
// is taken from the directory Gradle was started in, not from this module's.
tasks.named<JavaExec>("run") {
    workingDir = rootProject.layout.projectDirectory.asFile
    providers.environmentVariable("PWD").orNull?.let { workingDir = File(it) }
}

// The editor in the desktop's application menu and in the file manager (Linux). `installEditor`
// copies the program to ~/.local/share/kpui-editor (or under XDG_DATA_HOME), where it outlives
// `clean` and a change of branch, and writes
//  - the entry that starts it with the JDK this build compiles with (the program needs Java 22
//    or later, which `java` on the path need not be). It takes paths, so a file manager lists
//    the editor under "Open with" for a folder and for a text file;
//  - for GNOME's Files (Nautilus) a script, "Open in kpui Editor" under Scripts in the menu of
//    a folder, a file or the folder shown, and the same as an entry of that menu itself where
//    the package nautilus-python is installed.
// Both start it with `bin/kpui-editor` (src/main/dist), which has Java keep the classes of the
// first run for the next ones.
// What a double click on a folder or a text file does stays as it was: the program that opened
// them before is written down as their default first, since the newest entry would otherwise
// take its place in some desktops. `-Pkpui.editor.openWith=false` leaves the entry without
// folders and text files, and the defaults alone. Run it again after a change;
// `uninstallEditor` removes what it wrote.
val editorDataHome = providers.environmentVariable("XDG_DATA_HOME")
    .orElse(providers.systemProperty("user.home").map { "$it/.local/share" })
val editorConfigHome = providers.environmentVariable("XDG_CONFIG_HOME")
    .orElse(providers.systemProperty("user.home").map { "$it/.config" })
val editorHome = editorDataHome.map { "$it/kpui-editor" }
val editorEntry = editorDataHome.map { "$it/applications/kpui-editor.desktop" }
// German where the desktop speaks German: the script's file name is what the menu shows.
val editorMenuLabel = providers.environmentVariable("LC_ALL").filter { it.isNotEmpty() }
    .orElse(providers.environmentVariable("LC_MESSAGES").filter { it.isNotEmpty() })
    .orElse(providers.environmentVariable("LANG"))
    .map { if (it.startsWith("de")) "In kpui Editor öffnen" else "Open in kpui Editor" }
    .orElse("Open in kpui Editor")
val editorScripts = editorDataHome.map { "$it/nautilus/scripts" }
val editorExtension = editorDataHome.map { "$it/nautilus-python/extensions/kpui-editor.py" }
val editorOpenWith = providers.gradleProperty("kpui.editor.openWith").map { it != "false" }.orElse(true)

val installEditorFiles = tasks.register<Sync>("installEditorFiles") {
    from(tasks.named("installDist"))
    from("src/main/desktop") { include("kpui-editor.png") }
    into(editorHome)
}

/** The names the script has had, so that a change of language leaves one of them. */
val editorScriptNames = listOf("Open in kpui Editor", "In kpui Editor öffnen")

tasks.register("installEditor") {
    group = "application"
    description = "Installs the editor and adds it to the desktop's application menu and to the file manager's menus (Linux)."
    dependsOn(installEditorFiles)
    val home = editorHome
    val entry = editorEntry
    val configHome = editorConfigHome
    val label = editorMenuLabel
    val scripts = editorScripts
    val extension = editorExtension
    val openWith = editorOpenWith
    val scriptNames = editorScriptNames
    val javaHome = javaToolchains.launcherFor(java.toolchain).map { it.metadata.installationPath.asFile.absolutePath }
    doLast {
        // A value of the entry in quotes, as the Desktop Entry Specification wants one with spaces written.
        fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$").replace("`", "\\`") + "\""
        // The same for a shell and for Python: single quotes, with those inside written out.
        fun shell(text: String) = "'" + text.replace("'", "'\\''") + "'"
        fun python(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        // What a program prints, or null where it is missing or fails.
        fun said(vararg command: String): String? = try {
            val process = ProcessBuilder(*command).redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().readText().trim()
            if (process.waitFor() == 0) text else null
        } catch (failure: java.io.IOException) {
            null
        }

        val launcher = home.get() + "/bin/kpui-editor"
        // Folders, text, and the languages the editor colours: some desktops offer a program
        // only for the types it names, although each of these is a kind of text/plain.
        val types = if (!openWith.get()) emptyList() else listOf(
            "inode/directory", "text/plain", "text/x-kotlin", "text/x-gradle", "text/x-csharp",
            "text/x-csrc", "text/x-chdr", "text/x-c++src", "text/x-c++hdr",
        )
        // Asked before the entry is there, so that the answer is the program of until now.
        val entryName = File(entry.get()).name
        val defaults = types.associateWith { said("xdg-mime", "query", "default", it).orEmpty() }

        val file = File(entry.get())
        file.parentFile.mkdirs()
        file.writeText(
            """
            [Desktop Entry]
            Type=Application
            Name=kpui Editor
            GenericName=Code Editor
            GenericName[de]=Code-Editor
            Comment=The code editor built on kpui
            Comment[de]=Der Code-Editor auf kpui
            Exec=env ${quoted("JAVA_HOME=" + javaHome.get())} ${quoted(launcher)} %F
            Icon=${home.get()}/kpui-editor.png
            Terminal=false
            Categories=Development;IDE;TextEditor;
            StartupWMClass=dev-kpui-editor-desktop-MainKt
            """.trimIndent() + "\n" + (if (types.isEmpty()) "" else "MimeType=${types.joinToString("") { "$it;" }}\n"),
        )
        println("The editor is in the application menu: ${file.path}")

        // A default that is written down stays; one that was only the desktop's pick is written
        // down now, or the new entry could become it.
        val pinned = File(configHome.get(), "mimeapps.list").takeIf { it.isFile }?.readLines().orEmpty()
        for ((type, program) in defaults) {
            if (program.isEmpty() || program == entryName) continue
            if (pinned.any { it.startsWith("$type=") }) continue
            if (said("xdg-mime", "default", program, type) != null) println("$type keeps opening with $program (written to mimeapps.list)")
        }
        said("update-desktop-database", file.parentFile.path)

        // GNOME's Files: a script is listed under Scripts by its file name.
        val folder = File(scripts.get())
        folder.mkdirs()
        for (name in scriptNames) if (name != label.get()) File(folder, name).delete()
        val script = File(folder, label.get())
        script.writeText(
            """
            #!/bin/sh
            # Written by kpui's installEditor: opens what is selected in the kpui editor, or the
            # folder shown where nothing is.
            export JAVA_HOME=${shell(javaHome.get())}
            if [ -n "${'$'}NAUTILUS_SCRIPT_SELECTED_FILE_PATHS" ]; then
                printf '%s' "${'$'}NAUTILUS_SCRIPT_SELECTED_FILE_PATHS" | xargs -d '\n' ${shell(launcher)}
            else
                exec ${shell(launcher)} "${'$'}PWD"
            fi
            """.trimIndent() + "\n",
        )
        script.setExecutable(true)
        println("Files (Nautilus) has it under Scripts: ${script.path}")

        // With nautilus-python the same is an entry of the menu itself; without, the file is not read.
        val plugin = File(extension.get())
        plugin.parentFile.mkdirs()
        plugin.writeText(
            """
            # Written by kpui's installEditor: "${label.get()}" in the menu of GNOME's Files, for
            # folders, files and the folder shown. Needs the package nautilus-python.
            import os
            import subprocess

            from gi.repository import GObject, Nautilus

            LAUNCHER = ${python(launcher)}
            JAVA_HOME = ${python(javaHome.get())}
            LABEL = ${python(label.get())}


            def _path(item):
                location = item.get_location()
                return location.get_path() if location is not None else None


            class KpuiEditorMenu(GObject.GObject, Nautilus.MenuProvider):
                def _open(self, _item, paths):
                    subprocess.Popen([LAUNCHER] + paths, env=dict(os.environ, JAVA_HOME=JAVA_HOME), start_new_session=True)

                def _entry(self, name, paths):
                    item = Nautilus.MenuItem(name=name, label=LABEL)
                    item.connect("activate", self._open, paths)
                    return [item]

                # Files 43 and later pass the files alone, earlier ones the window first.
                def get_file_items(self, *args):
                    files = args[-1]
                    paths = [path for path in (_path(item) for item in files) if path]
                    if not paths or len(paths) != len(files):
                        return []
                    return self._entry("KpuiEditor::open", paths)

                def get_background_items(self, *args):
                    path = _path(args[-1])
                    return self._entry("KpuiEditor::open_folder", [path]) if path else []
            """.trimIndent() + "\n",
        )
    }
}

tasks.register<Delete>("uninstallEditor") {
    group = "application"
    description = "Removes what installEditor installed; the defaults it wrote down for folders and text files stay."
    delete(editorHome, editorEntry, editorExtension)
    delete(editorScriptNames.map { name -> editorScripts.map { "$it/$name" } })
}
