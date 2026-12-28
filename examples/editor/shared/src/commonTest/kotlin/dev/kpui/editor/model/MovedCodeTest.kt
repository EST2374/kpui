package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MovedCodeTest {
    private val src = "/p/src/main/kotlin"

    /** The files that changed with the way of [from] to [to], by their path before, as they are after it. */
    private fun move(files: Map<String, String>, from: String, to: String): Map<String, String> = move(files, listOf(from to to))

    private fun move(files: Map<String, String>, moves: List<Pair<String, String>>): Map<String, String> {
        val moved = MovedCode.of(files.map { (path, text) -> CodeFile(path, Rope.of(text)) }, moves)
        val out = LinkedHashMap<String, String>()
        for ((path, text) in files) {
            val changes = moved.changes(path, Rope.of(text))
            for ((a, b) in changes.zipWithNext()) assertTrue(a.end <= b.start, "apart and in order: $changes")
            var now = text
            for (change in changes.reversed()) now = now.substring(0, change.start) + change.text + now.substring(change.end)
            if (changes.isNotEmpty()) {
                assertTrue(now != text, "a change changes something: $changes")
                out[path] = now
            }
        }
        if (moved.isEmpty) assertEquals(emptyMap(), out)
        return out
    }

    @Test
    fun aFilesPackageFollowsItsFolderAndTheImportsFollowThePackage() {
        val files = mapOf(
            "$src/app/Main.kt" to "package app\n\nimport app.model.User\nimport java.io.File\n\nfun main() = println(User(\"x\"))\n",
            "$src/app/model/User.kt" to "package app.model\n\nclass User(val name: String)\n",
            "$src/app/Other.kt" to "package app\n\nclass Other\n",
        )
        assertEquals(
            mapOf(
                "$src/app/Main.kt" to "package app\n\nimport app.data.people.User\nimport java.io.File\n\nfun main() = println(User(\"x\"))\n",
                "$src/app/model/User.kt" to "package app.data.people\n\nclass User(val name: String)\n",
            ),
            move(files, "$src/app/model/User.kt", "$src/app/data/people/User.kt"),
        )
    }

    @Test
    fun filesThatMoveTogetherKeepSeeingEachOther() {
        val files = mapOf(
            "$src/app/Main.kt" to "package app\n\nimport app.net.Reader\n\nfun main() = Reader().read(User())\n",
            "$src/app/User.kt" to "package app\n\nclass User\n",
            "$src/app/net/Reader.kt" to "package app.net\n\nimport app.User\n\nclass Reader {\n    fun read(user: User) = Line(user)\n}\n",
            "$src/app/Line.kt" to "package app\n\nclass Line(val user: User)\n",
        )
        val to = "$src/app/model"
        val after = move(files, listOf("User.kt", "Line.kt", "net/Reader.kt").map { "$src/app/$it" to "$to/${it.substringAfterLast('/')}" })
        assertEquals("package app\n\nimport app.model.Reader\nimport app.model.User\n\nfun main() = Reader().read(User())\n", after["$src/app/Main.kt"])
        assertEquals("package app.model\n\nclass Line(val user: User)\n", after["$src/app/Line.kt"], "no import of what came along")
        assertEquals("package app.model\n\nclass Reader {\n    fun read(user: User) = Line(user)\n}\n", after["$src/app/net/Reader.kt"])
    }

    @Test
    fun whatWasInOnePackageIsImportedAfterwardsBothWays() {
        val files = mapOf(
            "$src/app/Main.kt" to "package app\n\nfun main() = greet(User(\"x\").shown())\n",
            "$src/app/User.kt" to "package app\n\nclass User(val name: String) {\n    fun log() = trace(name)\n}\n\nfun User.shown() = name\n",
            "$src/app/Log.kt" to "package app\n\nfun trace(text: String) = Unit\n\nfun greet(text: String) = Unit\n",
        )
        val after = move(files, "$src/app/User.kt", "$src/app/model/User.kt")
        assertEquals("package app\n\nimport app.model.User\nimport app.model.shown\n\nfun main() = greet(User(\"x\").shown())\n", after["$src/app/Main.kt"])
        assertEquals(
            "package app.model\n\nimport app.trace\n\nclass User(val name: String) {\n    fun log() = trace(name)\n}\n\nfun User.shown() = name\n",
            after["$src/app/User.kt"],
        )
        assertEquals(2, after.size, "the log needs nothing of it")
    }

    @Test
    fun anOperatorIsUsedByItsSignAndAPropertyOfAClassIsNoNameOfThePackage() {
        val files = mapOf(
            "$src/app/Json.kt" to "package app\n\nclass Json(\n    val text: String,\n    val size: Int,\n)\n\noperator fun Json?.get(key: String): Json? = this\n",
            "$src/app/Main.kt" to "package app\n\nfun main(json: Json, size: Int) = println(json[\"a\"])\n",
            "$src/app/Other.kt" to "package app\n\nfun other(size: Int) = size\n\nfun get(size: Int) = size\n",
        )
        val after = move(files, "$src/app/Json.kt", "$src/app/json/Json.kt")
        assertEquals("package app\n\nimport app.json.Json\nimport app.json.get\n\nfun main(json: Json, size: Int) = println(json[\"a\"])\n", after["$src/app/Main.kt"])
        assertEquals(setOf("$src/app/Json.kt", "$src/app/Main.kt"), after.keys)
    }

    @Test
    fun whatIsInternalIsImportedInItsModuleAlone() {
        val files = mapOf(
            "/p/core/src/main/kotlin/app/Text.kt" to "package app\n\ninternal fun trimmed(x: String) = x\n\nfun shown(x: String) = x\n",
            "/p/core/src/test/kotlin/app/TextTest.kt" to "package app\n\nval a = trimmed(shown(\"\"))\n",
            "/p/ui/src/main/kotlin/app/Label.kt" to "package app\n\nclass Label { fun trimmed(x: String) = shown(x)\n    val a = trimmed(\"\") }\n",
        )
        val after = move(files, "/p/core/src/main/kotlin/app/Text.kt", "/p/core/src/main/kotlin/app/text/Text.kt")
        assertEquals("package app\n\nimport app.text.shown\nimport app.text.trimmed\n\nval a = trimmed(shown(\"\"))\n", after["/p/core/src/test/kotlin/app/TextTest.kt"])
        assertEquals("package app\n\nimport app.text.shown\n\nclass Label { fun trimmed(x: String) = shown(x)\n    val a = trimmed(\"\") }\n", after["/p/ui/src/main/kotlin/app/Label.kt"])
    }

    @Test
    fun anImportOfWhatIsInTheSamePackageNowGoes() {
        val files = mapOf(
            "$src/app/ui/View.kt" to "package app.ui\n\nimport app.model.User\n\nclass View(val user: User)\n",
            "$src/app/ui/Page.kt" to "package app.ui\n\nimport app.model.User\nimport app.model.Users\n\nclass Page(val users: Users, val one: User)\n",
            "$src/app/model/User.kt" to "package app.model\n\nimport app.ui.Color\n\nclass User(val color: Color)\n",
            "$src/app/model/Users.kt" to "package app.model\n\nclass Users(val all: List<User>)\n",
            "$src/app/ui/Color.kt" to "package app.ui\n\nclass Color\n",
        )
        assertEquals(
            mapOf(
                "$src/app/ui/View.kt" to "package app.ui\n\nclass View(val user: User)\n",
                "$src/app/ui/Page.kt" to "package app.ui\n\nimport app.model.Users\n\nclass Page(val users: Users, val one: User)\n",
                "$src/app/model/User.kt" to "package app.ui\n\nclass User(val color: Color)\n",
                "$src/app/model/Users.kt" to "package app.model\n\nimport app.ui.User\n\nclass Users(val all: List<User>)\n",
            ),
            move(files, "$src/app/model/User.kt", "$src/app/ui/User.kt"),
        )
    }

    @Test
    fun aRenamedFolderRenamesItsPackagesStarsAliasesAndFullNames() {
        val files = mapOf(
            "$src/app/model/User.kt" to "package app.model\n\nimport app.model.inner.Key\n\nclass User(val key: Key) { class Name }\n",
            "$src/app/model/inner/Key.kt" to "package app.model.inner\n\nclass Key\n",
            "$src/app/Main.kt" to "package app\n\nimport app.model.*\nimport app.model.User.Name\nimport app.model.inner.Key as K\n\n" +
                "/** Shows [app.model.User]. */\nval user = app.model.User(K())\nval text = \"app.model.User\"\nval other = myapp.model.User\n",
        )
        assertEquals(
            mapOf(
                "$src/app/model/User.kt" to "package app.data\n\nimport app.data.inner.Key\n\nclass User(val key: Key) { class Name }\n",
                "$src/app/model/inner/Key.kt" to "package app.data.inner\n\nclass Key\n",
                "$src/app/Main.kt" to "package app\n\nimport app.data.*\nimport app.data.User.Name\nimport app.data.inner.Key as K\n\n" +
                    "/** Shows [app.data.User]. */\nval user = app.data.User(K())\nval text = \"app.model.User\"\nval other = myapp.model.User\n",
            ),
            move(files, "$src/app/model", "$src/app/data"),
        )
    }

    @Test
    fun aStarThatHalfStillStandsForGetsTheOtherHalfBesideIt() {
        val files = mapOf(
            "$src/app/model/User.kt" to "package app.model\n\nclass User\n",
            "$src/app/model/Group.kt" to "package app.model\n\nclass Group\n",
            "$src/app/Main.kt" to "package app\n\nimport app.model.*\n\nval all = listOf(User(), Group())\n",
            "$src/app/Less.kt" to "package app\n\nimport app.model.*\n\nval all = listOf(Group())\n",
        )
        val after = move(files, "$src/app/model/User.kt", "$src/app/people/User.kt")
        assertEquals("package app\n\nimport app.model.*\nimport app.people.User\n\nval all = listOf(User(), Group())\n", after["$src/app/Main.kt"])
        assertEquals(setOf("$src/app/model/User.kt", "$src/app/Main.kt"), after.keys)
        // And back: the star brings both again.
        val moved = files.mapKeys { if (it.key == "$src/app/model/User.kt") "$src/app/people/User.kt" else it.key } +
            mapOf("$src/app/people/User.kt" to after.getValue("$src/app/model/User.kt"), "$src/app/Main.kt" to after.getValue("$src/app/Main.kt"))
        assertEquals(files["$src/app/Main.kt"], move(moved, "$src/app/people/User.kt", "$src/app/model/User.kt")["$src/app/Main.kt"])
    }

    @Test
    fun javaHasItsOwnWords() {
        val java = "/p/src/main/java"
        val files = mapOf(
            "$java/app/Util.java" to "package app;\n\npublic class Util {\n    public static int twice(int x) { return 2 * x; }\n}\n",
            "$java/app/Main.java" to "package app;\n\nclass Main {\n    int x = Util.twice(2);\n}\n",
            "$java/app/ui/View.java" to "package app.ui;\n\nimport static app.Util.twice;\n\nimport app.Util;\n\nclass View {\n    int x = twice(1) + Util.twice(2);\n}\n",
        )
        val after = move(files, "$java/app/Util.java", "$java/app/math/Util.java")
        assertEquals("package app.math;\n\npublic class Util {\n    public static int twice(int x) { return 2 * x; }\n}\n", after["$java/app/Util.java"])
        assertEquals("package app;\n\nimport app.math.Util;\n\nclass Main {\n    int x = Util.twice(2);\n}\n", after["$java/app/Main.java"])
        val view = after.getValue("$java/app/ui/View.java")
        assertTrue("import static app.math.Util.twice;\n" in view && "import app.math.Util;\n" in view && "import app.Util" !in view && "static app.Util" !in view, view)
    }

    @Test
    fun whereTheFoldersSayNoPackageItStays() {
        fun packageAfter(path: String, name: String, to: String, vararg others: Pair<String, String>): String? {
            val text = if (name.isEmpty()) "class Moved\n" else "package $name\n\nclass Moved\n"
            return move(mapOf(path to text) + others, path, to)[path]?.let { Imports.ownerOf(Rope.of(it), ImportLanguage.Kotlin) }
        }
        // To the same package of other sources, as from common code to one platform's.
        assertEquals(null, packageAfter("/p/src/commonMain/kotlin/app/ui/A.kt", "app.ui", "/p/src/jvmMain/kotlin/app/ui/A.kt"))
        // Sources that leave out the front of the package, as Kotlin's do.
        assertEquals("com.me.app.ui", packageAfter("/p/src/A.kt", "com.me.app", "/p/src/ui/A.kt"))
        assertEquals("com.me.app", packageAfter("/p/src/ui/A.kt", "com.me.app.ui", "/p/src/A.kt"))
        // The files there know better than the folder's name.
        assertEquals("com.me.pages", packageAfter("/p/src/A.kt", "com.me.app", "/p/src/ui/A.kt", "/p/src/ui/B.kt" to "package com.me.pages\n\nclass B\n"))
        // A name that no package can have, and a folder outside of all sources.
        assertEquals(null, packageAfter("$src/app/A.kt", "app", "$src/app/my-ui/A.kt"))
        assertEquals(null, packageAfter("$src/app/A.kt", "app", "$src/app/in/A.kt"))
        assertEquals(null, packageAfter("$src/app/A.kt", "app", "/p/docs/A.kt"))
        // The folder with the sources in it has another name now; their packages have not.
        assertEquals(emptyMap(), move(mapOf("$src/app/A.kt" to "package app\n\nclass A\n"), "/p/src", "/p/source"))
        // A file without a package gets one, a script never does.
        assertEquals("app", packageAfter("$src/A.kt", "", "$src/app/A.kt"))
        assertEquals(emptyMap(), move(mapOf("$src/a.main.kts" to "println(1)\n"), "$src/a.main.kts", "$src/app/a.main.kts"))
        // Under a comment and an annotation of the file.
        assertEquals(
            mapOf("$src/A.kt" to "// A\n@file:Suppress(\"x\")\n\npackage app\n\nclass A\n"),
            move(mapOf("$src/A.kt" to "// A\n@file:Suppress(\"x\")\n\nclass A\n"), "$src/A.kt", "$src/app/A.kt"),
        )
    }

    @Test
    fun windowsLinesAndNamesInTwoFilesSurvive() {
        val files = mapOf(
            "$src/app/a/Size.kt" to "package app.a\r\n\r\nfun size(x: Int) = x\r\n",
            "$src/app/a/More.kt" to "package app.a\r\n\r\nfun size(x: String) = x\r\n",
            "$src/app/Main.kt" to "package app\r\n\r\nimport app.a.size\r\n\r\nval x = size(1)\r\n",
        )
        val after = move(files, "$src/app/a/Size.kt", "$src/app/b/Size.kt")
        assertEquals("package app\r\n\r\nimport app.a.size\r\nimport app.b.size\r\n\r\nval x = size(1)\r\n", after["$src/app/Main.kt"], "whichever is meant")
        assertEquals("package app.b\r\n\r\nfun size(x: Int) = x\r\n", after["$src/app/a/Size.kt"])
    }

    @Test
    fun includesFollowTheHeaderAndTheFileThatNamesIt() {
        val files = mapOf(
            "/p/src/main.c" to "#include <stdio.h>\n#include \"geo/shape.h\"\n#include \"util.h\"\n\nint main() { return 0; }\n",
            "/p/src/util.h" to "#pragma once\n",
            "/p/src/geo/shape.h" to "#pragma once\n#include \"../util.h\"\n",
            "/p/src/geo/shape.c" to "#include \"shape.h\"\n#include \"geo/shape.h\"\n",
            "/p/include/lib/api.h" to "#pragma once\n",
            "/p/src/use.c" to "#include <lib/api.h> // the API\n",
        )
        assertEquals(
            mapOf(
                "/p/src/main.c" to "#include <stdio.h>\n#include \"shapes/flat/shape.h\"\n#include \"util.h\"\n\nint main() { return 0; }\n",
                "/p/src/geo/shape.h" to "#pragma once\n#include \"../../util.h\"\n",
                "/p/src/geo/shape.c" to "#include \"../shapes/flat/shape.h\"\n#include \"shapes/flat/shape.h\"\n",
            ),
            move(files, "/p/src/geo/shape.h", "/p/src/shapes/flat/shape.h"),
        )
        assertEquals(
            mapOf("/p/src/use.c" to "#include <kpui/api.h> // the API\n"),
            move(files, "/p/include/lib", "/p/include/kpui"),
        )
        assertEquals(emptyMap(), move(files, "/p/include", "/p/headers"), "the folder that they are named from")
        assertEquals(mapOf("/p/src/main.c" to "#include <stdio.h>\n#include \"geo/shape.h\"\n#include \"help.h\"\n\nint main() { return 0; }\n", "/p/src/geo/shape.h" to "#pragma once\n#include \"../help.h\"\n"), move(files, "/p/src/util.h", "/p/src/help.h"))
    }
}
