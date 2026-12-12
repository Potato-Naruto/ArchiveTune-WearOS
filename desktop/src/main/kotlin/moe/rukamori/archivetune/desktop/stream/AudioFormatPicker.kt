/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import moe.rukamori.archivetune.innertube.models.response.PlayerResponse

/**
 * Chooses the format a desktop player should actually fetch.
 *
 * The rules are ordered by what goes wrong when they are ignored, not by quality:
 *
 * 1. **Playable only.** A format with no [PlayerResponse.StreamingData.Format.url] and no cipher
 *    cannot be fetched. A PO-token-gated client lists formats with every url null, so picking one
 *    produces "Could not find format url" instead of letting the caller try the next client.
 * 2. **Original track before dubs.** A dubbed track is often encoded better than the original, so
 *    sorting on bitrate alone plays the same song in a different language.
 * 3. **Audio-only before muxed.** Muxed carries video we throw away, and is the fallback only
 *    because some uploads have nothing else.
 * 4. **Higher bitrate, then higher itag** so the choice is deterministic across runs.
 */
internal fun pickAudioFormat(formats: List<PlayerResponse.StreamingData.Format>): PlayerResponse.StreamingData.Format? {
    val playable = formats.filter { it.isPlayable && it.hasAudio }
    if (playable.isEmpty()) return null

    val originalTracks = playable.filter { it.isDefaultAudioTrack }.ifEmpty { playable }
    val audioOnly = originalTracks.filter { it.isAudio }.ifEmpty { originalTracks }
    return audioOnly.maxWithOrNull(compareBy({ it.bitrate }, { it.itag }))
}

/**
 * The format a downloaded file should carry.
 *
 * MP4/AAC wins over the higher-bitrate Opus stream on purpose: jaudiotagger can write title,
 * artist, album and cover art into an MP4 and cannot write anything into a WebM container, so the
 * "better" stream would arrive as a file with no metadata at all. Anything else falls back to the
 * playback pick, because an untagged file beats no file.
 */
internal fun pickDownloadFormat(formats: List<PlayerResponse.StreamingData.Format>): PlayerResponse.StreamingData.Format? {
    val playable = formats.filter { it.isPlayable && it.hasAudio }
    if (playable.isEmpty()) return null
    val originalTracks = playable.filter { it.isDefaultAudioTrack }.ifEmpty { playable }
    val mp4 = originalTracks.filter { it.isAudio && it.mimeType.contains("mp4", ignoreCase = true) }
    return mp4.maxWithOrNull(compareBy({ it.bitrate }, { it.itag })) ?: pickAudioFormat(formats)
}

private val PlayerResponse.StreamingData.Format.isPlayable: Boolean
    get() = url != null || signatureCipher != null || cipher != null

/**
 * Muxed formats carry a `video` mime type *and* an audio track, so the mime alone does not answer
 * the question. `audioQuality` does: it is set on anything carrying audio, including muxed, and
 * null on video-only. Unknown mimes are treated as audio-bearing rather than discarded.
 */
private val PlayerResponse.StreamingData.Format.hasAudio: Boolean
    get() = !mimeType.startsWith("video/") || audioQuality != null
