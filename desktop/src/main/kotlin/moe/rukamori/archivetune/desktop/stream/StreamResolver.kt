/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import moe.rukamori.archivetune.innertube.models.YouTubeClient

/**
 * A URL a player can fetch, plus when it stops being one.
 *
 * `expiresAtMs` is null when YouTube did not say — live streams carry no `expiresInSeconds`.
 * A null expiry is treated as already stale rather than guessed at: serving a dead URL produces
 * silence or a 403 mid-track, which is worse than one extra round trip.
 */
data class ResolvedStream(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val expiresAtMs: Long?,
)

/**
 * A resolution failure whose message is meant to be shown to the user as-is: it names the video
 * and suggests why, and never contains a raw response body or a signed URL.
 */
class StreamResolveException(message: String, cause: Throwable? = null) : Exception(message, cause)

fun interface StreamResolver {
    suspend fun resolve(videoId: String): ResolvedStream
}

/**
 * The clients this build can actually use.
 *
 * Measured 2026-12-03: `VISIONOS` and `ANDROID_VR_1_65_10` return formats **with** URLs once
 * visitor data is set, for every video tested. `WEB_REMIX`, `WEB`, `MWEB` and `MOBILE` do not:
 * they require a BotGuard PO token, which this fork mints inside an Android WebView.
 *
 * `MOBILE` is nevertheless kept last, and only as an authenticated fallback: it is the one client
 * core flags for the device-code OAuth Bearer header, so it is the only way a signed-in session can
 * authenticate a player request. Signed out it costs one extra round trip after both measured
 * clients have already failed; signed in it may turn a refusal into a stream.
 */
internal val DESKTOP_CLIENTS: List<YouTubeClient> =
    listOf(
        YouTubeClient.VISIONOS,
        YouTubeClient.ANDROID_VR_1_65_10,
        YouTubeClient.MOBILE,
    )

/**
 * True while [expiresAtMs] is far enough in the future to be worth handing to a player.
 *
 * [safetyMs] exists because a URL that expires in 30 seconds is useless by the time VLC has opened
 * the stream and buffered.
 */
internal fun isFresh(expiresAtMs: Long?, nowMs: Long, safetyMs: Long = 60_000L): Boolean =
    expiresAtMs != null && expiresAtMs - nowMs > safetyMs
