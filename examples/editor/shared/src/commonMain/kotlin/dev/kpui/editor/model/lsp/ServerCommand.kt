package dev.kpui.editor.model.lsp

/**
 * A language server that runs as a program on this machine: a [name] to show, the file
 * extensions it handles mapped to the protocol's language ids ([languages], as in
 * [LanguageServerSpec]), and the [command] that starts it, its first word looked up on the
 * `PATH`, with [environment] added to the editor's own. Where that is not installed, the first
 * of [others] that is takes its place: other servers for the same language. [help] says how to
 * install it, for where all are missing, but for one that [isExtra]. [options] are what
 * [LanguageServerSpec.options] asks for, given the project's folder and a function that lists
 * the names in a folder (none for one that is not there). The desktop's and the native
 * program's transports turn it into a [LanguageServerSpec].
 */
class ServerCommand(
    val name: String,
    val languages: Map<String, String>,
    val command: List<String>,
    val environment: Map<String, String> = emptyMap(),
    val help: String? = null,
    val others: List<List<String>> = emptyList(),
    val isExtra: Boolean = false,
    val options: (rootPath: String, namesIn: (folder: String) -> List<String>) -> ServerOptions = { _, _ -> ServerOptions() },
) {
    /**
     * The command to start, its first word as the full path that [find] gives for a program;
     * `null` when none is installed. [exists] says whether there is a file at a path, and
     * [resolve] gives the path of the program that a link leads to.
     */
    fun installed(find: (program: String) -> String?, exists: (path: String) -> Boolean, resolve: (path: String) -> String): List<String>? {
        for (candidate in listOf(command) + others) {
            val program = find(candidate.first()) ?: continue
            // `tsc` speaks the protocol since TypeScript 7. The ones before it, which many have
            // for building, came with their server in a file of its own and know no `--lsp`.
            if (candidate.first() == "tsc" && exists(resolve(program).substringBeforeLast('/') + "/../lib/tsserver.js")) continue
            return listOf(program) + candidate.drop(1)
        }
        return null
    }

    companion object {
        /**
         * Folders in the user's home where tools are often installed without being on the
         * `PATH`, above all not on that of a program started from the desktop's menu: .NET's
         * global tools, the user's own programs, Rust's, Go's, and npm's and Bun's global ones.
         */
        val usualFolders: List<String> = listOf(".dotnet/tools", ".local/bin", ".cargo/bin", "go/bin", ".npm-global/bin", ".bun/bin")

        /**
         * The servers the editor looks for: JetBrains' Kotlin language server (`kotlin-lsp`, from
         * github.com/Kotlin/kotlin-lsp) for Kotlin, `csharp-ls` for C# (`dotnet tool install
         * --global csharp-ls`), clangd for C and C++, `jdtls` for Java, TypeScript's own for it and
         * JavaScript, pyright or another for Python, `rust-analyzer` for Rust, `gopls` for Go,
         * and as extras those that VS Code uses for pages, styles, settings and shell scripts.
         * Each is used only when installed, and only from the machine, never from a project's own
         * folders. That keeps a project from bringing a server along, but not from having programs
         * of its own run: some servers build what they read, as `rust-analyzer` does with a
         * `build.rs`, or load a Gradle, Maven or MSBuild build, which is a program too. A server
         * starts with the first file of its language that is opened, and nothing asks before that,
         * so such a file of a project someone else wrote is only to be opened if they are trusted.
         */
        val defaults: List<ServerCommand> = listOf(
            ServerCommand("Kotlin LSP", mapOf(".kt" to "kotlin", ".kts" to "kotlin"), listOf("kotlin-lsp", "--stdio"),
                help = "Unpack the newest build from https://github.com/Kotlin/kotlin-lsp/releases and link its bin/intellij-server as ~/.local/bin/kotlin-lsp.",
                options = { _, _ -> ServerOptions(mapOf("jetbrains" to mapOf("kotlin" to mapOf("hints" to mapOf("parameters" to true)))), findsSubtypes = false) }),
            // csharp-ls is built for one .NET version; rolling forward lets it run on a newer one,
            // which is often the only one installed.
            ServerCommand("csharp-ls", mapOf(".cs" to "csharp", ".csx" to "csharp"), listOf("csharp-ls"), mapOf("DOTNET_ROLL_FORWARD" to "Major"),
                help = "Install it with: dotnet tool install --global csharp-ls"),
            ServerCommand("clangd", mapOf(".c" to "c", ".h" to "c", ".cpp" to "cpp", ".cc" to "cpp", ".hpp" to "cpp"), listOf("clangd"),
                help = "Install clangd from your system's packages, where it is often a part of clang."),
            // Eclipse's server, which IDEs other than Eclipse use too; its newest builds need Java 25 to run.
            ServerCommand("jdtls", mapOf(".java" to "java"), listOf("jdtls"),
                help = "Install jdtls (Eclipse JDT Language Server) from your system's packages, on Arch Linux from the AUR. Its newest builds need Java 25."),
            ServerCommand(
                "TypeScript 7",
                mapOf(
                    ".ts" to "typescript", ".mts" to "typescript", ".cts" to "typescript", ".tsx" to "typescriptreact",
                    ".js" to "javascript", ".mjs" to "javascript", ".cjs" to "javascript", ".jsx" to "javascriptreact",
                ),
                listOf("tsc", "--lsp", "--stdio"),
                help = "Install TypeScript 7 or newer with: npm install --global typescript",
                others = listOf(listOf("vtsls", "--stdio"), listOf("typescript-language-server", "--stdio")),
                options = { _, _ -> ServerOptions(listOf("typescript", "javascript").associateWith { mapOf("inlayHints" to mapOf("parameterNames" to mapOf("enabled" to "literals"))) }) },
            ),
            ServerCommand(
                "pyright", mapOf(".py" to "python", ".pyi" to "python", ".pyw" to "python"), listOf("basedpyright-langserver", "--stdio"),
                help = "Install one from your system's packages, or with: npm install --global pyright",
                others = listOf(listOf("pyright-langserver", "--stdio"), listOf("pylsp"), listOf("jedi-language-server")),
                options = { root, namesIn -> ServerOptions(pythonSettings(root, namesIn) + PYTHON_HINTS) },
            ),
            ServerCommand("rust-analyzer", mapOf(".rs" to "rust"), listOf("rust-analyzer"),
                help = "Install it with: rustup component add rust-analyzer"),
            ServerCommand("gopls", mapOf(".go" to "go"), listOf("gopls"),
                help = "Install it with: go install golang.org/x/tools/gopls@latest",
                options = { _, _ -> ServerOptions(mapOf("gopls" to mapOf("hints" to mapOf("parameterNames" to true)))) }),
            // Those of VS Code, each a program of its own (npm's vscode-langservers-extracted). They
            // format only when told to, and what is a comment in a JSON file with comments is no mistake.
            ServerCommand("HTML", mapOf(".html" to "html", ".htm" to "html"), listOf("vscode-html-language-server", "--stdio"),
                others = listOf(listOf("vscode-html-languageserver", "--stdio")), isExtra = true, options = { _, _ -> WEB }),
            ServerCommand("CSS", mapOf(".css" to "css", ".scss" to "scss", ".less" to "less"), listOf("vscode-css-language-server", "--stdio"),
                others = listOf(listOf("vscode-css-languageserver", "--stdio")), isExtra = true, options = { _, _ -> WEB }),
            ServerCommand(
                "JSON",
                mapOf("tsconfig.json" to "jsonc", "jsconfig.json" to "jsonc", ".jsonc" to "jsonc", "/.vscode/settings.json" to "jsonc", ".json" to "json"),
                listOf("vscode-json-language-server", "--stdio"),
                others = listOf(listOf("vscode-json-languageserver", "--stdio")), isExtra = true, options = { _, _ -> WEB },
            ),
            // It would ask a web site which files have which shape, and load the shapes; the editor loads
            // nothing unasked. That notification makes it ask the editor instead (`vscode/content`).
            ServerCommand("YAML", mapOf(".yaml" to "yaml", ".yml" to "yaml"), listOf("yaml-language-server", "--stdio"), isExtra = true,
                options = { _, _ -> ServerOptions(mapOf("yaml" to mapOf("schemaStore" to mapOf("enable" to false))), snippets = true, afterStart = listOf("yaml/registerContentRequest")) }),
            ServerCommand("bash-language-server", mapOf(".sh" to "shellscript", ".bash" to "shellscript"), listOf("bash-language-server", "start"), isExtra = true),
        )

        // basedpyright would also write the type behind every variable.
        private val PYTHON_HINTS = mapOf("basedpyright" to mapOf("analysis" to mapOf("inlayHints" to mapOf("variableTypes" to false, "functionReturnTypes" to false, "genericTypes" to false))))

        // Settings of theirs that are missing altogether make the first two stop looking for mistakes.
        private val WEB = ServerOptions(
            settings = listOf("css", "scss", "less", "html", "javascript").associateWith { emptyMap<String, Any?>() },
            snippets = true,
            // Of the addresses a JSON file can name its schema by, those on this machine only.
            initialization = mapOf("provideFormatter" to true, "handledSchemaProtocols" to listOf("file")),
        )

        /**
         * Tells pyright of the packages in the project's own environment (`.venv`), which it
         * looks for only when a file in the project says so. As folders to look in, not as the
         * Python to ask, which would be a program of the project's that runs.
         */
        fun pythonSettings(rootPath: String, namesIn: (folder: String) -> List<String>): Map<String, Any?> {
            val packages = listOf(".venv", "venv").flatMap { name ->
                val folder = "${rootPath.trimEnd('/', '\\')}/$name"
                val libraries = namesIn("$folder/lib").filter { it.startsWith("python") }.map { "$folder/lib/$it/site-packages" } + "$folder/Lib/site-packages"
                libraries.filter { namesIn(it).isNotEmpty() }
            }
            return if (packages.isEmpty()) emptyMap() else mapOf("python" to mapOf("analysis" to mapOf("extraPaths" to packages)))
        }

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
