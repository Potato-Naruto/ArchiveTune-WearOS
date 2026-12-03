/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.wire

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class FrameCodecTest {
    @Test
    fun `encodes length prefix big endian`() {
        val encoded = FrameCodec.encodeText("abc")
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 3, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte()),
            encoded,
        )
    }

    @Test
    fun `decodes two frames from one buffer`() {
        val buffer = FrameCodec.encodeText("a") + FrameCodec.encodeText("bb")
        val decoded = FrameCodec.decode(buffer)
        assertEquals(listOf("a", "bb"), FrameCodec.decodeText(decoded.frames))
        assertEquals(0, decoded.remainder.size)
    }

    @Test
    fun `partial buffer yields no frames`() {
        val header = byteArrayOf(0, 0, 0, 5)
        val buffer = header + byteArrayOf(1, 2, 3)
        val decoded = FrameCodec.decode(buffer)
        assertTrue(decoded.frames.isEmpty())
        assertArrayEquals(buffer, decoded.remainder)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects frame over four mebibytes`() {
        // 0x00400001 == MAX_FRAME_BYTES + 1
        FrameCodec.decode(byteArrayOf(0x00, 0x40, 0x00, 0x01))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `refuses to encode oversize payload`() {
        FrameCodec.encode(ByteArray(MAX_FRAME_BYTES + 1))
    }

    @Test
    fun `round trips a large payload`() {
        val payload = ByteArray(256 * 1024)
        Random(7).nextBytes(payload)
        val decoded = FrameCodec.decode(FrameCodec.encode(payload) + FrameCodec.encodeText("tail"))
        assertEquals(2, decoded.frames.size)
        assertArrayEquals(payload, decoded.frames[0])
        assertEquals("tail", FrameCodec.decodeText(decoded.frames).last())
    }
}
