/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.desktop.stream.ResolvedStream
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/**
 * Downloads through yt-dlp, with ffmpeg doing the remux.
 *
 * The built-in path resolves a URL and fetches it directly, which works for playback and worked
 * for downloads until YouTube started answering "server answered 403" for audio URLs fetched with
 * a stale client. yt-dlp keeps up with that, so it is preferred whenever it is installed; the
 * built-in fetch stays as the fallback for machines without the tools.
 */
internal object YtDlp {
    const val MISSING =
        "yt-dlp is not installed and could not be downloaded. Check the connection, or install " +
            "it with `winget install yt-dlp` (or put yt-dlp.exe in the ArchiveTune tools folder)."

    /** The yt-dlp executable, or null when none of the places it is looked for has one. */
    fun binary(): String? = locate("yt-dlp")

    /** ffmpeg, which turns whatever yt-dlp fetched into the `.m4a` the tag writer can fill in. */
    fun ffmpeg(): String? = locate("ffmpeg")

    /** True only when both halves are there; a lone yt-dlp cannot produce a taggable file. */
    fun isAvailable(): Boolean = binary() != null && ffmpeg() != null

    private val downloadGate = Mutex()

    @Volatile private var downloadFailed = false

    /**
     * The yt-dlp binary, fetching it into the tools folder first when it is not installed yet.
     *
     * Null means it is neither installed nor obtainable, which leaves the caller on the built-in
     * path. A failed attempt is not repeated for the rest of the session: with a missing one,
     * a playlist batch would otherwise try the same download once per song.
     */
    suspend fun ensure(onProgress: (Float) -> Unit = {}): String? {
        binary()?.let { return it }
        return downloadGate.withLock {
            binary()?.let { return@withLock it }
            if (downloadFailed) return@withLock null
            try {
                download(onProgress)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                downloadFailed = true
                null
            }
        }
    }

    private suspend fun download(onProgress: (Float) -> Unit): String =
        downloadYtDlp(toolsFolder(), onProgress).absolutePath

    private fun locate(name: String): String? {
        System.getenv(envName(name))?.takeIf { it.isNotBlank() }?.let { configured ->
            if (File(configured).isFile) return configured
        }
        val executables = if (WINDOWS) listOf("$name.exe", name) else listOf(name)
        val folders =
            listOf(toolsFolder(), appFolder()).filterNotNull() +
                System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() }.map(::File)
        for (folder in folders) {
            for (executable in executables) {
                val candidate = File(folder, executable)
                if (candidate.isFile) return candidate.absolutePath
            }
        }
        return null
    }

    private fun envName(tool: String): String = "ARCHIVETUNE_${tool.uppercase().replace('-', '_')}"

    /** A per-user folder that survives reinstalling the app, where the tools can be dropped. */
    private fun toolsFolder(): File =
        File(System.getenv("APPDATA") ?: System.getProperty("user.home").orEmpty(), "ArchiveTune/tools")

    /** Beside the launcher, so a portable copy of the tools travels with a portable app. */
    private fun appFolder(): File? =
        System.getProperty("jpackage.app-path")?.let { File(it).parentFile }?.takeIf { it.isDirectory }

    private val WINDOWS = System.getProperty("os.name").orEmpty().lowercase().contains("win")
}

/**
 * Fetches the yt-dlp release into [folder], returning the executable written.
 *
 * The download is written under a `.download` name and renamed only once it is the right size:
 * a connection that dies midway must not leave a file that `YtDlp.binary()` accepts on the next
 * launch, and a captive-portal page saved under the executable's name would fail every song.
 */
internal suspend fun downloadYtDlp(
    folder: File,
    onProgress: (Float) -> Unit = {},
): File =
    withContext(Dispatchers.IO) {
        val asset = ytDlpReleaseAsset(System.getProperty("os.name").orEmpty())
        folder.mkdirs()
        val target = File(folder, if (asset.endsWith(".exe")) asset else "yt-dlp")
        val partial = File(folder, "${target.name}.download")
        partial.delete()

        val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
        val request =
            HttpRequest.newBuilder(URI.create("$YT_DLP_RELEASES/latest/download/$asset"))
                .header("User-Agent", YT_DLP_USER_AGENT)
                .GET()
                .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() !in 200..299) {
            response.body().close()
            error("The yt-dlp download answered ${response.statusCode()}.")
        }
        val expected = response.headers().firstValueAsLong("content-length").orElse(-1L)
        val context = currentCoroutineContext()
        var written = 0L
        response.body().use { body ->
            partial.outputStream().buffered().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    context.ensureActive()
                    val read = body.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    written += read
                    if (expected > 0) onProgress((written.toDouble() / expected).toFloat())
                }
            }
        }
        if (written < MIN_BINARY_BYTES) {
            partial.delete()
            error("The yt-dlp download was $written bytes, so it was discarded.")
        }
        partial.setExecutable(true)
        if (!partial.renameTo(target)) {
            target.delete()
            if (!partial.renameTo(target)) {
                error("yt-dlp could not be saved to ${target.absolutePath}.")
            }
        }
        target
    }

