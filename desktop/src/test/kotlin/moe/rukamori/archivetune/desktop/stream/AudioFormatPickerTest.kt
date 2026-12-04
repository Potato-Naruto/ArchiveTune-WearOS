/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import moe.rukamori.archivetune.innertube.models.response.PlayerResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioFormatPickerTest {
    @Test
    fun `audio-only beats muxed even at the same bitrate`() {
        val muxed = format(itag = 18, mime = "video/mp4", bitrate = 128_000, width = 640, audioQuality = "AUDIO_QUALITY_MEDIUM")
        val audio = format(itag = 140, mime = "audio/mp4", bitrate = 128_000)
        assertEquals(audio, pickAudioFormat(listOf(muxed, audio)))
    }

    @Test
    fun `a muxed-only video still yields a playable format`() {
        val muxed = format(itag = 18, mime = "video/mp4", bitrate = 96_000, width = 640, audioQuality = "AUDIO_QUALITY_LOW")
        assertEquals(muxed, pickAudioFormat(listOf(muxed)))
    }

    @Test
    fun `the higher bitrate wins among audio-only formats`() {
        val low = format(itag = 140, bitrate = 128_000)
        val high = format(itag = 251, mime = "audio/webm", bitrate = 160_000)
        assertEquals(high, pickAudioFormat(listOf(low, high)))
    }

    @Test
    fun `an empty list yields null`() {
        assertNull(pickAudioFormat(emptyList()))
    }

    @Test
    fun `a live stream with no length or duration still yields a format`() {
        val live = format(itag = 140, contentLength = null, approxDurationMs = null)
        assertEquals(live, pickAudioFormat(listOf(live)))
    }

    @Test
    fun `a cipher-only format is selectable`() {
        val ciphered = format(itag = 140, url = null, signatureCipher = "s=abc&sp=sig")
        assertEquals(ciphered, pickAudioFormat(listOf(ciphered)))
    }

    @Test
    fun `a video-only format is never chosen`() {
        val videoOnly = format(itag = 137, mime = "video/mp4", bitrate = 4_000_000, width = 1920, audioQuality = null)
        assertNull(pickAudioFormat(listOf(videoOnly)))
    }

    @Test
    fun `a format with no url and no cipher is never chosen`() {
        // This is what a PO-token-gated client returns: formats listed, every url null. Choosing
        // one makes the caller fail with "Could not find format url" instead of trying the next
        // client, which is the behaviour that made the first resolution attempt look hopeless.
        val unusable = format(itag = 140, url = null)
        assertNull(pickAudioFormat(listOf(unusable)))
    }

    @Test
    fun `the original audio track beats a higher-bitrate dub`() {
        val dub =
            format(
                itag = 251,
                bitrate = 160_000,
                audioTrack = PlayerResponse.StreamingData.Format.AudioTrack(displayName = "Hindi", audioIsDefault = false),
            )
        val original =
            format(
                itag = 250,
                bitrate = 128_000,
                audioTrack = PlayerResponse.StreamingData.Format.AudioTrack(displayName = "English", audioIsDefault = true),
            )
        assertEquals(original, pickAudioFormat(listOf(dub, original)))
    }
}

internal fun format(
    itag: Int,
    mime: String = "audio/mp4",
    bitrate: Int = 128_000,
    url: String? = "https://example.invalid/$itag",
    width: Int? = null,
    audioQuality: String? = "AUDIO_QUALITY_MEDIUM",
    signatureCipher: String? = null,
    cipher: String? = null,
    contentLength: Long? = 1_000_000L,
    approxDurationMs: String? = "180000",
    audioTrack: PlayerResponse.StreamingData.Format.AudioTrack? = null,
): PlayerResponse.StreamingData.Format =
    PlayerResponse.StreamingData.Format(
        itag = itag,
        url = url,
        mimeType = mime,
        bitrate = bitrate,
        width = width,
        height = width?.let { it * 9 / 16 },
        contentLength = contentLength,
        quality = "tiny",
        fps = null,
        qualityLabel = null,
        averageBitrate = null,
        audioQuality = audioQuality,
        approxDurationMs = approxDurationMs,
        audioSampleRate = 48_000,
        audioChannels = 2,
        loudnessDb = null,
        lastModified = null,
        signatureCipher = signatureCipher,
        cipher = cipher,
        audioTrack = audioTrack,
    )
