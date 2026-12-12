/*
 * ArchiveTune (2026)
 * © vossgraves — github.com/vossgraves
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CancellationException
import moe.rukamori.archivetune.tidal.TidalAudioProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.LinkedHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Presents TIDAL's fragmented FLAC DASH stream as a progressive FLAC stream.
 *
 * Two details keep this path audible. Segments are fetched one at a time, so a fetch started only
 * when [read] runs out of bytes leaves the loader waiting for a whole round trip at every segment
 * boundary; [prefetchNextSegment] keeps the next segment downloading while the current one is
 * consumed. And [open] runs again for every seek and every retry, so the manifest and the init
 * segment are cached per file instead of being re-read, re-parsed and re-downloaded each time.
 */
internal class TidalProgressiveDashDataSource(
    private val httpClient: OkHttpClient,
) : BaseDataSource(true) {
    private var currentUri: Uri? = null
    private var segmentUrls: List<String> = emptyList()
    private var nextSegmentIndex = 0
    private var pendingBytes = ByteArray(0)
    private var pendingOffset = 0
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false
    private var prefetchedSegmentIndex = -1
    private var prefetchedSegment: Future<ByteArray>? = null

    override fun open(dataSpec: DataSpec): Long {
        val manifestPath =
            dataSpec.uri.getQueryParameter("manifest")
                ?.takeIf(String::isNotBlank)
                ?: throw IOException("TIDAL progressive stream did not include a manifest")
        val manifest = manifestFor(manifestPath)

        currentUri = dataSpec.uri
        segmentUrls = manifest.segmentUrls
        nextSegmentIndex = 1
        pendingBytes = manifest.initBytes
        pendingOffset = 0
        bytesRemaining = C.LENGTH_UNSET.toLong()
        prefetchedSegmentIndex = -1
        prefetchedSegment?.cancel(true)
        prefetchedSegment = null
        opened = true
        transferStarted(dataSpec)
        // Started before the seek skip so a position inside the first segments is served from a
        // fetch that is already in flight.
        prefetchNextSegment()

        try {
            if (dataSpec.position > 0L) skipFully(dataSpec.position)
            bytesRemaining = dataSpec.length
            return bytesRemaining
        } catch (error: CancellationException) {
            close()
            throw error
        } catch (error: Throwable) {
            close()
            if (error is IOException) throw error
            throw IOException("TIDAL progressive stream seek failed", error)
        }
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        if (!opened) throw IOException("TIDAL progressive stream is not open")
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        if (pendingOffset >= pendingBytes.size && !loadNextSegment()) {
            return C.RESULT_END_OF_INPUT
        }

        var available = pendingBytes.size - pendingOffset
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            available = minOf(available.toLong(), bytesRemaining).toInt()
        }
        if (available <= 0) return C.RESULT_END_OF_INPUT

        val count = minOf(length, available)
        pendingBytes.copyInto(buffer, offset, pendingOffset, pendingOffset + count)
        pendingOffset += count
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= count
        bytesTransferred(count)
        return count
    }

    private fun manifestFor(manifestPath: String): CachedDashManifest =
        TidalDashManifestCache.get(manifestPath) {
            val manifestFile = File(manifestPath)
            if (!manifestFile.isFile) throw IOException("TIDAL progressive manifest is unavailable")

            val urls =
                runCatching {
                    TidalAudioProvider.progressiveDashSegmentUrls(
                        manifestFile.readText(Charsets.UTF_8),
                    )
                }.getOrElse { error ->
                    throw IOException("TIDAL progressive manifest could not be parsed", error)
                }
            if (urls.size < 2 || urls.any { !it.startsWith("http://") && !it.startsWith("https://") }) {
                throw IOException("TIDAL progressive manifest did not contain absolute FLAC segments")
            }

            CachedDashManifest(
                segmentUrls = urls,
                initBytes =
                    byteArrayOf(
                        'f'.code.toByte(),
                        'L'.code.toByte(),
                        'a'.code.toByte(),
                        'C'.code.toByte(),
                    ) + fetchSegment(urls.first(), 0),
            )
        }

    private fun loadNextSegment(): Boolean {
        if (nextSegmentIndex >= segmentUrls.size) return false
        val segmentIndex = nextSegmentIndex
        pendingBytes = takeSegment(segmentIndex)
        pendingOffset = 0
        nextSegmentIndex++
        prefetchNextSegment()
        return pendingBytes.isNotEmpty()
    }

    /** Returns [index], using the prefetched bytes when they are the segment being asked for. */
    private fun takeSegment(index: Int): ByteArray {
        val future = prefetchedSegment
        if (future != null && prefetchedSegmentIndex == index) {
            prefetchedSegment = null
            prefetchedSegmentIndex = -1
            return try {
                future.get()
            } catch (error: ExecutionException) {
                throw IOException("TIDAL FLAC segment ${index + 1} failed", error.cause ?: error)
            } catch (error: java.util.concurrent.CancellationException) {
                throw IOException("TIDAL FLAC segment ${index + 1} was cancelled", error)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("TIDAL FLAC segment ${index + 1} was interrupted", error)
            }
        }
        return fetchSegment(segmentUrls[index], index)
    }

    private fun prefetchNextSegment() {
        val urls = segmentUrls
        val index = nextSegmentIndex
        if (index >= urls.size) return
        if (prefetchedSegmentIndex == index && prefetchedSegment?.isDone == false) return
        prefetchedSegment?.cancel(true)
        prefetchedSegmentIndex = index
        prefetchedSegment = tidalDashPrefetchExecutor.submit<ByteArray> { fetchSegment(urls[index], index) }
    }

    private fun fetchSegment(
        url: String,
        segmentIndex: Int,
    ): ByteArray {
        val request =
            Request
                .Builder()
                .url(url)
                .header("Accept", "audio/flac,audio/*,*/*;q=0.8")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "ArchiveTune-Android")
                .get()
                .build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("TIDAL FLAC segment ${segmentIndex + 1} HTTP ${response.code}")
                }
                val bytes = response.body?.bytes() ?: throw IOException("TIDAL FLAC segment was empty")
                if (segmentIndex == 0) {
                    TidalAudioProvider.progressiveDashFlacMetadata(bytes)
                } else {
                    TidalAudioProvider.progressiveDashAudioPayload(bytes)
                }
            }
        } catch (error: IOException) {
            throw error
        } catch (error: Throwable) {
            throw IOException("TIDAL FLAC segment ${segmentIndex + 1} failed", error)
        }
    }

    private fun skipFully(bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(16 * 1024)
        while (remaining > 0L) {
            val read = read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (read == C.RESULT_END_OF_INPUT) {
                throw IOException("TIDAL progressive stream ended before the requested position")
            }
            remaining -= read
        }
    }

    override fun getUri(): Uri? = currentUri

    override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

    override fun close() {
        segmentUrls = emptyList()
        nextSegmentIndex = 0
        pendingBytes = ByteArray(0)
        pendingOffset = 0
        bytesRemaining = C.LENGTH_UNSET.toLong()
        currentUri = null
        prefetchedSegmentIndex = -1
        prefetchedSegment?.cancel(true)
        prefetchedSegment = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(
        private val httpClient: OkHttpClient,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = TidalProgressiveDashDataSource(httpClient)
    }
}

