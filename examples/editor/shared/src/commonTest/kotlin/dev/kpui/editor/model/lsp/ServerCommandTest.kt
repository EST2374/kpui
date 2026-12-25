package dev.kpui.editor.model.lsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServerCommandTest {
    @Test
    fun argumentsReplaceTheDefaultsForTheirExtensions() {
        val rejected = ArrayList<String>()
        val servers = ServerCommand.fromArguments(listOf("src", "--lsp=.kt=kotlin:/opt/kls/bin/kotlin-lsp --stdio", "--lsp=nonsense")) { rejected.add(it) }
        assertEquals(listOf("kotlin-lsp", "csharp-ls", "clangd", "jdtls", "TypeScript 7", "pyright", "rust-analyzer", "gopls", "HTML", "CSS", "JSON", "YAML", "bash-language-server"), servers.map { it.name })
        assertEquals(mapOf("DOTNET_ROLL_FORWARD" to "Major"), servers[1].environment)
        assertEquals(listOf("/opt/kls/bin/kotlin-lsp", "--stdio"), servers[0].command)
        assertEquals(mapOf(".kt" to "kotlin"), servers[0].languages)
        assertEquals(listOf("--lsp=nonsense"), rejected)
    }

    @Test
    fun anArgumentNamesExtensionsLanguageAndCommand() {
        val server = ServerCommand.parse(".py, .pyi=python:pylsp -v")!!
        assertEquals(mapOf(".py" to "python", ".pyi" to "python"), server.languages)
        assertEquals(listOf("pylsp", "-v"), server.command)
        assertNull(ServerCommand.parse(".py=python:"))
        assertNull(ServerCommand.parse("=python:pylsp"))
    }

    @Test
    fun theFirstServerThatIsInstalledIsTaken() {
        val python = ServerCommand.defaults.single { it.name == "pyright" }
        fun taken(server: ServerCommand, vararg installed: String, files: Set<String> = emptySet()) =
            server.installed({ name -> "/usr/bin/$name".takeIf { name in installed } }, { it in files }, { "/opt/typescript/bin/" + it.substringAfterLast('/') })
        assertNull(taken(python))
        assertEquals(listOf("/usr/bin/pylsp"), taken(python, "pylsp"))
        assertEquals(listOf("/usr/bin/pyright-langserver", "--stdio"), taken(python, "pylsp", "pyright-langserver"))

        // An older `tsc` is no server; it has the old one's file beside it.
        val typescript = ServerCommand.defaults.single { it.name == "TypeScript 7" }
        val old = setOf("/opt/typescript/bin/../lib/tsserver.js")
        assertEquals(listOf("/usr/bin/tsc", "--lsp", "--stdio"), taken(typescript, "tsc"))
        assertNull(taken(typescript, "tsc", files = old))
        assertEquals(listOf("/usr/bin/typescript-language-server", "--stdio"), taken(typescript, "tsc", "typescript-language-server", files = old))
    }

    @Test
    fun aJsonFileThatMayHaveCommentsIsSaidToBeOne() {
        val json = ServerCommand.defaults.single { it.name == "JSON" }
        val spec = LanguageServerSpec(json.name, json.languages) { null }
        assertEquals("jsonc", spec.languageIdOf("/work/tsconfig.json"))
        assertEquals("jsonc", spec.languageIdOf("/work/.vscode/settings.json"))
        assertEquals("json", spec.languageIdOf("/work/settings.json"))
    }

    @Test
    fun pyrightHearsOfTheProjectsPackages() {
        val folders = mapOf(
            "/work/.venv/lib" to listOf("python3.13", "other"),
            "/work/.venv/lib/python3.13/site-packages" to listOf("attrs"),
        )
        val settings = ServerCommand.pythonSettings("/work/") { folders[it] ?: emptyList() }
        assertEquals(listOf("/work/.venv/lib/python3.13/site-packages"), settings["python"]["analysis"]["extraPaths"])
        assertEquals(emptyMap(), ServerCommand.pythonSettings("/other") { folders[it] ?: emptyList() })
    }
}
