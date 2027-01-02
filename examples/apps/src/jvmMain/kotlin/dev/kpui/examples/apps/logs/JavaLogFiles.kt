package dev.kpui.examples.apps.logs

import dev.kpui.examples.platform.ChannelFile
import java.io.InputStream
import java.nio.channels.SeekableByteChannel

// What the log viewer reads on the JVM and on Android, where files come as Java's channels and streams.

/** [channel] as a file that is read where it lies: the desktop's file, an Android provider's file descriptor. */
fun logFile(channel: SeekableByteChannel): LogFile = LogFile.Seekable(ChannelFile(channel))

/** [input] as a stream whose bytes are kept in memory: a pipe, a provider that hands over no file. */
fun logFile(input: InputStream): LogFile = LogFile.Stream({ input.read(it, 0, it.size) }, input::close)

/** Shows the stream [input] gives in place of what the log held, as [LogModel.openFile] does; its bytes are kept in memory. */
fun LogModel.open(name: String, input: () -> InputStream) = openFile(name) { logFile(input()) }
