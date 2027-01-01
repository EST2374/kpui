package dev.kpui.editor.desktop

import java.net.InetAddress

/** What the editor says and reads about the token that lets others into a project ([Main][main]'s `--serve` and `--remote=`). */
internal object Serving {
    /** The variable of the environment that `--remote=` takes the token from: other users of a computer can read the command line of a program, but not its environment. */
    const val TOKEN_VARIABLE = "KPUI_EDITOR_TOKEN"

    /**
     * What `--serve` prints once it serves [folder] at [address] and [port]: beside how to connect,
     * what [token] is worth, since whoever writes a project's build files decides what runs there.
     */
    fun words(folder: String, address: InetAddress, port: Int, token: String, servers: List<String>): List<String> = listOfNotNull(
        "Serving $folder on ${address.hostAddress}:$port",
        "Token: $token",
        "Whoever has this token can change these files and so run programs on this computer. Replace it with --new-token.",
        if (address.isLoopbackAddress) null else "The port is open to the network: with the token, that goes for everyone who can reach this computer.",
        "Language servers: ${servers.joinToString().ifEmpty { "none installed" }}",
        if (address.isLoopbackAddress) "From a phone on USB: adb reverse tcp:$port tcp:$port, then connect to 127.0.0.1:$port" else null,
    )

    /** The token for `--remote=`: the one after `--token=`, else the one in [environment], or an empty one. */
    fun tokenFor(arguments: List<String>, environment: (String) -> String?): String =
        (arguments.firstOrNull { it.startsWith("--token=") }?.removePrefix("--token=") ?: environment(TOKEN_VARIABLE)).orEmpty().trim()
}
