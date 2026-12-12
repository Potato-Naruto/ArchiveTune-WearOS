/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.innertube.NewPipeUtils
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import moe.rukamori.archivetune.innertube.models.response.PlayerResponse
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves a video id to a playable URL through `:core`'s InnerTube client.
 *
 * The two non-obvious parts are both consequences of a measurement (see
 * `.superpowers/sdd/2026-12-03-desktop-milestone-1/progress.md`):
 *
 * - **Visitor data is mandatory.** A bare JVM process has none, and YouTube answers "Sign in to
 *   confirm you're not a bot" for almost every video. With it, the token-free clients resolve
 *   everything tested.
 * - **Clients are tried in order.** They expose different format sets, and one can be refused
 *   where the other is not, so a single hardcoded client is a single point of failure.
 */
class InnerTubeStreamResolver(
    private val now: () -> Long = System::currentTimeMillis,
    private val clients: List<YouTubeClient> = DESKTOP_CLIENTS,
    private val ensureVisitorData: suspend () -> Unit = ::ensureVisitorDataOnce,
    /**
     * Which format to fetch. Playback keeps the default; downloads override it to ask for MP4,
     * the one container the tag writer can put metadata into.
     */
    private val pickFormat: (List<PlayerResponse.StreamingData.Format>) -> PlayerResponse.StreamingData.Format? =
        ::pickAudioFormat,
    private val resolveWithClient: suspend (String, YouTubeClient) -> ResolvedStream =
        { videoId, client -> resolveWithInnerTube(videoId, client, pickFormat) },
) : StreamResolver {
    // Bounded rather than unbounded: a long session would otherwise keep every URL it ever saw.
    private val cache = ConcurrentHashMap<String, ResolvedStream>()

    override suspend fun resolve(videoId: String): ResolvedStream {
        cache[videoId]?.takeIf { isFresh(it.expiresAtMs, now()) }?.let { return it }

        ensureVisitorData()

        var lastError: Throwable? = null
        for (client in clients) {
            try {
                val resolved = resolveWithClient(videoId, client)
                if (cache.size > MAX_CACHED) cache.clear()
                cache[videoId] = resolved
                return resolved
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                lastError = failure
            }
        }
        throw StreamResolveException(noStreamMessage(videoId), lastError)
    }

    private companion object {
        const val MAX_CACHED = 32
    }
}

private fun noStreamMessage(videoId: String): String =
    "YouTube did not provide audio for $videoId. It may be private, age-restricted, or blocked " +
        "in this region."

/**
 * One client's attempt: player response, then a format, then a URL.
 *
 * Every step can legitimately fail and each failure is distinct — no streaming data (refused),
 * no playable format (token-gated), no URL (token-gated or cipher unparsable) — but the caller
 * only needs to know that this client did not work, so the detail travels as the cause.
 */
private suspend fun resolveWithInnerTube(
    videoId: String,
    client: YouTubeClient,
    pickFormat: (List<PlayerResponse.StreamingData.Format>) -> PlayerResponse.StreamingData.Format?,
): ResolvedStream {
    val response = YouTube.player(videoId = videoId, client = client).getOrThrow()
    val streamingData = response.streamingData ?: error("no streaming data")
    val format =
        pickFormat(streamingData.adaptiveFormats)
            ?: pickFormat(streamingData.formats.orEmpty())
            ?: error("no playable format")
    val url = NewPipeUtils.getStreamUrl(format, videoId, client).getOrThrow()
    val expiresAtMs = streamingData.expiresInSeconds?.let { System.currentTimeMillis() + it * 1_000L }
    return ResolvedStream(url = url, mimeType = format.mimeType, bitrate = format.bitrate, expiresAtMs = expiresAtMs)
}

private val visitorDataLock = Mutex()

/**
 * Fetches visitor data once per process.
 *
 * Process-wide rather than per-resolver because `YouTube.visitorData` is global state; two
 * resolvers fetching concurrently would race on the same field and waste a request.
 */
internal suspend fun ensureVisitorDataOnce() {
    if (YouTube.visitorData != null) return
    visitorDataLock.withLock {
        if (YouTube.visitorData != null) return@withLock
        YouTube.visitorData =
            YouTube.visitorData().getOrElse {
                throw StreamResolveException("Could not reach YouTube. Check the network connection.", it)
            }
    }
}
