package dev.kpui.editor.model.debug

/** A connection to a program on this machine that carries plain bytes, as a debugger needs one. */
interface ByteLink : AutoCloseable {
    /** Sends [bytes], all of them; throws when the connection is gone. */
    suspend fun send(bytes: ByteArray)

    /** The next bytes that came, however many; `null` once the connection has ended. */
    suspend fun receive(): ByteArray?

    /** Ends the connection; [receive] gives `null` from then on. */
    override fun close()

    /** As [close], but the other side still gets [last]; nobody waits for that. */
    fun close(last: ByteArray)
}

/** Opens a [ByteLink] to a port of this machine. */
interface ByteLinks {
    /** Connects to [port], or gives `null` where nobody listens. */
    suspend fun connect(port: Int): ByteLink?
}
