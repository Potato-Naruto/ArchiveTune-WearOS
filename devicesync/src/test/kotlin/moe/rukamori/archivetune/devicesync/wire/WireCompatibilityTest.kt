/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.wire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The v1 contract may only grow optional fields. These tests pin both halves of that promise: an
 * old frame still decodes into the new classes, and a frame that does not use the new fields stays
 * byte-identical to what the old encoder produced (no `null`s leaking onto the wire).
 */
class WireCompatibilityTest {
    @Test
    fun `a v1 state without queue fields still decodes`() {
        val decoded =
            MessageCodec.decode(
                """{"v":1,"type":"state","index":0,"positionMs":0,"playing":false,"queueLength":0}""",
            ) as State
        assertNull(decoded.queue)
        assertNull(decoded.queueStart)
        assertNull(decoded.queueTotal)
        assertNull(decoded.queueVersion)
    }

    @Test
    fun `queue fields round-trip and nulls stay off the wire`() {
        val message =
            State(
                track = TrackRef("v", "T", "A", 1_000),
                index = 0,
                positionMs = 0,
                playing = true,
                queueLength = 2_000,
                queue = listOf(TrackRef("v", "T", "A", 1_000)),
                queueStart = 0,
                queueTotal = 2_000,
                queueVersion = 3,
            )
        val text = MessageCodec.encode(message)
        assertTrue(text.contains("\"queueVersion\":3"))
        assertEquals(message, MessageCodec.decode(text))

        val plain =
            MessageCodec.encode(
                State(track = null, index = -1, positionMs = 0, playing = false, queueLength = 0),
            )
        assertFalse(plain.contains("queue\""))
        assertFalse(plain.contains("queueStart"))
    }

    @Test
    fun `cmd carries an optional index`() {
        val message = Cmd(action = ACTION_PLAY_INDEX, index = 1_999)
        assertEquals(message, MessageCodec.decode(MessageCodec.encode(message)))
        assertNull((MessageCodec.decode("""{"v":1,"type":"cmd","action":"play"}""") as Cmd).index)
    }

    @Test
    fun `hello advertises a max track count`() {
        val hello =
            Hello(
                deviceId = "d",
                deviceName = "n",
                platform = PLATFORM_WINDOWS,
                groupTag = "g",
                pubKey = "cA==",
                nonce = "nA==",
                maxTracks = 5_000,
            )
        assertEquals(5_000, (MessageCodec.decode(MessageCodec.encode(hello)) as Hello).maxTracks)
    }
}
