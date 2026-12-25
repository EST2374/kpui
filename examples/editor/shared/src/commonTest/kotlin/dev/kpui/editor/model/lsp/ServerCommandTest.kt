package dev.kpui.editor.model.lsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServerCommandTest {
    @Test
    fun argumentsReplaceTheDefaultsForTheirExtensions() {
        val rejected = ArrayList<String>()
        val servers = ServerCommand.fromArguments(listOf("src", "--lsp=.kt=kotlin:/opt/kls/bin/kotlin-lsp --stdio", "--lsp=nonsense")) { rejected.add(it) }
        assertEquals(listOf("kotlin-lsp", "csharp-ls", "clangd", "jdtls"), servers.map { it.name })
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
}