private data class CachedDashManifest(
    val segmentUrls: List<String>,
    val initBytes: ByteArray,
)

/**
 * Manifests are written to a fresh timestamped file per resolve, so a session holds one entry per
 * playing track; the bound only stops a long listening session from growing this forever.
 */
private object TidalDashManifestCache {
    private const val MAX_ENTRIES = 8

    private class Entry(
        val lastModifiedMs: Long,
        val lengthBytes: Long,
        val manifest: CachedDashManifest,
    )

    private val entries =
        object : LinkedHashMap<String, Entry>(MAX_ENTRIES, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
                size > MAX_ENTRIES
        }

    fun get(
        path: String,
        load: () -> CachedDashManifest,
    ): CachedDashManifest {
        val file = File(path)
        val lastModifiedMs = file.lastModified()
        val lengthBytes = file.length()
        read(path, lastModifiedMs, lengthBytes)?.let { return it }
        // Loaded outside the lock: the init segment is a network call, and holding the monitor
        // through it would serialise every track's first open behind this one.
        val manifest = load()
        write(path, lastModifiedMs, lengthBytes, manifest)
        return manifest
    }

    @Synchronized
    private fun read(
        path: String,
        lastModifiedMs: Long,
        lengthBytes: Long,
    ): CachedDashManifest? =
        entries[path]
            ?.takeIf { it.lastModifiedMs == lastModifiedMs && it.lengthBytes == lengthBytes }
            ?.manifest

    @Synchronized
    private fun write(
        path: String,
        lastModifiedMs: Long,
        lengthBytes: Long,
        manifest: CachedDashManifest,
    ) {
        entries[path] = Entry(lastModifiedMs, lengthBytes, manifest)
    }
}

/**
 * Two threads so a fetch orphaned by a seek cannot hold up the prefetch the next read needs.
 */
private val tidalDashPrefetchExecutor: ExecutorService by lazy {
    Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "tidal-dash-prefetch").apply { isDaemon = true }
    }
}