private const val YT_DLP_RELEASES = "https://github.com/yt-dlp/yt-dlp/releases"

private const val YT_DLP_USER_AGENT = "ArchiveTune-desktop"

private const val MIN_BINARY_BYTES = 1_000_000L

/**
 * The self-contained release asset for an OS name as `os.name` reports it.
 *
 * The single-file assets are the ones that need nothing else installed; the plain `yt-dlp` asset
 * is a Python zip app, which would only work on a machine that already has Python.
 */
internal fun ytDlpReleaseAsset(osName: String): String {
    val os = osName.lowercase()
    return when {
        os.contains("win") -> "yt-dlp.exe"
        os.contains("mac") || os.contains("darwin") -> "yt-dlp_macos"
        else -> "yt-dlp_linux"
    }
}

/** True for the watch page [ytDlpStream] hands back, which only yt-dlp can turn into a file. */
internal fun isYtDlpStream(url: String): Boolean = url.startsWith("https://music.youtube.com/watch?")


/** The stream the rest of the downloader sees: the watch page, which yt-dlp resolves itself. */
internal fun ytDlpStream(videoId: String): ResolvedStream =
    ResolvedStream(url = sourceUrlFor(videoId), mimeType = "audio/mp4", bitrate = 0, expiresAtMs = null)

/**
 * The yt-dlp invocation for one song.
 *
 * `%(id)s` rather than the title: the file is renamed to `Artist - Title` afterwards anyway, and a
 * video title is full of characters Windows refuses. The format falls back to any audio when no
 * MP4 track exists; `--audio-format m4a` then has ffmpeg convert it rather than saving an untaggable
 * WebM.
 */
internal fun ytDlpCommand(
    executable: String,
    url: String,
    outputTemplate: String,
    ffmpeg: String?,
): List<String> =
    buildList {
        add(executable)
        add("--no-playlist")
        // One line per update, which is what the progress parser below expects.
        add("--newline")
        add("--no-update")
        add("-f")
        add("bestaudio[ext=m4a]/bestaudio")
        add("--extract-audio")
        add("--audio-format")
        add("m4a")
        add("--audio-quality")
        add("0")
        if (ffmpeg != null) {
            add("--ffmpeg-location")
            add(ffmpeg)
        }
        add("-o")
        add(outputTemplate)
        add(url)
    }

/** `[download]  42.3% of ...`, or null for the lines that are not progress. */
internal fun ytDlpProgress(line: String): Float? =
    PROGRESS.find(line)?.groupValues?.get(1)?.toFloatOrNull()?.div(100f)?.coerceIn(0f, 1f)

/**
 * Fetches one song into [into] with yt-dlp.
 *
 * yt-dlp writes the file itself, so it gets a scratch folder of its own and the finished audio is
 * copied to the name the downloader already reserved. The scratch folder is removed either way, so
 * a cancelled download leaves nothing behind but the partial file the downloader deletes.
 */
internal suspend fun fetchWithYtDlp(
    url: String,
    into: File,
    onProgress: (Float) -> Unit,
): Unit =
    withContext(Dispatchers.IO) {
    if (url.isBlank()) error("This song has no YouTube video to download.")
    val ytDlp = YtDlp.binary() ?: error(YtDlp.MISSING)
    val ffmpeg = YtDlp.ffmpeg() ?: error("ffmpeg was not found; yt-dlp needs it to produce a .m4a file.")
    val folder = into.parentFile ?: error("The download folder is not usable.")
    val scratch = File(folder, ".ytdlp-${System.nanoTime()}")
    scratch.mkdirs()
    var reported: String? = null
    try {
        val process =
            ProcessBuilder(ytDlpCommand(ytDlp, url, "${scratch.absolutePath}/%(id)s.%(ext)s", ffmpeg))
                .redirectErrorStream(true)
                .start()
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    currentCoroutineContext().ensureActive()
                    ytDlpProgress(line)?.let(onProgress)
                    if (line.startsWith("ERROR:")) reported = line.removePrefix("ERROR:").trim()
                }
            }
            val exit = process.waitFor()
            if (exit != 0) error(reported ?: "yt-dlp exited with code $exit.")
        } finally {
            process.destroy()
        }

        val produced =
            scratch
                .listFiles()
                .orEmpty()
                .filter { it.isFile && it.extension.equals("m4a", ignoreCase = true) }
                .maxByOrNull { it.length() }
                ?: error(reported ?: "yt-dlp did not produce an audio file.")
        produced.copyTo(into, overwrite = true)
    } finally {
        scratch.deleteRecursively()
    }
}

private val PROGRESS = Regex("""\[download]\s+([\d.]+)%""")
