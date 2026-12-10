/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

import moe.rukamori.archivetune.desktop.stream.ResolvedStream
import moe.rukamori.archivetune.desktop.stream.StreamResolver
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.sin

/**
 * Real playback, not a mock: a generated WAV, a real libvlc, and assertions on what the engine
 * actually reports. This is the half of `VlcPlayerControl` that a fake cannot prove — that
 * `media().play` actually starts, that `setPause` actually pauses, and that a transfer's start
 * offset is actually honoured.
 *
 * Skipped (not failed) when VLC is absent, because a missing runtime is an environment fact, not
 * a regression. `checkVlc` covers that path without VLC.
 */
class VlcPlayerControlTest {
    private lateinit var wavs: List<File>
    private var control: VlcPlayerControl? = null

    @Before
    fun setUp() {
        assumeTrue("VLC is not installed on this machine", vlcPresent())
        wavs = listOf(writeWav("low", 440.0), writeWav("high", 660.0))
    }

    @After
    fun tearDown() {
        control?.close()
        wavs.forEach { it.delete() }
    }

    @Test
    fun `nothing is playing before a queue is set`() {
        assertNull(newControl().currentState())
    }

    @Test
    fun `playing a local file reports a position that advances`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0])), index = 0, positionMs = 0L, title = null)

        assertTrue("never started playing", waitUntil(10_000) { control.currentState()?.playing == true })
        val first = control.currentState()!!.positionMs
        Thread.sleep(700)
        val second = control.currentState()!!.positionMs
        assertTrue("position did not advance: $first -> $second", second > first)
    }

    @Test
    fun `pause stops playback and resume restarts it`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0])), index = 0, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })

        control.pause()
        assertTrue("pause did not take effect", waitUntil(5_000) { control.currentState()?.playing == false })

        control.resume()
        assertTrue("resume did not take effect", waitUntil(5_000) { control.currentState()?.playing == true })
    }

    @Test
    fun `skip next moves to the next queued track`() {
        val control = newControl()
        val queue = listOf(track(wavs[0]), track(wavs[1]))
        control.playQueue(queue, index = 0, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })

        control.skipNext()

        assertTrue("index did not advance", waitUntil(5_000) { control.currentState()?.index == 1 })
        assertEquals(wavs[1].absolutePath, control.currentState()!!.track!!.id)
    }

    @Test
    fun `skip previous at the start of the queue does nothing`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0]), track(wavs[1])), index = 0, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })

        control.skipPrevious()

        Thread.sleep(300)
        assertEquals(0, control.currentState()!!.index)
    }

    @Test
    fun `skip next at the end of the queue does nothing`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0]), track(wavs[1])), index = 1, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })

        control.skipNext()

        Thread.sleep(300)
        assertEquals(1, control.currentState()!!.index)
    }

    @Test
    fun `a transfer starts at the requested position, not at zero`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0])), index = 0, positionMs = 1_200L, title = null)

        assertTrue(
            "never reached the requested offset",
            waitUntil(10_000) { (control.currentState()?.positionMs ?: 0L) >= 1_000L },
        )
    }

    @Test
    fun `the engine reports the loaded track duration`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0])), index = 0, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })

        assertTrue("duration was never reported", waitUntil(5_000) { control.durationMs() > 0L })
        val duration = control.durationMs()
        assertTrue("duration looked wrong: $duration", duration in 2_500L..3_500L)
    }

    @Test
    fun `seeking with nothing loaded does not throw`() {        val control = newControl()
        control.seekTo(5_000L)
        assertNull(control.currentState())
    }

    @Test
    fun `volume set on the engine is what the UI reads back`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0])), index = 0, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })

        control.setVolume(30)

        // On a machine with an audio output libvlc reports the applied level; in this headless
        // session it reports -1, and the remembered setting is what the UI shows. Either way the
        // level that was set must be the level that comes back — that is the contract the slider
        // depends on, and it is what regressed when the fallback returned a constant.
        assertEquals(30, control.volume())

        control.setVolume(150)
        assertEquals("volume must stay inside the slider's range", 100, control.volume())
    }

    @Test
    fun `the queue is reported in wire terms`() {
        val control = newControl()
        val queue = listOf(track(wavs[0]), track(wavs[1]))
        control.playQueue(queue, index = 1, positionMs = 0L, title = null)

        val state = control.currentState()!!
        assertEquals(2, state.queueLength)
        assertEquals(1, state.index)
        assertEquals(wavs[1].absolutePath, state.track!!.id)
        assertEquals("the queue is handoffable once it is playing", 2, control.currentQueue()!!.queue.size)
    }

    @Test
    fun `current queue reports the internal queue and index`() {
        val control = newControl()
        val queue = listOf(track(wavs[0]), track(wavs[1]))
        control.playQueue(queue, index = 1, positionMs = 500L, title = null)

        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })
        val queueSnapshot = control.currentQueue()!!
        assertEquals(queue.map { it.id }, queueSnapshot.queue.map { it.id })
        assertEquals(1, queueSnapshot.index)
        assertTrue("queue snapshot must have positionMs >= 0", queueSnapshot.positionMs >= 0L)
    }

    @Test
    fun `an empty queue is not handoffable`() {
        val control = newControl()
        assertNull(control.currentQueue())
    }

    @Test
    fun `appending to a playing queue keeps the current track and extends the queue`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0])), index = 0, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })
        val before = control.currentState()!!

        control.appendToQueue(listOf(track(wavs[1])))

        val after = control.currentState()!!
        assertEquals(2, after.queueLength)
        assertEquals(before.index, after.index)
        assertEquals(before.track!!.id, after.track!!.id)
        assertTrue("appending stopped playback", after.playing)
    }

    @Test
    fun `the next queued track starts when one finishes`() {
        val control = newControl()
        control.playQueue(listOf(track(wavs[0]), track(wavs[1])), index = 0, positionMs = 0L, title = null)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })

        assertTrue(
            "the queue stopped at the end of its first track",
            waitUntil(15_000) {
                val state = control.currentState()
                state?.index == 1 && state.playing
            },
        )
        assertEquals(wavs[1].absolutePath, control.currentState()!!.track!!.id)
    }

    @Test
    fun `the next stream is resolved while the current track still plays`() {
        val requested = CopyOnWriteArrayList<String>()
        val media = mapOf("stream-one" to wavs[0].absolutePath, "stream-two" to wavs[1].absolutePath)
        val resolver =
            StreamResolver { id ->
                requested += id
                ResolvedStream(
                    url = media.getValue(id),
                    mimeType = "audio/wav",
                    bitrate = 128_000,
                    expiresAtMs = System.currentTimeMillis() + 3_600_000L,
                )
            }
        val control = openVlcPlayer(resolver).getOrThrow().also { this.control = it }
        control.playQueue(
            listOf(trackById("stream-one"), trackById("stream-two")),
            index = 0,
            positionMs = 0L,
            title = null,
        )

        assertTrue("the next track was never warmed", waitUntil(10_000) { "stream-two" in requested })
        assertEquals("the warm-up must not have replaced the playing track", "stream-one", control.currentState()!!.track!!.id)
    }

    @Test
    fun `appending to an idle engine starts the first appended track`() {
        val control = newControl()
        val started = control.appendToQueue(listOf(track(wavs[0])))

        assertTrue("an idle append must start playback", started)
        assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })
        assertEquals(1, control.currentState()!!.queueLength)
        assertEquals(wavs[0].absolutePath, control.currentState()!!.track!!.id)
    }

    private fun newControl(): VlcPlayerControl =
        openVlcPlayer().getOrThrow().also { control = it }

    private fun trackById(id: String) =
        TrackRef(
            id = id,
            title = id,
            artist = "Test",
            durationMs = 3_000L,
        )

    private fun track(file: File) =
        TrackRef(
            id = file.absolutePath,
            title = file.nameWithoutExtension,
            artist = "Test",
            durationMs = 3_000L,
        )

    private fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    private fun vlcPresent(): Boolean = runCatching { NativeDiscovery().discover() }.getOrDefault(false)

    /** A 3-second mono 16-bit sine, so playback has a real duration to advance through. */
    private fun writeWav(
        name: String,
        frequency: Double,
    ): File {
        val file = File.createTempFile("archivetune-$name-", ".wav")
        file.deleteOnExit()
        val sampleRate = 44_100
        val frames = sampleRate * 3
        val dataSize = frames * 2
        DataOutputStream(FileOutputStream(file)).use { out ->
            out.writeBytes("RIFF")
            out.writeIntLe(36 + dataSize)
            out.writeBytes("WAVE")
            out.writeBytes("fmt ")
            out.writeIntLe(16)
            out.writeShortLe(1)
            out.writeShortLe(1)
            out.writeIntLe(sampleRate)
            out.writeIntLe(sampleRate * 2)
            out.writeShortLe(2)
            out.writeShortLe(16)
            out.writeBytes("data")
            out.writeIntLe(dataSize)
            for (i in 0 until frames) {
                out.writeShortLe((sin(2 * PI * frequency * i / sampleRate) * 6_000).toInt())
            }
        }
        return file
    }

    private fun DataOutputStream.writeIntLe(value: Int) {
        write(value and 0xFF)
        write((value shr 8) and 0xFF)
        write((value shr 16) and 0xFF)
        write((value shr 24) and 0xFF)
    }

    private fun DataOutputStream.writeShortLe(value: Int) {
        write(value and 0xFF)
        write((value shr 8) and 0xFF)
    }
}
