package dev.kpui.editor.model.lsp

/**
 * A language server that runs as a program on this machine: a [name] to show, the file
 * extensions it handles mapped to the protocol's language ids ([languages], as in
 * [LanguageServerSpec]), and the [command] that starts it, its first word looked up on the
 * `PATH`, with [environment] added to the editor's own. [help] says how to install it, for
 * where it is missing. The desktop's and the native program's
 * transports turn it into a [LanguageServerSpec].
 */
class ServerCommand(
    val name: String,
    val languages: Map<String, String>,
    val command: List<String>,
    val environment: Map<String, String> = emptyMap(),
    val help: String? = null,
) {
    companion object {
        /**
         * The servers the editor looks for: JetBrains' Kotlin language server (`kotlin-lsp`, from
         * github.com/Kotlin/kotlin-lsp) for Kotlin, `csharp-ls` for C# (`dotnet tool install
         * --global csharp-ls`), clangd for C and C++, `jdtls` for Java. Each is used only when installed.
         */
        val defaults: List<ServerCommand> = listOf(
            ServerCommand("Kotlin LSP", mapOf(".kt" to "kotlin", ".kts" to "kotlin"), listOf("kotlin-lsp", "--stdio"),
                help = "Unpack the newest build from https://github.com/Kotlin/kotlin-lsp/releases and link its bin/intellij-server as ~/.local/bin/kotlin-lsp."),
            // csharp-ls is built for one .NET version; rolling forward lets it run on a newer one,
            // which is often the only one installed.
            ServerCommand("csharp-ls", mapOf(".cs" to "csharp", ".csx" to "csharp"), listOf("csharp-ls"), mapOf("DOTNET_ROLL_FORWARD" to "Major"),
                help = "Install it with: dotnet tool install --global csharp-ls"),
            ServerCommand("clangd", mapOf(".c" to "c", ".h" to "c", ".cpp" to "cpp", ".cc" to "cpp", ".hpp" to "cpp"), listOf("clangd"),
                help = "Install clangd from your system's packages, where it is often a part of clang."),
            // Eclipse's server, which IDEs other than Eclipse use too; its newest builds need Java 25 to run.
            ServerCommand("jdtls", mapOf(".java" to "java"), listOf("jdtls"),
                help = "Install jdtls (Eclipse JDT Language Server) from your system's packages, on Arch Linux from the AUR. Its newest builds need Java 25."),
        )

        /**
         * The server of a command-line argument `--lsp=.kt,.kts=kotlin:kotlin-lsp --stdio` (given
         * without `--lsp=`): the extensions, the protocol's language id, and the command; `null`
         * when [text] has not that shape.
         */
        fun parse(text: String): ServerCommand? {
            val equals = text.indexOf('=')
            val colon = text.indexOf(':', equals + 1)
            if (equals <= 0 || colon <= equals + 1) return null
            val extensions = text.substring(0, equals).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val languageId = text.substring(equals + 1, colon)
            val command = text.substring(colon + 1).trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (extensions.isEmpty() || command.isEmpty()) return null
            return ServerCommand(command.first().substringAfterLast('/'), extensions.associateWith { languageId }, command)
        }

        /**
         * The servers a program's [args] ask for: each `--lsp=` argument, then the [defaults] for
         * the extensions none of those took. [rejected] hears each `--lsp=` argument that could
         * not be read.
         */
        fun fromArguments(args: List<String>, rejected: (String) -> Unit = {}): List<ServerCommand> {
            val chosen = args.filter { it.startsWith("--lsp=") }.mapNotNull { argument ->
                parse(argument.removePrefix("--lsp=")) ?: null.also { rejected(argument) }
            }
            val taken = chosen.flatMap { it.languages.keys }.toSet()
            return chosen + defaults.filter { server -> server.languages.keys.none { it in taken } }
        }
    }
}
