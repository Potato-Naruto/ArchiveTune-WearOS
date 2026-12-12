/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.lyrics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** One row of LrcLib's free-text search; only the fields the search list shows. */
@Serializable
internal data class LrcLibSearchHit(
    val trackName: String = "",
    val artistName: String = "",
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
)

private val searchClient: HttpClient by lazy { HttpClient.newHttpClient() }

private val searchJson =
    Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

/**
 * LrcLib's `/api/search?q=`, the one call the desktop needs that the shared `LrcLib` object does
 * not offer.
 *
 * That object lives in the `lyrics` submodule, which this fork has no push access to, and pinning
 * the parent at an unpushed submodule commit would break every CI checkout. Keeping the single
 * request here costs less than a local fork of the submodule.
 */
internal suspend fun searchLrcLib(query: String): List<LrcLibSearchHit> =
    withContext(Dispatchers.IO) {
        val url = "https://lrclib.net/api/search?q=" + URLEncoder.encode(query, "UTF-8")
        val request =
            HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "ArchiveTune desktop")
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build()
        val response = searchClient.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) return@withContext emptyList()
        searchJson.decodeFromString<List<LrcLibSearchHit>>(response.body())
    }
