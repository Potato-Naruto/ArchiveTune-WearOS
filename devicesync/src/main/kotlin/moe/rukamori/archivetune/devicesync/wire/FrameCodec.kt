/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.wire

import java.nio.charset.StandardCharsets

/**
 * `4-byte big-endian length` + payload.
 *
 * [decode] is written for a stream reader: a partial trailing frame is returned as
 * [Decoded.remainder] rather than parsed, so a caller can concatenate and retry. A frame
 * that claims more than [MAX_FRAME_BYTES] throws immediately instead of buffering.
 */
object FrameCodec {
    data class Decoded(
        val frames: List<ByteArray>,
        val remainder: ByteArray,
    )

    fun encode(payload: ByteArray): ByteArray {
        require(payload.size <= MAX_FRAME_BYTES) {
            "frame too large: ${payload.size}"
        }
        val out = ByteArray(HEADER_BYTES + payload.size)
        out[0] = (payload.size ushr 24).toByte()
        out[1] = (payload.size ushr 16).toByte()
        out[2] = (payload.size ushr 8).toByte()
        out[3] = payload.size.toByte()
        payload.copyInto(out, HEADER_BYTES)
        return out
    }

    fun encodeText(text: String): ByteArray = encode(text.toByteArray(StandardCharsets.UTF_8))

    fun decode(buffer: ByteArray): Decoded {
        val frames = mutableListOf<ByteArray>()
        var offset = 0
        while (buffer.size - offset >= HEADER_BYTES) {
            val length =
                ((buffer[offset].toInt() and 0xFF) shl 24) or
                    ((buffer[offset + 1].toInt() and 0xFF) shl 16) or
                    ((buffer[offset + 2].toInt() and 0xFF) shl 8) or
                    (buffer[offset + 3].toInt() and 0xFF)
            require(length <= MAX_FRAME_BYTES) { "frame too large: $length" }
            if (buffer.size - offset - HEADER_BYTES < length) break
            frames += buffer.copyOfRange(offset + HEADER_BYTES, offset + HEADER_BYTES + length)
            offset += HEADER_BYTES + length
        }
        return Decoded(frames = frames, remainder = buffer.copyOfRange(offset, buffer.size))
    }

    fun decodeText(frames: List<ByteArray>): List<String> = frames.map { it.toString(StandardCharsets.UTF_8) }

    private const val HEADER_BYTES = 4
}
