/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import moe.rukamori.archivetune.devicesync.wire.DeviceMessage
import moe.rukamori.archivetune.devicesync.wire.FrameCodec
import moe.rukamori.archivetune.devicesync.wire.MessageCodec
import java.io.InputStream
import java.io.OutputStream

/**
 * Ordered, message-framed transport. Deliberately message-oriented rather than flow-oriented
 * so the handshake reads as a straight-line conversation; the socket adapter is per platform.
 */
interface DevicePipe {
    suspend fun send(message: DeviceMessage)

    suspend fun receive(): DeviceMessage

    suspend fun close()
}

/** Adapts a blocking socket pair. One reader at a time, as the handshake guarantees. */
class StreamDevicePipe(
    private val input: InputStream,
    private val output: OutputStream,
) : DevicePipe {
    private var buffer: ByteArray = ByteArray(0)
    private val pending = ArrayDeque<ByteArray>()

    override suspend fun send(message: DeviceMessage) {
        val frame = FrameCodec.encodeText(MessageCodec.encode(message))
        synchronized(output) {
            output.write(frame)
            output.flush()
        }
    }

    override suspend fun receive(): DeviceMessage {
        while (pending.isEmpty()) {
            val decoded = FrameCodec.decode(buffer)
            buffer = decoded.remainder
            decoded.frames.forEach(pending::addLast)
            if (pending.isEmpty()) {
                val chunk = ByteArray(READ_BUFFER_BYTES)
                val read = input.read(chunk)
                if (read < 0) throw IllegalStateException("peer closed the connection")
                buffer += chunk.copyOf(read)
            }
        }
        return MessageCodec.decode(pending.removeFirst().toString(Charsets.UTF_8))
    }

    override suspend fun close() {
        runCatching { output.close() }
        runCatching { input.close() }
    }

    private companion object {
        const val READ_BUFFER_BYTES = 16 * 1024
    }
}
